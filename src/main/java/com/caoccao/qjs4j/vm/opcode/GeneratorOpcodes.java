/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.YieldResult;

/** Generator suspension, await and yield* bytecodes. */
public final class GeneratorOpcodes {
    private static final YieldResult INITIAL_YIELD = new YieldResult(YieldResult.Type.INITIAL_YIELD,
            JSUndefined.INSTANCE);

    /** The activation returns the yielded value directly. Only delegation needs a per-step record. */
    public static final YieldResult PLAIN_YIELD = new YieldResult(YieldResult.Type.YIELD, JSUndefined.INSTANCE);

    private GeneratorOpcodes() {
    }

    private static JSObject callDelegateMethod(StackFrame frame, JSObject iterator, JSValue method, JSValue argument) {
        if (!JSTypeChecking.isCallable(method)) {
            frame.raiseTypeError(JSCall.describeNotFunction(frame.virtualMachine.context, method));
            return null;
        }
        return callForResult(frame, iterator, method, frame.virtualMachine.singleArg(argument));
    }

    private static JSObject callForResult(StackFrame frame, JSObject iterator, JSValue method, JSValue[] args) {
        JSValue result = JSCall.call(frame.virtualMachine.context, method, iterator, args);
        if (frame.capturePendingException()) {
            return null;
        }
        if (result instanceof JSObject object) {
            return object;
        }
        frame.raiseTypeError(IteratorOpcodes.notObjectMessage(result));
        return null;
    }

    /**
     * One step of {@code yield*} in an async generator: yield the delegate result's value without awaiting it
     * (AsyncGeneratorYield). The generator resumes with the received value and its kind, 0 for next, 1 for return and 2
     * for throw, and the compiled loop delegates the request. Stack: value -> received kind
     */
    static void handleAsyncYieldStar(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        frame.beginStackOpcode();
        JSValue value = virtualMachine.valueStack.pop();
        virtualMachine.yieldResult = new YieldResult(YieldResult.Type.ASYNC_YIELD_STAR, value);
        frame.finishStackOpcode(opcode);
        suspendGenerator(frame, value);
    }

    static void handleAwait(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        CallStack operandStack = frame.beginStackOpcode();
        JSValue value = operandStack.pop();

        // PromiseResolve(%Promise%, value): reading `constructor` can throw, and only a promise of the intrinsic
        // %Promise% is waited on as it is; anything else, a promise subclass included, is adopted through its `then`.
        JSPromise promise = JSPromise.promiseResolve(virtualMachine.context, value);
        if (promise == null) {
            virtualMachine.pendingException = virtualMachine.context.getPendingException();
            frame.finishStackOpcode(opcode);
            return;
        }

        // Per ES2024 spec (25.5.5.3 Await), await always takes exactly 1 microtask tick.
        // When running in suspension mode (inside an async function), always suspend and let
        // the reaction callbacks in resumeAsyncFunctionExecution handle resumption via microtask.
        if (virtualMachine.awaitSuspensionEnabled && virtualMachine.activeGeneratorState != null) {
            virtualMachine.awaitSuspensionPromise = promise;
        } else {
            // Fallback for non-suspension mode: always process microtasks to ensure
            // pending reactions (e.g., Promise.resolve().then(cb)) run before code after await.
            // ES2024 25.5.5.3: await always takes at least 1 microtask tick.
            virtualMachine.context.processMicrotasks();
            // Awaiting handles the promise's rejection, exactly as attaching a reaction would.
            promise.markHandled();

            // Now the promise should be settled, push the resolved value
            if (promise.getState() == JSPromise.PromiseState.FULFILLED) {
                operandStack.push(promise.getResult());
            } else if (promise.getState() == JSPromise.PromiseState.REJECTED) {
                JSValue result = promise.getResult();
                virtualMachine.pendingException = result;
                virtualMachine.context.setPendingException(result);
            } else {
                // Promise is still pending - this shouldn't happen
                throw new JSEngineInvariantException("Promise did not settle after processing microtasks");
            }
        }
        frame.finishStackOpcode(opcode);
        if (virtualMachine.awaitSuspensionPromise != null) {
            suspendGenerator(frame, JSUndefined.INSTANCE);
        }
    }

