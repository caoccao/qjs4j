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
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.core.proxy.JSProxy;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;

/** Class heritage, method definition and derived-constructor initialization. */
final class ClassOpcodes {
    private ClassOpcodes() {
    }

    static void handleDefineClass(Opcode op, StackFrame frame) {
        handleDefineClass(op, frame, false);
    }

    /**
     * Stack: [computedName,] superClass, constructor -> [computedName,] prototype, constructor. Computed definitions
     * keep the name on the stack and carry an explicit heritage flag.
     */
    private static void handleDefineClass(Opcode op, StackFrame frame, boolean computed) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        int classNameAtom = frame.bytecode.readU32(pc + 1);
        int classFlags = computed ? frame.bytecode.readU8(pc + 5) : 0;
        String className = frame.bytecode.getAtom(classNameAtom);
        JSValue constructorValue = (JSValue) stack[--sp];
        JSValue superClassValue = (JSValue) stack[--sp];
        JSValue computedClassNameValue = computed ? (JSValue) stack[sp - 1] : JSUndefined.INSTANCE;

        if (!(constructorValue instanceof JSFunction constructorFunction)) {
            throw new JSEngineInvariantException(
                    (computed ? "DEFINE_CLASS_COMPUTED" : "DEFINE_CLASS") + ": constructor must be a function");
        }

        JSObject prototypeObject = frame.virtualMachine.context.createJSObject();
        boolean hasHeritage = computed ? (classFlags & 1) != 0 : superClassValue != JSUndefined.INSTANCE;
        boolean heritageSet = !hasHeritage || setHeritage(frame, constructorFunction, prototypeObject, superClassValue);
        // Reading the parent's prototype can run a getter, which can replace the backing array.
        stack = frame.stack();
        if (!heritageSet) {
            stack[sp++] = JSUndefined.INSTANCE;
            stack[sp++] = JSUndefined.INSTANCE;
            frame.finishOpcode(pc + op.getSize(), sp);
            return;
        }

        constructorFunction.defineProperty(PropertyKey.PROTOTYPE, prototypeObject, PropertyDescriptor.DataState.None);
        prototypeObject.defineProperty(PropertyKey.CONSTRUCTOR, constructorValue,
                PropertyDescriptor.DataState.ConfigurableWritable);
        JSString constructorName = computed
                ? frame.virtualMachine.getComputedNameString(computedClassNameValue)
                : new JSString(className);
        if (computed && constructorName.value().isEmpty()) {
            constructorName = new JSString(className);
        }
        frame.virtualMachine.setObjectName(constructorValue, constructorName);

        // Set home object on constructor for super property access in constructors
        constructorFunction.setHomeObject(prototypeObject);

        if (constructorFunction instanceof JSBytecodeFunction bytecodeConstructor) {
            bytecodeConstructor.setClassConstructor(true);
            if (hasHeritage) {
                bytecodeConstructor.setDerivedConstructor(true);
            }
        }

