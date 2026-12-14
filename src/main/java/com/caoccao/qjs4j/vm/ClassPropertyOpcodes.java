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
import com.caoccao.qjs4j.core.value.JSStackValue;

/** Class property bytecodes for private brands and super receivers. */
final class ClassPropertyOpcodes {
    private ClassPropertyOpcodes() {
    }

    private static JSValue accessPrivateField(VirtualMachine vm, JSValue receiver, JSValue privateName, JSValue value,
            boolean write) {
        if (!(privateName instanceof JSSymbol symbol)) {
            return value;
        }
        JSObject object = receiver instanceof JSObject obj ? obj : vm.toObject(receiver);
        if (object == null) {
            vm.pendingException = vm.context.throwTypeError(write
                    ? "Cannot write private member to a non-object"
                    : "Cannot read private member from a non-object");
            return value;
        }
        JSValue result = JSObject.PROPERTY_LAYOUT.accessPrivateField(object, symbol, write ? value : null);
        if (result != null) {
            return result;
        }
        JSPropertyKey key = JSPropertyKey.fromSymbol(symbol);
        JSPropertyDescriptor descriptor = object instanceof JSProxy proxy
                ? proxy.getOwnPrivatePropertyDescriptorDirect(key)
                : object.getOwnPropertyDescriptor(key);
        if (descriptor != null) {
            if (descriptor.isAccessorDescriptor()) {
                JSFunction accessor = write ? descriptor.getSetter() : descriptor.getGetter();
                if (accessor != null) {
                    if (!write) {
                        return accessor.call(vm.context, object);
                    }
                    accessor.call(vm.context, object, vm.singleArg(value));
                    return value;
                }
            } else if (!write) {
                return descriptor.getValue();
            } else if (descriptor.isWritable()) {
                object.setPrivatePropertyDirect(key, value);
                return value;
            }
        }
        vm.pendingException = vm.context.throwTypeError(
                (write ? "Cannot write private member " : "Cannot read private member ") + symbol.getDescription()
                        + (write ? " to" : " from") + " an object whose class did not declare it");
        return value;
    }

    private static void definePrivateField(VirtualMachine vm, JSObject object, JSPropertyKey key, JSValue value) {
        if (!object.isExtensible()) {
            vm.pendingException = vm.context.throwTypeError("Cannot define private field on a non-extensible object");
            return;
        }
        JSProxy proxy = object instanceof JSProxy p ? p : null;
        if (proxy != null ? proxy.hasOwnPrivatePropertyDirect(key) : object.hasOwnProperty(key)) {
            vm.pendingException = vm.context
                    .throwTypeError("Cannot initialize the same private elements twice on an object");
            return;
        }
        JSPropertyDescriptor descriptor = JSPropertyDescriptor.dataDescriptor(value,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        if (proxy != null) {
            proxy.definePrivatePropertyDirect(key, descriptor);
        } else {
            object.defineProperty(key, descriptor);
        }
    }

    static void handleDefinePrivateField(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue value = (JSValue) stack[--sp];
        JSValue privateSymbolValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];

        VirtualMachine vm = frame.virtualMachine;
        if (!(objectValue instanceof JSObject object)) {
            vm.pendingException = vm.context.throwTypeError("Cannot define private field on non-object");
        } else if (privateSymbolValue instanceof JSSymbol symbol) {
            definePrivateField(vm, object, JSPropertyKey.fromSymbol(symbol), value);
        }
        frame.finishWithResult(op, sp, objectValue);
    }

    static void handleGetSuper(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue objectValue = (JSValue) stack[sp - 1];
        JSObject object = frame.virtualMachine.toObject(objectValue);
        if (object == null) {
            frame.capturePendingException();
            stack[sp - 1] = JSUndefined.INSTANCE;
        } else {
            JSObject prototypeObject = object.getPrototype();
            stack[sp - 1] = prototypeObject != null ? prototypeObject : JSNull.INSTANCE;
        }
        frame.advance(op);
    }

    // Stack: object [value] privateSymbol -> value.
    static void handlePrivateField(Opcode op, StackFrame frame) {
        boolean write = op == Opcode.PUT_PRIVATE_FIELD;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue name = (JSValue) stack[--sp];
        JSValue value = write ? (JSValue) stack[--sp] : JSUndefined.INSTANCE;
        JSValue receiver = (JSValue) stack[--sp];
        frame.finishWithResult(op, sp, accessPrivateField(frame.virtualMachine, receiver, name, value, write));
    }

    static void handlePrivateIn(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue privateField = operandStack.pop();
        JSValue object = operandStack.pop();
        if (!(object instanceof JSObject jsObj)) {
            frame.failStackTypeError(op,
                    "Cannot use 'in' operator to search for '" + (privateField instanceof JSSymbol symbol
                            ? symbol.getDescription()
                            : JSCall.describeValue(privateField)) + "' in " + JSCall.describeValue(object));
            return;
        }
        boolean result = false;
        if (privateField instanceof JSSymbol symbol) {
            result = jsObj.has(JSPropertyKey.fromSymbol(symbol));
        }
        operandStack.push(JSBoolean.valueOf(result));
        frame.finishStackOpcode(op);
    }

