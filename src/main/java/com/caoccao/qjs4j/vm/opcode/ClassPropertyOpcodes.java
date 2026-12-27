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
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.core.value.PrivateMethodOwner;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

/** Class property bytecodes for private brands and super receivers. */
final class ClassPropertyOpcodes {
    /** INC or DEC, PUSH_CONST, PUT_PRIVATE_FIELD. */
    private static final int UPDATE_BYTES = 1 + OpcodeCodes.SIZE_I32 + 1;

    private ClassPropertyOpcodes() {
    }

    private static JSValue accessPrivateField(VirtualMachine vm, JSValue receiver, JSValue privateName, JSValue value,
            boolean write) {
        if (!(privateName instanceof JSSymbol symbol)) {
            return value;
        }
        JSObject object = receiver instanceof JSObject obj ? obj : vm.toObject(receiver);
        if (object == null) {
            vm.pendingException = vm.context.throwTypeError(describeMissingElement(receiver, symbol, write));
            return value;
        }
        JSValue result = JSObject.PROPERTY_LAYOUT.accessPrivateField(object, symbol, write ? value : null);
        if (result != null) {
            return result;
        }
        JSPropertyKey key = JSPropertyKey.fromSymbol(symbol);
        JSPropertyDescriptor descriptor = object.getOwnPrivatePropertyDescriptorDirect(key);
        if (descriptor == null) {
            vm.pendingException = vm.context.throwTypeError(describeMissingElement(object, symbol, write));
        } else {
            if (descriptor.isAccessorDescriptor()) {
                // The functions of a private accessor are methods of the class.
                JSFunction accessor = (JSFunction) (write ? descriptor.getSetter() : descriptor.getGetter());
                if (accessor != null) {
                    if (!write) {
                        return accessor.call(vm.context, object);
                    }
                    accessor.call(vm.context, object, vm.singleArg(value));
                    return value;
                }
                vm.pendingException = vm.context.throwTypeError(
                        "'" + symbol.getDescription() + "' was defined without a " + (write ? "setter" : "getter"));
            } else if (!write) {
                return descriptor.getValue();
            } else if (descriptor.isWritable()) {
                object.setPrivatePropertyDirect(key, value);
            } else {
                vm.pendingException = vm.context
                        .throwTypeError("Private method '" + symbol.getDescription() + "' is not writable");
            }
        }
        return value;
    }

    private static void definePrivateField(VirtualMachine vm, JSObject object, JSPropertyKey key, JSValue value) {
        if (rejectsPrivateElements(vm.context, object)) {
            // A proxy's trap can throw an exception of its own.
            vm.pendingException = vm.context.hasPendingException()
                    ? vm.context.getPendingException()
                    : vm.context.throwTypeError(notExtensible(key));
            return;
        }
        if (object.hasOwnPrivatePropertyDirect(key)) {
            vm.pendingException = vm.context.throwTypeError(
                    "Cannot initialize " + key.asSymbol().getDescription() + " twice on the same object");
            return;
        }
        object.definePrivatePropertyDirect(key,
                JSPropertyDescriptor.dataDescriptor(value, JSPropertyDescriptor.DataState.ConfigurableWritable));
    }

    /** The message for a value that does not have a private element. */
    private static String describeMissingElement(JSValue receiver, JSSymbol symbol, boolean write) {
        PrivateMethodOwner owner = symbol.getPrivateMethodOwner();
        if (owner != null && owner.isStatic()) {
            return "Receiver must be class " + owner.className();
        }
        if (receiver.isNullOrUndefined()) {
            return write && owner == null
                    ? "Cannot set properties of " + receiver + " (setting '" + symbol.getDescription() + "')"
                    : "Cannot read properties of " + receiver + " (reading '" + describePrivateName(symbol) + "')";
        }
        if (owner != null) {
            return "Receiver must be an instance of class " + owner.className();
        }
        return (write ? "Cannot write private member " : "Cannot read private member ") + symbol.getDescription()
                + (write ? " to" : " from") + " an object whose class did not declare it";
    }

    /**
     * What V8 looks for in an object: the private field or static method itself, or any instance method of the class.
     */
    private static String describePrivateName(JSSymbol symbol) {
        PrivateMethodOwner owner = symbol.getPrivateMethodOwner();
        return owner == null || owner.isStatic() ? symbol.getDescription() : owner.className();
    }

