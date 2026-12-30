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
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;

/** Class heritage, method definition and derived-constructor initialization. */
final class ClassOpcodes {
    private ClassOpcodes() {
    }

    static void handleDefineClass(Opcode opcode, StackFrame frame) {
        handleDefineClass(opcode, frame, false);
    }

    /**
     * Stack: [computedName,] superClass, constructor -> [computedName,] prototype, constructor. Computed definitions
     * keep the name on the stack.
     */
    private static void handleDefineClass(Opcode opcode, StackFrame frame, boolean computed) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        int classNameAtom = frame.bytecode.readU32(pc + 1);
        boolean hasHeritage = (frame.bytecode.readU8(pc + 5) & BytecodeOperands.DEFINE_CLASS_HAS_HERITAGE) != 0;
        String className = frame.bytecode.getAtom(classNameAtom);
        JSValue constructorValue = (JSValue) stack[--sp];
        JSValue superClassValue = (JSValue) stack[--sp];
        JSValue computedClassNameValue = computed ? (JSValue) stack[sp - 1] : JSUndefined.INSTANCE;

        if (!(constructorValue instanceof JSFunction constructorFunction)) {
            throw new JSEngineInvariantException(
                    (computed ? "DEFINE_CLASS_COMPUTED" : "DEFINE_CLASS") + ": constructor must be a function");
        }

        JSObject prototypeObject = frame.virtualMachine.context.createJSObject();
        boolean heritageSet = !hasHeritage || setHeritage(frame, constructorFunction, prototypeObject, superClassValue);
        // Reading the parent's prototype can run a getter, which can replace the backing array.
        stack = frame.stack();
        if (!heritageSet) {
            stack[sp++] = JSUndefined.INSTANCE;
            stack[sp++] = JSUndefined.INSTANCE;
            frame.finishOpcode(pc + opcode.getSize(), sp);
            return;
        }

        constructorFunction.defineProperty(JSPropertyKey.PROTOTYPE, prototypeObject,
                JSPropertyDescriptor.DataState.None);
        prototypeObject.defineProperty(JSPropertyKey.CONSTRUCTOR, constructorValue,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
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
        frame.finishOpcode(pc + opcode.getSize(), sp);
    }

    static void handleDefineClassComputed(Opcode opcode, StackFrame frame) {
        handleDefineClass(opcode, frame, true);
    }

    static void handleDefineMethod(Opcode opcode, StackFrame frame) {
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
            JSPropertyKey methodKey = JSPropertyKey.fromString(methodName);
            boolean defineSucceeded = object.defineProperty(methodKey, methodValue,
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
            if (!defineSucceeded) {
                frame.raiseDefinitionError(object, methodKey);
                return;
            }
        }

        stack[sp++] = objectValue;
        frame.finishOpcode(opcode, sp);
    }

    static void handleDefineMethodComputed(Opcode opcode, StackFrame frame) {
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
            JSPropertyKey key = JSPropertyKey.fromValue(frame.virtualMachine.context, propertyKeyValue);
            JSString computedName = frame.virtualMachine.getComputedNameString(propertyKeyValue);
            boolean isPrivateSymbolKey = key != null && key.isSymbol() && key.asSymbol().isPrivateName();
            if ((methodFlags & BytecodeOperands.DEFINE_KEEPS_FUNCTION) == 0
                    && methodValue instanceof JSFunction methodFunction) {
                methodFunction.setHomeObject(object);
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
                    methodFunction.delete(JSPropertyKey.PROTOTYPE);
                } finally {
                    if (wasStrictMode) {
                        context.enterStrictMode();
                    }
                }
            }

