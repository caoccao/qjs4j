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
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.utils.ByteArrayAccess;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.function.FunctionCaches;

/** Bytecode operations on indexed and named properties. */
public final class PropertyOpcodes {
    // JDK 25 C2 runs separate indexed and named reads faster. The JIT folds this choice at compilation.
    private static final boolean FUSE_INDEXED_FIELD_READ = Runtime.version().feature() < 25;

    /** Bound the work discarded when a numeric expression does not end in a store. */
    private static final int MAX_STORE_EXPRESSION_BYTES = 32;

    private PropertyOpcodes() {
    }

    private static JSError createCannotReadPropertiesTypeError(JSContext context, JSValue value) {
        return createCannotReadPropertiesTypeError(context, value, null);
    }

    /**
     * Build the TypeError for reading a property of {@code null} or {@code undefined}.
     * <p>
     * The property being read is named when it is known, matching V8's
     * {@code "Cannot read properties of null (reading 'foo')"}. The computed-index path names it too, so
     * {@code null.foo} and {@code null['foo']} report the same failure the same way.
     *
     * @param context
     *            the context to raise the error in
     * @param value
     *            the null or undefined base value
     * @param keyValue
     *            the property key being read, or {@code null} when it is unavailable
     * @return the error object
     */
    private static JSError createCannotReadPropertiesTypeError(JSContext context, JSValue value, JSValue keyValue) {
        String objectType = value instanceof JSNull ? "null" : "undefined";
        String keyDescription = describePropertyKeyForError(keyValue);
        CallFrame frame = context.getVirtualMachine().getCurrentFrame();
        String message = frame == null || keyDescription == null
                ? null
                : frame.getBytecode().getMetadata().getCallSites().describeUnreadable(frame.pc, keyDescription, value);
        if (message != null) {
            return context.throwTypeError(message);
        }
        if (keyValue == JSSymbol.ITERATOR) {
            // V8 reports a read of Symbol.iterator as the iteration it begins.
            message = JSCall.describeNonCallable(value) + " is not iterable (cannot read property " + keyDescription
                    + ")";
        } else if (keyDescription == null) {
            message = "Cannot read properties of " + objectType;
        } else {
            message = "Cannot read properties of " + objectType + " (reading '" + keyDescription + "')";
        }
        JSError jsError = context.throwTypeError(message);
        jsError.setVmMessage("value has no property");
        return jsError;
    }

    /**
     * Render a property key for an error message, without running any script.
     *
     * @param keyValue
     *            the key
     * @return the key's text, or {@code null} when it cannot be rendered without coercion
     */
    private static String describePropertyKeyForError(JSValue keyValue) {
        if (keyValue instanceof JSString stringKey) {
            return stringKey.value();
        }
        if (keyValue instanceof JSNumber numberKey) {
            return JSTypeConversions.toJavaString(null, numberKey);
        }
        if (keyValue instanceof JSSymbol symbolKey) {
            return symbolKey.toJavaObject();
        }
        return null;
    }

    /**
     * Finish a data read and apply the interpreter's usual masked-add optimization to a numeric result. The addition
     * frees the slot for the mask. Leave any conversion that could run script to normal dispatch.
     */
    private static void finishFieldRead(StackFrame frame, JSStackValue[] stack, int sp, int pc, JSValue field) {
        byte[] code = frame.instructions;
        if (pc <= code.length - (OpcodeCodes.SIZE_I32 + 2) && (code[pc] & 0xFF) == OpcodeCodes.ADD
                && code[pc + 1] == OpcodeCodes.PUSH_I32 && sp - 2 >= frame.frameStackBase
                && field instanceof JSNumber right && stack[sp - 2] instanceof JSNumber left) {
            JSNumber sum = Interpreter.tryMask(code, pc + 1, left.value() + right.value());
            if (sum != null) {
                stack[sp - 2] = sum;
                frame.finishOpcode(pc + OpcodeCodes.SIZE_I32 + 2, sp - 1);
                return;
            }
        }
        stack[sp - 1] = field;
        frame.pc = pc;
    }

    /**
     * Read an element in the ordinary way.
     *
     * @return the value, or undefined if the VM has an exception pending afterwards
     */
    public static JSValue getElement(VirtualMachine virtualMachine, JSValue receiver, JSValue index) {
        if (!(receiver instanceof JSObject object)) {
            return getPrimitiveElement(virtualMachine, receiver, index);
        }
        try {
            JSValue value = object.getComputedProperty(virtualMachine.context, index);
            return virtualMachine.adoptPendingException() ? JSUndefined.INSTANCE : value;
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            return JSUndefined.INSTANCE;
        }
    }

