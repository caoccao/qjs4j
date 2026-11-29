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
import com.caoccao.qjs4j.core.iterator.JSAsyncIterator;
import com.caoccao.qjs4j.core.iterator.JSIterator;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/** Iterator records, spread and for-of loops. */
final class IteratorOpcodes {
    /**
     * Put in a for-of iterator record's next-method slot once the iterator has reported done: the record's
     * {@code [[Done]]} field, kept with the record as QuickJS keeps it (it stores {@code undefined} there). Later steps
     * of the record answer done without calling {@code next}, and closing the record does not call {@code return}. It
     * replaced a VM-wide weak set of exhausted iterator objects, which cost a {@code WeakHashMap} probe per step and
     * shared one flag between every record of the same iterator object.
     */
    static final JSInternalValue ITERATOR_DONE = new JSInternalValue("iterator done");

    private IteratorOpcodes() {
    }

    private static JSNumber appendIterable(ExecutionContext executionContext, JSArray array, int position,
            JSValue enumerableObject) {
        try {
            JSContext context = executionContext.virtualMachine.context;
            JSValue iterator = JSIteratorHelper.getIterator(context, enumerableObject);
            if (executionContext.capturePendingException()) {
                return null;
            }
            if (iterator == null) {
                executionContext.virtualMachine.pendingException = context.throwTypeError("Value is not iterable");
                context.clearPendingException();
                return null;
            }

            while (true) {
                JSObject resultObject = JSIteratorHelper.iteratorNext(iterator, context);
                if (executionContext.capturePendingException()) {
                    return null;
                }
                if (resultObject == null) {
                    break;
                }
                JSValue doneValue = resultObject.get(PropertyKey.DONE);
                if (executionContext.capturePendingException()) {
                    return null;
                }
                if (JSTypeConversions.toBoolean(doneValue) == JSBoolean.TRUE) {
                    break;
                }
                JSValue value = resultObject.get(PropertyKey.VALUE);
                if (executionContext.capturePendingException()) {
                    return null;
                }
                array.set(position++, value);
                if (executionContext.capturePendingException()) {
                    return null;
                }
            }
        } catch (JSVirtualMachineException e) {
            executionContext.virtualMachine.captureVMException(e);
            return null;
        }
        return JSNumber.of(position);
    }

    private static boolean captureCloseException(VirtualMachine vm, JSValue originalException) {
        if (!vm.context.hasPendingException()) {
            return false;
        }
        JSValue error = vm.context.takePendingException();
        if (originalException == null) {
            vm.pendingException = error;
        }
        return true;
    }

    private static boolean captureForOfStepException(ExecutionContext executionContext, JSStackValue[] preservedMarkers,
            int preservedMarkerCount, int depth, int nextPc) {
        VirtualMachine vm = executionContext.virtualMachine;
        if (!vm.context.hasPendingException()) {
            return false;
        }
        restoreForOfStateWithoutIteratorCloseMarker(executionContext, preservedMarkers, preservedMarkerCount, depth);
        vm.pendingException = vm.context.takePendingException();
        executionContext.finishStackOpcode(nextPc);
        return true;
    }

    private static int findIteratorCloseMarker(JSStackValue[] stack, int top, int base) {
        for (int index = top - 1; index >= base; index--) {
            if (stack[index] instanceof JSCatchOffset marker && marker.isIteratorCloseMarker()) {
                return index;
            }
        }
        return -1;
    }

    static void handleAppend(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue enumerableObject = (JSValue) stack[--sp];
        JSValue positionValue = (JSValue) stack[--sp];
        JSValue arrayValue = (JSValue) stack[--sp];

        if (!(arrayValue instanceof JSArray array)) {
            throw new JSEngineInvariantException("APPEND: first argument must be an array");
        }

        if (!(positionValue instanceof JSNumber positionNumber)) {
            throw new JSEngineInvariantException("APPEND: second argument must be a number");
        }

        JSNumber nextPosition = appendIterable(executionContext, array, (int) positionNumber.value(), enumerableObject);
        // Iterating runs JavaScript, which can replace the backing array.
        stack = executionContext.stack();
        stack[sp++] = nextPosition == null ? JSUndefined.INSTANCE : array;
        stack[sp++] = nextPosition == null ? JSUndefined.INSTANCE : nextPosition;
        executionContext.finishOpcode(op, sp);
    }

