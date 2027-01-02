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
import com.caoccao.qjs4j.core.iterator.JSForInEnumerator;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.IterationGuard;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.utils.ByteArrayAccess;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

/** Iterator records, spread and for-of loops. */
public final class IteratorOpcodes {
    /**
     * Put in a for-of iterator record's next-method slot once the iterator has reported done: the record's
     * {@code [[Done]]} field, kept with the record as QuickJS keeps it (it stores {@code undefined} there). Later steps
     * of the record answer done without calling {@code next}, and closing the record does not call {@code return}. The
     * flag belongs to the record: a VM-wide weak set of exhausted iterator objects would cost a {@code WeakHashMap}
     * probe per step and share one flag between every record of the same iterator object.
     */
    public static final JSInternalValue ITERATOR_DONE = JSIteratorHelper.ITERATOR_DONE;

    /** What an array pattern needs above its array: the rest of the iterator record, a value and a flag. */
    private static final int PATTERN_SPACE = 4;

    private IteratorOpcodes() {
    }

    private static JSNumber appendIterable(StackFrame frame, JSArray array, int position, JSValue enumerableObject) {
        try {
            JSContext context = frame.virtualMachine.context;
            IterationGuard guard = context.getArrayIterationGuard();
            boolean appends = position == array.getLength();
            JSValue[] values = appends && enumerableObject instanceof JSArguments arguments
                    ? arguments.listValues(context)
                    : null;
            if (values != null && array.pushDense(values)) {
                return JSNumber.of(position + values.length);
            }
            JSIteratorHelper.IteratorRecord iterator;
            if (appends && guard != null && enumerableObject instanceof JSArray source && guard.covers(source)) {
                int count = array.pushDense(source);
                position += count;
                if (count == source.getLength()) {
                    return JSNumber.of(position);
                }
                // The prototype chain can have the next element, or a getter can compute it.
                iterator = JSIteratorHelper.getIteratorDirect(context,
                        JSIterator.arrayIterator(context, source, count));
            } else {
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
                iterator = JSIteratorHelper.getIteratorFromMethod(context, enumerableObject, method);
                if (frame.capturePendingException()) {
                    return null;
                }
                if (appends) {
                    position += iterator.appendTo(array);
                }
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

    /** Whether an instruction puts the top of the stack into a local that takes it. */
    private static boolean canStore(Bytecode code, int pc, JSValue[] locals) {
        int opcode = code.readOpcode(pc);
        if (opcode != OpcodeCodes.PUT_LOC && opcode != OpcodeCodes.PUT_LOC_CHECK) {
            return false;
        }
        int local = code.readU16(pc + 1);
        return local < locals.length
                && (opcode == OpcodeCodes.PUT_LOC || locals[local] != VirtualMachine.UNINITIALIZED_MARKER);
    }

    private static int findIteratorCloseMarker(JSStackValue[] stack, int top, int base) {
        for (int index = top - 1; index >= base; index--) {
            if (stack[index] instanceof JSCatchOffset marker && marker.isIteratorCloseMarker()) {
                return index;
            }
        }
        return -1;
    }

    static void handleAppend(Opcode opcode, StackFrame frame) {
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
        frame.finishOpcode(opcode, sp);
    }

    static void handleForAwaitOfNext(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSStackValue catchOffset = operandStack.popStackValue();
        JSValue nextMethod = operandStack.peek(0);
        JSValue iterator = operandStack.peek(1);
        // GetIterator does not check `next`; calling it does, a callable proxy included.
        JSValue result = JSCall.call(frame.virtualMachine.context, nextMethod, iterator);
        if (frame.capturePendingException()) {
            return;
        }
        operandStack.pushStackValue(catchOffset);
        operandStack.push(result);
        frame.finishStackOpcode(opcode);
    }

    static void handleForAwaitOfStart(Opcode opcode, StackFrame frame) {
        int nextPc = frame.pc + 1;
        VirtualMachine virtualMachine = frame.virtualMachine;
        frame.beginStackOpcode();
        startForOf(frame, virtualMachine.valueStack.pop(), true);
        frame.finishStackOpcode(nextPc);
    }

    static void handleForInNext(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSStackValue stackValue = operandStack.popStackValue();
        if (!(stackValue instanceof JSInternalValue internal)
                || !(internal.value() instanceof JSForInEnumerator enumerator)) {
            throw new JSEngineInvariantException("Invalid for-in enumerator");
        }
        JSValue nextKey = enumerator.next();
        operandStack.pushStackValue(new JSInternalValue(enumerator));
        operandStack.push(nextKey);
        frame.finishStackOpcode(opcode);
        frame.capturePendingException();
    }

    static void handleForInStart(Opcode opcode, StackFrame frame) {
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
        JSForInEnumerator enumerator = new JSForInEnumerator(frame.virtualMachine.context, enumerableValue);
        operandStack.pushStackValue(new JSInternalValue(enumerator));
        frame.finishStackOpcode(opcode);
        frame.capturePendingException();
    }

    /**
     * Stack: iterator next close [operands] -> iterator next close [operands] value done. As in QuickJS js_for_of_next,
     * leave the record and operands in place. A nested step can run arbitrary JavaScript, including another
     * destructuring pattern that needs its own operands.
     */
    static void handleForOfNext(Opcode opcode, StackFrame frame) {
        int depth = frame.operandU8();
        CallStack stack = frame.beginStackOpcode();
        int marker = findIteratorCloseMarker(stack.stack, frame.sp - depth, frame.frameStackBase);
        if (marker < frame.frameStackBase + 2) {
            frame.setErrorAsPending(frame.virtualMachine.context.throwError("Invalid iterator state in FOR_OF_NEXT"));
            return;
        }

        JSStackValue next = stack.stack[marker - 1];
        JSStackValue step = ITERATOR_DONE;
        if (next != ITERATOR_DONE) {
            try {
                step = stepIterator(frame.virtualMachine, frame, (JSObject) stack.stack[marker - 2], (JSValue) next);
            } catch (RuntimeException exception) {
                // A failed step never calls return() on this iterator. The interpreter unwinds the other records.
                stack.stack[marker - 1] = ITERATOR_DONE;
                throw exception;
            }
            // A call can grow the stack. Write through its current array.
            if (frame.capturePendingException()) {
                stack.stack[marker - 1] = ITERATOR_DONE;
                return;
            }
            if (step == ITERATOR_DONE) {
                stack.stack[marker - 1] = ITERATOR_DONE;
            } else if (tryStoreLoopValue(frame, stack, (JSValue) step)) {
                return;
            }
        }
        boolean done = step == ITERATOR_DONE;
        stack.push(done ? JSUndefined.INSTANCE : (JSValue) step);
        stack.push(JSBoolean.valueOf(done));
        frame.finishStackOpcode(opcode);
    }

    static void handleForOfStart(Opcode opcode, StackFrame frame) {
        int nextPc = frame.pc + 1;
        VirtualMachine virtualMachine = frame.virtualMachine;
        if (frame.stack()[frame.sp - 1] instanceof JSArray array) {
            IterationGuard guard = virtualMachine.context.getArrayIterationGuard();
            if (guard != null && frame.stack().length - frame.sp >= PATTERN_SPACE && guard.covers(array)) {
                startArray(frame, array, guard);
                return;
            }
        }
        frame.beginStackOpcode();
        startForOf(frame, virtualMachine.valueStack.pop(), false);
        frame.finishStackOpcode(nextPc);
    }

    static void handleIteratorCall(Opcode opcode, StackFrame frame) {
        int flags = frame.operandU8();
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue argumentValue = (JSValue) stack[sp - 1];
        JSValue iteratorValue = (JSValue) stack[sp - 4];
        if (!(iteratorValue instanceof JSObject iteratorObject)) {
            frame.raiseTypeError("iterator call target must be an object");
            return;
        }

        JSValue methodValue = (flags & 1) != 0
                ? iteratorObject.get(JSPropertyKey.THROW)
                : iteratorObject.get(JSPropertyKey.RETURN);
        if (frame.capturePendingException()) {
            return;
        }
        boolean noMethod = methodValue.isNullOrUndefined();
        if (!noMethod) {
            if (!JSTypeChecking.isCallable(methodValue)) {
                frame.raiseTypeError(JSCall.describeNotFunction(frame.virtualMachine.context, methodValue));
                return;
            }
            JSValue callResult = (flags & 2) != 0
                    ? JSCall.call(frame.virtualMachine.context, methodValue, iteratorObject)
                    : JSCall.call(frame.virtualMachine.context, methodValue, iteratorObject,
                            frame.virtualMachine.singleArg(argumentValue));
            if (frame.capturePendingException()) {
                return;
            }
            frame.set(0, callResult);
        }
        // The getter and the call run JavaScript, which can replace the backing array.
        frame.push(JSBoolean.valueOf(noMethod));
        frame.advance(opcode);
    }

    static void handleIteratorCheckObject(Opcode opcode, StackFrame frame) {
        JSValue iteratorResult = frame.peek(0);
        if (!(iteratorResult instanceof JSObject)) {
            frame.raiseTypeError(notObjectMessage(iteratorResult));
            return;
        }
        frame.advance(opcode);
    }

    static void handleIteratorClose(Opcode opcode, StackFrame frame) {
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
            frame.advance(opcode);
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

        if (!asyncIterator && !iteratorAlreadyExhausted && iteratorValue instanceof JSObject iteratorObject
                && !hasNothingToClose(frame.virtualMachine.context, iteratorObject)) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            if (originalPendingException != null) {
                // Leaving with a throw completion: nothing return() does can replace it.
                JSIteratorHelper.closeAfterThrow(virtualMachine.context, iteratorObject);
            } else if (!JSIteratorHelper.close(virtualMachine.context, iteratorObject,
                    JSIteratorHelper.CloseWording.STATEMENT)) {
                virtualMachine.pendingException = virtualMachine.context.takePendingException();
            }
        }
        frame.finishOpcode(opcode, sp);
    }

    static void handleIteratorGetValueDone(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue iteratorResult = (JSValue) stack[sp - 1];
        if (!(iteratorResult instanceof JSObject iteratorResultObject)) {
            frame.raiseTypeError(notObjectMessage(iteratorResult));
            return;
        }

        JSValue doneValue = iteratorResultObject.get(JSPropertyKey.DONE);
        if (frame.capturePendingException()) {
            return;
        }
        JSValue value = iteratorResultObject.get(JSPropertyKey.VALUE);
        if (frame.capturePendingException()) {
            return;
        }
        boolean done = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();

        // The getters run JavaScript, which can replace the backing array.
        frame.set(0, value);
        frame.set(1, JSNumber.of(0));
        frame.push(JSBoolean.valueOf(done));
        frame.advance(opcode);
    }

    static void handleIteratorNext(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue argumentValue = (JSValue) stack[sp - 1];
        JSValue catchOffsetValue = (JSValue) stack[sp - 2];
        JSValue nextMethodValue = (JSValue) stack[sp - 3];
        JSValue iteratorValue = (JSValue) stack[sp - 4];
        if (!JSTypeChecking.isCallable(nextMethodValue)) {
            frame.raiseTypeError(JSCall.describeNotFunction(frame.virtualMachine.context, nextMethodValue));
            return;
        }
        JSValue nextResult = JSCall.call(frame.virtualMachine.context, nextMethodValue, iteratorValue,
                frame.virtualMachine.singleArg(argumentValue));
        if (frame.capturePendingException()) {
            return;
        }
        // The call runs JavaScript, which can replace the backing array.
        frame.set(0, nextResult);
        frame.set(1, catchOffsetValue);
        frame.advance(opcode);
    }

    /** Whether a lookup of {@code return} would run no script and find nothing. */
    private static boolean hasNothingToClose(JSContext context, JSObject iterator) {
        IterationGuard guard = iterator instanceof JSIterator ? context.getArrayIterationGuard() : null;
        return guard != null && guard.hasNothingToClose(iterator);
    }

    /** Whether the code drops what FOR_OF_NEXT leaves: a hole in an array pattern, which reads no value. */
    private static boolean isHole(CallFrame frame) {
        byte[] code = frame.getBytecode().getInstructions();
        int next = frame.pc + OpcodeCodes.SIZE_U8;
        return next + 1 < code.length && code[next] == OpcodeCodes.DROP && code[next + 1] == OpcodeCodes.DROP;
    }

    /** V8's TypeError for a value that an iteration found not iterable, which names the iterated expression. */
    static String notIterableMessage(StackFrame frame, JSValue iterable) {
        return frame.bytecode.getMetadata().getCallSites().describeNotIterable(frame.pc, iterable);
    }

    /** V8's TypeError for what an iterator's method has returned instead of an object. */
    static String notObjectMessage(JSValue result) {
        return "Iterator result " + JSCall.describeValue(result) + " is not an object";
    }

    /** The instruction that stores an element of an array pattern, past the default of one that is not undefined. */
    private static int skipDefault(Bytecode code, int pc) {
        // DUP, IS_UNDEFINED, IF_FALSE store, DROP, default
        int branch = pc + 2;
        return branch + OpcodeCodes.SIZE_I32 < code.getLength() && code.readOpcode(pc + 1) == OpcodeCodes.IS_UNDEFINED
                && code.readOpcode(branch) == OpcodeCodes.IF_FALSE
                        ? branch + OpcodeCodes.SIZE_I32 + code.readI32(branch + 1)
                        : pc;
    }

    /**
     * Stack: array -> iterator next close. Nothing can tell whether there is an iterator, so take the elements without
     * one while an array pattern puts them into locals. A pattern that only does that is done then, and its array is
     * all that it leaves to remove. Any other instruction gets an iterator that has passed those elements.
     */
    private static void startArray(StackFrame frame, JSArray array, IterationGuard guard) {
        Bytecode code = frame.bytecode;
        JSValue[] locals = frame.locals;
        long length = array.getLength();
        int limit = code.getLength() - OpcodeCodes.SIZE_U8 - OpcodeCodes.SIZE_U16;
        int pc = frame.pc + 1;
        int index = 0;
        while (pc < limit && code.readOpcode(pc) == OpcodeCodes.FOR_OF_NEXT && code.readU8(pc + 1) == 0
                && code.readOpcode(pc + OpcodeCodes.SIZE_U8) == OpcodeCodes.DROP) {
            JSValue element = index < length ? array.getDenseElement(index) : JSUndefined.INSTANCE;
            if (element == null) {
                // The prototype chain can have this element, or a getter can compute it.
                break;
            }
            int store = pc + OpcodeCodes.SIZE_U8 + 1;
            if (code.readOpcode(store) == OpcodeCodes.DUP && element != JSUndefined.INSTANCE) {
                store = skipDefault(code, store);
            }
            if (canStore(code, store, locals)) {
                locals[code.readU16(store + 1)] = element;
                pc = store + OpcodeCodes.SIZE_U16;
            } else if (code.readOpcode(store) == OpcodeCodes.DROP) {
                pc = store + 1;
            } else {
                break;
            }
            index++;
        }
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        if (index > 0 && code.readOpcode(pc) == OpcodeCodes.ITERATOR_CLOSE) {
            stack[--sp] = null;
            frame.finishOpcode(pc + 1, sp);
            return;
        }
        stack[sp - 1] = JSIterator.arrayIterator(frame.virtualMachine.context, array, index);
        stack[sp] = index > length ? ITERATOR_DONE : guard.getNext();
        stack[sp + 1] = JSCatchOffset.ITERATOR_CLOSE_MARKER;
        frame.finishOpcode(pc, sp + 2);
    }

    private static void startForOf(StackFrame frame, JSValue iterable, boolean async) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSContext context = virtualMachine.context;
        JSObject object = virtualMachine.toObject(iterable);
        if (object == null) {
            virtualMachine.pendingException = context.throwTypeError(async
                    ? "Cannot read properties of " + iterable + " (reading 'Symbol(Symbol.asyncIterator)')"
                    : notIterableMessage(frame, iterable));
            return;
        }

        JSValue method = async ? object.get(JSPropertyKey.SYMBOL_ASYNC_ITERATOR) : JSUndefined.INSTANCE;
        if (async && frame.capturePendingException()) {
            return;
        }
        boolean syncMethod = method == null || method.isNullOrUndefined();
        if (syncMethod) {
            method = object.get(JSPropertyKey.SYMBOL_ITERATOR);
            if (frame.capturePendingException()) {
                return;
            }
        }
        if (!JSTypeChecking.isCallable(method)) {
            // V8 calls the method of an async iteration without a check.
            virtualMachine.pendingException = async
                    ? JSCall.throwNotFunction(context, method)
                    : context.throwTypeError(notIterableMessage(frame, iterable));
            return;
        }

        JSValue result;
        try {
            result = JSCall.call(context, method, iterable);
        } catch (JSException e) {
            frame.setErrorAsPending(e.getErrorValue());
            return;
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            return;
        }
        if (frame.capturePendingException()) {
            return;
        }
        if (!(result instanceof JSObject iterator)) {
            virtualMachine.pendingException = context.throwTypeError("Result of the "
                    + (syncMethod ? "Symbol.iterator" : "Symbol.asyncIterator") + " method is not an object");
            return;
        }

        // GetIterator reads `next` without checking it: a method that is not callable fails when it is called, with
        // V8's "number 1 is not a function".
        JSValue next = iterator.get(JSPropertyKey.NEXT);
        if (frame.capturePendingException()) {
            return;
        }
        if (async && syncMethod) {
            next = JSAsyncIterator.createAsyncFromSyncNextMethod(context, iterator, next);
            // A loop's early exit awaits the wrapper's return(); yield* also delegates return() and throw() to it.
            iterator = JSAsyncIterator.createAsyncFromSyncIterator(context, iterator);
        }
        virtualMachine.valueStack.push(iterator);
        virtualMachine.valueStack.push(next == null ? JSUndefined.INSTANCE : next);
        virtualMachine.valueStack.pushStackValue(
                async ? JSCatchOffset.ASYNC_ITERATOR_CLOSE_MARKER : JSCatchOffset.ITERATOR_CLOSE_MARKER);
    }

    /**
     * Take the next value of an iterator.
     *
     * @param frame
     *            the running frame, whose code tells whether it needs the value
     * @return {@link #ITERATOR_DONE} at the end, or if the context has an exception pending afterwards
     */
    public static JSStackValue stepIterator(VirtualMachine virtualMachine, CallFrame frame, JSObject iterator,
            JSValue nextMethod) {
        JSContext context = virtualMachine.context;
        if (iterator instanceof JSIterator engineIterator
                && context.isIteratorNextIntrinsicFor(nextMethod, engineIterator)) {
            return engineIterator.stepValue();
        }
        if (iterator instanceof JSGenerator generator && generator.getContext() == context
                && context.isGeneratorNextIntrinsic(nextMethod)) {
            return generator.step();
        }
        if (!JSTypeChecking.isCallable(nextMethod)) {
            JSCall.throwNotFunction(context, nextMethod);
            return ITERATOR_DONE;
        }
        JSValue result = JSCall.call(context, nextMethod, iterator);
        if (context.hasPendingException()) {
            return ITERATOR_DONE;
        }
        if (!(result instanceof JSObject resultObject)) {
            context.throwTypeError(notObjectMessage(result));
            return ITERATOR_DONE;
        }
        if (isHole(frame)) {
            JSValue done = resultObject.get(JSPropertyKey.DONE);
            return context.hasPendingException() || JSTypeConversions.toBoolean(done).isBooleanTrue()
                    ? ITERATOR_DONE
                    : JSUndefined.INSTANCE;
        }
        return JSIteratorHelper.stepValue(context, resultObject);
    }

    /**
     * A loop commonly consumes the done flag with IF_TRUE and the value with PUT_LOC. On a successful step the branch
     * falls through. Store the value directly when both pushes would fit, leaving stack growth and overflow to the
     * normal path.
     */
    private static boolean tryStoreLoopValue(StackFrame frame, CallStack stack, JSValue value) {
        byte[] code = frame.instructions;
        int branch = frame.pc + OpcodeCodes.SIZE_U8;
        int store = branch + OpcodeCodes.SIZE_I32;
        if (store > code.length - OpcodeCodes.SIZE_U16 || code[branch] != OpcodeCodes.IF_TRUE
                || code[store] != OpcodeCodes.PUT_LOC || stack.stackTop > stack.stack.length - 2) {
            return false;
        }
        int index = ByteArrayAccess.read16(code, store + 1);
        if (index >= frame.locals.length) {
            return false;
        }
        frame.locals[index] = value;
        frame.finishStackOpcode(store + OpcodeCodes.SIZE_U16);
        return true;
    }
}