    private static void getIndexedValue(Opcode opcode, StackFrame frame, boolean preserveReceiver) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSStackValue[] stack = virtualMachine.valueStack.stack;
        int sp = frame.sp;
        JSValue indexValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[sp - 1];

        int resultIndex = preserveReceiver ? sp : sp - 1;
        if (objectValue instanceof JSArray array && indexValue instanceof JSNumber number) {
            double numericIndex = number.value();
            int index = (int) numericIndex;
            JSValue element = index == numericIndex && index >= 0 ? array.getDenseElement(index) : null;
            if (element != null) {
                // Stack: array index -> element.field on a cache hit. GET_ARRAY_EL2 keeps the receiver.
                int nextPc = frame.pc + opcode.getSize();
                JSValue field = FUSE_INDEXED_FIELD_READ && !preserveReceiver
                        ? readCachedField(frame.caches, virtualMachine.context, frame.instructions, nextPc, element)
                        : null;
                if (field != null) {
                    element = field;
                    nextPc += OpcodeCodes.SIZE_I32;
                }
                stack[resultIndex] = element;
                frame.finishOpcode(nextPc, resultIndex + 1);
                return;
            }
        }
        if (objectValue instanceof JSString string && indexValue instanceof JSNumber number) {
            int index = (int) number.value();
            if (index == number.value() && index >= 0 && index < string.value().length()) {
                stack[resultIndex] = JSString.of(string.value().charAt(index));
                frame.finishOpcode(opcode, resultIndex + 1);
                return;
            }
        }

        if (objectValue instanceof JSTypedArray array && indexValue instanceof JSNumber number) {
            int index = (int) number.value();
            if (index == number.value()) {
                // Numeric -0 names element zero. A string "-0" goes through the canonical index rules below.
                JSValue element = array.getElementOrUndefined(index);
                if (!preserveReceiver && element instanceof JSNumber value
                        && tryTypedArrayStore(frame, stack, resultIndex, value)) {
                    return;
                }
                stack[resultIndex] = element;
                frame.finishOpcode(opcode, resultIndex + 1);
                return;
            }
        }