    static void handlePrivateSymbol(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        String fieldName = frame.bytecode.readAtom(pc + 1);
        frame.push(JSSymbol.privateName(fieldName));
        frame.pc = pc + op.getSize();
    }

    // Stack: receiver base key [assigned] -> value.
    static void handleSuperValue(Opcode op, StackFrame frame) {
        boolean write = op == Opcode.PUT_SUPER_VALUE;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue result = write ? (JSValue) stack[--sp] : JSUndefined.INSTANCE;
        JSValue keyValue = (JSValue) stack[--sp];
        JSValue base = (JSValue) stack[--sp];
        JSValue receiver = (JSValue) stack[--sp];
        VirtualMachine vm = frame.virtualMachine;
        if (base instanceof JSObject object) {
            JSPropertyKey key = JSPropertyKey.fromValue(vm.context, keyValue);
            if (write) {
                putSuper(vm, object, key, receiver, result);
            } else {
                // A getter receives the original receiver, including a primitive.
                result = object.getWithReceiver(key, receiver);
                if (frame.capturePendingException()) {
                    result = JSUndefined.INSTANCE;
                }
            }
        } else {
            frame.raiseTypeError("super object expected");
        }
        frame.finishWithResult(op, sp, result);
    }

    private static void putSuper(VirtualMachine vm, JSObject object, JSPropertyKey key, JSValue receiverValue,
            JSValue value) {
        JSObject receiver = receiverValue instanceof JSObject target ? target : vm.toObject(receiverValue);
        if (receiver == null) {
            PropertyOpcodes.setObjectProperty(vm, object, key, value);
        } else if (object instanceof JSProxy proxy) {
            proxy.proxySet(vm.context, key, value, receiver);
        } else {
            object.setWithReceiverAndException(key, value, receiver);
        }
        vm.capturePendingExceptionFromContext(object.getContext());
    }

    /**
     * Stack: receiver [value] -> value. Consume the following private read or write with its name constant. Only an own
     * data field can complete here. Preserve the normal push for stack growth, accessors and errors.
     */
    static boolean tryPrivateField(StackFrame frame, JSSymbol name, int index, int nextPc) {
        if (nextPc >= frame.instructions.length) {
            return false;
        }
        int op = frame.instructions[nextPc] & 0xFF;
        boolean write = op == Opcode.PUT_PRIVATE_FIELD.getCode();
        if (!write && op != Opcode.GET_PRIVATE_FIELD.getCode()) {
            return false;
        }
        JSStackValue[] stack = frame.stack();
        int slot = frame.sp - (write ? 2 : 1);
        if (frame.sp >= stack.length || slot < frame.frameStackBase || !(stack[slot] instanceof JSObject receiver)) {
            return false;
        }
        JSValue result = JSObject.PROPERTY_LAYOUT.accessPrivateField(receiver, name,
                write ? (JSValue) stack[slot + 1] : null);
        if (result == null) {
            return false;
        }
        // The name would have overwritten a dropped operand, which must not remain reachable.
        stack[frame.sp] = null;
        if (!write && slot > frame.frameStackBase && stack[slot - 1] == receiver
                && tryPrivateUpdate(frame, receiver, name, index, result, nextPc + 1)) {
            return true;
        }
        stack[slot] = result;
        frame.finishOpcode(nextPc + 1, slot + 1);
        return true;
    }

    /**
     * A prefix update keeps a second copy of the receiver below the field value. Consume INC or DEC and the assignment
     * only if it uses the same name constant. Both name pushes use the same available stack slot.
     */
    private static boolean tryPrivateUpdate(StackFrame frame, JSObject receiver, JSSymbol name, int index,
            JSValue value, int pc) {
        byte[] code = frame.instructions;
        int put = pc + 1 + OpcodeCodes.SIZE_I32;
        if (put >= code.length || code[pc + 1] != OpcodeCodes.PUSH_CONST
                || code[put] != Opcode.PUT_PRIVATE_FIELD.getCode() || frame.bytecode.readU32(pc + 2) != index) {
            return false;
        }
        int op = code[pc] & 0xFF;
        if ((op != OpcodeCodes.INC && op != OpcodeCodes.DEC)
                || !(value instanceof JSNumber || value instanceof JSBigInt)) {
            return false;
        }
        JSValue next = frame.virtualMachine.incrementNumericValue(value, op == OpcodeCodes.INC ? 1 : -1);
        if (JSObject.PROPERTY_LAYOUT.accessPrivateField(receiver, name, next) == null) {
            return false;
        }
        JSStackValue[] stack = frame.stack();
        stack[frame.sp - 2] = next;
        stack[frame.sp - 1] = null;
        frame.finishOpcode(put + 1, frame.sp - 1);
        return true;
    }
}