    static void handleForAwaitOfNext(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSStackValue catchOffset = operandStack.popStackValue();
        JSValue nextMethod = operandStack.peek(0);
        JSValue iterator = operandStack.peek(1);
        if (!(nextMethod instanceof JSFunction nextFunc)) {
            throw new JSVirtualMachineException("Next method must be a function");
        }
        JSValue result = nextFunc.call(executionContext.virtualMachine.context, iterator);
        operandStack.pushStackValue(catchOffset);
        operandStack.push(result);
        executionContext.finishStackOpcode(op);
    }

    static void handleForInNext(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSStackValue stackValue = operandStack.popStackValue();
        if (!(stackValue instanceof JSInternalValue internal)
                || !(internal.value() instanceof JSForInEnumerator enumerator)) {
            throw new JSEngineInvariantException("Invalid for-in enumerator");
        }
        JSValue nextKey = enumerator.next();
        operandStack.pushStackValue(new JSInternalValue(enumerator));
        operandStack.push(nextKey);
        executionContext.finishStackOpcode(op);
    }

    static void handleForInStart(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue sourceValue = operandStack.pop();
        JSValue enumerableValue = sourceValue;
        if (!sourceValue.isNullOrUndefined() && !(sourceValue instanceof JSObject)) {
            JSObject boxedObject = executionContext.virtualMachine.toObject(sourceValue);
            if (boxedObject != null) {
                enumerableValue = boxedObject;
            } else {
                enumerableValue = JSUndefined.INSTANCE;
            }
        }
        JSForInEnumerator enumerator = new JSForInEnumerator(enumerableValue);
        operandStack.pushStackValue(new JSInternalValue(enumerator));
        executionContext.finishStackOpcode(op);
    }