        stack[sp++] = prototypeObject;
        stack[sp++] = constructorValue;
        frame.finishOpcode(pc + op.getSize(), sp);
    }

    static void handleDefineClassComputed(Opcode op, StackFrame frame) {
        handleDefineClass(op, frame, true);
    }

    static void handleDefineMethod(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        String methodName = frame.bytecode.readAtom(pc + 1);
        JSValue methodValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];

        if (objectValue instanceof JSObject object) {
            if (methodValue instanceof JSFunction methodFunction) {
                methodFunction.setHomeObject(object);
            }
            PropertyKey methodKey = PropertyKey.fromString(methodName);
            boolean defineSucceeded = object.defineProperty(methodKey, methodValue,
                    PropertyDescriptor.DataState.ConfigurableWritable);
            if (!defineSucceeded) {
                frame.raiseTypeError("Cannot redefine property: " + methodKey.toPropertyString());
                return;
            }
        }

        stack[sp++] = objectValue;
        frame.finishOpcode(op, sp);
    }

    static void handleDefineMethodComputed(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        int methodFlags = frame.bytecode.readU8(pc + 1);
        boolean enumerable = (methodFlags & 4) != 0;
        boolean nonWritable = (methodFlags & 8) != 0;
        int methodKind = methodFlags & 3;

        JSValue methodValue = (JSValue) stack[--sp];
        JSValue propertyValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[sp - 1];

        if (objectValue instanceof JSObject object) {
            JSValue propertyKeyValue = frame.virtualMachine.toPropertyKeyValue(propertyValue);
            PropertyKey key = PropertyKey.fromValue(frame.virtualMachine.context, propertyKeyValue);
            JSString computedName = frame.virtualMachine.getComputedNameString(propertyKeyValue);
            boolean isPrivateSymbolKey = key != null && key.isSymbol() && key.asSymbol().isPrivateName();
            boolean isProxyPrivateTarget = isPrivateSymbolKey && object instanceof JSProxy;
            if (methodValue instanceof JSFunction methodFunction) {
                JSObject homeObject = object;
                if (isPrivateSymbolKey && !(object instanceof JSFunction)) {
                    JSObject prototypeObject = object.getPrototype();
                    if (prototypeObject != null) {
                        homeObject = prototypeObject;
                    }
                }
                methodFunction.setHomeObject(homeObject);
                String namePrefix;
                if (methodKind == 1) {
                    namePrefix = "get ";
                } else if (methodKind == 2) {
                    namePrefix = "set ";
                } else {
                    namePrefix = "";
                }
                frame.virtualMachine.setObjectName(methodFunction, new JSString(namePrefix + computedName.value()));
                JSContext context = frame.virtualMachine.context;
                boolean wasStrictMode = context.isStrictMode();
                try {
                    if (wasStrictMode) {
                        context.exitStrictMode();
                    }
                    methodFunction.delete(PropertyKey.PROTOTYPE);
                } finally {
                    if (wasStrictMode) {
                        context.enterStrictMode();
                    }
                }
            }

            JSProxy privateProxy = isProxyPrivateTarget ? (JSProxy) object : null;
            PropertyDescriptor descriptor;
            if (methodKind == 0) {
                if (isPrivateSymbolKey && (privateProxy == null
                        ? object.hasOwnProperty(key)
                        : privateProxy.hasOwnPrivatePropertyDirect(key))) {
                    frame.raiseTypeError("Cannot initialize the same private elements twice on an object");
                    return;
                }
                PropertyDescriptor.DataState state;
                if (nonWritable) {
                    state = enumerable
                            ? PropertyDescriptor.DataState.EnumerableConfigurable
                            : PropertyDescriptor.DataState.Configurable;
                } else {
                    state = enumerable
                            ? PropertyDescriptor.DataState.All
                            : PropertyDescriptor.DataState.ConfigurableWritable;
                }
                descriptor = PropertyDescriptor.dataDescriptor(methodValue, state);
            } else if (methodKind == 1 || methodKind == 2) {
                boolean isGetter = methodKind == 1;
                PropertyDescriptor previous = privateProxy == null
                        ? object.getOwnPropertyDescriptor(key)
                        : privateProxy.getOwnPrivatePropertyDescriptorDirect(key);
                if (isPrivateSymbolKey && previous != null && (previous.isDataDescriptor()
                        || (isGetter ? previous.getGetter() : previous.getSetter()) != null)) {
                    frame.raiseTypeError("Cannot initialize the same private elements twice on an object");
                    return;
                }
                JSFunction method = methodValue instanceof JSFunction function ? function : null;
                JSFunction getter = isGetter ? method : previous != null ? previous.getGetter() : null;
                JSFunction setter = !isGetter ? method : previous != null ? previous.getSetter() : null;
                descriptor = PropertyDescriptor.accessorDescriptor(getter, setter,
                        enumerable
                                ? PropertyDescriptor.AccessorState.All
                                : PropertyDescriptor.AccessorState.Configurable);
            } else {
                throw new JSEngineInvariantException("DEFINE_METHOD_COMPUTED: unsupported method flags " + methodFlags);
            }
            if (privateProxy != null) {
                privateProxy.definePrivatePropertyDirect(key, descriptor);
            } else if (!object.defineProperty(key, descriptor)) {
                String keyName = key != null ? key.toPropertyString() : "property";
                frame.raiseTypeError("Cannot redefine property: " + keyName);
                return;
            }
        }

        frame.finishOpcode(op, sp);
    }

    static void handleInitCtor(Opcode op, StackFrame activeFrame) {
        CallStack operandStack = activeFrame.beginStackOpcode();
        JSValue frameNewTarget = activeFrame.virtualMachine.currentFrame.getNewTarget();
        if (frameNewTarget.isNullOrUndefined()) {
            // Keep direct VM opcode tests stable when activeFrame.virtualMachine.execute() is used without
            // constructor plumbing.
            if (activeFrame.virtualMachine.currentFrame.getCaller() == null) {
                JSValue fallbackThis = activeFrame.virtualMachine.currentFrame.getThisArg();
                if (fallbackThis instanceof JSObject) {
                    operandStack.push(fallbackThis);
                    activeFrame.finishStackOpcode(op);
                    return;
                }
            }
            activeFrame.raiseTypeError("class constructors must be invoked with 'new'");
            return;
        }

        // Per ES spec BindThisValue: if thisBindingStatus is "initialized", throw ReferenceError.
        // Arrow functions share the this-binding with the enclosing derived constructor.
        // Check if this was already initialized by a previous super() call.
        JSFunction currentFunction = activeFrame.virtualMachine.currentFrame.getFunction();
        if (hasInitializedThis(activeFrame, currentFunction)) {
            activeFrame.raiseReferenceError("Super constructor may only be called once");
            operandStack.push(JSUndefined.INSTANCE);
            activeFrame.finishStackOpcode(op);
            return;
        }

        // Explicit super(...): APPLY constructor mode left the initialized this value on stack.
        if (operandStack.getStackTop() > activeFrame.virtualMachine.currentFrame.getStackBase()) {
            JSValue thisValue = operandStack.pop();
            if (!(thisValue instanceof JSObject jsObject)) {
                activeFrame.failStackTypeError(op, "super() returned non-object");
                return;
            }
            initializeDerivedThis(activeFrame.virtualMachine.currentFrame, jsObject);
            // For arrow functions and eval inside derived constructors, update the captured this
            // and propagate the initialized this back to the enclosing constructor frame.
            if (currentFunction instanceof JSBytecodeFunction currentBf
                    && (currentBf.isArrow() || currentBf.isEvalSuperCallAllowed())) {
                if (currentBf.isArrow()) {
                    currentBf.setCapturedThisArg(jsObject);
                }
                StackFrame callerFrame = activeFrame.virtualMachine.currentFrame.getCaller();
                while (callerFrame != null) {
                    JSFunction callerFunc = callerFrame.getFunction();
                    if (callerFunc instanceof JSBytecodeFunction callerBf && callerBf.isDerivedConstructor()) {
                        initializeDerivedThis(callerFrame, jsObject);
                        break;
                    }
                    callerFrame = callerFrame.getCaller();
                }
            }
            operandStack.push(jsObject);
        } else {
            // Default derived constructor path:
            // constructor(...args) { super(...args); }
            JSObject superConstructorObject = currentFunction.getPrototype();
            if (!JSTypeChecking.isConstructor(superConstructorObject)) {
                activeFrame.failStackTypeError(op, "parent class must be constructor");
                return;
            }

            JSValue superResult;
            if (superConstructorObject instanceof JSProxy superProxy) {
                superResult = superProxy.construct(activeFrame.virtualMachine.context, activeFrame.getArguments(),
                        frameNewTarget);
            } else if (superConstructorObject instanceof JSFunction superConstructor) {
                superResult = activeFrame.virtualMachine.constructFunction(superConstructor, activeFrame.getArguments(),
                        frameNewTarget);
            } else {
                activeFrame.failStackTypeError(op, "parent class must be constructor");
                return;
            }
            if (activeFrame.capturePendingException()) {
                operandStack.push(JSUndefined.INSTANCE);
            } else if (!(superResult instanceof JSObject superObject)) {
                activeFrame.raiseTypeError("super() returned non-object");
                operandStack.push(JSUndefined.INSTANCE);
            } else {
                initializeDerivedThis(activeFrame.virtualMachine.currentFrame, superObject);
                operandStack.push(superObject);
            }
        }
        activeFrame.finishStackOpcode(op);
    }

    static void handleSetHomeObject(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue homeObjectValue = (JSValue) stack[sp - 2];
        JSValue methodValue = (JSValue) stack[sp - 1];
        if (methodValue instanceof JSFunction methodFunction && homeObjectValue instanceof JSObject homeObject) {
            methodFunction.setHomeObject(homeObject);
        }
        frame.advance(op);
    }

    static void handleSetName(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        String name = frame.bytecode.readAtom(pc + 1);
        frame.virtualMachine.setObjectName(frame.peek(0), new JSString(name));
        frame.pc = pc + op.getSize();
    }

    static void handleSetNameComputed(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue nameValue = (JSValue) stack[sp - 2];
        frame.virtualMachine.setObjectName((JSValue) stack[sp - 1],
                frame.virtualMachine.getComputedNameString(nameValue));
        frame.advance(op);
    }

    static void handleSetProto(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue prototypeValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[sp - 1];
        if (objectValue instanceof JSObject object) {
            if (prototypeValue instanceof JSObject prototypeObject) {
                object.setPrototype(prototypeObject);
            } else if (prototypeValue.isNull()) {
                object.setPrototype(null);
            }
        }
        frame.finishOpcode(op, sp);
    }

    private static boolean hasInitializedThis(StackFrame frame, JSFunction function) {
        if (frame.getThisArg() instanceof JSObject) {
            return true;
        }
        if (!(function instanceof JSBytecodeFunction arrow) || !arrow.isArrow()) {
            return false;
        }
        VarRef sharedThis = frame.getDerivedThisRef();
        return arrow.getCapturedThisArg() instanceof JSObject
                || sharedThis != null && sharedThis.get() instanceof JSObject;
    }

    private static void initializeDerivedThis(StackFrame frame, JSObject value) {
        frame.setThisArg(value);
        VarRef reference = frame.getDerivedThisRef();
        if (reference != null) {
            reference.set(value);
        }
    }

    private static boolean setHeritage(StackFrame frame, JSFunction constructor, JSObject prototype, JSValue parent) {
        if (parent instanceof JSNull) {
            prototype.setPrototype(null);
            return true;
        }
        VirtualMachine vm = frame.virtualMachine;
        if (!(parent instanceof JSObject parentObject) || !JSTypeChecking.isConstructor(parent)) {
            vm.context.throwTypeError("parent class must be constructor");
            vm.pendingException = vm.context.getPendingException();
            return false;
        }
        JSValue parentPrototype = parentObject.get(PropertyKey.PROTOTYPE);
        if (frame.capturePendingException()) {
            return false;
        }
        if (parentPrototype instanceof JSObject object) {
            prototype.setPrototype(object);
        } else if (parentPrototype instanceof JSNull) {
            prototype.setPrototype(null);
        } else {
            vm.context.throwTypeError("parent class prototype is not an object or null");
            vm.pendingException = vm.context.getPendingException();
            return false;
        }
        constructor.setPrototype(parentObject);
        return true;
    }
}
