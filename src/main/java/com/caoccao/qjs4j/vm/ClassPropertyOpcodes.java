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
        PropertyKey key = PropertyKey.fromSymbol(symbol);
        PropertyDescriptor descriptor = object instanceof JSProxy proxy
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

    private static void definePrivateField(VirtualMachine vm, JSObject object, PropertyKey key, JSValue value) {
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
        PropertyDescriptor descriptor = PropertyDescriptor.dataDescriptor(value,
                PropertyDescriptor.DataState.ConfigurableWritable);
        if (proxy != null) {
            proxy.definePrivatePropertyDirect(key, descriptor);
        } else {
            object.defineProperty(key, descriptor);
        }
    }

    static void handleDefinePrivateField(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue value = (JSValue) stack[--sp];
        JSValue privateSymbolValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];

        VirtualMachine vm = executionContext.virtualMachine;
        if (!(objectValue instanceof JSObject object)) {
            vm.pendingException = vm.context.throwTypeError("Cannot define private field on non-object");
        } else if (privateSymbolValue instanceof JSSymbol symbol) {
            definePrivateField(vm, object, PropertyKey.fromSymbol(symbol), value);
        }
        executionContext.finishWithResult(op, sp, objectValue);
    }

    static void handleGetSuper(Opcode op, ExecutionContext executionContext) {
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue objectValue = (JSValue) stack[sp - 1];
        JSObject object = executionContext.virtualMachine.toObject(objectValue);
        if (object == null) {
            executionContext.capturePendingException();
            stack[sp - 1] = JSUndefined.INSTANCE;
        } else {
            JSObject prototypeObject = object.getPrototype();
            stack[sp - 1] = prototypeObject != null ? prototypeObject : JSNull.INSTANCE;
        }
        executionContext.advance(op);
    }

    // Stack: object [value] privateSymbol -> value.
    static void handlePrivateField(Opcode op, ExecutionContext execution) {
        boolean write = op == Opcode.PUT_PRIVATE_FIELD;
        JSStackValue[] stack = execution.stack();
        int sp = execution.sp;
        JSValue name = (JSValue) stack[--sp];
        JSValue value = write ? (JSValue) stack[--sp] : JSUndefined.INSTANCE;
        JSValue receiver = (JSValue) stack[--sp];
        execution.finishWithResult(op, sp, accessPrivateField(execution.virtualMachine, receiver, name, value, write));
    }

    static void handlePrivateIn(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue privateField = operandStack.pop();
        JSValue object = operandStack.pop();
        if (!(object instanceof JSObject jsObj)) {
            executionContext.failStackTypeError(op, "invalid 'in' operand");
            return;
        }
        boolean result = false;
        if (privateField instanceof JSSymbol symbol) {
            result = jsObj.has(PropertyKey.fromSymbol(symbol));
        }
        operandStack.push(JSBoolean.valueOf(result));
        executionContext.finishStackOpcode(op);
    }

    static void handlePrivateSymbol(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        String fieldName = executionContext.bytecode.readAtom(pc + 1);
        executionContext.push(new JSSymbol(fieldName));
        executionContext.pc = pc + op.getSize();
    }

    // Stack: receiver base key [assigned] -> value.
    static void handleSuperValue(Opcode op, ExecutionContext execution) {
        boolean write = op == Opcode.PUT_SUPER_VALUE;
        JSStackValue[] stack = execution.stack();
        int sp = execution.sp;
        JSValue result = write ? (JSValue) stack[--sp] : JSUndefined.INSTANCE;
        JSValue keyValue = (JSValue) stack[--sp];
        JSValue base = (JSValue) stack[--sp];
        JSValue receiver = (JSValue) stack[--sp];
        VirtualMachine vm = execution.virtualMachine;
        if (base instanceof JSObject object) {
            PropertyKey key = PropertyKey.fromValue(vm.context, keyValue);
            if (write) {
                putSuper(vm, object, key, receiver, result);
            } else {
                // A getter receives the original receiver, including a primitive.
                result = object.getWithReceiver(key, receiver);
                if (execution.capturePendingException()) {
                    result = JSUndefined.INSTANCE;
                }
            }
        } else {
            execution.raiseTypeError("super object expected");
        }
        execution.finishWithResult(op, sp, result);
    }

    private static void putSuper(VirtualMachine vm, JSObject object, PropertyKey key, JSValue receiverValue,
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
}
