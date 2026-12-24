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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.eval.JSEvalEnvironment;
import com.caoccao.qjs4j.core.eval.JSEvalOverlayBinding;
import com.caoccao.qjs4j.core.module.JSModuleEnvironment;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

/** Bytecode access to frame locals, arguments, captured variables, and named bindings. */
final class BindingOpcodes {
    private BindingOpcodes() {
    }

    private static boolean deleteDynamicVarBinding(StackFrame stackFrame, String variableName) {
        if (stackFrame.hasDynamicVarBindingAlias(variableName)) {
            return false;
        }
        return stackFrame.removeDynamicVarBinding(variableName);
    }

    private static StackFrame findDynamicVarBindingFrame(StackFrame activeFrame, String variableName) {
        if (variableName == null || activeFrame == null) {
            return null;
        }
        StackFrame currentFrame = activeFrame;
        if (currentFrame.hasDynamicVarBinding(variableName)) {
            return currentFrame;
        }
        // A frame's dynamic var bindings are the vars eval code declared in its function, which only code inside the
        // function sees: the frames enclosing the running code lexically are searched, not its callers. A function
        // created in a parameter list does not see those of the body whose parameters they are; eval code called
        // there runs before the body does.
        StackFrame child = currentFrame;
        StackFrame frame = currentFrame.getLexicalParentFrame();
        while (frame != null) {
            if ((!child.getLexicalParentScope().isInParameterList()
                    || ((JSBytecodeFunction) child.getFunction()).isDirectEvalCode())
                    && frame.hasDynamicVarBinding(variableName)) {
                return isHiddenByVisibleLocal(currentFrame, frame, variableName) ? null : frame;
            }
            child = frame;
            frame = frame.getLexicalParentFrame();
        }
        return null;
    }

    /**
     * The binding a name has in the frames that enclose the running function lexically, not in its callers, which would
     * be dynamic scoping: a local of a frame among those in scope where the code it encloses was created or called
     * eval, or, for a function eval code created, a capture of a frame's function. The nearest binding counts even
     * before it is initialized, for the ReferenceError. The chain only goes to older frames, so it ends.
     * <p>
     * While an eval runs, the bindings it exposes are on its overlay, and the code in its lexical environment finds
     * them there. A function eval code created looks its free names up here once that eval has returned, or while an
     * eval it is not in runs; any other function only while an eval runs.
     */
    private static LexicalBinding findLexicalBinding(StackFrame activeFrame, String variableName) {
        JSBytecodeFunction function = (JSBytecodeFunction) activeFrame.getFunction();
        if (!function.isEvalDynamicScopeLookupEnabled()) {
            return null;
        }
        JSContext context = activeFrame.virtualMachine.context;
        JSEvalEnvironment environment = function.getEvalEnvironment();
        if (environment == null
                ? !context.hasEvalOverlayFrames() || context.hasEvalOverlayBinding(variableName)
                : context.hasEvalOverlayBinding(variableName, environment)) {
            return null;
        }
        StackFrame frame = function.getEvalDynamicScopeFrame();
        DirectEvalScope scope = function.getEvalDynamicScope();
        while (frame != null) {
            JSBytecodeFunction frameFunction = (JSBytecodeFunction) frame.getFunction();
            String[] localNames = frameFunction.getBytecode().getLocalVarNames();
            int[] localIndexes = scope.getLocalIndexes();
            int bindingIndex = -1;
            for (int localIndex : localIndexes) {
                if (variableName.equals(localNames[localIndex])) {
                    bindingIndex = localIndex;
                }
            }
            if (environment != null) {
                // A with statement's object, innermost first, is nearer than the bindings declared outside the
                // statement, whose slots come before its local's.
                for (int i = localIndexes.length - 1; i >= 0 && localIndexes[i] > bindingIndex; i--) {
                    // A with statement's local is in scope only inside the statement, which holds the object there.
                    if (localNames[localIndexes[i]].startsWith(JSBytecodeFunction.WITH_OBJECT_LOCAL_PREFIX)
                            && hasWithBinding((JSObject) frame.getLocals()[localIndexes[i]], variableName)) {
                        return new LexicalBinding(frame, -1, -1, null, false,
                                (JSObject) frame.getLocals()[localIndexes[i]]);
                    }
                }
            }
            if (bindingIndex >= 0) {
                return new LexicalBinding(frame, bindingIndex, -1, null, false, null);
            }
            if (frameFunction.isDirectEvalCode()) {
                // The bindings of the eval's caller that the eval exposed, which it shares with the caller's functions:
                // a loop's per-iteration binding, say, stays the one the eval saw.
                JSEvalEnvironment frameEnvironment = frameFunction.getEvalEnvironment();
                VarRef callerBinding = frameEnvironment.getCallerBinding(variableName);
                if (callerBinding != null) {
                    return new LexicalBinding(frame, -1, -1, callerBinding,
                            frameEnvironment.isConstantCallerBinding(variableName), null);
                }
            }
            String[] captureNames = environment != null ? frameFunction.getCapturedVarNames() : null;
            if (captureNames != null) {
                for (int captureIndex = 0; captureIndex < captureNames.length; captureIndex++) {
                    if (variableName.equals(captureNames[captureIndex])) {
                        return new LexicalBinding(frame, -1, captureIndex, null, false, null);
                    }
                }
            }
            scope = frame.getLexicalParentScope();
            frame = frame.getLexicalParentFrame();
        }
        return null;
    }

