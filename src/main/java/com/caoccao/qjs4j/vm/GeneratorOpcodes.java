/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/** Generator suspension, await and yield* bytecodes. */
final class GeneratorOpcodes {
    private static final YieldResult INITIAL_YIELD = new YieldResult(YieldResult.Type.INITIAL_YIELD,
            JSUndefined.INSTANCE);

    private GeneratorOpcodes() {
    }

    private static JSObject callDelegateMethod(ExecutionContext executionContext, JSObject iterator, JSValue method,
            JSValue argument, String nonCallableMessage) {
        if (!JSTypeChecking.isCallable(method)) {
            executionContext.raiseTypeError(nonCallableMessage);
            return null;
        }
        return callForResult(executionContext, iterator, method, executionContext.virtualMachine.singleArg(argument),
                "iterator must return an object");
    }

    private static JSObject callForResult(ExecutionContext executionContext, JSObject iterator, JSValue method,
            JSValue[] args, String errorMessage) {
        JSValue result = JSCall.call(executionContext.virtualMachine.context, method, iterator, args);
        if (executionContext.capturePendingException()) {
            return null;
        }
        if (result instanceof JSObject object) {
            return object;
        }
        executionContext.raiseTypeError(errorMessage);
        return null;
    }

    static void handleAsyncYieldStar(Opcode op, ExecutionContext executionContext) {
        VirtualMachine vm = executionContext.virtualMachine;
        executionContext.beginStackOpcode();
        JSContext context = vm.context;

        // yield* in async generators uses GetIterator(obj, async) per ES2024 7.4.3
        JSValue asyncYieldStarIterable = vm.valueStack.pop();

        JSObject iterable = vm.toObject(asyncYieldStarIterable);
        if (iterable == null) {
            executionContext.raiseTypeError(asyncYieldStarIterable + " is not iterable");
            return;
        }
        JSValue method = iterable.get(PropertyKey.SYMBOL_ASYNC_ITERATOR);
        if (executionContext.capturePendingException()) {
            return;
        }
        boolean isNativeAsyncIterator = !method.isNullOrUndefined();
        if (!isNativeAsyncIterator) {
            method = iterable.get(PropertyKey.SYMBOL_ITERATOR);
            if (executionContext.capturePendingException()) {
                return;
            }
        }
        if (!JSTypeChecking.isCallable(method)) {
            executionContext.raiseTypeError("is not a function");
            return;
        }
        JSValue iterator = JSCall.call(context, method, asyncYieldStarIterable);
        if (executionContext.capturePendingException()) {
            return;
        }
        if (!(iterator instanceof JSObject iteratorObj)) {
            executionContext.raiseTypeError(isNativeAsyncIterator
                    ? "Result of the Symbol.asyncIterator method is not an object"
                    : "Result of the Symbol.iterator method is not an object");
            return;
        }

        if (!resumeDelegate(op, executionContext, iteratorObj, vm.currentGeneratorResumeRecord(), false,
                isNativeAsyncIterator)) {
            return;
        }
        executionContext.finishStackOpcode(op);
        if (vm.yieldResult != null) {
            JSValue returnValue = executionContext.pop();
            // Save execution state so the generator can resume from after ASYNC_YIELD_STAR
            // when the delegate iterator completes (done=true), avoiding side-effect replay
            suspendGenerator(executionContext, returnValue);
        }
    }

    static void handleAwait(Opcode op, ExecutionContext executionContext) {
        VirtualMachine vm = executionContext.virtualMachine;
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue value = operandStack.pop();

        // If the value is already a promise, preserve PromiseResolve observability by
        // accessing `constructor` first (may throw), then use the promise directly.
        // Otherwise, wrap it via Promise.resolve() which handles thenables.
        JSPromise promise;
        if (value instanceof JSPromise promiseValue) {
            promiseValue.get(PropertyKey.CONSTRUCTOR);
            if (vm.context.hasPendingException()) {
                vm.pendingException = vm.context.getPendingException();
                executionContext.finishStackOpcode(op);
                return;
            }
            promise = promiseValue;
        } else {
            promise = vm.context.createJSPromise();
            promise.resolve(vm.context, value);
        }

        // Per ES2024 spec (25.5.5.3 Await), await always takes exactly 1 microtask tick.
        // When running in suspension mode (inside an async function), always suspend and let
        // the reaction callbacks in resumeAsyncFunctionExecution handle resumption via microtask.
        if (vm.awaitSuspensionEnabled && vm.activeGeneratorState != null) {
            vm.awaitSuspensionPromise = promise;
        } else {
            // Fallback for non-suspension mode: always process microtasks to ensure
            // pending reactions (e.g., Promise.resolve().then(cb)) run before code after await.
            // ES2024 25.5.5.3: await always takes at least 1 microtask tick.
            vm.context.processMicrotasks();
            // Awaiting handles the promise's rejection, exactly as attaching a reaction would.
            promise.markHandled();

            // Now the promise should be settled, push the resolved value
            if (promise.getState() == JSPromise.PromiseState.FULFILLED) {
                operandStack.push(promise.getResult());
            } else if (promise.getState() == JSPromise.PromiseState.REJECTED) {
                JSValue result = promise.getResult();
                vm.pendingException = result;
                vm.context.setPendingException(result);
            } else {
                // Promise is still pending - this shouldn't happen
                throw new JSVirtualMachineException("Promise did not settle after processing microtasks");
            }
        }
        executionContext.finishStackOpcode(op);
        if (vm.awaitSuspensionPromise != null) {
            suspendGenerator(executionContext, JSUndefined.INSTANCE);
        }
    }