        if (!preserveReceiver) {
            virtualMachine.valueStack.stackTop = resultIndex;
        }
        if (objectValue instanceof JSObject receiver) {
            getObjectElement(frame, opcode, resultIndex, receiver, indexValue);
            return;
        }
        // A getter can replace the backing array.
        frame.finishWithResult(opcode, resultIndex, getPrimitiveElement(virtualMachine, objectValue, indexValue));
    }

    /**
     * Read a property by its name in the ordinary way.
     *
     * @param frame
     *            the running frame, whose instruction tells how to describe a failure
     * @param receiver
     *            what a getter runs on, or null for the object that the value becomes
     * @return the value, or undefined if the VM has an exception pending afterwards
     */
    public static JSValue getNamedProperty(VirtualMachine virtualMachine, CallFrame frame, JSValue value,
            JSPropertyKey key, String name, JSValue receiver) {
        // A primitive's wrapper has no own properties besides a string's length and indices, so a read starts at the
        // intrinsic prototype with the primitive as the receiver, without allocating the wrapper ToObject would make.
        // A string's length never gets here (GET_FIELD and GET_LENGTH answer it first); an index can, from a
        // destructuring pattern such as {0: first}.
        JSObject primitivePrototype = virtualMachine.context.getPrimitivePrototype(value);
        if (primitivePrototype != null && !(value instanceof JSString && key.toArrayIndex() >= 0)) {
            JSValue result = primitivePrototype.get(key, value);
            return virtualMachine.adoptPendingException() ? JSUndefined.INSTANCE : result;
        }
        JSObject target = virtualMachine.toObject(value);
        if (target == null) {
            String message = frame.getBytecode().getMetadata().getCallSites().describeUnreadable(frame.pc, name, value);
            virtualMachine.pendingException = virtualMachine.context.throwTypeError(
                    message != null ? message : "Cannot read properties of " + value + " (reading '" + name + "')");
            return JSUndefined.INSTANCE;
        }
        // GET_LENGTH uses the object's own get(key), including exotic overrides.
        JSValue result = receiver == null ? target.get(key) : target.get(key, receiver);
        return virtualMachine.adoptPendingException() ? JSUndefined.INSTANCE : result;
    }

    /** Stack: object key -> [object] value. GET_ARRAY_EL2 retains the receiver below the value. */
    private static void getObjectElement(StackFrame frame, Opcode opcode, int resultIndex, JSObject receiver,
            JSValue key) {
        try {
            JSValue field = receiver.getComputedProperty(frame.virtualMachine.context, key);
            if (!frame.capturePendingException()) {
                // A getter can replace the backing stack.
                frame.sp = resultIndex + 1;
                finishFieldRead(frame, frame.stack(), frame.sp, frame.pc + opcode.getSize(), field);
                return;
            }
        } catch (JSVirtualMachineException e) {
            frame.virtualMachine.captureVMException(e);
        }
        frame.finishWithResult(opcode, resultIndex, JSUndefined.INSTANCE);
    }

    private static JSValue getPrimitiveElement(VirtualMachine virtualMachine, JSValue receiver, JSValue index) {
        JSObject object = virtualMachine.toObject(receiver);
        if (object == null) {
            virtualMachine.pendingException = createCannotReadPropertiesTypeError(virtualMachine.context, receiver,
                    index);
            virtualMachine.context.clearPendingException();
            return JSUndefined.INSTANCE;
        }
        try {
            JSPropertyKey key = JSPropertyKey.fromValue(virtualMachine.context, index);
            // Primitive accessors receive the unboxed receiver.
            JSValue value = object.get(key, receiver);
            return virtualMachine.adoptPendingException() ? JSUndefined.INSTANCE : value;
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * The {@code length} of a primitive string. It is an own, non-writable, non-configurable property of the String
     * wrapper, so nothing on the prototype chain can shadow it: read it without allocating the wrapper, and without
     * flattening a rope.
     */
    private static JSNumber getStringLength(JSString string) {
        return JSNumber.of(string.length());
    }

    static void handleDefineArrayEl(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue value = (JSValue) stack[--sp];
        JSValue indexValue = (JSValue) stack[sp - 1];
        JSValue arrayValue = (JSValue) stack[sp - 2];

        if (!(arrayValue instanceof JSArray array)) {
            throw new JSEngineInvariantException("DEFINE_ARRAY_EL: first argument must be an array");
        }
        if (!(indexValue instanceof JSNumber indexNumber)) {
            throw new JSEngineInvariantException("DEFINE_ARRAY_EL: second argument must be a number");
        }

        int index = (int) indexNumber.value();
        if (!array.tryAppendDataProperty(index, value)) {
            array.set(index, value);
        }

        frame.finishOpcode(opcode, sp);
    }

    static void handleDefineField(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        int fieldNameAtom = frame.bytecode.readU32(pc + 1);
        String fieldName = frame.bytecode.getAtom(fieldNameAtom);
        JSValue value = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];

        if (objectValue instanceof JSObject object) {
            JSPropertyKey fieldKey = frame.caches.getPropertyKey(fieldNameAtom);
            boolean defineSucceeded = object.defineProperty(fieldKey, value, JSPropertyDescriptor.DataState.All);
            if (!defineSucceeded) {
                frame.raiseDefinitionError(object, fieldKey);
                return;
            }
        }

        // A proxy's defineProperty trap can replace the backing array.
        frame.finishWithResult(opcode, sp, objectValue);
    }

    static void handleDelete(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue property = operandStack.pop();
        JSValue object = operandStack.pop();
        JSObject targetObject = frame.virtualMachine.toObject(object);
        if (targetObject == null) {
            frame.virtualMachine.pendingException = frame.virtualMachine.context
                    .throwTypeError("Cannot convert undefined or null to object");
            operandStack.push(JSBoolean.FALSE);
            frame.finishStackOpcode(opcode);
            return;
        }
        boolean result = targetObject.deleteComputedProperty(frame.virtualMachine.context, property);
        if (frame.virtualMachine.context.hasPendingException()) {
            frame.virtualMachine.pendingException = frame.virtualMachine.context.getPendingException();
        }
        operandStack.push(JSBoolean.valueOf(result));
        frame.finishStackOpcode(opcode);
    }

    static void handleGetArrayEl(Opcode opcode, StackFrame frame) {
        getIndexedValue(opcode, frame, false);
    }

    static void handleGetArrayEl2(Opcode opcode, StackFrame frame) {
        getIndexedValue(opcode, frame, true);
    }

    static void handleGetArrayEl3(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue indexValue = (JSValue) stack[sp - 1];
        JSValue arrayObjectValue = (JSValue) stack[sp - 2];

        if (!(indexValue instanceof JSNumber || indexValue instanceof JSString || indexValue instanceof JSSymbol)) {
            if (arrayObjectValue.isNullOrUndefined()) {
                frame.virtualMachine.pendingException = createCannotReadPropertiesTypeError(
                        frame.virtualMachine.context, arrayObjectValue, indexValue);
                frame.virtualMachine.context.clearPendingException();
                frame.finishOpcode(pc + opcode.getSize(), sp);
                return;
            }
            try {
                JSValue convertedIndex = frame.virtualMachine.toPropertyKeyValue(indexValue);
                // The conversion can call toString or valueOf, which can replace the backing array.
                frame.set(0, convertedIndex);
                indexValue = convertedIndex;
            } catch (JSVirtualMachineException e) {
                frame.virtualMachine.captureVMException(e);
                frame.sp = sp;
                frame.pc = pc;
                return;
            }
        }

        JSObject targetObject = frame.virtualMachine.toObject(arrayObjectValue);
        if (targetObject == null) {
            frame.virtualMachine.pendingException = createCannotReadPropertiesTypeError(frame.virtualMachine.context,
                    arrayObjectValue, indexValue);
            frame.virtualMachine.context.clearPendingException();
            frame.finishOpcode(pc + opcode.getSize(), sp);
            return;
        }

        JSPropertyKey key = JSPropertyKey.fromValue(frame.virtualMachine.context, indexValue);
        JSValue result = targetObject.get(key, arrayObjectValue);
        // Stack: object key -> object key value. The getter can replace the backing array, and the opcode grows it.
        frame.push(frame.capturePendingException() ? JSUndefined.INSTANCE : result);
        frame.advance(opcode);
    }

    static void handleGetField(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        String fieldName = frame.bytecode.getAtom(atomIndex);
        JSValue objectValue = frame.pop();
        if (objectValue instanceof JSString string && "length".equals(fieldName)) {
            JSNumber stringLength = getStringLength(string);
            frame.push(stringLength);
            frame.pc = pc + OpcodeCodes.SIZE_I32;
            return;
        }

        frame.push(getNamedProperty(frame.virtualMachine, frame, objectValue, frame.caches.getPropertyKey(atomIndex),
                fieldName, objectValue));
        frame.pc = pc + OpcodeCodes.SIZE_I32;
    }

    static void handleGetField2(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        String fieldName = frame.bytecode.getAtom(atomIndex);
        // GET_FIELD2 retains the receiver below the property value.
        JSValue objectValue = frame.peek(0);
        if (objectValue instanceof JSString string && "length".equals(fieldName)) {
            JSNumber stringLength = getStringLength(string);
            frame.push(stringLength);
            frame.pc = pc + OpcodeCodes.SIZE_I32;
            return;
        }

        frame.push(getNamedProperty(frame.virtualMachine, frame, objectValue, frame.caches.getPropertyKey(atomIndex),
                fieldName, objectValue));
        frame.pc = pc + OpcodeCodes.SIZE_I32;
    }

    static void handleGetLength(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        JSValue objectValue = frame.pop();
        if (objectValue instanceof JSString string) {
            frame.push(getStringLength(string));
            frame.pc = pc + opcode.getSize();
            return;
        }
        frame.push(getNamedProperty(frame.virtualMachine, frame, objectValue, JSPropertyKey.LENGTH, "length", null));
        frame.pc = pc + opcode.getSize();
    }

    static void handlePutArrayEl(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue assignedValue = (JSValue) stack[--sp];
        JSValue indexValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];

        if (objectValue instanceof JSObject object && indexValue instanceof JSNumber number) {
            double numericIndex = number.value();
            int index = (int) numericIndex;
            if (index == numericIndex && index >= 0
                    && (object instanceof JSArray array
                            ? array.setDenseElement(index, assignedValue)
                            : object.tryStoreElement(index, assignedValue))) {
                // Only a completed dense store can discard a statement's result here. A setter can throw.
                int next = frame.pc + 1;
                if (next < frame.instructions.length && frame.instructions[next] == OpcodeCodes.DROP) {
                    stack[sp] = null;
                    frame.finishOpcode(next + 1, sp);
                } else {
                    stack[sp] = assignedValue;
                    frame.finishOpcode(next, sp + 1);
                }
                return;
            }
        }
        putProperty(frame.virtualMachine, objectValue, null, null, indexValue, assignedValue);
        // A setter can replace the backing array.
        frame.finishWithResult(opcode, sp, assignedValue);
    }

    static void handlePutField(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        String fieldName = frame.bytecode.getAtom(atomIndex);
        JSValue objectValue = frame.pop();
        JSValue fieldValue = frame.peek(0);
        JSPropertyKey propertyKey = frame.caches.getPropertyKey(atomIndex);

        putProperty(frame.virtualMachine, objectValue, propertyKey, fieldName, null, fieldValue);
        frame.pc = pc + opcode.getSize();
    }

    private static JSNumber numericOperand(StackFrame frame, int load, int operand) {
        JSValue[] values;
        int index;
        if (load == OpcodeCodes.GET_LOC) {
            values = frame.locals;
            index = frame.bytecode.readU16(operand);
        } else if (load == OpcodeCodes.PUSH_CONST) {
            values = frame.bytecode.getConstants();
            index = frame.bytecode.readU32(operand);
        } else {
            return null;
        }
        return index >= 0 && index < values.length && values[index] instanceof JSNumber number ? number : null;
    }

    private static void putPrimitiveProperty(VirtualMachine virtualMachine, JSValue receiver, JSPropertyKey key,
            String fieldName, JSValue index, JSValue value) {
        if (JSTypeChecking.isNullish(receiver)) {
            // An object as the key is not converted, which would run script: the receiver fails first.
            String name = fieldName != null || index instanceof JSObject
                    ? fieldName
                    : JSPropertyKey.fromValue(virtualMachine.context, index).toPropertyString();
            virtualMachine.context
                    .throwTypeError("Cannot set properties of " + (receiver instanceof JSNull ? "null" : "undefined")
                            + (name != null ? " (setting '" + name + "')" : ""));
            virtualMachine.pendingException = virtualMachine.context.takePendingException();
            return;
        }
        JSObject target = virtualMachine.toObject(receiver);
        if (target == null) {
            return;
        }
        try {
            if (key == null) {
                key = JSPropertyKey.fromValue(virtualMachine.context, index);
            }
            // Inherited setters receive the original primitive.
            boolean success = target.setWithResult(key, value, receiver);
            if (!virtualMachine.adoptPendingException() && !success && virtualMachine.context.isStrictMode()) {
                boolean readOnly = receiver instanceof JSString && target.hasOwnProperty(key);
                virtualMachine.context.throwTypeError((readOnly ? "Cannot assign to read only" : "Cannot create")
                        + " property '" + key.toPropertyString() + (readOnly ? "' of " : "' on ")
                        + JSTypeChecking.typeof(receiver) + " '" + receiver + "'");
                virtualMachine.pendingException = virtualMachine.context.takePendingException();
            }
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
        }
    }

    /**
     * Assign a property in the ordinary way. The indexed form coerces its key after boxing the receiver. Named stores
     * already have a cached key.
     *
     * @param key
     *            the key, or null for the indexed form
     * @param fieldName
     *            the name, or null for the indexed form
     */
    public static void putProperty(VirtualMachine virtualMachine, JSValue receiver, JSPropertyKey key, String fieldName,
            JSValue index, JSValue value) {
        if (receiver instanceof JSObject object) {
            try {
                if (index instanceof JSNumber number && object instanceof JSTypedArray array
                        && (int) number.value() == number.value()) {
                    array.set((int) number.value(), value);
                } else {
                    if (key == null) {
                        key = JSPropertyKey.fromValue(virtualMachine.context, index);
                    }
                    setObjectProperty(virtualMachine, object, key, value);
                }
                virtualMachine.capturePendingExceptionFromContext(object.getContext());
            } catch (JSVirtualMachineException e) {
                virtualMachine.captureVMException(e);
            }
            return;
        }
        putPrimitiveProperty(virtualMachine, receiver, key, fieldName, index, value);
    }

    /** Consume a following GET_FIELD only on a hit. Normal dispatch handles misses and reads that can run script. */
    public static JSValue readCachedField(FunctionCaches caches, JSContext context, byte[] code, int pc,
            JSValue receiver) {
        if (pc >= code.length - OpcodeCodes.SIZE_I32 || code[pc] != OpcodeCodes.GET_FIELD) {
            return null;
        }
        JSPropertyCache cache = caches.findFieldReadCache(ByteArrayAccess.read32(code, pc + 1));
        return cache == null ? null : cache.get(context, receiver);
    }

    private static void readOffsetElement(StackFrame frame, int read, int index) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSStackValue[] stack = virtualMachine.valueStack.stack;
        int slot = frame.sp - 1;
        frame.pc = read;
        if (virtualMachine.interruptCounter > 1) {
            if (stack[slot] instanceof JSTypedArray array) {
                virtualMachine.interruptCounter--;
                JSValue element = array.getElementOrUndefined(index);
                if (element instanceof JSNumber value && tryTypedArrayStore(frame, stack, slot, value)) {
                    return;
                }
                stack[slot] = element;
                frame.pc = read + 1;
                return;
            }
            if (stack[slot] instanceof JSArray array && index >= 0) {
                JSValue element = array.getDenseElement(index);
                if (element != null) {
                    virtualMachine.interruptCounter--;
                    stack[slot] = element;
                    frame.pc = read + 1;
                    return;
                }
            }
            if (stack[slot] instanceof JSObject receiver) {
                virtualMachine.interruptCounter--;
                virtualMachine.valueStack.stackTop = slot;
                getObjectElement(frame, Opcode.GET_ARRAY_EL, slot, receiver, JSNumber.of(index));
                return;
            }
        }
        // Keep the receiver and computed key for a due poll or a primitive receiver.
        stack[frame.sp++] = JSNumber.of(index);
    }

    static void setObjectProperty(VirtualMachine virtualMachine, JSObject target, JSPropertyKey key, JSValue value) {
        if (target instanceof JSProxy proxy) {
            proxy.proxySet(virtualMachine.context, key, value);
        } else {
            target.set(key, value);
        }
    }

    /** Keep sums and products unboxed. Reuse the element or the final bitwise result when it is already boxed. */
    private static boolean storeNumericExpression(StackFrame frame, JSTypedArray target, int index, int slot,
            JSNumber element) {
        byte[] code = frame.instructions;
        int pc = frame.pc + 1;
        int end = pc + Math.min(code.length - pc, MAX_STORE_EXPRESSION_BYTES);
        JSNumber boxed = element;
        double result = element.value();
        while (pc < end && code[pc] != Opcode.PUT_ARRAY_EL.getCode()) {
            int load = code[pc] & 0xFF;
            int operator = pc + (load == OpcodeCodes.GET_LOC ? OpcodeCodes.SIZE_U16 : OpcodeCodes.SIZE_I32);
            if (operator >= end) {
                return false;
            }
            double right;
            if (load == OpcodeCodes.PUSH_I32) {
                right = frame.bytecode.readI32(pc + 1);
            } else {
                JSNumber operand = numericOperand(frame, load, pc + 1);
                if (operand == null) {
                    return false;
                }
                right = operand.value();
            }
            int opcode = code[operator] & 0xFF;
            boxed = null;
            if (opcode == OpcodeCodes.ADD) {
                result += right;
            } else if (opcode == OpcodeCodes.SUB) {
                result -= right;
            } else if (opcode == OpcodeCodes.MUL) {
                result *= right;
            } else {
                boxed = Interpreter.binaryNumber(opcode, result, right);
                if (boxed == null) {
                    return false;
                }
                result = boxed.value();
            }
            pc = operator + 1;
        }
        if (pc >= end) {
            return false;
        }
        JSNumber assigned = boxed != null ? boxed : JSNumber.of(result);
        frame.virtualMachine.interruptCounter--;
        target.set(index, assigned);
        JSStackValue[] stack = frame.stack();
        stack[slot - 2] = assigned;
        stack[slot - 1] = null;
        stack[slot] = null;
        stack[slot + 1] = null;
        frame.finishOpcode(pc + 1, slot - 1);
        return true;
    }

    /**
     * Read base[local & mask].field from the compact local load. Check the full instruction sequence because GET_LOC8
     * is also valid on its own. Reserve the intermediate stack space and leave due polls to the original handlers.
     */
    static boolean tryIndexedField(StackFrame frame, int pc, JSNumber local) {
        byte[] code = frame.instructions;
        int and = pc + OpcodeCodes.SIZE_I32;
        int fieldPc = and + 2;
        int sp = frame.sp;
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSStackValue[] stack = virtualMachine.valueStack.stack;
        if (pc > code.length - (OpcodeCodes.SIZE_I32 * 2 + 2) || code[pc] != OpcodeCodes.PUSH_I32
                || (code[and] & 0xFF) != OpcodeCodes.AND || code[and + 1] != OpcodeCodes.GET_ARRAY_EL
                || code[fieldPc] != OpcodeCodes.GET_FIELD || sp <= frame.frameStackBase || sp > stack.length - 2
                || virtualMachine.interruptCounter <= 2 || !(stack[sp - 1] instanceof JSArray array)) {
            return false;
        }
        int index = JSTypeConversions.toInt32(local.value()) & ByteArrayAccess.read32(code, pc + 1);
        JSValue element = index >= 0 ? array.getDenseElement(index) : null;
        if (element == null) {
            return false;
        }
        int atom = ByteArrayAccess.read32(code, fieldPc + 1);
        if (atom < 0 || atom >= frame.bytecode.getAtoms().length) {
            return false;
        }
        // GET_LOC8 has already polled. Charge GET_ARRAY_EL and look up the field once, as in Interpreter.cachedField.
        virtualMachine.interruptCounter--;
        JSPropertyCache cache = frame.caches.getFieldReadCache(atom);
        JSValue field = cache.get(virtualMachine.context, element);
        if (field == null) {
            field = cache.recordGet(virtualMachine.context, element);
        }
        if (field != null) {
            finishFieldRead(frame, stack, sp, fieldPc + OpcodeCodes.SIZE_I32, field);
        } else {
            // Accessors and proxies need the GET_FIELD handler with its own PC, receiver and interrupt charge.
            stack[sp - 1] = element;
            frame.pc = fieldPc;
            virtualMachine.interruptCounter--;
            handleGetField(Opcode.GET_FIELD, frame);
        }
        return true;
    }

    /**
     * Stack: receiver value -> element for base[(value +/- offset) & mask]. PUSH_I8 is also valid on its own. Reserve
     * its temporary slot and check the whole expression before consuming either operand.
     */
    static boolean tryOffsetIndex(StackFrame frame, int operator, int offset) {
        byte[] code = frame.instructions;
        int mask = operator + 1;
        int read = mask + OpcodeCodes.SIZE_I32 + 1;
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (operator > code.length - (OpcodeCodes.SIZE_I32 + 3) || code[mask] != OpcodeCodes.PUSH_I32
                || code[read - 1] != (byte) OpcodeCodes.AND || code[read] != OpcodeCodes.GET_ARRAY_EL
                || sp < frame.frameStackBase + 2 || sp >= stack.length || !(stack[sp - 1] instanceof JSNumber number)) {
            return false;
        }
        int opcode = code[operator] & 0xFF;
        if (opcode != OpcodeCodes.ADD && opcode != OpcodeCodes.SUB) {
            return false;
        }
        // Addition can round or cross zero before the bitwise operator performs ToInt32.
        double sum = opcode == OpcodeCodes.ADD ? number.value() + offset : number.value() - offset;
        int index = JSTypeConversions.toInt32(sum) & ByteArrayAccess.read32(code, mask + 1);
        frame.sp = sp - 1;
        readOffsetElement(frame, read, index);
        return true;
    }

    /**
     * Stack: destination index source index -> assigned value. Each numeric operation between the read and the store
     * needs only the slot freed by the read. No coercion or store can run before the expression is known. Leave a due
     * interrupt to PUT_ARRAY_EL with its own PC and operands.
     */
    private static boolean tryTypedArrayStore(StackFrame frame, JSStackValue[] stack, int slot, JSNumber value) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        if (slot < frame.frameStackBase + 2 || !(stack[slot - 2] instanceof JSTypedArray target)
                || !(stack[slot - 1] instanceof JSNumber key) || (int) key.value() != key.value()
                || target.hasBigIntElements() || virtualMachine.interruptCounter <= 1
                || virtualMachine.pendingException != null || virtualMachine.context.hasPendingException()
                || target.getContext() != virtualMachine.context) {
            return false;
        }
        return storeNumericExpression(frame, target, (int) key.value(), slot, value);
    }
}
