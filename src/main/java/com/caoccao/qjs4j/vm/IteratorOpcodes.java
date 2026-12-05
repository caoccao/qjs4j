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
import com.caoccao.qjs4j.core.function.JSCall;
import com.caoccao.qjs4j.core.iterator.JSAsyncIterator;
import com.caoccao.qjs4j.core.iterator.JSForInEnumerator;
import com.caoccao.qjs4j.core.iterator.JSIterator;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/** Iterator records, spread and for-of loops. */
final class IteratorOpcodes {
    /**
     * Put in a for-of iterator record's next-method slot once the iterator has reported done: the record's
     * {@code [[Done]]} field, kept with the record as QuickJS keeps it (it stores {@code undefined} there). Later steps
     * of the record answer done without calling {@code next}, and closing the record does not call {@code return}. The
     * flag belongs to the record: a VM-wide weak set of exhausted iterator objects would cost a {@code WeakHashMap}
     * probe per step and share one flag between every record of the same iterator object.
     */
    static final JSInternalValue ITERATOR_DONE = new JSInternalValue("iterator done");

    private IteratorOpcodes() {
    }

    private static JSNumber appendIterable(StackFrame frame, JSArray array, int position, JSValue enumerableObject) {
        try {
            JSContext context = frame.virtualMachine.context;
            // A string is spread by String.prototype[Symbol.iterator], and each step calls the next read here once.
            JSValue method = JSIteratorHelper.getIteratorMethod(context, enumerableObject);
            if (frame.capturePendingException()) {
                return null;
            }
            if (!JSTypeChecking.isCallable(method)) {
                frame.virtualMachine.pendingException = context
                        .throwTypeError(notIterableMessage(frame, enumerableObject));
                context.clearPendingException();
                return null;
            }
            JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIteratorFromMethod(context, enumerableObject,
                    method);
            if (frame.capturePendingException()) {
                return null;
            }

            while (iterator.advance(context)) {
                JSValue value = iterator.value();
                // The array being built is not yet visible to script, so an append is a dense-storage write.
                if (!array.setDenseElement(position, value)) {
                    array.set(position, value);
                    if (frame.capturePendingException()) {
                        return null;
                    }
                }
                position++;
            }
            if (frame.capturePendingException()) {
                return null;
            }
        } catch (JSVirtualMachineException e) {
            frame.virtualMachine.captureVMException(e);
            return null;
        }
        return JSNumber.of(position);
    }