    static void handleInitialYield(Opcode op, ExecutionContext executionContext) {
        VirtualMachine vm = executionContext.virtualMachine;
        executionContext.beginStackOpcode();
        // Initial yield - generator is being created
        // Per ES spec, parameter defaults are evaluated before INITIAL_YIELD,
        // so errors during parameter initialization are thrown during the generator function call.
        if (vm.yieldSkipCount > 0) {
            vm.yieldSkipCount--;
        } else {
            // Signal suspension at INITIAL_YIELD.
            vm.yieldResult = INITIAL_YIELD;
        }
        executionContext.finishStackOpcode(op);
        if (vm.yieldResult != null) {
            // Save suspended execution state so the generator resumes after INITIAL_YIELD
            // instead of re-executing from the start (which would re-run parameter
            // destructuring, causing side effects like double iterator close).
            suspendGenerator(executionContext, JSUndefined.INSTANCE);
        }
    }

    static void handleYield(Opcode op, ExecutionContext executionContext) {
        VirtualMachine vm = executionContext.virtualMachine;
        CallStack operandStack = executionContext.beginStackOpcode();
        // Check if we should skip this yield (resuming from later point)
        if (vm.yieldSkipCount > 0) {
            vm.yieldSkipCount--;
            operandStack.pop();
            JSGeneratorState.ResumeRecord resumeRecord = vm.currentGeneratorResumeRecord();
            if (resumeRecord != null) {
                vm.generatorResumeIndex++;
            }
            if (resumeRecord != null && resumeRecord.kind() == JSGeneratorState.ResumeKind.THROW) {
                vm.pendingException = resumeRecord.value();
                vm.context.setPendingException(resumeRecord.value());
            } else if (resumeRecord != null) {
                operandStack.push(resumeRecord.value());
            } else {
                // If resume data is missing, default to undefined to preserve stack shape.
                operandStack.push(JSUndefined.INSTANCE);
            }
            // Don't yield - just continue execution from the resumed generator state.
        } else {
            // At the target yield - check for RETURN/THROW resume records (replay mode)
            JSGeneratorState.ResumeRecord resumeRecord = vm.currentGeneratorResumeRecord();
            if (resumeRecord != null && resumeRecord.kind() == JSGeneratorState.ResumeKind.RETURN) {
                vm.generatorResumeIndex++;
                operandStack.pop(); // Pop the yielded value
                // Trigger force return through finally handlers
                vm.generatorReturnValue = resumeRecord.value();
                vm.pendingException = resumeRecord.value();
                vm.context.setPendingException(resumeRecord.value());
                operandStack.push(resumeRecord.value());
            } else {
                // Pop the yielded value from stack
                JSValue value = operandStack.pop();

                // Create yield result to signal suspension.
                vm.yieldResult = new YieldResult(YieldResult.Type.YIELD, value);

                // Push the value back so it can be returned
                operandStack.push(value);
            }
        }
        executionContext.finishStackOpcode(op);
        if (vm.yieldResult != null) {
            JSValue returnValue = executionContext.pop();
            suspendGenerator(executionContext, returnValue);
        }
    }