    static void handleInitialYield(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        frame.beginStackOpcode();
        // Initial yield - generator is being created
        // Per ES spec, parameter defaults are evaluated before INITIAL_YIELD,
        // so errors during parameter initialization are thrown during the generator function call.
        // Signal suspension at INITIAL_YIELD.
        virtualMachine.yieldResult = INITIAL_YIELD;
        frame.finishStackOpcode(opcode);
        // Save suspended execution state so the generator resumes after INITIAL_YIELD
        // instead of re-executing from the start (which would re-run parameter
        // destructuring, causing side effects like double iterator close).
        suspendGenerator(frame, JSUndefined.INSTANCE);
    }

    static void handleYield(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        CallStack operandStack = frame.beginStackOpcode();
        // A RETURN resume record pending at this yield forces a return through the finally handlers.
        JSGeneratorState.ResumeRecord resumeRecord = virtualMachine.currentGeneratorResumeRecord();
        if (resumeRecord != null && resumeRecord.kind() == JSGeneratorState.ResumeKind.RETURN) {
            virtualMachine.generatorResumeIndex++;
            operandStack.pop(); // Pop the yielded value
            virtualMachine.generatorReturnValue = resumeRecord.value();
            virtualMachine.pendingException = resumeRecord.value();
            virtualMachine.context.setPendingException(resumeRecord.value());
            operandStack.push(resumeRecord.value());
            frame.finishStackOpcode(opcode);
            return;
        }
        virtualMachine.yieldResult = PLAIN_YIELD;
        frame.finishStackOpcode(opcode);
        // Exclude the value from the saved frame, leaving it inside the range the VM clears on suspension.
        suspendGenerator(frame, frame.pop());
    }

    static void handleYieldStar(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        CallStack operandStack = frame.beginStackOpcode();
        try {

            // Check for RETURN/THROW resume (yield* delegation protocol per ES2024 27.5.3.3)
            JSGeneratorState.ResumeRecord resumeRecord = virtualMachine.currentGeneratorResumeRecord();
            YieldResult lastYieldResult = resumeRecord != null && virtualMachine.activeGeneratorState != null
                    ? virtualMachine.activeGeneratorState.getLastYieldResult()
                    : null;
            boolean reuseDelegateIterator = resumeRecord != null && lastYieldResult != null
                    && lastYieldResult.isYieldStar() && lastYieldResult.delegateIterator() != null
                    && lastYieldResult.delegationProgramCounter() == frame.pc;

            JSObject delegate;
            JSValue nextMethod;
            if (reuseDelegateIterator) {
                delegate = lastYieldResult.delegateIterator();
                nextMethod = lastYieldResult.delegateNextMethod();
            } else {
                JSValue iterable = operandStack.pop();
                JSObject iterableObject;
                if (iterable instanceof JSObject object) {
                    iterableObject = object;
                } else {
                    iterableObject = virtualMachine.toObject(iterable);
                    if (iterableObject == null) {
                        frame.raiseTypeError(IteratorOpcodes.notIterableMessage(frame, iterable));
                        return;
                    }
                }

                // Get Symbol.iterator method
                JSValue iteratorMethod = iterableObject.get(JSPropertyKey.SYMBOL_ITERATOR);
                if (frame.capturePendingException()) {
                    return;
                }
                if (!JSTypeChecking.isCallable(iteratorMethod)) {
                    frame.raiseTypeError(IteratorOpcodes.notIterableMessage(frame, iterable));
                    return;
                }

                // Call Symbol.iterator to get the iterator
                JSValue iterator = JSCall.call(virtualMachine.context, iteratorMethod, iterable);
                if (frame.capturePendingException()) {
                    return;
                }
                if (!(iterator instanceof JSObject iteratorObject)) {
                    frame.raiseTypeError("Result of the Symbol.iterator method is not an object");
                    return;
                }
                delegate = iteratorObject;
                // GetIterator reads next once; every step of the delegation calls that method.
                nextMethod = delegate.get(JSPropertyKey.NEXT);
                if (frame.capturePendingException()) {
                    return;
                }
            }

            if (!resumeDelegate(frame, delegate, nextMethod, resumeRecord)) {
                return;
            }
            if (virtualMachine.yieldResult != null) {
                frame.sp = operandStack.stackTop;
                JSValue returnValue = frame.pop();
                // Resume at the same YIELD_STAR opcode until delegation completes.
                suspendGenerator(frame, returnValue);
                return;
            }
            frame.finishStackOpcode(opcode);
        } catch (JSVirtualMachineException exception) {
            virtualMachine.captureVMException(exception);
            frame.finishStackOpcode(opcode);
        }
    }