    private static boolean captureForOfStepException(StackFrame frame, JSStackValue[] preservedMarkers,
            int preservedMarkerCount, int depth, int nextPc) {
        VirtualMachine vm = frame.virtualMachine;
        if (!vm.context.hasPendingException()) {
            return false;
        }
        restoreForOfStateWithoutIteratorCloseMarker(frame, preservedMarkers, preservedMarkerCount, depth);
        vm.pendingException = vm.context.takePendingException();
        frame.finishStackOpcode(nextPc);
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

    static void handleAppend(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue enumerableObject = (JSValue) stack[--sp];
        JSValue positionValue = (JSValue) stack[--sp];
        JSValue arrayValue = (JSValue) stack[--sp];

        if (!(arrayValue instanceof JSArray array)) {
            throw new JSEngineInvariantException("APPEND: first argument must be an array");
        }

        if (!(positionValue instanceof JSNumber positionNumber)) {
            throw new JSEngineInvariantException("APPEND: second argument must be a number");
        }

        JSNumber nextPosition = appendIterable(frame, array, (int) positionNumber.value(), enumerableObject);
        // Iterating runs JavaScript, which can replace the backing array.
        stack = frame.stack();
        stack[sp++] = nextPosition == null ? JSUndefined.INSTANCE : array;
        stack[sp++] = nextPosition == null ? JSUndefined.INSTANCE : nextPosition;
        frame.finishOpcode(op, sp);
    }

    static void handleForAwaitOfNext(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSStackValue catchOffset = operandStack.popStackValue();
        JSValue nextMethod = operandStack.peek(0);
        JSValue iterator = operandStack.peek(1);
        // GetIterator does not check `next`; calling it does, a callable proxy included.
        JSValue result = JSCall.call(frame.virtualMachine.context, nextMethod, iterator);
        operandStack.pushStackValue(catchOffset);
        operandStack.push(result);
        frame.finishStackOpcode(op);
    }

    static void handleForInNext(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSStackValue stackValue = operandStack.popStackValue();
        if (!(stackValue instanceof JSInternalValue internal)
                || !(internal.value() instanceof JSForInEnumerator enumerator)) {
            throw new JSEngineInvariantException("Invalid for-in enumerator");
        }
        JSValue nextKey = enumerator.next();
        operandStack.pushStackValue(new JSInternalValue(enumerator));
        operandStack.push(nextKey);
        frame.finishStackOpcode(op);
    }

    static void handleForInStart(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue sourceValue = operandStack.pop();
        JSValue enumerableValue = sourceValue;
        if (!sourceValue.isNullOrUndefined() && !(sourceValue instanceof JSObject)) {
            JSObject boxedObject = frame.virtualMachine.toObject(sourceValue);
            if (boxedObject != null) {
                enumerableValue = boxedObject;
            } else {
                enumerableValue = JSUndefined.INSTANCE;
            }
        }
        JSForInEnumerator enumerator = new JSForInEnumerator(enumerableValue);
        operandStack.pushStackValue(new JSInternalValue(enumerator));
        frame.finishStackOpcode(op);
    }

    static void handleForOfNext(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int nextPc = pc + op.getSize();
        VirtualMachine vm = frame.virtualMachine;
        int depth = frame.bytecode.readU8(pc + 1);
        CallStack operandStack = frame.beginStackOpcode();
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
        int markerIndex = findIteratorCloseMarker(operandStack.stack, operandStack.stackTop, frame.frameStackBase);
        if (markerIndex < 2) {
            frame.setErrorAsPending(vm.context.throwError("Invalid iterator state in FOR_OF_NEXT"));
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
            frame.setErrorAsPending(vm.context.throwError("Invalid iterator stack depth in FOR_OF_NEXT"));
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
            if (captureForOfStepException(frame, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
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
                restoreForOfStateWithoutIteratorCloseMarker(frame, preservedMarkers, preservedMarkerCount, depth);
                vm.pendingException = vm.context
                        .throwTypeError(JSCall.describeNonCallable(nextMethod) + " is not a function");
                frame.finishStackOpcode(nextPc);
                return;
            }

            JSValue result;
            try {
                result = JSCall.call(vm.context, nextMethod, iterator);
            } catch (JSException e) {
                restoreForOfStateWithoutIteratorCloseMarker(frame, preservedMarkers, preservedMarkerCount, depth);
                vm.pendingException = e.getErrorValue();
                vm.context.clearPendingException();
                frame.finishStackOpcode(nextPc);
                return;
            } catch (JSVirtualMachineException e) {
                restoreForOfStateWithoutIteratorCloseMarker(frame, preservedMarkers, preservedMarkerCount, depth);
                vm.captureVMException(e);
                frame.finishStackOpcode(nextPc);
                return;
            }

            // Check for pending exception (e.g., TypedArray detachment during iteration)
            if (captureForOfStepException(frame, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
                return;
            }

            if (!(result instanceof JSObject resultObj)) {
                restoreForOfStateWithoutIteratorCloseMarker(frame, preservedMarkers, preservedMarkerCount, depth);
                vm.pendingException = vm.context.throwTypeError("Iterator result must be an object");
                frame.finishStackOpcode(nextPc);
                return;
            }

            // Get the done property
            JSValue doneValue = resultObj.get(PropertyKey.DONE);
            if (captureForOfStepException(frame, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
                return;
            }
            done = JSTypeConversions.toBoolean(doneValue) == JSBoolean.TRUE;
            if (done) {
                // The record's [[Done]]: later steps answer done without calling next, and no close calls return().
                operandStack.stack[stackTop - 1] = ITERATOR_DONE;
            } else {
                value = resultObj.get(PropertyKey.VALUE);
                if (captureForOfStepException(frame, preservedMarkers, preservedMarkerCount, depth, nextPc)) {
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
        frame.finishStackOpcode(nextPc);
    }

    static void handleForOfStart(Opcode op, StackFrame frame) {
        int nextPc = frame.pc + op.getSize();
        VirtualMachine vm = frame.virtualMachine;
        frame.beginStackOpcode();
        startForOf(frame, vm.valueStack.pop(), op == Opcode.FOR_AWAIT_OF_START);
        frame.finishStackOpcode(nextPc);
    }

    static void handleIteratorCall(Opcode op, StackFrame frame) {
        int flags = frame.operandU8();
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue argumentValue = (JSValue) stack[sp - 1];
        JSValue iteratorValue = (JSValue) stack[sp - 4];
        if (!(iteratorValue instanceof JSObject iteratorObject)) {
            frame.raiseTypeError("iterator call target must be an object");
            return;
        }

        String methodName = (flags & 1) != 0 ? "throw" : "return";
        JSValue methodValue = (flags & 1) != 0
                ? iteratorObject.get(PropertyKey.THROW)
                : iteratorObject.get(PropertyKey.RETURN);
        if (frame.capturePendingException()) {
            return;
        }
        boolean noMethod = methodValue.isNullOrUndefined();
        if (!noMethod) {
            if (!JSTypeChecking.isCallable(methodValue)) {
                frame.raiseTypeError("iterator " + methodName + " is not a function");
                return;
            }
            JSValue callResult = (flags & 2) != 0
                    ? JSCall.call(frame.virtualMachine.context, methodValue, iteratorObject)
                    : JSCall.call(frame.virtualMachine.context, methodValue, iteratorObject,
                            frame.virtualMachine.singleArg(argumentValue));
            frame.set(0, callResult);
        }
        // The getter and the call run JavaScript, which can replace the backing array.
        frame.push(JSBoolean.valueOf(noMethod));
        frame.advance(op);
    }

    static void handleIteratorCheckObject(Opcode op, StackFrame frame) {
        JSValue iteratorResult = frame.peek(0);
        if (!(iteratorResult instanceof JSObject)) {
            // V8's wording, which names the value.
            frame.raiseTypeError(
                    "Iterator result " + JSAsyncIterator.describeIteratorResult(iteratorResult) + " is not an object");
            return;
        }
        frame.advance(op);
    }

    static void handleIteratorClose(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue originalPendingException = frame.virtualMachine.pendingException;
        int markerIndex = findIteratorCloseMarker(stack, sp, frame.frameStackBase);
        if (markerIndex < 0 && sp > frame.frameStackBase) {
            JSStackValue markerCandidate = stack[sp - 1];
            if (markerCandidate instanceof JSNumber markerNumber && markerNumber.value() == 0) {
                markerIndex = sp - 1;
            }
        }
        if (markerIndex < 2) {
            frame.advance(op);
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

        if (!asyncIterator && !iteratorAlreadyExhausted && iteratorValue instanceof JSObject iteratorObject) {
            VirtualMachine vm = frame.virtualMachine;
            if (originalPendingException != null) {
                // Leaving with a throw completion: nothing return() does can replace it.
                JSIteratorHelper.closeAfterThrow(vm.context, iteratorObject);
            } else if (!JSIteratorHelper.close(vm.context, iteratorObject, JSIteratorHelper.CloseWording.STATEMENT)) {
                vm.pendingException = vm.context.takePendingException();
            }
        }
        frame.finishOpcode(op, sp);
    }

    static void handleIteratorGetValueDone(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue iteratorResult = (JSValue) stack[sp - 1];
        if (!(iteratorResult instanceof JSObject iteratorResultObject)) {
            frame.raiseTypeError("iterator must return an object");
            return;
        }

        JSValue doneValue = iteratorResultObject.get(PropertyKey.DONE);
        JSValue value = iteratorResultObject.get(PropertyKey.VALUE);
        if (value == null) {
            value = JSUndefined.INSTANCE;
        }
        boolean done = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();

        // The getters run JavaScript, which can replace the backing array.
        frame.set(0, value);
        frame.set(1, JSNumber.of(0));
        frame.push(JSBoolean.valueOf(done));
        frame.advance(op);
    }

    static void handleIteratorNext(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue argumentValue = (JSValue) stack[sp - 1];
        JSValue catchOffsetValue = (JSValue) stack[sp - 2];
        JSValue nextMethodValue = (JSValue) stack[sp - 3];
        JSValue iteratorValue = (JSValue) stack[sp - 4];
        if (!JSTypeChecking.isCallable(nextMethodValue)) {
            frame.raiseTypeError(JSCall.describeNonCallable(nextMethodValue) + " is not a function");
            return;
        }
        JSValue nextResult = JSCall.call(frame.virtualMachine.context, nextMethodValue, iteratorValue,
                frame.virtualMachine.singleArg(argumentValue));
        // The call runs JavaScript, which can replace the backing array.
        frame.set(0, nextResult);
        frame.set(1, catchOffsetValue);
        frame.advance(op);
    }

    private static String notIterableMessage(StackFrame frame, JSValue iterable) {
        String message = frame.bytecode.getCallDescription(frame.pc);
        return message != null
                ? message
                : JSCall.describeNonCallable(iterable)
                        + " is not iterable (cannot read property Symbol(Symbol.iterator))";
    }

    /**
     * V8's TypeError for a value an iteration found not iterable: the message the compiler recorded for the
     * instruction, which names the iterated expression, or, for a pattern no expression names, the value and the read
     * that failed.
     */
    private static String notIterableMessage(StackFrame frame, JSValue iterable, boolean async) {
        if (async) {
            return "object is not async iterable";
        }
        return notIterableMessage(frame, iterable);
    }

    private static void restoreForOfStateWithoutIteratorCloseMarker(StackFrame frame, JSStackValue[] preservedMarkers,
            int preservedMarkerCount, int depth) {
        if (preservedMarkers != null) {
            for (int markerOffset = preservedMarkerCount - 1; markerOffset >= 0; markerOffset--) {
                frame.virtualMachine.valueStack.pushStackValue(preservedMarkers[markerOffset]);
            }
        }
        for (int valueOffset = 0; valueOffset < depth; valueOffset++) {
            frame.virtualMachine.forOfTempValues[valueOffset] = null;
        }
    }

    private static void startForOf(StackFrame frame, JSValue iterable, boolean async) {
        VirtualMachine vm = frame.virtualMachine;
        JSContext context = vm.context;
        JSObject object = vm.toObject(iterable);
        if (object == null) {
            vm.pendingException = context.throwTypeError(notIterableMessage(frame, iterable, async));
            return;
        }

        JSValue method = async ? object.get(PropertyKey.SYMBOL_ASYNC_ITERATOR) : JSUndefined.INSTANCE;
        if (async && frame.capturePendingException()) {
            return;
        }
        boolean syncMethod = method == null || method.isNullOrUndefined();
        if (syncMethod) {
            method = object.get(PropertyKey.SYMBOL_ITERATOR);
            if (frame.capturePendingException()) {
                return;
            }
        }
        if (!JSTypeChecking.isCallable(method)) {
            vm.pendingException = context.throwTypeError(notIterableMessage(frame, iterable, async));
            return;
        }

        JSValue result;
        try {
            result = JSCall.call(context, method, iterable);
        } catch (JSException e) {
            frame.setErrorAsPending(e.getErrorValue());
            return;
        } catch (JSVirtualMachineException e) {
            vm.captureVMException(e);
            return;
        }
        if (frame.capturePendingException()) {
            return;
        }
        if (!(result instanceof JSObject iterator)) {
            vm.pendingException = context.throwTypeError("Result of the "
                    + (syncMethod ? "Symbol.iterator" : "Symbol.asyncIterator") + " method is not an object");
            return;
        }

        // GetIterator reads `next` without checking it: a method that is not callable fails when it is called, with
        // V8's "number 1 is not a function".
        JSValue next = iterator.get(PropertyKey.NEXT);
        if (frame.capturePendingException()) {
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