    /**
     * A captured variable of this name that the running code can see lexically: one of its own function's, or — for
     * direct-eval code, whose caller is the scope it was called from — one of that caller's, and so on outwards through
     * nested direct evals.
     * <p>
     * Only lexical frames are searched: walking every caller would be dynamic scoping, where a function reading an
     * undeclared global {@code x} finds whatever captured {@code x} some caller has, and V8 throws a ReferenceError or
     * answers {@code typeof x === 'undefined'}. The running frame and the caller of direct-eval code are both running
     * bytecode.
     */
    private static VarRef findLexicalClosureVarRef(StackFrame activeFrame, String variableName) {
        StackFrame frame = activeFrame;
        while (true) {
            JSBytecodeFunction function = (JSBytecodeFunction) frame.getFunction();
            VarRef[] closureVarRefs = function.getVarRefs();
            String[] closureVarNames = function.getCapturedVarNames();
            if (closureVarRefs != null && closureVarNames != null) {
                for (int i = 0; i < closureVarNames.length && i < closureVarRefs.length; i++) {
                    if (variableName.equals(closureVarNames[i]) && closureVarRefs[i] != null) {
                        return closureVarRefs[i];
                    }
                }
            }
            if (!function.isDirectEvalCode()) {
                return null;
            }
            frame = frame.getCaller();
        }
    }

    static void handleCloseLoc(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        frame.closeLocal(localIndex);
        frame.pc = pc + op.getSize();
    }

    static void handleDeleteVar(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        String variableName = frame.bytecode.readAtom(pc + 1);
        boolean deleted;
        JSContext context = frame.virtualMachine.context;
        LexicalBinding lexicalBinding;
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(frame, variableName);
        if (dynamicBindingFrame != null) {
            deleted = deleteDynamicVarBinding(dynamicBindingFrame, variableName);
            if (deleted && context.hasEvalOverlayFrames() && context.hasEvalOverlayBinding(variableName)) {
                JSObject globalObject = context.getGlobalObject();
                JSPropertyKey variableKey = JSPropertyKey.fromString(variableName);
                globalObject.delete(variableKey);
                frame.capturePendingException();
            }
        } else if ((lexicalBinding = findLexicalBinding(frame, variableName)) != null) {
            // The bindings of enclosing functions are never deletable; a with statement's object's property may be.
            deleted = lexicalBinding.withObject() != null
                    && lexicalBinding.withObject().delete(JSPropertyKey.fromString(variableName));
        } else if (context.hasGlobalLexicalBinding(variableName)) {
            // Global lexical bindings are never deletable.
            deleted = false;
        } else {
            deleted = context.getGlobalObject().delete(JSPropertyKey.fromString(variableName));
        }
        frame.push(JSBoolean.valueOf(deleted));
        frame.pc = pc + op.getSize();
    }

