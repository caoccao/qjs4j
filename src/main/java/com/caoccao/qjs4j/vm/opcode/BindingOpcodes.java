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
import com.caoccao.qjs4j.core.eval.JSEvalEnvironment;
import com.caoccao.qjs4j.core.eval.JSEvalBinding;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

/** Bytecode access to frame locals, arguments, captured variables, and named bindings. */
final class BindingOpcodes {
    /**
     * The base of a reference to a variable that is looked up by name again when it is read or assigned. The global
     * object would not do: in {@code with (globalThis)} the reference is to its property. No reference to a property
     * has a null base.
     */
    private static final JSValue VARIABLE = JSNull.INSTANCE;

    private BindingOpcodes() {
    }

    private static void assignGlobalLexicalBinding(StackFrame frame, String name, JSValue value, boolean initialize) {
        JSContext context = frame.virtualMachine.context;
        if (!context.isGlobalLexicalBindingInitialized(name)) {
            if (initialize) {
                context.writeGlobalLexicalBinding(name, value);
                return;
            }
            uninitializedReference(frame.virtualMachine, name);
        } else if (context.hasGlobalConstDeclaration(name)) {
            frame.virtualMachine.pendingException = context.throwTypeError("Assignment to constant variable.");
        } else {
            context.writeGlobalLexicalBinding(name, value);
        }
    }

    /**
     * Assign the variable of a name, in the order in which {@link #readVariable} looks for it.
     *
     * @param initialize
     *            whether this gives a global lexical binding its first value, rather than failing while it has none
     */
    private static void assignVariable(StackFrame frame, String variableName, JSPropertyKey variableKey, JSValue value,
            boolean initialize) {
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(frame, variableName);
        if (dynamicBindingFrame != null) {
            dynamicBindingFrame.setDynamicVarBinding(variableName, value);
            return;
        }
        JSContext context = frame.virtualMachine.context;
        JSEvalBinding evalBinding = findEvalBinding(frame, variableName);
        if (evalBinding != null) {
            evalBinding.set(context, value);
            frame.capturePendingException();
            return;
        }
        if (context.lookupGlobalLexicalBinding(variableName) != null) {
            assignGlobalLexicalBinding(frame, variableName, value, initialize);
            return;
        }
        JSObject globalObject = context.getGlobalObject();
        if (context.consumeGlobalFunctionBindingInitialization(variableName)) {
            JSPropertyDescriptor functionDescriptor = new JSPropertyDescriptor();
            functionDescriptor.setValue(value);
            JSPropertyDescriptor existingDescriptor = globalObject.getOwnPropertyDescriptor(variableKey);
            if (existingDescriptor == null || existingDescriptor.isConfigurable()) {
                functionDescriptor.setWritable(true);
                functionDescriptor.setEnumerable(true);
                functionDescriptor.setConfigurable(context.isActiveGlobalFunctionBindingConfigurable());
            }
            globalObject.defineProperty(variableKey, functionDescriptor);
            frame.capturePendingException();
            return;
        }
        if (context.isStrictMode() && !globalObject.has(variableKey)) {
            // The prototype chain of the global object can have a proxy, whose trap can throw instead of answering.
            if (!frame.capturePendingException()) {
                frame.virtualMachine.pendingException = context.throwReferenceError(variableName + " is not defined");
            }
            return;
        }
        globalObject.set(variableKey, value);
        frame.capturePendingException();
    }

    private static StackFrame findDynamicVarBindingFrame(StackFrame currentFrame, String variableName) {
        if (currentFrame.hasDynamicVarBinding(variableName)) {
            return currentFrame;
        }
        // A frame's dynamic var bindings are the vars eval code declared in its function, which only code inside the
        // function sees: the frames enclosing the running code lexically are searched, not its callers. The code of a
        // parameter list does not see those of the body whose parameters they are.
        StackFrame child = currentFrame;
        StackFrame frame = currentFrame.getLexicalParentFrame();
        while (frame != null) {
            if (child.getLexicalParentScope().isInParameterList()
                    ? frame.getParameterVar(variableName) != null
                    : frame.hasDynamicVarBinding(variableName)) {
                return isHiddenByVisibleLocal(currentFrame, frame, variableName) ? null : frame;
            }
            child = frame;
            frame = frame.getLexicalParentFrame();
        }
        return null;
    }