    /** The message for an object that gets the private methods of a class again. */
    static String describeSecondInitialization(JSSymbol symbol) {
        PrivateMethodOwner owner = symbol.getPrivateMethodOwner();
        return "Cannot initialize private methods of class " + (owner == null ? "anonymous" : owner.className())
                + " twice on the same object";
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

    // Stack: object privateSymbol -> value.
    static void handleGetPrivateField(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue name = (JSValue) stack[--sp];
        JSValue receiver = (JSValue) stack[--sp];
        frame.finishWithResult(op, sp,
                accessPrivateField(frame.virtualMachine, receiver, name, JSUndefined.INSTANCE, false));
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

    // Stack: receiver base key -> value.
    static void handleGetSuperValue(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue result = JSUndefined.INSTANCE;
        JSValue keyValue = (JSValue) stack[--sp];
        JSValue base = (JSValue) stack[--sp];
        JSValue receiver = (JSValue) stack[--sp];
        VirtualMachine vm = frame.virtualMachine;
        if (base instanceof JSObject object) {
            JSPropertyKey key = JSPropertyKey.fromValue(vm.context, keyValue);
            // A getter receives the original receiver, including a primitive.
            result = object.getWithReceiver(key, receiver);
            if (frame.capturePendingException()) {
                result = JSUndefined.INSTANCE;
            }
        } else {
            frame.raiseTypeError("super object expected");
        }
        frame.finishWithResult(op, sp, result);
    }

    /** Stack: object privateSymbol -> boolean. Only the object itself counts: no prototype and no proxy trap. */
    static void handlePrivateIn(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue privateField = operandStack.pop();
        JSValue object = operandStack.pop();
        if (!(object instanceof JSObject jsObj)) {
            frame.failStackTypeError(op,
                    "Cannot use 'in' operator to search for '" + (privateField instanceof JSSymbol symbol
                            ? describePrivateName(symbol)
                            : JSCall.describeValue(privateField)) + "' in " + JSCall.describeValue(object));
            return;
        }
        boolean result = false;
        if (privateField instanceof JSSymbol symbol) {
            result = jsObj.hasOwnPrivatePropertyDirect(JSPropertyKey.fromSymbol(symbol));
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

    // Stack: object value privateSymbol -> value.
    static void handlePutPrivateField(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue name = (JSValue) stack[--sp];
        JSValue value = (JSValue) stack[--sp];
        JSValue receiver = (JSValue) stack[--sp];
        frame.finishWithResult(op, sp, accessPrivateField(frame.virtualMachine, receiver, name, value, true));
    }

    // Stack: receiver base key assigned -> assigned.
    static void handlePutSuperValue(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue result = (JSValue) stack[--sp];
        JSValue keyValue = (JSValue) stack[--sp];
        JSValue base = (JSValue) stack[--sp];
        JSValue receiver = (JSValue) stack[--sp];
        VirtualMachine vm = frame.virtualMachine;
        if (base instanceof JSObject object) {
            JSPropertyKey key = JSPropertyKey.fromValue(vm.context, keyValue);
            putSuper(vm, object, key, receiver, result);
        } else {
            frame.raiseTypeError("super object expected");
        }
        frame.finishWithResult(op, sp, result);
    }

    /** The message for a private element that an object {@linkplain #rejectsPrivateElements rejects}. */
    static String notExtensible(JSPropertyKey key) {
        return "Cannot define property " + key.asSymbol().getDescription() + ", object is not extensible";
    }

    /** Only a terminal read or a terminal update of the same private data property can complete here. */
    private static JSValue privateExpression(VirtualMachine vm, JSBytecodeFunction function, JSObject receiver,
            boolean update) {
        Bytecode body = function.getBytecode();
        byte[] code = body.getInstructions();
        int push = update ? 2 : 1;
        int get = push + OpcodeCodes.SIZE_I32;
        int end = get + 1 + (update ? UPDATE_BYTES : 0);
        boolean discard = update && code.length == end + 2 && code[end] == OpcodeCodes.DROP
                && code[end + 1] == OpcodeCodes.RETURN_UNDEF;
        if (!discard && (code.length != end + 1 || code[end] != OpcodeCodes.RETURN)) {
            return null;
        }
        if (code[push] != OpcodeCodes.PUSH_CONST || code[get] != Opcode.GET_PRIVATE_FIELD.getCode()) {
            return null;
        }
        int index = body.readU32(push + 1);
        JSValue[] constants = body.getConstants();
        if (index < 0 || index >= constants.length || !(constants[index] instanceof JSSymbol name)) {
            return null;
        }
        // A fresh activation has only the callee's private bindings, never the caller's class definition.
        JSSymbol mapped = function.getClassPrivateSymbolRemap().get(name);
        if (mapped != null) {
            name = mapped;
        }
        JSValue value = JSObject.PROPERTY_LAYOUT.accessPrivateField(receiver, name, null);
        if (update) {
            value = tryPrivateUpdate(vm, body, receiver, name, index, value, get + 1);
        }
        return discard && value != null ? JSUndefined.INSTANCE : value;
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
     * Whether an object gets no private elements because it is not extensible, which is only so with
     * {@link JSRuntimeOptions#setNonExtensibleAppliesToPrivate(boolean)}. A proxy answers through its
     * {@code isExtensible} trap, whose exception is pending then.
     */
    static boolean rejectsPrivateElements(JSContext context, JSObject object) {
        return context.getRuntime().getOptions().isNonExtensibleAppliesToPrivate()
                && (!object.isExtensible() || context.hasPendingException());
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
        if (!write && slot > frame.frameStackBase && stack[slot - 1] == receiver) {
            JSValue next = tryPrivateUpdate(frame.virtualMachine, frame.bytecode, receiver, name, index, result,
                    nextPc + 1);
            if (next != null) {
                stack[slot - 1] = next;
                stack[slot] = null;
                frame.finishOpcode(nextPc + 1 + UPDATE_BYTES, slot);
                return true;
            }
        }
        stack[slot] = result;
        frame.finishOpcode(nextPc + 1, slot + 1);
        return true;
    }

    /**
     * A directly callable method can return this.#x or update it with a prefix operator without entering a frame.
     * Stack: function receiver args -> result. The ordinary call owns stack growth, interrupts and any operation that
     * can run user code. Validate the completion before committing a write so a miss can restart the call.
     */
    static JSValue tryPrivateMethod(StackFrame caller, JSBytecodeFunction function, JSObject receiver, int base) {
        byte[] code = function.getBytecode().getInstructions();
        if (code.length < 2 || code[0] != OpcodeCodes.PUSH_THIS) {
            return null;
        }
        boolean update = code[1] == OpcodeCodes.DUP;
        VirtualMachine vm = caller.virtualMachine;
        // Entry plus the PUSH_CONST handler. A prefix update also needs a third slot for the name.
        int charge = 2 + code.length / Interpreter.CODE_BYTES_PER_COUNT;
        if (vm.interruptCounter <= charge || caller.getFrameDepth() >= vm.context.getMaxCallDepth()
                || (update && base > caller.stack().length - 3) || function.isArrow() || function.isDerivedConstructor()
                || function.getCapturedDerivedThisRef() != null || function.getSelfLocalIndex() >= 0
                || vm.pendingException != null || vm.context.hasPendingException()) {
            return null;
        }
        JSValue value = privateExpression(vm, function, receiver, update);
        if (value == null) {
            return null;
        }
        if (update) {
            // The name push would have overwritten a dropped operand above a zero-argument call.
            caller.stack()[base + 2] = null;
        }
        vm.interruptCounter -= charge;
        vm.lastConstructorThisArg = receiver;
        return value;
    }

    /** Both name pushes in a prefix update must use the same constant. A miss leaves the field untouched. */
    private static JSValue tryPrivateUpdate(VirtualMachine vm, Bytecode body, JSObject receiver, JSSymbol name,
            int index, JSValue value, int pc) {
        byte[] code = body.getInstructions();
        int put = pc + UPDATE_BYTES - 1;
        if (put >= code.length || code[pc + 1] != OpcodeCodes.PUSH_CONST
                || code[put] != Opcode.PUT_PRIVATE_FIELD.getCode() || body.readU32(pc + 2) != index) {
            return null;
        }
        int op = code[pc] & 0xFF;
        if ((op != OpcodeCodes.INC && op != OpcodeCodes.DEC)
                || !(value instanceof JSNumber || value instanceof JSBigInt)) {
            return null;
        }
        JSValue next = vm.incrementNumericValue(value, op == OpcodeCodes.INC ? 1 : -1);
        return JSObject.PROPERTY_LAYOUT.accessPrivateField(receiver, name, next);
    }
}