    static void handleYieldStar(Opcode op, ExecutionContext executionContext) {
        VirtualMachine vm = executionContext.virtualMachine;
        CallStack operandStack = executionContext.beginStackOpcode();
        try {

            // Check for RETURN/THROW resume (yield* delegation protocol per ES2024 27.5.3.3)
            JSGeneratorState.ResumeRecord resumeRecord = vm.currentGeneratorResumeRecord();
            YieldResult lastYieldResult = vm.activeGeneratorState != null
                    ? vm.activeGeneratorState.getLastYieldResult()
                    : null;
            boolean reuseDelegateIterator = resumeRecord != null && lastYieldResult != null
                    && lastYieldResult.isYieldStar() && lastYieldResult.delegateIterator() != null
                    && lastYieldResult.delegationProgramCounter() == executionContext.pc;

            JSObject iteratorObj;
            if (reuseDelegateIterator) {
                iteratorObj = lastYieldResult.delegateIterator();
            } else {
                JSValue iterable = operandStack.pop();
                JSObject iterableObj;
                if (iterable instanceof JSObject obj) {
                    iterableObj = obj;
                } else {
                    iterableObj = vm.toObject(iterable);
                    if (iterableObj == null) {
                        executionContext.raiseTypeError("Object is not iterable");
                        return;
                    }
                }

                // Get Symbol.iterator method
                JSValue iteratorMethod = iterableObj.get(PropertyKey.SYMBOL_ITERATOR);
                if (executionContext.capturePendingException()) {
                    return;
                }
                if (!JSTypeChecking.isCallable(iteratorMethod)) {
                    executionContext.raiseTypeError("Object is not iterable");
                    return;
                }

                // Call Symbol.iterator to get the iterator
                JSValue iterator = JSCall.call(vm.context, iteratorMethod, iterable);
                if (!(iterator instanceof JSObject iteratorObject)) {
                    executionContext.raiseTypeError("Iterator method must return an object");
                    return;
                }
                iteratorObj = iteratorObject;
            }

            if (!resumeDelegate(op, executionContext, iteratorObj, resumeRecord, reuseDelegateIterator, false)) {
                return;
            }
            if (vm.yieldResult != null) {
                executionContext.sp = operandStack.stackTop;
                JSValue returnValue = executionContext.pop();
                // Resume at the same YIELD_STAR opcode until delegation completes.
                suspendGenerator(executionContext, returnValue);
                return;
            }
            executionContext.finishStackOpcode(op);
        } catch (JSVirtualMachineException exception) {
            vm.captureVMException(exception);
            executionContext.finishStackOpcode(op);
        }
    }

    private static void internalStartGeneratorReturnCompletion(ExecutionContext executionContext, JSValue returnValue) {
        executionContext.virtualMachine.generatorReturnValue = returnValue;
        executionContext.virtualMachine.pendingException = VirtualMachine.GENERATOR_RETURN_SIGNAL;
        executionContext.virtualMachine.context.setPendingException(VirtualMachine.GENERATOR_RETURN_SIGNAL);
    }

    private static boolean pushDelegateValue(ExecutionContext execution, JSObject result) {
        JSValue value = result.get(PropertyKey.VALUE);
        if (execution.capturePendingException()) {
            return false;
        }
        execution.virtualMachine.valueStack.push(value);
        return true;
    }

    /** Replay one previously yielded value. A completed iterator leaves the yield* expression value on the stack. */
    private static ReplayStep replayDelegateStep(ExecutionContext execution, JSObject iterator, JSValue next,
            JSValue[] args) {
        JSObject result = callForResult(execution, iterator, next, args, "Iterator result must be an object");
        if (result == null) {
            return ReplayStep.ABRUPT;
        }
        JSValue done = result.get(PropertyKey.DONE);
        if (execution.capturePendingException()) {
            return ReplayStep.ABRUPT;
        }
        if (!JSTypeChecking.isTruthy(done)) {
            return ReplayStep.YIELDED;
        }
        return pushDelegateValue(execution, result) ? ReplayStep.DONE : ReplayStep.ABRUPT;
    }