    /**
     * The nearest binding of a name around the direct eval whose code this is, or which created the function, or null.
     * A var that eval code declared in the function around it is nearer: see {@link #findDynamicVarBindingFrame}.
     */
    private static JSEvalBinding findEvalBinding(StackFrame frame, String name) {
        JSEvalEnvironment environment = frame.getFunction().getEvalEnvironment();
        return environment != null ? environment.getBinding(name) : null;
    }

    static void handleCloseLoc(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        frame.closeLocal(localIndex);
        frame.pc = pc + opcode.getSize();
    }

    static void handleDeleteVar(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        String variableName = frame.bytecode.readAtom(pc + 1);
        boolean deleted;
        JSContext context = frame.virtualMachine.context;
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(frame, variableName);
        if (dynamicBindingFrame != null) {
            deleted = dynamicBindingFrame.deleteDynamicVarBinding(JSPropertyKey.fromString(variableName));
        } else if (findEvalBinding(frame, variableName) != null || context.hasGlobalLexicalBinding(variableName)) {
            // The bindings of the functions around the code are not deletable, except the vars of eval code above, and
            // global lexical bindings are not either.
            deleted = false;
        } else {
            JSObject globalObject = context.getGlobalObject();
            JSPropertyKey key = JSPropertyKey.fromString(variableName);
            deleted = inheritsFromProxy(globalObject) && !globalObject.has(key) || globalObject.delete(key);
            frame.capturePendingException();
        }
        frame.push(JSBoolean.valueOf(deleted));
        frame.pc = pc + opcode.getSize();
    }