    static void handleForOfNext(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int nextPc = pc + op.getSize();
        VirtualMachine vm = executionContext.virtualMachine;
        int depth = executionContext.bytecode.readU8(pc + 1);
        CallStack operandStack = executionContext.beginStackOpcode();
        // Stack layout: ... iter next catch_offset [depth values] (bottom to top)
        // The depth parameter tells us how many values are between catch_offset and top
        // Following QuickJS: offset = -3 - depth

        // Pop depth values temporarily
        if (vm.forOfTempValues.length < depth) {
            vm.forOfTempValues = new JSValue[Math.max(depth, vm.forOfTempValues.length * 2)];
        }
        for (int i = 0; i < depth; i++) {
            vm.forOfTempValues[i] = operandStack.pop();
        }
        int markerIndex = findIteratorCloseMarker(operandStack.stack, operandStack.stackTop,
                executionContext.frameStackBase);
        if (markerIndex < 2) {
            executionContext.setErrorAsPending(vm.context.throwError("Invalid iterator state in FOR_OF_NEXT"));
            return;
        }

        int preservedMarkerCount = operandStack.stackTop - markerIndex - 1;
        JSStackValue[] preservedMarkers = preservedMarkerCount > 0 ? new JSStackValue[preservedMarkerCount] : null;
        for (int markerOffset = 0; markerOffset < preservedMarkerCount; markerOffset++) {
            preservedMarkers[markerOffset] = operandStack.popStackValue();
        }

        JSStackValue catchOffset = operandStack.popStackValue();

        int stackTop = operandStack.stackTop;
        if (stackTop < 2) {
            executionContext.setErrorAsPending(vm.context.throwError("Invalid iterator stack depth in FOR_OF_NEXT"));
            return;
        }
        JSStackValue nextMethodStackValue = operandStack.stack[stackTop - 1];
        JSStackValue iteratorStackValue = operandStack.stack[stackTop - 2];
        JSValue nextMethod = nextMethodStackValue instanceof JSValue jsValue ? jsValue : null;
        JSValue iterator = iteratorStackValue instanceof JSValue jsValue ? jsValue : null;

        boolean done = false;
        JSValue value = JSUndefined.INSTANCE;
        boolean iteratorAlreadyDone = nextMethodStackValue == ITERATOR_DONE;

        if (!iteratorAlreadyDone && iterator instanceof JSIterator engineIterator
                && vm.context.isIteratorNextIntrinsicFor(nextMethod, engineIterator)) {
            // The engine's own Array, Map, Set or String iterator with the intrinsic next of its own kind: step it in
            // Java, without building the {value, done} object that next() would return and reading both back.
            JSIterator.IteratorResult step = engineIterator.step();
            if (captureForOfStepException(executionContext, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
                return;
            }
            done = step.done;
            if (done) {
                operandStack.stack[stackTop - 1] = ITERATOR_DONE;
            } else {
                value = step.value;
            }
        } else if (!iteratorAlreadyDone) {
            // Call iterator.next()
            if (!JSTypeChecking.isCallable(nextMethod)) {
                String actualType = nextMethodStackValue == null
                        ? "null"
                        : nextMethodStackValue.getClass().getSimpleName();
                String iterType = iteratorStackValue == null ? "null" : iteratorStackValue.getClass().getSimpleName();
                restoreForOfStateWithoutIteratorCloseMarker(executionContext, preservedMarkers, preservedMarkerCount,
                        depth);
                vm.pendingException = vm.context
                        .throwTypeError("Next method must be a function in FOR_OF_NEXT (nextMethod=" + actualType
                                + ", iterator=" + iterType + ")");
                executionContext.finishStackOpcode(nextPc);
                return;
            }

            JSValue result;
            try {
                result = JSCall.call(vm.context, nextMethod, iterator);
            } catch (JSException e) {
                restoreForOfStateWithoutIteratorCloseMarker(executionContext, preservedMarkers, preservedMarkerCount,
                        depth);
                vm.pendingException = e.getErrorValue();
                vm.context.clearPendingException();
                executionContext.finishStackOpcode(nextPc);
                return;
            } catch (JSVirtualMachineException e) {
                restoreForOfStateWithoutIteratorCloseMarker(executionContext, preservedMarkers, preservedMarkerCount,
                        depth);
                vm.captureVMException(e);
                executionContext.finishStackOpcode(nextPc);
                return;
            }

            // Check for pending exception (e.g., TypedArray detachment during iteration)
            if (captureForOfStepException(executionContext, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
                return;
            }

            if (!(result instanceof JSObject resultObj)) {
                restoreForOfStateWithoutIteratorCloseMarker(executionContext, preservedMarkers, preservedMarkerCount,
                        depth);
                vm.pendingException = vm.context.throwTypeError("Iterator result must be an object");
                executionContext.finishStackOpcode(nextPc);
                return;
            }

            // Get the done property
            JSValue doneValue = resultObj.get(PropertyKey.DONE);
            if (captureForOfStepException(executionContext, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
                return;
            }
            done = JSTypeConversions.toBoolean(doneValue) == JSBoolean.TRUE;
            if (done) {
                // The record's [[Done]]: later steps answer done without calling next, and no close calls return().
                operandStack.stack[stackTop - 1] = ITERATOR_DONE;
            } else {
                value = resultObj.get(PropertyKey.VALUE);
                if (captureForOfStepException(executionContext, preservedMarkers, preservedMarkerCount, depth,
                        nextPc)) {
                    return;
                }
                if (value == null) {
                    value = JSUndefined.INSTANCE;
                }
            }
        } else {
            done = true;
        }

        // Push catch_offset back, then restore temp values, then push value and done
        operandStack.pushStackValue(catchOffset);
        for (int markerOffset = preservedMarkerCount - 1; markerOffset >= 0; markerOffset--) {
            operandStack.pushStackValue(preservedMarkers[markerOffset]);
        }
        for (int i = depth - 1; i >= 0; i--) {
            operandStack.push(vm.forOfTempValues[i]);
            vm.forOfTempValues[i] = null;
        }
        operandStack.push(value);
        operandStack.push(done ? JSBoolean.TRUE : JSBoolean.FALSE);
        executionContext.finishStackOpcode(nextPc);
    }

    static void handleForOfStart(Opcode op, ExecutionContext executionContext) {
        int nextPc = executionContext.pc + op.getSize();
        VirtualMachine vm = executionContext.virtualMachine;
        executionContext.beginStackOpcode();
        startForOf(executionContext, vm.valueStack.pop(), op == Opcode.FOR_AWAIT_OF_START);
        executionContext.finishStackOpcode(nextPc);
    }

    static void handleIteratorCall(Opcode op, ExecutionContext executionContext) {
        int flags = executionContext.operandU8();
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue argumentValue = (JSValue) stack[sp - 1];
        JSValue iteratorValue = (JSValue) stack[sp - 4];
        if (!(iteratorValue instanceof JSObject iteratorObject)) {
            executionContext.raiseTypeError("iterator call target must be an object");
            return;
        }

        String methodName = (flags & 1) != 0 ? "throw" : "return";
        JSValue methodValue = (flags & 1) != 0
                ? iteratorObject.get(PropertyKey.THROW)
                : iteratorObject.get(PropertyKey.RETURN);
        if (executionContext.capturePendingException()) {
            return;
        }
        boolean noMethod = methodValue.isNullOrUndefined();
        if (!noMethod) {
            if (!JSTypeChecking.isCallable(methodValue)) {
                executionContext.raiseTypeError("iterator " + methodName + " is not a function");
                return;
            }
            JSValue callResult = (flags & 2) != 0
                    ? JSCall.call(executionContext.virtualMachine.context, methodValue, iteratorObject)
                    : JSCall.call(executionContext.virtualMachine.context, methodValue, iteratorObject,
                            executionContext.virtualMachine.singleArg(argumentValue));
            executionContext.set(0, callResult);
        }
        // The getter and the call run JavaScript, which can replace the backing array.
        executionContext.push(JSBoolean.valueOf(noMethod));
        executionContext.advance(op);
    }

    static void handleIteratorCheckObject(Opcode op, ExecutionContext executionContext) {
        JSValue iteratorResult = executionContext.peek(0);
        if (!(iteratorResult instanceof JSObject)) {
            // V8's wording, which names the value.
            executionContext.raiseTypeError(
                    "Iterator result " + JSAsyncIterator.describeIteratorResult(iteratorResult) + " is not an object");
            return;
        }
        executionContext.advance(op);
    }

    static void handleIteratorClose(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue originalPendingException = executionContext.virtualMachine.pendingException;
        int markerIndex = findIteratorCloseMarker(stack, sp, executionContext.frameStackBase);
        if (markerIndex < 0 && sp > executionContext.frameStackBase) {
            JSStackValue markerCandidate = stack[sp - 1];
            if (markerCandidate instanceof JSNumber markerNumber && markerNumber.value() == 0) {
                markerIndex = sp - 1;
            }
        }
        if (markerIndex < 2) {
            executionContext.advance(op);
            return;
        }

        int removeStartIndex = markerIndex - 2;
        JSValue iteratorValue = stack[removeStartIndex] instanceof JSValue jsValue ? jsValue : JSUndefined.INSTANCE;
        boolean iteratorAlreadyExhausted = stack[removeStartIndex + 1] == ITERATOR_DONE;
        // A for-await loop's iterator is only removed here; the compiled code calls return() and awaits it.
        boolean asyncIterator = stack[markerIndex] instanceof JSCatchOffset marker
                && marker.isAsyncIteratorCloseMarker();
        int tailCount = sp - (markerIndex + 1);
        if (tailCount > 0) {
            System.arraycopy(stack, markerIndex + 1, stack, removeStartIndex, tailCount);
        }
        sp -= 3;
        for (int index = sp; index < sp + 3 && index < stack.length; index++) {
            stack[index] = null;
        }

        if (!asyncIterator && iteratorValue instanceof JSObject iteratorObject) {
            if (!iteratorAlreadyExhausted) {
                JSValue returnMethodValue = iteratorObject.get(PropertyKey.RETURN);
                if (captureCloseException(executionContext.virtualMachine, originalPendingException)) {
                    executionContext.finishOpcode(op, sp);
                    return;
                }
                if (JSTypeChecking.isCallable(returnMethodValue)) {
                    JSValue closeResult = JSCall.call(executionContext.virtualMachine.context, returnMethodValue,
                            iteratorObject);
                    if (!captureCloseException(executionContext.virtualMachine, originalPendingException)
                            && !(closeResult instanceof JSObject)) {
                        if (originalPendingException == null) {
                            executionContext.virtualMachine.pendingException = executionContext.virtualMachine.context
                                    .throwTypeError("iterator result is not an object");
                        }
                    }
                } else if (returnMethodValue.isNullOrUndefined()) {
                    // No return method.
                } else if (returnMethodValue instanceof JSObject returnObject && returnObject.isHTMLDDA()) {
                    // IsHTMLDDA callable edge case; preserve previous no-op behavior.
                } else {
                    if (originalPendingException == null) {
                        executionContext.virtualMachine.pendingException = executionContext.virtualMachine.context
                                .throwTypeError("iterator return is not a function");
                    }
                }
            }
        }
        executionContext.finishOpcode(op, sp);
    }

    static void handleIteratorGetValueDone(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue iteratorResult = (JSValue) stack[sp - 1];
        if (!(iteratorResult instanceof JSObject iteratorResultObject)) {
            executionContext.raiseTypeError("iterator must return an object");
            return;
        }

        JSValue doneValue = iteratorResultObject.get(PropertyKey.DONE);
        JSValue value = iteratorResultObject.get(PropertyKey.VALUE);
        if (value == null) {
            value = JSUndefined.INSTANCE;
        }
        boolean done = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();

        // The getters run JavaScript, which can replace the backing array.
        executionContext.set(0, value);
        executionContext.set(1, JSNumber.of(0));
        executionContext.push(JSBoolean.valueOf(done));
        executionContext.advance(op);
    }

    static void handleIteratorNext(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue argumentValue = (JSValue) stack[sp - 1];
        JSValue catchOffsetValue = (JSValue) stack[sp - 2];
        JSValue nextMethodValue = (JSValue) stack[sp - 3];
        JSValue iteratorValue = (JSValue) stack[sp - 4];
        if (!JSTypeChecking.isCallable(nextMethodValue)) {
            executionContext.raiseTypeError("iterator next is not a function");
            return;
        }
        JSValue nextResult = JSCall.call(executionContext.virtualMachine.context, nextMethodValue, iteratorValue,
                executionContext.virtualMachine.singleArg(argumentValue));
        // The call runs JavaScript, which can replace the backing array.
        executionContext.set(0, nextResult);
        executionContext.set(1, catchOffsetValue);
        executionContext.advance(op);
    }

    private static void restoreForOfStateWithoutIteratorCloseMarker(ExecutionContext executionContext,
            JSStackValue[] preservedMarkers, int preservedMarkerCount, int depth) {
        if (preservedMarkers != null) {
            for (int markerOffset = preservedMarkerCount - 1; markerOffset >= 0; markerOffset--) {
                executionContext.virtualMachine.valueStack.pushStackValue(preservedMarkers[markerOffset]);
            }
        }
        for (int valueOffset = 0; valueOffset < depth; valueOffset++) {
            executionContext.virtualMachine.forOfTempValues[valueOffset] = null;
        }
    }

    private static void startForOf(ExecutionContext execution, JSValue iterable, boolean async) {
        VirtualMachine vm = execution.virtualMachine;
        JSContext context = vm.context;
        JSObject object = vm.toObject(iterable);
        String notIterable = async ? "object is not async iterable" : "Object is not iterable";
        if (object == null) {
            vm.pendingException = context.throwTypeError(notIterable);
            return;
        }

        JSValue method = async ? object.get(PropertyKey.SYMBOL_ASYNC_ITERATOR) : JSUndefined.INSTANCE;
        if (async && execution.capturePendingException()) {
            return;
        }
        boolean syncMethod = method == null || method.isNullOrUndefined();
        if (syncMethod) {
            method = object.get(PropertyKey.SYMBOL_ITERATOR);
            if (execution.capturePendingException()) {
                return;
            }
        }
        if (!JSTypeChecking.isCallable(method)) {
            vm.pendingException = context.throwTypeError(notIterable);
            return;
        }

        JSValue result;
        try {
            result = JSCall.call(context, method, iterable);
        } catch (JSException e) {
            execution.setErrorAsPending(e.getErrorValue());
            return;
        } catch (JSVirtualMachineException e) {
            vm.captureVMException(e);
            return;
        }
        if (execution.capturePendingException()) {
            return;
        }
        if (!(result instanceof JSObject iterator)) {
            vm.pendingException = context
                    .throwTypeError(async ? "iterator must return an object" : "Iterator method must return an object");
            return;
        }

        JSValue next = iterator.get(PropertyKey.NEXT);
        if (execution.capturePendingException()) {
            return;
        }
        if (async && !JSTypeChecking.isCallable(next)) {
            vm.pendingException = context.throwTypeError("iterator must have a next method");
            return;
        }
        if (async && syncMethod) {
            next = JSAsyncIterator.createAsyncFromSyncNextMethod(context, iterator, next);
            // A loop's early exit awaits the wrapper's return(); yield* also delegates return() and throw() to it.
            iterator = JSAsyncIterator.createAsyncFromSyncIterator(context, iterator);
        }
        vm.valueStack.push(iterator);
        vm.valueStack.push(next == null ? JSUndefined.INSTANCE : next);
        vm.valueStack.pushStackValue(
                async ? JSCatchOffset.ASYNC_ITERATOR_CLOSE_MARKER : JSCatchOffset.ITERATOR_CLOSE_MARKER);
    }

}