    private static boolean resumeAbruptDelegate(Opcode op, ExecutionContext executionContext, JSObject iterator,
            JSGeneratorState.ResumeRecord record, boolean nativeAsync) {
        VirtualMachine vm = executionContext.virtualMachine;
        boolean synchronous = op == Opcode.YIELD_STAR;
        boolean returning = record.kind() == JSGeneratorState.ResumeKind.RETURN;
        vm.generatorResumeIndex++;
        JSValue method = iterator.get(returning ? PropertyKey.RETURN : PropertyKey.THROW);
        if (executionContext.capturePendingException()) {
            return false;
        }
        JSValue value = record.value();
        if (!method.isNullOrUndefined()) {
            JSObject result = callDelegateMethod(executionContext, iterator, method, value,
                    returning ? "iterator return is not a function" : "iterator throw is not a function");
            if (result == null) {
                return false;
            }
            JSValue done = result.get(PropertyKey.DONE);
            if (executionContext.capturePendingException()) {
                return false;
            }
            if (!JSTypeChecking.isTruthy(done)) {
                yieldDelegateResult(executionContext, iterator, result, null, synchronous ? executionContext.pc : -1,
                        nativeAsync);
                return true;
            }
            value = result.get(PropertyKey.VALUE);
            if (executionContext.capturePendingException()) {
                return false;
            }
        } else if (!returning) {
            JSValue close = iterator.get(PropertyKey.RETURN);
            if (synchronous && executionContext.capturePendingException()) {
                return false;
            }
            if (JSTypeChecking.isCallable(close)) {
                JSCall.call(vm.context, close, iterator);
                if (synchronous && executionContext.capturePendingException()) {
                    return false;
                }
            }
            executionContext.raiseTypeError("iterator does not have a throw method");
            return false;
        }
        if (returning && synchronous) {
            internalStartGeneratorReturnCompletion(executionContext, value);
            executionContext.finishStackOpcode(op);
            return false;
        }
        vm.valueStack.push(value);
        return true;
    }

    /** Advance the delegate past replayed yields, then perform the current next, return, or throw step. */
    private static boolean resumeDelegate(Opcode op, ExecutionContext execution, JSObject iterator,
            JSGeneratorState.ResumeRecord record, boolean reused, boolean nativeAsync) {
        if (record != null && record.kind() != JSGeneratorState.ResumeKind.NEXT) {
            return resumeAbruptDelegate(op, execution, iterator, record, nativeAsync);
        }
        boolean async = op == Opcode.ASYNC_YIELD_STAR;
        VirtualMachine vm = execution.virtualMachine;
        JSValue next = iterator.get(PropertyKey.NEXT);
        if (execution.capturePendingException()) {
            return false;
        }
        if (!JSTypeChecking.isCallable(next)) {
            execution.raiseTypeError(async ? "is not a function" : "Iterator must have a next method");
            return false;
        }
        JSValue argument = JSUndefined.INSTANCE;
        if (!async && record != null) {
            vm.generatorResumeIndex++;
            argument = record.value();
        }
        if (!reused && vm.yieldSkipCount > 0) {
            JSValue[] args = {JSUndefined.INSTANCE};
            int remaining = vm.yieldSkipCount;
            while (remaining > 0) {
                ReplayStep step = replayDelegateStep(execution, iterator, next, args);
                if (step == ReplayStep.ABRUPT) {
                    return false;
                }
                if (step == ReplayStep.DONE) {
                    if (!async) {
                        vm.yieldSkipCount = remaining;
                    }
                    return true;
                }
                remaining = async ? --vm.yieldSkipCount : remaining - 1;
            }
            vm.yieldSkipCount = remaining;
        }
        JSObject result = callForResult(execution, iterator, next, new JSValue[]{argument},
                "Iterator result must be an object");
        if (result == null) {
            return false;
        }
        if (!async) {
            JSValue done = result.get(PropertyKey.DONE);
            if (execution.capturePendingException()) {
                return false;
            }
            if (JSTypeChecking.isTruthy(done)) {
                if (reused && vm.yieldSkipCount > 0) {
                    vm.yieldSkipCount--;
                }
                return pushDelegateValue(execution, result);
            }
        }
        yieldDelegateResult(execution, iterator, result, async ? next : null, async ? -1 : execution.pc, nativeAsync);
        return true;
    }

    private static void suspendGenerator(ExecutionContext executionContext, JSValue value) {
        VirtualMachine vm = executionContext.virtualMachine;
        vm.saveActiveGeneratorSuspendedExecutionState(executionContext.frame, executionContext.pc, vm.valueStack.stack,
                executionContext.sp, executionContext.frameStackBase);
        vm.requestOpcodeReturnFromExecute(executionContext, value);
    }

    private static void yieldDelegateResult(ExecutionContext executionContext, JSObject iterator, JSObject result,
            JSValue nextMethod, int resumePc, boolean nativeAsync) {
        VirtualMachine vm = executionContext.virtualMachine;
        vm.yieldResult = new YieldResult(YieldResult.Type.YIELD_STAR, result, iterator, nextMethod, resumePc,
                nativeAsync);
        vm.valueStack.push(result);
    }

    private enum ReplayStep {
        ABRUPT,
        DONE,
        YIELDED
    }
}