    static void handleGetArg(Opcode opcode, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(frame.operandU16()));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetArg0(Opcode opcode, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(0));
        frame.pc++;
    }

    static void handleGetArg1(Opcode opcode, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(1));
        frame.pc++;
    }

    static void handleGetArg2(Opcode opcode, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(2));
        frame.pc++;
    }

    static void handleGetArg3(Opcode opcode, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(3));
        frame.pc++;
    }

    /** {@code GET_LOC} with a 16-bit index. Stack: -> value */
    static void handleGetLoc(Opcode opcode, StackFrame frame) {
        frame.push(frame.locals[frame.operandU16()]);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetLoc0(Opcode opcode, StackFrame frame) {
        frame.push(frame.locals[0]);
        frame.pc++;
    }

    static void handleGetLoc1(Opcode opcode, StackFrame frame) {
        frame.push(frame.locals[1]);
        frame.pc++;
    }

    static void handleGetLoc2(Opcode opcode, StackFrame frame) {
        frame.push(frame.locals[2]);
        frame.pc++;
    }

    static void handleGetLoc3(Opcode opcode, StackFrame frame) {
        frame.push(frame.locals[3]);
        frame.pc++;
    }

    /** {@code GET_LOC8} with an 8-bit index. Stack: -> value */
    static void handleGetLoc8(Opcode opcode, StackFrame frame) {
        JSValue local = frame.locals[frame.instructions[frame.pc + 1] & 0xFF];
        int next = frame.pc + OpcodeCodes.SIZE_U8;
        if (local instanceof JSNumber number && PropertyOpcodes.tryIndexedField(frame, next, number)) {
            return;
        }
        frame.push(local);
        frame.pc = next;
    }

    static void handleGetLocCheck(Opcode opcode, StackFrame frame) {
        int localIndex = frame.operandU16();
        JSValue localValue = frame.getLocals()[localIndex];
        if (frame.virtualMachine.isUninitialized(localValue)) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.localVariableName(frame, localIndex));
        }
        frame.push(localValue);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetLocCheckThis(Opcode opcode, StackFrame frame) {
        int localIndex = frame.operandU16();
        JSValue localValue = frame.getLocals()[localIndex];
        if (frame.virtualMachine.isUninitialized(localValue)) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.localVariableName(frame, localIndex));
        }
        frame.push(localValue);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    /** Stack: receiver property -> receiver property value. A getter can run, so the value is pushed after it. */
    static void handleGetRefValue(Opcode opcode, StackFrame frame) {
        JSValue property = frame.peek(0);
        JSValue receiver = frame.peek(1);
        frame.push(readReference(frame, receiver, property));
        frame.advance(opcode);
    }

    static void handleGetVar(Opcode opcode, StackFrame frame) {
        int index = frame.operandI32();
        frame.push(readVariable(frame, frame.bytecode.getAtom(index), frame.caches.getPropertyKey(index), false));
        frame.pc += OpcodeCodes.SIZE_I32;
    }

    static void handleGetVarRef(Opcode opcode, StackFrame frame) {
        frame.push(readVarRefValue(frame, frame.operandU16()));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetVarRef0(Opcode opcode, StackFrame frame) {
        frame.push(readVarRefValue(frame, 0));
        frame.pc++;
    }

    static void handleGetVarRef1(Opcode opcode, StackFrame frame) {
        frame.push(readVarRefValue(frame, 1));
        frame.pc++;
    }

    static void handleGetVarRef2(Opcode opcode, StackFrame frame) {
        frame.push(readVarRefValue(frame, 2));
        frame.pc++;
    }

    static void handleGetVarRef3(Opcode opcode, StackFrame frame) {
        frame.push(readVarRefValue(frame, 3));
        frame.pc++;
    }

    static void handleGetVarRefCheck(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue value = readVarRefValue(frame, varRefIndex);
        if (frame.virtualMachine.isUninitialized(value)) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.capturedVariableName(frame, varRefIndex));
        }
        frame.push(value);
        frame.pc = pc + opcode.getSize();
    }

    static void handleGetVarUndef(Opcode opcode, StackFrame frame) {
        // typeof permits an absent name but still rejects an uninitialized lexical binding.
        int index = frame.operandI32();
        frame.push(readVariable(frame, frame.bytecode.getAtom(index), frame.caches.getPropertyKey(index), true));
        frame.pc += OpcodeCodes.SIZE_I32;
    }

    static void handleMakeArgRef(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        int refIndex = frame.bytecode.readU16(pc + 5);
        String atomName = frame.bytecode.getAtom(atomIndex);
        JSObject referenceObject = frame.virtualMachine.createReferenceObject(Opcode.MAKE_ARG_REF, refIndex, atomName);
        frame.push(referenceObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + 7;
    }

    static void handleMakeLocRef(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        int refIndex = frame.bytecode.readU16(pc + 5);
        String atomName = frame.bytecode.getAtom(atomIndex);
        JSObject referenceObject = frame.virtualMachine.createReferenceObject(Opcode.MAKE_LOC_REF, refIndex, atomName);
        frame.push(referenceObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + 7;
    }

    static void handleMakeVarRef(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        String atomName = frame.bytecode.readAtom(pc + 1);
        JSContext context = frame.virtualMachine.context;
        JSPropertyKey key = JSPropertyKey.fromString(atomName);
        JSValue baseObject;
        if (findDynamicVarBindingFrame(frame, atomName) != null || findEvalBinding(frame, atomName) != null) {
            baseObject = VARIABLE;
        } else if (context.hasGlobalLexicalBinding(atomName) || context.getGlobalObject().has(key)) {
            // Eval code can declare a variable of the name before the assignment, which V8 looks up again.
            baseObject = frame.resolvesFreeNamesGlobally() ? context.getGlobalObject() : VARIABLE;
        } else {
            frame.capturePendingException();
            baseObject = JSUndefined.INSTANCE;
        }
        frame.push(baseObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + opcode.getSize();
    }

    static void handleMakeVarRefRef(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        int refIndex = frame.bytecode.readU16(pc + 5);
        String atomName = frame.bytecode.getAtom(atomIndex);
        // A var that eval code declared under the name is found again when the reference is read or assigned.
        frame.push(frame.hasDynamicVarBinding(atomName)
                ? VARIABLE
                : frame.virtualMachine.createReferenceObject(Opcode.MAKE_VAR_REF_REF, refIndex, atomName));
        frame.push(new JSString(atomName));
        frame.pc = pc + 7;
    }

    static void handlePutArg(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(frame.operandU16(), frame.pop());
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handlePutArg0(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(0, frame.pop());
        frame.pc++;
    }

    static void handlePutArg1(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(1, frame.pop());
        frame.pc++;
    }

    static void handlePutArg2(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(2, frame.pop());
        frame.pc++;
    }

    static void handlePutArg3(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(3, frame.pop());
        frame.pc++;
    }

    /** {@code PUT_LOC} with a 16-bit index. Stack: value -> */
    static void handlePutLoc(Opcode opcode, StackFrame frame) {
        frame.locals[frame.operandU16()] = frame.pop();
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handlePutLoc0(Opcode opcode, StackFrame frame) {
        frame.locals[0] = frame.pop();
        frame.pc++;
    }

    static void handlePutLoc1(Opcode opcode, StackFrame frame) {
        frame.locals[1] = frame.pop();
        frame.pc++;
    }

    static void handlePutLoc2(Opcode opcode, StackFrame frame) {
        frame.locals[2] = frame.pop();
        frame.pc++;
    }

    static void handlePutLoc3(Opcode opcode, StackFrame frame) {
        frame.locals[3] = frame.pop();
        frame.pc++;
    }

    /** {@code PUT_LOC8} with an 8-bit index. Stack: value -> */
    static void handlePutLoc8(Opcode opcode, StackFrame frame) {
        frame.locals[frame.operandU8()] = frame.pop();
        frame.pc += 2;
    }

    static void handlePutLocCheck(Opcode opcode, StackFrame frame) {
        writeCheckedLocal(opcode, frame, true);
    }

    static void handlePutLocCheckInit(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        JSValue[] localValues = frame.getLocals();
        if (!frame.virtualMachine.isUninitialized(localValues[localIndex])) {
            frame.raiseReferenceError("'this' can be initialized only once");
            return;
        }
        localValues[localIndex] = frame.pop();
        frame.pc = pc + opcode.getSize();
    }

    static void handlePutRefValue(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue setValue = (JSValue) stack[--sp];
        JSValue propertyValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];
        JSContext context = frame.virtualMachine.context;
        JSPropertyKey key = JSPropertyKey.fromValue(frame.virtualMachine.context, propertyValue);
        String variableName = key.asString();

        if (objectValue.isUndefined() && context.isStrictMode()
                && findDynamicVarBindingFrame(frame, variableName) == null
                && findEvalBinding(frame, variableName) == null) {
            undefinedReference(frame.virtualMachine, key);
            frame.finishOpcode(opcode, sp);
            return;
        }
        if (objectValue == VARIABLE || objectValue.isUndefined()) {
            assignVariable(frame, variableName, key, setValue, false);
            frame.finishOpcode(opcode, sp);
            return;
        }

        JSObject targetObject = frame.virtualMachine.toObject(objectValue);
        if (targetObject == null) {
            frame.virtualMachine.pendingException = frame.virtualMachine.context
                    .throwTypeError("value has no property");
            frame.finishOpcode(opcode, sp);
            return;
        }

        if (targetObject == context.getGlobalObject() && frame.resolvesFreeNamesGlobally()
                && context.hasGlobalLexicalBinding(variableName)) {
            assignGlobalLexicalBinding(frame, variableName, setValue, false);
            frame.finishOpcode(opcode, sp);
            return;
        }

        boolean present = targetObject.has(key);
        if (frame.capturePendingException()) {
            frame.finishOpcode(opcode, sp);
            return;
        }
        if (!present && context.isStrictMode()) {
            undefinedReference(frame.virtualMachine, key);
            frame.finishOpcode(opcode, sp);
            return;
        }

        if (targetObject instanceof JSProxy proxy) {
            proxy.proxySet(frame.virtualMachine.context, key, setValue);
        } else {
            targetObject.set(key, setValue);
        }
        frame.virtualMachine.capturePendingExceptionFromContext(targetObject.getContext());
        frame.finishOpcode(opcode, sp);
    }

    static void handlePutVar(Opcode opcode, StackFrame frame) {
        // The operand is always an atom; closure variables have their own opcodes (PUT_VAR_REF*).
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        JSValue value = frame.pop();
        assignVariable(frame, frame.bytecode.getAtom(atomIndex), frame.caches.getPropertyKey(atomIndex), value, true);
        frame.pc = pc + opcode.getSize();
    }

    static void handlePutVarInit(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue value = frame.pop();
        frame.setVarRef(varRefIndex, value);
        frame.pc = pc + opcode.getSize();
    }

    static void handlePutVarRef(Opcode opcode, StackFrame frame) {
        writeVarRefValue(frame, frame.operandU16(), frame.pop());
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handlePutVarRef0(Opcode opcode, StackFrame frame) {
        writeVarRefValue(frame, 0, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRef1(Opcode opcode, StackFrame frame) {
        writeVarRefValue(frame, 1, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRef2(Opcode opcode, StackFrame frame) {
        writeVarRefValue(frame, 2, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRef3(Opcode opcode, StackFrame frame) {
        writeVarRefValue(frame, 3, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRefCheck(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue currentValue = readVarRefValue(frame, varRefIndex);
        if (frame.virtualMachine.isUninitialized(currentValue)) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.capturedVariableName(frame, varRefIndex));
        }
        writeVarRefValue(frame, varRefIndex, frame.pop());
        frame.pc = pc + opcode.getSize();
    }

    static void handlePutVarRefCheckInit(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue currentValue = readVarRefValue(frame, varRefIndex);
        if (!frame.virtualMachine.isUninitialized(currentValue)) {
            frame.raiseReferenceError("variable is already initialized");
            return;
        }
        writeVarRefValue(frame, varRefIndex, frame.pop());
        frame.pc = pc + opcode.getSize();
    }

    static void handleSetArg(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(frame.operandU16(), frame.peek(0));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleSetArg0(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(0, frame.peek(0));
        frame.pc++;
    }

    static void handleSetArg1(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(1, frame.peek(0));
        frame.pc++;
    }

    static void handleSetArg2(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(2, frame.peek(0));
        frame.pc++;
    }

    static void handleSetArg3(Opcode opcode, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(3, frame.peek(0));
        frame.pc++;
    }

    /** {@code SET_LOC} with a 16-bit index. Stack: value -> value */
    static void handleSetLoc(Opcode opcode, StackFrame frame) {
        frame.locals[frame.operandU16()] = frame.peek(0);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleSetLoc0(Opcode opcode, StackFrame frame) {
        frame.locals[0] = frame.peek(0);
        frame.pc++;
    }

    static void handleSetLoc1(Opcode opcode, StackFrame frame) {
        frame.locals[1] = frame.peek(0);
        frame.pc++;
    }

    static void handleSetLoc2(Opcode opcode, StackFrame frame) {
        frame.locals[2] = frame.peek(0);
        frame.pc++;
    }

    static void handleSetLoc3(Opcode opcode, StackFrame frame) {
        frame.locals[3] = frame.peek(0);
        frame.pc++;
    }

    /** {@code SET_LOC8} with an 8-bit index. Stack: value -> value */
    static void handleSetLoc8(Opcode opcode, StackFrame frame) {
        frame.locals[frame.operandU8()] = frame.peek(0);
        frame.pc += 2;
    }

    static void handleSetLocCheck(Opcode opcode, StackFrame frame) {
        writeCheckedLocal(opcode, frame, false);
    }

    static void handleSetLocUninitialized(Opcode opcode, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        // Entering the scope that declares this binding again — a loop body's next iteration — starts a new
        // binding; closures from the previous entry keep the old one.
        frame.detachLocalVarRef(localIndex);
        frame.getLocals()[localIndex] = VirtualMachine.UNINITIALIZED_MARKER;
        frame.pc = pc + opcode.getSize();
    }

    static void handleSetVarRef(Opcode opcode, StackFrame frame) {
        frame.setVarRef(frame.operandU16(), frame.peek(0));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleSetVarRef0(Opcode opcode, StackFrame frame) {
        frame.setVarRef(0, frame.peek(0));
        frame.pc++;
    }

    static void handleSetVarRef1(Opcode opcode, StackFrame frame) {
        frame.setVarRef(1, frame.peek(0));
        frame.pc++;
    }

    static void handleSetVarRef2(Opcode opcode, StackFrame frame) {
        frame.setVarRef(2, frame.peek(0));
        frame.pc++;
    }

    static void handleSetVarRef3(Opcode opcode, StackFrame frame) {
        frame.setVarRef(3, frame.peek(0));
        frame.pc++;
    }

    /**
     * Whether the traps of a proxy decide which global variables there are. They see that a variable is looked up
     * before it is read, which is one step otherwise.
     */
    private static boolean inheritsFromProxy(JSObject object) {
        for (JSObject link = object; link != null; link = link.getPrototype()) {
            if (link instanceof JSProxy) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a local named like a binding is visible to the running code from a frame nearer than the binding's, or
     * from the binding's frame itself, a local inside the variable environment: a catch parameter or a block's binding
     * is nearer than a var that eval code declared there, and a parameter or the function's own name can be farther.
     * Only a hit asks this, so a lookup that finds no dynamic binding pays nothing for it.
     */
    private static boolean isHiddenByVisibleLocal(StackFrame currentFrame, StackFrame bindingFrame, String name) {
        StackFrame frame = currentFrame.getLexicalParentFrame();
        DirectEvalScope scope = currentFrame.getLexicalParentScope();
        while (true) {
            String[] names = ((JSBytecodeFunction) frame.getFunction()).getBytecode().getLocalVarNames();
            int aliasIndex = frame == bindingFrame ? frame.getDynamicVarBindingAliasIndex(name) : -1;
            for (int localIndex : scope.getLocalIndexes()) {
                if (localIndex != aliasIndex && name.equals(names[localIndex])) {
                    return frame != bindingFrame || !scope.isOuter(localIndex);
                }
            }
            if (frame == bindingFrame) {
                return false;
            }
            scope = frame.getLexicalParentScope();
            frame = frame.getLexicalParentFrame();
        }
    }

    private static JSValue readEvalBinding(StackFrame frame, JSEvalBinding binding) {
        JSValue value = binding.get(frame.virtualMachine.context);
        frame.capturePendingException();
        return value;
    }

    private static JSValue readReference(StackFrame frame, JSValue receiver, JSValue property) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSContext context = virtualMachine.context;
        JSPropertyKey key = JSPropertyKey.fromValue(context, property);
        if (receiver == VARIABLE) {
            return readVariable(frame, key.asString(), key, false);
        }
        if (receiver.isUndefined()) {
            undefinedReference(virtualMachine, key);
            return JSUndefined.INSTANCE;
        }
        JSObject object = virtualMachine.toObject(receiver);
        if (object == null) {
            virtualMachine.pendingException = context.throwTypeError("value has no property");
            return JSUndefined.INSTANCE;
        }
        if (object == context.getGlobalObject() && frame.resolvesFreeNamesGlobally()
                && context.hasGlobalLexicalBinding(key.asString())) {
            return readVariable(frame, key.asString(), key, false);
        }
        boolean present = object.has(key);
        if (frame.capturePendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!present) {
            undefinedReference(virtualMachine, key);
            return JSUndefined.INSTANCE;
        }
        JSValue value = object.get(key);
        return frame.capturePendingException() ? JSUndefined.INSTANCE : value;
    }

    private static JSValue readVariable(StackFrame frame, String variableName, JSPropertyKey propertyKey,
            boolean allowMissing) {
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(frame, variableName);
        if (dynamicBindingFrame != null) {
            JSValue variableValue = dynamicBindingFrame.getDynamicVarBinding(variableName);
            return variableValue != null ? variableValue : JSUndefined.INSTANCE;
        }
        JSEvalBinding evalBinding = findEvalBinding(frame, variableName);
        if (evalBinding != null) {
            return readEvalBinding(frame, evalBinding);
        }
        JSContext context = frame.virtualMachine.context;
        JSValue lexicalValue = context.lookupGlobalLexicalBinding(variableName);
        if (lexicalValue != null) {
            return JSContext.isUninitializedGlobalLexicalBinding(lexicalValue)
                    ? uninitializedReference(frame.virtualMachine, variableName)
                    : lexicalValue;
        }
        JSObject globalObject = context.getGlobalObject();
        if (inheritsFromProxy(globalObject) && !globalObject.has(propertyKey)) {
            if (!frame.capturePendingException() && !allowMissing) {
                frame.virtualMachine.pendingException = context.throwReferenceError(variableName + " is not defined");
            }
            return JSUndefined.INSTANCE;
        }
        JSValue variableValue = globalObject.get(propertyKey);
        if (frame.capturePendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (variableValue instanceof JSUndefined && !allowMissing && !globalObject.has(propertyKey)
                && !frame.capturePendingException()) {
            frame.virtualMachine.pendingException = context.throwReferenceError(variableName + " is not defined");
        }
        return variableValue;
    }

    private static JSValue readVarRefValue(StackFrame frame, int varRefIndex) {
        String capturedVarName = null;
        if (frame.getFunction() instanceof JSBytecodeFunction bytecodeFunction) {
            capturedVarName = bytecodeFunction.getCapturedVarName(varRefIndex);
        }
        if (capturedVarName != null && frame.hasDynamicVarBinding(capturedVarName)) {
            JSValue dynamicValue = frame.getDynamicVarBinding(capturedVarName);
            return dynamicValue != null ? dynamicValue : JSUndefined.INSTANCE;
        }
        return frame.getVarRef(varRefIndex);
    }

    private static void undefinedReference(VirtualMachine virtualMachine, JSPropertyKey key) {
        String name = key != null ? key.toPropertyString() : "variable";
        virtualMachine.pendingException = virtualMachine.context.throwReferenceError(name + " is not defined");
    }

    private static JSValue uninitializedReference(VirtualMachine virtualMachine, String name) {
        virtualMachine.pendingException = virtualMachine.context
                .throwReferenceError("Cannot access '" + name + "' before initialization");
        return JSUndefined.INSTANCE;
    }

    private static void writeCheckedLocal(Opcode opcode, StackFrame frame, boolean pop) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        JSValue[] localValues = frame.getLocals();
        if (frame.virtualMachine.isUninitialized(localValues[localIndex])) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.localVariableName(frame, localIndex));
        }
        localValues[localIndex] = pop ? frame.pop() : frame.peek(0);
        frame.pc = pc + opcode.getSize();
    }

    private static void writeVarRefValue(StackFrame frame, int varRefIndex, JSValue value) {
        String capturedVarName = null;
        if (frame.getFunction() instanceof JSBytecodeFunction bytecodeFunction) {
            capturedVarName = bytecodeFunction.getCapturedVarName(varRefIndex);
        }
        if (capturedVarName != null && frame.hasDynamicVarBinding(capturedVarName)) {
            frame.setDynamicVarBinding(capturedVarName, value);
            return;
        }
        frame.setVarRef(varRefIndex, value);
    }
}