    static void handleGetArg(Opcode op, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(frame.operandU16()));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetArg0(Opcode op, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(0));
        frame.pc++;
    }

    static void handleGetArg1(Opcode op, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(1));
        frame.pc++;
    }

    static void handleGetArg2(Opcode op, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(2));
        frame.pc++;
    }

    static void handleGetArg3(Opcode op, StackFrame frame) {
        frame.push(frame.virtualMachine.getArgumentValue(3));
        frame.pc++;
    }

    /** {@code GET_LOC} with a 16-bit index. Stack: -> value */
    static void handleGetLoc(Opcode op, StackFrame frame) {
        frame.push(frame.locals[frame.operandU16()]);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetLoc0(Opcode op, StackFrame frame) {
        frame.push(frame.locals[0]);
        frame.pc++;
    }

    static void handleGetLoc1(Opcode op, StackFrame frame) {
        frame.push(frame.locals[1]);
        frame.pc++;
    }

    static void handleGetLoc2(Opcode op, StackFrame frame) {
        frame.push(frame.locals[2]);
        frame.pc++;
    }

    static void handleGetLoc3(Opcode op, StackFrame frame) {
        frame.push(frame.locals[3]);
        frame.pc++;
    }

    /** {@code GET_LOC8} with an 8-bit index. Stack: -> value */
    static void handleGetLoc8(Opcode op, StackFrame frame) {
        JSValue local = frame.locals[frame.instructions[frame.pc + 1] & 0xFF];
        int next = frame.pc + OpcodeCodes.SIZE_U8;
        if (local instanceof JSNumber number && PropertyOpcodes.tryIndexedField(frame, next, number)) {
            return;
        }
        frame.push(local);
        frame.pc = next;
    }

    static void handleGetLocCheck(Opcode op, StackFrame frame) {
        int localIndex = frame.operandU16();
        JSValue localValue = frame.getLocals()[localIndex];
        if (frame.virtualMachine.isUninitialized(localValue)) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.localVariableName(frame, localIndex));
        }
        frame.push(localValue);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetLocCheckThis(Opcode op, StackFrame frame) {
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
    static void handleGetRefValue(Opcode op, StackFrame frame) {
        JSValue property = frame.peek(0);
        JSValue receiver = frame.peek(1);
        frame.push(readReference(frame, receiver, property));
        frame.advance(op);
    }

    static void handleGetVar(Opcode op, StackFrame frame) {
        int index = frame.operandI32();
        frame.push(readVariable(frame, frame.bytecode.getAtom(index), frame.caches.getPropertyKey(index), false));
        frame.pc += OpcodeCodes.SIZE_I32;
    }

    static void handleGetVarRef(Opcode op, StackFrame frame) {
        frame.push(readVarRefValue(frame, frame.operandU16()));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleGetVarRef0(Opcode op, StackFrame frame) {
        frame.push(readVarRefValue(frame, 0));
        frame.pc++;
    }

    static void handleGetVarRef1(Opcode op, StackFrame frame) {
        frame.push(readVarRefValue(frame, 1));
        frame.pc++;
    }

    static void handleGetVarRef2(Opcode op, StackFrame frame) {
        frame.push(readVarRefValue(frame, 2));
        frame.pc++;
    }

    static void handleGetVarRef3(Opcode op, StackFrame frame) {
        frame.push(readVarRefValue(frame, 3));
        frame.pc++;
    }

    static void handleGetVarRefCheck(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue value = readVarRefValue(frame, varRefIndex);
        if (frame.virtualMachine.isUninitialized(value)) {
            frame.virtualMachine.throwVariableUninitializedReferenceError();
        }
        frame.push(value);
        frame.pc = pc + op.getSize();
    }

    static void handleGetVarUndef(Opcode op, StackFrame frame) {
        // typeof permits an absent name but still rejects an uninitialized lexical binding.
        int index = frame.operandI32();
        frame.push(readVariable(frame, frame.bytecode.getAtom(index), frame.caches.getPropertyKey(index), true));
        frame.pc += OpcodeCodes.SIZE_I32;
    }

    static void handleMakeArgRef(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        int refIndex = frame.bytecode.readU16(pc + 5);
        String atomName = frame.bytecode.getAtom(atomIndex);
        JSObject referenceObject = frame.virtualMachine.createReferenceObject(Opcode.MAKE_ARG_REF, refIndex, atomName);
        frame.push(referenceObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + 7;
    }

    static void handleMakeLocRef(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        int refIndex = frame.bytecode.readU16(pc + 5);
        String atomName = frame.bytecode.getAtom(atomIndex);
        JSObject referenceObject = frame.virtualMachine.createReferenceObject(Opcode.MAKE_LOC_REF, refIndex, atomName);
        frame.push(referenceObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + 7;
    }

    static void handleMakeVarRef(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        String atomName = frame.bytecode.readAtom(pc + 1);
        JSContext context = frame.virtualMachine.context;
        JSPropertyKey key = JSPropertyKey.fromString(atomName);
        JSValue baseObject;
        JSModuleEnvironment moduleEnvironment = frame.getFunction().getModuleEnvironment();
        JSEvalOverlayBinding overlayBinding = resolveVisibleEvalOverlayBinding(frame, atomName);
        LexicalBinding lexicalBinding;
        if (findDynamicVarBindingFrame(frame, atomName) != null) {
            baseObject = context.getGlobalObject();
        } else if (overlayBinding != null && (overlayBinding.isDisplaced() || context.getGlobalObject().has(key))) {
            // Inside the eval, a caller binding shadows an import of the same name, as it does for reads.
            baseObject = overlayBinding.referenceBase();
        } else if ((lexicalBinding = findLexicalBinding(frame, atomName)) != null) {
            // Reading and writing the reference find the binding again, as they do a dynamic one; a with statement's
            // object is the reference's base.
            baseObject = lexicalBinding.withObject() != null ? lexicalBinding.withObject() : context.getGlobalObject();
        } else if (moduleEnvironment != null && moduleEnvironment.has(atomName)) {
            baseObject = moduleEnvironment.imports();
        } else if (context.hasEvalOverlayBinding(atomName) && !context.hasGlobalLexicalBinding(atomName)) {
            // An active eval overlays the name for code other than this, which refers to the global property beneath.
            baseObject = context.getGlobalHiddenByEvalOverlayReferenceBase(atomName);
        } else if (context.hasGlobalLexicalBinding(atomName) || context.getGlobalObject().has(key)) {
            baseObject = context.getGlobalObject();
        } else {
            baseObject = JSUndefined.INSTANCE;
        }
        frame.push(baseObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + op.getSize();
    }

    static void handleMakeVarRefRef(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        int refIndex = frame.bytecode.readU16(pc + 5);
        String atomName = frame.bytecode.getAtom(atomIndex);
        JSObject referenceObject = frame.virtualMachine.createReferenceObject(Opcode.MAKE_VAR_REF_REF, refIndex,
                atomName);
        frame.push(referenceObject);
        frame.push(new JSString(atomName));
        frame.pc = pc + 7;
    }

    static void handlePutArg(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(frame.operandU16(), frame.pop());
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handlePutArg0(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(0, frame.pop());
        frame.pc++;
    }

    static void handlePutArg1(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(1, frame.pop());
        frame.pc++;
    }

    static void handlePutArg2(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(2, frame.pop());
        frame.pc++;
    }

    static void handlePutArg3(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(3, frame.pop());
        frame.pc++;
    }

    /** {@code PUT_LOC} with a 16-bit index. Stack: value -> */
    static void handlePutLoc(Opcode op, StackFrame frame) {
        frame.locals[frame.operandU16()] = frame.pop();
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handlePutLoc0(Opcode op, StackFrame frame) {
        frame.locals[0] = frame.pop();
        frame.pc++;
    }

    static void handlePutLoc1(Opcode op, StackFrame frame) {
        frame.locals[1] = frame.pop();
        frame.pc++;
    }

    static void handlePutLoc2(Opcode op, StackFrame frame) {
        frame.locals[2] = frame.pop();
        frame.pc++;
    }

    static void handlePutLoc3(Opcode op, StackFrame frame) {
        frame.locals[3] = frame.pop();
        frame.pc++;
    }

    /** {@code PUT_LOC8} with an 8-bit index. Stack: value -> */
    static void handlePutLoc8(Opcode op, StackFrame frame) {
        frame.locals[frame.operandU8()] = frame.pop();
        frame.pc += 2;
    }

    static void handlePutLocCheck(Opcode op, StackFrame frame) {
        writeCheckedLocal(op, frame, true);
    }

    static void handlePutLocCheckInit(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        JSValue[] localValues = frame.getLocals();
        if (!frame.virtualMachine.isUninitialized(localValues[localIndex])) {
            frame.raiseReferenceError("'this' can be initialized only once");
            return;
        }
        localValues[localIndex] = frame.pop();
        frame.pc = pc + op.getSize();
    }

    static void handlePutRefValue(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue setValue = (JSValue) stack[--sp];
        JSValue propertyValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];
        JSContext context = frame.virtualMachine.context;
        JSPropertyKey key = JSPropertyKey.fromValue(frame.virtualMachine.context, propertyValue);
        String variableName = key != null && key.isString() ? key.asString() : null;

        if (variableName != null && objectValue.isUndefined()) {
            if (writeDynamicReference(frame, variableName, key, setValue)) {
                frame.finishOpcode(op, sp);
                return;
            }
        }

        if (objectValue.isUndefined()) {
            if (frame.virtualMachine.context.isStrictMode()) {
                undefinedReference(frame.virtualMachine, key);
                frame.finishOpcode(op, sp);
                return;
            }
            objectValue = frame.virtualMachine.context.getGlobalObject();
        }

        JSObject targetObject = frame.virtualMachine.toObject(objectValue);
        if (targetObject == null) {
            frame.virtualMachine.pendingException = frame.virtualMachine.context
                    .throwTypeError("value has no property");
            frame.finishOpcode(op, sp);
            return;
        }

        if (targetObject == context.getGlobalObject() && variableName != null) {
            if (writeDynamicReference(frame, variableName, key, setValue)) {
                frame.finishOpcode(op, sp);
                return;
            }
            if (variableName != null && context.hasGlobalLexicalBinding(variableName)) {
                if (!context.isGlobalLexicalBindingInitialized(variableName)) {
                    frame.virtualMachine.pendingException = context
                            .throwReferenceError("Cannot access '" + variableName + "' before initialization");
                    frame.finishOpcode(op, sp);
                    return;
                }
                if (context.hasGlobalConstDeclaration(variableName)) {
                    frame.virtualMachine.pendingException = context.throwTypeError("Assignment to constant variable.");
                    frame.finishOpcode(op, sp);
                    return;
                }
                context.writeGlobalLexicalBinding(variableName, setValue);
                frame.finishOpcode(op, sp);
                return;
            }
        }

        if (!targetObject.has(key) && frame.virtualMachine.context.isStrictMode()) {
            undefinedReference(frame.virtualMachine, key);
            frame.finishOpcode(op, sp);
            return;
        }

        // Set flag so import overlay setters can detect bare variable assignment
        // and throw TypeError (ES2024: import bindings are immutable).
        if (targetObject == context.getGlobalObject()) {
            context.setInBareVariableAssignment(true);
        }
        try {
            if (targetObject instanceof JSProxy proxy) {
                proxy.proxySet(frame.virtualMachine.context, key, setValue);
            } else {
                targetObject.set(key, setValue);
            }
        } finally {
            context.setInBareVariableAssignment(false);
        }
        frame.virtualMachine.capturePendingExceptionFromContext(targetObject.getContext());
        frame.finishOpcode(op, sp);
    }

    static void handlePutVar(Opcode op, StackFrame frame) {
        // The operand is always an atom; closure variables have their own opcodes (PUT_VAR_REF*).
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        String variableName = frame.bytecode.getAtom(atomIndex);
        JSValue value = frame.pop();
        JSContext context = frame.virtualMachine.context;
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(frame, variableName);
        if (dynamicBindingFrame != null) {
            dynamicBindingFrame.setDynamicVarBinding(variableName, value);
            if (context.hasEvalOverlayFrames() && context.hasEvalOverlayBinding(variableName)) {
                JSObject globalObject = context.getGlobalObject();
                JSPropertyKey variableKey = frame.caches.getPropertyKey(atomIndex);
                globalObject.set(variableKey, value);
                frame.capturePendingException();
            }
            frame.pc = pc + op.getSize();
            return;
        }
        JSPropertyKey variableKey = frame.caches.getPropertyKey(atomIndex);
        JSObject globalObject = context.getGlobalObject();
        JSEvalOverlayBinding overlayBinding = resolveVisibleEvalOverlayBinding(frame, variableName);
        if (overlayBinding != null && (overlayBinding.isDisplaced() || globalObject.has(variableKey))) {
            // Inside the eval, the caller's binding comes before the module's imports, in the order reads resolve
            // them: a local that shadows an import takes the assignment instead of the import rejecting it.
            overlayBinding.set(value);
            frame.capturePendingException();
            frame.pc = pc + op.getSize();
            return;
        }
        LexicalBinding lexicalBinding = findLexicalBinding(frame, variableName);
        if (lexicalBinding != null) {
            lexicalBinding.set(frame.virtualMachine, variableName, value);
            frame.pc = pc + op.getSize();
            return;
        }
        JSModuleEnvironment moduleEnvironment = frame.getFunction().getModuleEnvironment();
        if (moduleEnvironment != null && moduleEnvironment.has(variableName)) {
            frame.virtualMachine.pendingException = context.throwTypeError("Assignment to constant variable.");
            frame.pc = pc + op.getSize();
            return;
        }
        JSValue lexicalValue = context.lookupGlobalLexicalBinding(variableName);
        if (lexicalValue != null) {
            if (!JSContext.isUninitializedGlobalLexicalBinding(lexicalValue)
                    && context.hasGlobalConstDeclaration(variableName)) {
                frame.virtualMachine.pendingException = context.throwTypeError("Assignment to constant variable.");
                frame.pc = pc + op.getSize();
                return;
            }
            context.writeGlobalLexicalBinding(variableName, value);
            frame.pc = pc + op.getSize();
            return;
        }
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
            frame.pc = pc + op.getSize();
            return;
        }
        if (overlayBinding == null && context.hasEvalOverlayBinding(variableName)) {
            // An active eval overlays the name for code other than this: the var or function declaration of a script
            // run meanwhile initializes the global property beneath. A binding the code sees, even one eval code has
            // deleted, is not beneath: an Annex B function of the eval code makes it again.
            context.setGlobalHiddenByEvalOverlay(variableName, value);
            frame.pc = pc + op.getSize();
            return;
        }
        if (context.isStrictMode() && !globalObject.has(variableKey)) {
            frame.virtualMachine.pendingException = context.throwReferenceError(variableName + " is not defined");
            frame.pc = pc + op.getSize();
            return;
        }
        // Set flag so import overlay setters can detect bare variable assignment
        context.setInBareVariableAssignment(true);
        try {
            globalObject.set(variableKey, value);
        } finally {
            context.setInBareVariableAssignment(false);
        }
        frame.capturePendingException();
        frame.pc = pc + op.getSize();
    }

    static void handlePutVarInit(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue value = frame.pop();
        frame.setVarRef(varRefIndex, value);
        frame.pc = pc + op.getSize();
    }

    static void handlePutVarRef(Opcode op, StackFrame frame) {
        writeVarRefValue(frame, frame.operandU16(), frame.pop());
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handlePutVarRef0(Opcode op, StackFrame frame) {
        writeVarRefValue(frame, 0, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRef1(Opcode op, StackFrame frame) {
        writeVarRefValue(frame, 1, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRef2(Opcode op, StackFrame frame) {
        writeVarRefValue(frame, 2, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRef3(Opcode op, StackFrame frame) {
        writeVarRefValue(frame, 3, frame.pop());
        frame.pc++;
    }

    static void handlePutVarRefCheck(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue currentValue = readVarRefValue(frame, varRefIndex);
        if (frame.virtualMachine.isUninitialized(currentValue)) {
            frame.virtualMachine.throwVariableUninitializedReferenceError();
        }
        writeVarRefValue(frame, varRefIndex, frame.pop());
        frame.pc = pc + op.getSize();
    }

    static void handlePutVarRefCheckInit(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int varRefIndex = frame.operandU16();
        JSValue currentValue = readVarRefValue(frame, varRefIndex);
        if (!frame.virtualMachine.isUninitialized(currentValue)) {
            frame.raiseReferenceError("variable is already initialized");
            return;
        }
        writeVarRefValue(frame, varRefIndex, frame.pop());
        frame.pc = pc + op.getSize();
    }

    static void handleSetArg(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(frame.operandU16(), frame.peek(0));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleSetArg0(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(0, frame.peek(0));
        frame.pc++;
    }

    static void handleSetArg1(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(1, frame.peek(0));
        frame.pc++;
    }

    static void handleSetArg2(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(2, frame.peek(0));
        frame.pc++;
    }

    static void handleSetArg3(Opcode op, StackFrame frame) {
        frame.virtualMachine.setArgumentValue(3, frame.peek(0));
        frame.pc++;
    }

    /** {@code SET_LOC} with a 16-bit index. Stack: value -> value */
    static void handleSetLoc(Opcode op, StackFrame frame) {
        frame.locals[frame.operandU16()] = frame.peek(0);
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleSetLoc0(Opcode op, StackFrame frame) {
        frame.locals[0] = frame.peek(0);
        frame.pc++;
    }

    static void handleSetLoc1(Opcode op, StackFrame frame) {
        frame.locals[1] = frame.peek(0);
        frame.pc++;
    }

    static void handleSetLoc2(Opcode op, StackFrame frame) {
        frame.locals[2] = frame.peek(0);
        frame.pc++;
    }

    static void handleSetLoc3(Opcode op, StackFrame frame) {
        frame.locals[3] = frame.peek(0);
        frame.pc++;
    }

    /** {@code SET_LOC8} with an 8-bit index. Stack: value -> value */
    static void handleSetLoc8(Opcode op, StackFrame frame) {
        frame.locals[frame.operandU8()] = frame.peek(0);
        frame.pc += 2;
    }

    static void handleSetLocCheck(Opcode op, StackFrame frame) {
        writeCheckedLocal(op, frame, false);
    }

    static void handleSetLocUninitialized(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        // Entering the scope that declares this binding again — a loop body's next iteration — starts a new
        // binding; closures from the previous entry keep the old one.
        frame.detachLocalVarRef(localIndex);
        frame.getLocals()[localIndex] = VirtualMachine.UNINITIALIZED_MARKER;
        frame.pc = pc + op.getSize();
    }

    static void handleSetVarRef(Opcode op, StackFrame frame) {
        frame.setVarRef(frame.operandU16(), frame.peek(0));
        frame.pc += OpcodeCodes.SIZE_U16;
    }

    static void handleSetVarRef0(Opcode op, StackFrame frame) {
        frame.setVarRef(0, frame.peek(0));
        frame.pc++;
    }

    static void handleSetVarRef1(Opcode op, StackFrame frame) {
        frame.setVarRef(1, frame.peek(0));
        frame.pc++;
    }

    static void handleSetVarRef2(Opcode op, StackFrame frame) {
        frame.setVarRef(2, frame.peek(0));
        frame.pc++;
    }

    static void handleSetVarRef3(Opcode op, StackFrame frame) {
        frame.setVarRef(3, frame.peek(0));
        frame.pc++;
    }

    /**
     * Whether a with statement's object binds a name: it has the property, and its {@code Symbol.unscopables} does not
     * block it (ES2024 Object Environment Records, HasBinding).
     */
    private static boolean hasWithBinding(JSObject withObject, String name) {
        JSPropertyKey key = JSPropertyKey.fromString(name);
        if (!withObject.has(key)) {
            return false;
        }
        return !(withObject.get(JSPropertyKey.fromSymbol(JSSymbol.UNSCOPABLES)) instanceof JSObject unscopables
                && JSTypeChecking.isTruthy(unscopables.get(key)));
    }

    /**
     * Whether a local named like a binding is visible to the running code from a frame nearer than the binding's, or
     * from the binding's frame itself, another local than the binding: a catch parameter or a block's binding is nearer
     * than a var of the frame's variable environment, which eval code declared. Only a hit asks this, so a lookup that
     * finds no dynamic binding pays nothing for it.
     */
    private static boolean isHiddenByVisibleLocal(StackFrame currentFrame, StackFrame bindingFrame, String name) {
        StackFrame frame = currentFrame.getLexicalParentFrame();
        DirectEvalScope scope = currentFrame.getLexicalParentScope();
        while (true) {
            String[] names = ((JSBytecodeFunction) frame.getFunction()).getBytecode().getLocalVarNames();
            int aliasIndex = frame == bindingFrame ? frame.getDynamicVarBindingAliasIndex(name) : -1;
            for (int localIndex : scope.getLocalIndexes()) {
                if (localIndex != aliasIndex && name.equals(names[localIndex])) {
                    return true;
                }
            }
            if (frame == bindingFrame) {
                return false;
            }
            scope = frame.getLexicalParentScope();
            frame = frame.getLexicalParentFrame();
        }
    }

    private static JSValue readNamedBindingValue(StackFrame frame, String variableName, JSValue value) {
        return value == VirtualMachine.UNINITIALIZED_MARKER
                ? uninitializedReference(frame.virtualMachine, variableName)
                : value;
    }

    private static JSValue readReference(StackFrame activeFrame, JSValue receiver, JSValue property) {
        VirtualMachine vm = activeFrame.virtualMachine;
        JSContext context = vm.context;
        JSPropertyKey key = JSPropertyKey.fromValue(context, property);
        String name = key != null && key.isString() ? key.asString() : null;
        boolean unresolved = receiver.isUndefined();
        JSObject object = unresolved ? null : vm.toObject(receiver);
        if (!unresolved && object == null) {
            vm.pendingException = context.throwTypeError("value has no property");
            return JSUndefined.INSTANCE;
        }
        if (name != null && (unresolved || object == context.getGlobalObject())) {
            StackFrame frame = findDynamicVarBindingFrame(activeFrame, name);
            if (frame != null) {
                JSValue value = frame.getDynamicVarBinding(name);
                return value != null ? value : JSUndefined.INSTANCE;
            }
            LexicalBinding lexicalBinding = findLexicalBinding(activeFrame, name);
            if (lexicalBinding != null) {
                return readNamedBindingValue(activeFrame, name, lexicalBinding.get(name));
            }
            JSValue lexicalValue = unresolved ? null : context.lookupGlobalLexicalBinding(name);
            if (lexicalValue != null) {
                return JSContext.isUninitializedGlobalLexicalBinding(lexicalValue)
                        ? uninitializedReference(vm, name)
                        : lexicalValue;
            }
        }
        if (unresolved || !object.has(key)) {
            undefinedReference(vm, key);
            return JSUndefined.INSTANCE;
        }
        return object.get(key);
    }

    private static JSValue readVariable(StackFrame frame, String variableName, JSPropertyKey propertyKey,
            boolean allowMissing) {
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(frame, variableName);
        if (dynamicBindingFrame != null) {
            JSValue variableValue = dynamicBindingFrame.getDynamicVarBinding(variableName);
            return variableValue != null ? variableValue : JSUndefined.INSTANCE;
        }
        // For ordinary reads, a name the eval overlay resolved is not up for reinterpretation: the overlay was
        // built from the caller's locals, captures and parameter environments in the order the
        // grammar gives them, and this scan knows only names. Letting the scan win meant a captured
        // outer binding beat a nearer one of the same name — a function expression named `n` nested
        // in the default initializer of another named `n` saw the outer function, not itself.
        // GET_VAR_UNDEF retains its closure-first lookup when that scan is enabled.
        if (shouldScanClosureVarRefsForGetVar(frame)
                && (allowMissing || !frame.virtualMachine.context.hasEvalOverlayBinding(variableName))) {
            // Check the closure VarRefs the running code can see lexically, so that eval() inside class
            // member functions can resolve the class inner name binding.
            VarRef closureVarRef = findLexicalClosureVarRef(frame, variableName);
            if (closureVarRef != null) {
                return readNamedBindingValue(frame, variableName, closureVarRef.get());
            }
        }
        JSContext context = frame.virtualMachine.context;
        JSObject globalObject = context.getGlobalObject();
        JSEvalOverlayBinding overlayBinding = resolveVisibleEvalOverlayBinding(frame, variableName);
        if (overlayBinding != null) {
            JSValue overlayValue = overlayBinding.get();
            if (overlayValue != null) {
                return readNamedBindingValue(frame, variableName, overlayValue);
            }
        }
        LexicalBinding lexicalBinding = findLexicalBinding(frame, variableName);
        if (lexicalBinding != null) {
            return readNamedBindingValue(frame, variableName, lexicalBinding.get(variableName));
        }
        JSModuleEnvironment moduleEnvironment = frame.getFunction().getModuleEnvironment();
        if (moduleEnvironment != null && moduleEnvironment.has(variableName)) {
            return moduleEnvironment.get(variableName);
        }
        JSValue lexicalValue = context.lookupGlobalLexicalBinding(variableName);
        if (lexicalValue != null) {
            return JSContext.isUninitializedGlobalLexicalBinding(lexicalValue)
                    ? uninitializedReference(frame.virtualMachine, variableName)
                    : lexicalValue;
        }
        JSValue variableValue;
        boolean hasProperty;
        if (context.hasEvalOverlayBinding(variableName)) {
            // An active eval overlays the name for code other than this, which reads the global property beneath.
            variableValue = context.getGlobalHiddenByEvalOverlay(variableName);
            hasProperty = variableValue != null;
            if (!hasProperty) {
                variableValue = JSUndefined.INSTANCE;
            }
        } else {
            variableValue = globalObject.get(propertyKey);
            hasProperty = !(variableValue instanceof JSUndefined) || globalObject.has(propertyKey);
        }
        if (!hasProperty && !shouldScanClosureVarRefsForGetVar(frame)) {
            VarRef closureVarRef = findLexicalClosureVarRef(frame, variableName);
            if (closureVarRef != null) {
                return readNamedBindingValue(frame, variableName, closureVarRef.get());
            }
        }
        if (!hasProperty && !allowMissing) {
            frame.virtualMachine.pendingException = context.throwReferenceError(variableName + " is not defined");
            return JSUndefined.INSTANCE;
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

    /**
     * The binding an active direct eval overlays for {@code name} as the running function sees it, or null. The
     * function sees an overlay when it is that eval's code, was created inside it, or runs an eval nested in it. A
     * function the eval merely calls, or one an earlier eval created, resolves its own free names, so a module's import
     * keeps its meaning there even while an unrelated overlay shadows the same name on the global object; and a
     * function created in an outer eval reads the outer caller's binding even while an inner eval's overlay holds the
     * global property for a local of its own.
     */
    private static JSEvalOverlayBinding resolveVisibleEvalOverlayBinding(StackFrame frame, String name) {
        JSFunction function = frame != null ? frame.getFunction() : null;
        JSEvalEnvironment environment = function != null ? function.getEvalEnvironment() : null;
        return environment == null ? null : frame.virtualMachine.context.resolveEvalOverlayBinding(name, environment);
    }

    private static boolean shouldScanClosureVarRefsForGetVar(StackFrame frame) {
        JSContext context = frame.virtualMachine.context;
        if (context.hasEvalOverlayFrames()) {
            return true;
        } else {
            JSFunction currentFunction = frame != null ? frame.getFunction() : null;
            if (currentFunction instanceof JSBytecodeFunction currentBytecodeFunction) {
                return currentBytecodeFunction.isEvalDynamicScopeLookupEnabled();
            } else {
                return false;
            }
        }
    }

    private static void undefinedReference(VirtualMachine vm, JSPropertyKey key) {
        String name = key != null ? key.toPropertyString() : "variable";
        vm.pendingException = vm.context.throwReferenceError(name + " is not defined");
    }

    private static JSValue uninitializedReference(VirtualMachine vm, String name) {
        vm.pendingException = vm.context.throwReferenceError("Cannot access '" + name + "' before initialization");
        return JSUndefined.INSTANCE;
    }

    private static void writeCheckedLocal(Opcode op, StackFrame frame, boolean pop) {
        int pc = frame.pc;
        int localIndex = frame.operandU16();
        JSValue[] localValues = frame.getLocals();
        if (frame.virtualMachine.isUninitialized(localValues[localIndex])) {
            frame.virtualMachine
                    .throwVariableUninitializedReferenceError(VirtualMachine.localVariableName(frame, localIndex));
        }
        localValues[localIndex] = pop ? frame.pop() : frame.peek(0);
        frame.pc = pc + op.getSize();
    }

    private static boolean writeDynamicReference(StackFrame activeFrame, String name, JSPropertyKey key,
            JSValue value) {
        StackFrame frame = findDynamicVarBindingFrame(activeFrame, name);
        if (frame == null) {
            LexicalBinding lexicalBinding = findLexicalBinding(activeFrame, name);
            if (lexicalBinding == null) {
                return false;
            }
            lexicalBinding.set(activeFrame.virtualMachine, name, value);
            return true;
        }
        frame.setDynamicVarBinding(name, value);
        JSContext context = activeFrame.virtualMachine.context;
        if (context.hasEvalOverlayFrames() && context.hasEvalOverlayBinding(name)) {
            context.getGlobalObject().set(key, value);
            activeFrame.capturePendingException();
        }
        return true;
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

    /**
     * A binding found by name in a frame that encloses the running code lexically.
     *
     * @param frame
     *            the frame
     * @param localIndex
     *            the slot of the frame's local, or -1 for a capture
     * @param captureIndex
     *            the index of the frame's function's capture, or -1 for a local or a binding an eval exposed
     * @param callerBinding
     *            the binding of its caller that the frame's eval exposed, or null for a local or a capture
     * @param constantCallerBinding
     *            whether {@code callerBinding} is constant
     * @param withObject
     *            the object of the with statement whose property the binding is, or null
     */
    private record LexicalBinding(StackFrame frame, int localIndex, int captureIndex, VarRef callerBinding,
            boolean constantCallerBinding, JSObject withObject) {
        JSValue get(String name) {
            if (withObject != null) {
                return withObject.get(JSPropertyKey.fromString(name));
            } else if (callerBinding != null) {
                return callerBinding.get();
            } else if (localIndex >= 0) {
                return frame.getLocals()[localIndex];
            } else {
                return frame.getVarRef(captureIndex);
            }
        }

        /**
         * Assign the binding, as PutValue does: a binding in its temporal dead zone throws a ReferenceError, a constant
         * a TypeError, and a named function expression's own name, which is immutable, throws one in strict code only.
         */
        void set(VirtualMachine vm, String name, JSValue value) {
            if (withObject != null) {
                withObject.set(JSPropertyKey.fromString(name), value);
                return;
            }
            if (VirtualMachine.isUninitializedMarker(get(name))) {
                uninitializedReference(vm, name);
                return;
            }
            // A binding found in a frame rather than among those the eval exposed is a named function expression's own
            // name, which is immutable: the eval exposed every other binding of its caller, and a var of eval code that
            // took the name over is a binding of the frame found before this.
            if (callerBinding != null && !constantCallerBinding) {
                callerBinding.set(value);
            } else if (constantCallerBinding || vm.context.isStrictMode()) {
                vm.pendingException = vm.context.throwTypeError("Assignment to constant variable.");
            }
        }
    }
}