    private static boolean pushDelegateValue(StackFrame frame, JSObject result) {
        JSValue value = result.get(JSPropertyKey.VALUE);
        if (frame.capturePendingException()) {
            return false;
        }
        frame.virtualMachine.valueStack.push(value);
        return true;
    }

    private static boolean resumeAbruptDelegate(StackFrame frame, JSObject iterator, JSValue nextMethod,
            JSGeneratorState.ResumeRecord record) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        boolean returning = record.kind() == JSGeneratorState.ResumeKind.RETURN;
        virtualMachine.generatorResumeIndex++;
        JSValue method = iterator.get(returning ? JSPropertyKey.RETURN : JSPropertyKey.THROW);
        if (frame.capturePendingException()) {
            return false;
        }
        JSValue value = record.value();
        if (!method.isNullOrUndefined()) {
            JSObject result = callDelegateMethod(frame, iterator, method, value);
            if (result == null) {
                return false;
            }
            JSValue done = result.get(JSPropertyKey.DONE);
            if (frame.capturePendingException()) {
                return false;
            }
            if (!JSTypeChecking.isTruthy(done)) {
                yieldDelegateResult(frame, iterator, nextMethod, result);
                return true;
            }
            value = result.get(JSPropertyKey.VALUE);
            if (frame.capturePendingException()) {
                return false;
            }
        } else if (!returning) {
            // IteratorClose with a normal completion, then the TypeError for the missing throw method.
            if (!JSIteratorHelper.close(virtualMachine.context, iterator, JSIteratorHelper.CloseWording.STATEMENT)) {
                frame.capturePendingException();
                return false;
            }
            frame.raiseTypeError("The iterator does not provide a 'throw' method.");
            return false;
        }
        if (returning) {
            startGeneratorReturnCompletion(frame, value);
            frame.finishStackOpcode(Opcode.YIELD_STAR);
            return false;
        }
        virtualMachine.valueStack.push(value);
        return true;
    }

    /** Perform the current next, return, or throw step of a sync generator's yield* delegation. */
    private static boolean resumeDelegate(StackFrame frame, JSObject iterator, JSValue next,
            JSGeneratorState.ResumeRecord record) {
        if (record != null && record.kind() != JSGeneratorState.ResumeKind.NEXT) {
            return resumeAbruptDelegate(frame, iterator, next, record);
        }
        VirtualMachine virtualMachine = frame.virtualMachine;
        if (!JSTypeChecking.isCallable(next)) {
            frame.raiseTypeError(JSCall.describeNotFunction(virtualMachine.context, next));
            return false;
        }
        JSValue argument = JSUndefined.INSTANCE;
        if (record != null) {
            virtualMachine.generatorResumeIndex++;
            argument = record.value();
        }
        JSObject result = callForResult(frame, iterator, next, new JSValue[]{argument});
        if (result == null) {
            return false;
        }
        JSValue done = result.get(JSPropertyKey.DONE);
        if (frame.capturePendingException()) {
            return false;
        }
        if (JSTypeChecking.isTruthy(done)) {
            return pushDelegateValue(frame, result);
        }
        yieldDelegateResult(frame, iterator, next, result);
        return true;
    }

    private static void startGeneratorReturnCompletion(StackFrame frame, JSValue returnValue) {
        frame.virtualMachine.generatorReturnValue = returnValue;
        frame.virtualMachine.pendingException = VirtualMachine.GENERATOR_RETURN_SIGNAL;
        frame.virtualMachine.context.setPendingException(VirtualMachine.GENERATOR_RETURN_SIGNAL);
    }

    private static void suspendGenerator(StackFrame frame, JSValue value) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        virtualMachine.saveActiveGeneratorSuspendedExecutionState(frame, frame.pc, virtualMachine.valueStack.stack,
                frame.sp, frame.frameStackBase);
        virtualMachine.requestOpcodeReturnFromExecute(frame, value);
    }

    /** Yield a sync delegate's result object as it is, and resume at the same YIELD_STAR. */
    private static void yieldDelegateResult(StackFrame frame, JSObject iterator, JSValue nextMethod, JSObject result) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        virtualMachine.yieldResult = new YieldResult(YieldResult.Type.YIELD_STAR, result, iterator, nextMethod,
                frame.pc);
        virtualMachine.valueStack.push(result);
    }
}