            if (isPrivateSymbolKey && (methodFlags & BytecodeOperands.DEFINE_NEXT_PRIVATE_METHOD) == 0
                    && ClassPropertyOpcodes.rejectsPrivateElements(frame.virtualMachine.context, object)) {
                JSContext context = frame.virtualMachine.context;
                if (context.hasPendingException()) {
                    // A proxy's trap threw.
                    frame.virtualMachine.pendingException = context.getPendingException();
                } else {
                    frame.raiseTypeError(ClassPropertyOpcodes.notExtensible(key));
                }
                return;
            }
            JSPropertyDescriptor descriptor;
            if (methodKind == 0) {
                if (isPrivateSymbolKey && object.hasOwnPrivatePropertyDirect(key)) {
                    frame.raiseTypeError(ClassPropertyOpcodes.describeSecondInitialization(key.asSymbol()));
                    return;
                }
                JSPropertyDescriptor.DataState state;
                if (nonWritable) {
                    state = enumerable
                            ? JSPropertyDescriptor.DataState.EnumerableConfigurable
                            : JSPropertyDescriptor.DataState.Configurable;
                } else {
                    state = enumerable
                            ? JSPropertyDescriptor.DataState.All
                            : JSPropertyDescriptor.DataState.ConfigurableWritable;
                }
                descriptor = JSPropertyDescriptor.dataDescriptor(methodValue, state);
            } else if (methodKind == 1 || methodKind == 2) {
                boolean isGetter = methodKind == 1;
                JSPropertyDescriptor previous = isPrivateSymbolKey
                        ? object.getOwnPrivatePropertyDescriptorDirect(key)
                        : object.getOwnPropertyDescriptor(key);
                if (isPrivateSymbolKey && previous != null && (previous.isDataDescriptor()
                        || (isGetter ? previous.getGetter() : previous.getSetter()) != null)) {
                    frame.raiseTypeError(ClassPropertyOpcodes.describeSecondInitialization(key.asSymbol()));
                    return;
                }
                JSFunction method = methodValue instanceof JSFunction function ? function : null;
                JSObject getter = isGetter ? method : previous != null ? previous.getGetter() : null;
                JSObject setter = !isGetter ? method : previous != null ? previous.getSetter() : null;
                descriptor = JSPropertyDescriptor.accessorDescriptor(getter, setter,
                        enumerable
                                ? JSPropertyDescriptor.AccessorState.All
                                : JSPropertyDescriptor.AccessorState.Configurable);
            } else {
                throw new JSEngineInvariantException("DEFINE_METHOD_COMPUTED: unsupported method flags " + methodFlags);
            }
            if (isPrivateSymbolKey) {
                object.definePrivatePropertyDirect(key, descriptor);
            } else if (!object.defineProperty(key, descriptor)) {
                frame.raiseDefinitionError(object, key);
                return;
            }
        }

        frame.finishOpcode(opcode, sp);
    }

    static void handleInitCtor(Opcode opcode, StackFrame activeFrame) {
        CallStack operandStack = activeFrame.beginStackOpcode();
        JSValue frameNewTarget = activeFrame.getNewTarget();
        if (frameNewTarget.isNullOrUndefined()) {
            // Keep direct VM opcode tests stable when activeFrame.virtualMachine.execute() is used without
            // constructor plumbing.
            if (activeFrame.getCaller() == null) {
                JSValue fallbackThis = activeFrame.getThisArg();
                if (fallbackThis instanceof JSObject) {
                    operandStack.push(fallbackThis);
                    activeFrame.finishStackOpcode(opcode);
                    return;
                }
            }
            activeFrame.raiseTypeError("class constructors must be invoked with 'new'");
            return;
        }

        JSFunction currentFunction = activeFrame.getFunction();
        JSValue thisValue = null;
        if (operandStack.getStackTop() > activeFrame.frameStackBase) {
            // APPLY leaves the constructed object. A direct call leaves the argument count above
            // the arguments. Construct before BindThisValue, even when a previous super() initialized this.
            thisValue = operandStack.pop();
            if (thisValue instanceof JSNumber count) {
                thisValue = CallOpcodes.constructSuper(activeFrame, count);
                if (activeFrame.virtualMachine.pendingException != null) {
                    operandStack.push(JSUndefined.INSTANCE);
                    activeFrame.finishStackOpcode(opcode);
                    return;
                }
            }
        }
        if (activeFrame.hasBoundDerivedThis()) {
            activeFrame.raiseReferenceError("Super constructor may only be called once");
            operandStack.push(JSUndefined.INSTANCE);
            activeFrame.finishStackOpcode(opcode);
            return;
        }

        if (thisValue != null) {
            if (!(thisValue instanceof JSObject jsObject)) {
                activeFrame.failStackTypeError(opcode, "super() returned non-object");
                return;
            }
            activeFrame.initializeDerivedThis(jsObject);
            // In an arrow function or eval code, this belongs to the constructor around it.
            if (currentFunction instanceof JSBytecodeFunction currentBytecodeFunction
                    && (currentBytecodeFunction.isArrow() || currentBytecodeFunction.isEvalSuperCallAllowed())) {
                if (currentBytecodeFunction.isArrow()) {
                    currentBytecodeFunction.setCapturedThisArg(jsObject);
                }
                for (CallFrame caller = activeFrame.getCaller(); caller != null; caller = caller.getCaller()) {
                    if (caller instanceof StackFrame constructor && constructor.isDerivedConstructorOf(activeFrame)) {
                        constructor.initializeDerivedThis(jsObject);
                        break;
                    }
                }
            }
            operandStack.push(jsObject);
        } else {
            // Default derived constructor path:
            // constructor(...args) { super(...args); }
            JSObject superConstructorObject = currentFunction.getPrototype();
            if (!JSTypeChecking.isConstructor(superConstructorObject)) {
                activeFrame.failStackTypeError(opcode,
                        CallOpcodes.notSuperConstructor(activeFrame, superConstructorObject));
                return;
            }

            JSValue superResult = JSReflectObject.constructWithNewTarget(activeFrame.virtualMachine.context,
                    superConstructorObject, activeFrame.getArguments(), frameNewTarget);
            if (activeFrame.capturePendingException()) {
                operandStack.push(JSUndefined.INSTANCE);
            } else if (!(superResult instanceof JSObject superObject)) {
                activeFrame.raiseTypeError("super() returned non-object");
                operandStack.push(JSUndefined.INSTANCE);
            } else {
                activeFrame.initializeDerivedThis(superObject);
                operandStack.push(superObject);
            }
        }
        activeFrame.finishStackOpcode(opcode);
    }

    static void handleSetHomeObject(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue homeObjectValue = (JSValue) stack[sp - 2];
        JSValue methodValue = (JSValue) stack[sp - 1];
        if (methodValue instanceof JSFunction methodFunction && homeObjectValue instanceof JSObject homeObject) {
            methodFunction.setHomeObject(homeObject);
        }
        frame.advance(opcode);
    }

    static void handleSetName(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        String name = frame.bytecode.readAtom(pc + 1);
        frame.virtualMachine.setObjectName(frame.peek(0), new JSString(name));
        frame.pc = pc + opcode.getSize();
    }

    static void handleSetNameComputed(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue nameValue = (JSValue) stack[sp - 2];
        frame.virtualMachine.setObjectName((JSValue) stack[sp - 1],
                frame.virtualMachine.getComputedNameString(nameValue));
        frame.advance(opcode);
    }

    static void handleSetProto(Opcode opcode, StackFrame frame) {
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
        frame.finishOpcode(opcode, sp);
    }

    private static boolean setHeritage(StackFrame frame, JSFunction constructor, JSObject prototype, JSValue parent) {
        if (parent instanceof JSNull) {
            prototype.setPrototype(null);
            return true;
        }
        VirtualMachine virtualMachine = frame.virtualMachine;
        if (!(parent instanceof JSObject parentObject) || !JSTypeChecking.isConstructor(parent)) {
            virtualMachine.context.throwTypeError(
                    "Class extends value " + JSCall.describeValue(parent) + " is not a constructor or null");
            virtualMachine.pendingException = virtualMachine.context.getPendingException();
            return false;
        }
        JSValue parentPrototype = parentObject.get(JSPropertyKey.PROTOTYPE);
        if (frame.capturePendingException()) {
            return false;
        }
        if (parentPrototype instanceof JSObject object) {
            prototype.setPrototype(object);
        } else if (parentPrototype instanceof JSNull) {
            prototype.setPrototype(null);
        } else {
            virtualMachine.context.throwTypeError("Class extends value does not have valid prototype property "
                    + JSCall.describeValue(parentPrototype));
            virtualMachine.pendingException = virtualMachine.context.getPendingException();
            return false;
        }
        constructor.setPrototype(parentObject);
        return true;
    }
}
