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

    private static StackFrame findDynamicVarBindingFrame(ExecutionContext executionContext, String variableName) {
        if (variableName == null || executionContext.frame == null) {
            return null;
        }
        StackFrame currentFrame = executionContext.frame;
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
    private static LexicalBinding findLexicalBinding(ExecutionContext executionContext, String variableName) {
        JSBytecodeFunction function = (JSBytecodeFunction) executionContext.frame.getFunction();
        if (!function.isEvalDynamicScopeLookupEnabled()) {
            return null;
        }
        JSContext context = executionContext.virtualMachine.context;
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
    private static VarRef findLexicalClosureVarRef(ExecutionContext executionContext, String variableName) {
        StackFrame frame = executionContext.frame;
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

    /**
     * {@code GET_ARG0}..{@code GET_ARG3} and {@code GET_ARG}, with the index and instruction size of each form fixed.
     */
    static void getArgument(ExecutionContext executionContext, int argumentIndex, int instructionSize) {
        executionContext.push(executionContext.virtualMachine.getArgumentValue(argumentIndex));
        executionContext.pc += instructionSize;
    }

    /**
     * {@code GET_LOC0}..{@code GET_LOC3}: push a local whose index the opcode itself encodes. Each compact form has its
     * own handler, so none decodes an operand width at run time. Stack: -> value
     */
    static void getLocal(ExecutionContext executionContext, int localIndex) {
        executionContext.push(executionContext.locals[localIndex]);
        executionContext.pc++;
    }

    static void handleCloseLoc(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int localIndex = executionContext.operandU16();
        executionContext.frame.closeLocal(localIndex);
        executionContext.pc = pc + op.getSize();
    }

    static void handleDeleteVar(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        String variableName = executionContext.bytecode.readAtom(pc + 1);
        boolean deleted;
        JSContext context = executionContext.virtualMachine.context;
        LexicalBinding lexicalBinding;
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(executionContext, variableName);
        if (dynamicBindingFrame != null) {
            deleted = deleteDynamicVarBinding(dynamicBindingFrame, variableName);
            if (deleted && context.hasEvalOverlayFrames() && context.hasEvalOverlayBinding(variableName)) {
                JSObject globalObject = context.getGlobalObject();
                PropertyKey variableKey = PropertyKey.fromString(variableName);
                globalObject.delete(variableKey);
                executionContext.capturePendingException();
            }
        } else if ((lexicalBinding = findLexicalBinding(executionContext, variableName)) != null) {
            // The bindings of enclosing functions are never deletable; a with statement's object's property may be.
            deleted = lexicalBinding.withObject() != null
                    && lexicalBinding.withObject().delete(PropertyKey.fromString(variableName));
        } else if (context.hasGlobalLexicalBinding(variableName)) {
            // Global lexical bindings are never deletable.
            deleted = false;
        } else {
            deleted = context.getGlobalObject().delete(PropertyKey.fromString(variableName));
        }
        executionContext.push(JSBoolean.valueOf(deleted));
        executionContext.pc = pc + op.getSize();
    }

    static void handleGetArg(Opcode op, ExecutionContext executionContext) {
        getArgument(executionContext, executionContext.operandU16(), 3);
    }

    /** {@code GET_LOC} with a 16-bit index. Stack: -> value */
    static void handleGetLoc(Opcode op, ExecutionContext executionContext) {
        executionContext.push(executionContext.locals[executionContext.operandU16()]);
        executionContext.pc += 3;
    }

    /** {@code GET_LOC8} with an 8-bit index. Stack: -> value */
    static void handleGetLoc8(Opcode op, ExecutionContext executionContext) {
        executionContext.push(executionContext.locals[executionContext.operandU8()]);
        executionContext.pc += 2;
    }

    static void handleGetLocCheck(Opcode op, ExecutionContext executionContext) {
        int localIndex = executionContext.operandU16();
        JSValue localValue = executionContext.frame.getLocals()[localIndex];
        if (executionContext.virtualMachine.isUninitialized(localValue)) {
            executionContext.virtualMachine.throwVariableUninitializedReferenceError(
                    VirtualMachine.localVariableName(executionContext.frame, localIndex));
        }
        executionContext.push(localValue);
        executionContext.advance(op);
    }

    /** Stack: receiver property -> receiver property value. A getter can run, so the value is pushed after it. */
    static void handleGetRefValue(Opcode op, ExecutionContext executionContext) {
        JSValue property = executionContext.peek(0);
        JSValue receiver = executionContext.peek(1);
        executionContext.push(readReference(executionContext, receiver, property));
        executionContext.advance(op);
    }

    static void handleGetVar(Opcode op, ExecutionContext executionContext) {
        handleGetVar(op, executionContext, false);
    }

    /**
     * Stack: ... -> ..., value. Both opcodes resolve the same binding kinds; GET_VAR_UNDEF permits an absent name for
     * typeof, but still rejects an uninitialized lexical binding.
     */
    private static void handleGetVar(Opcode op, ExecutionContext executionContext, boolean allowMissing) {
        // The operand is always an atom; closure variables have their own opcodes (GET_VAR_REF*).
        int atomIndex = executionContext.operandI32();
        Bytecode bytecode = executionContext.bytecode;
        JSValue value = readVariable(executionContext, bytecode.getAtom(atomIndex),
                bytecode.getCachedPropertyKey(atomIndex), allowMissing);
        executionContext.push(value);
        executionContext.advance(op);
    }

    static void handleGetVarRef(Opcode op, ExecutionContext executionContext) {
        int varRefIndex = executionContext.indexOperand(op, Opcode.GET_VAR_REF0);
        executionContext.push(readVarRefValue(executionContext, varRefIndex));
        executionContext.advance(op);
    }

    static void handleGetVarRefCheck(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int varRefIndex = executionContext.operandU16();
        JSValue value = readVarRefValue(executionContext, varRefIndex);
        if (executionContext.virtualMachine.isUninitialized(value)) {
            executionContext.virtualMachine.throwVariableUninitializedReferenceError();
        }
        executionContext.push(value);
        executionContext.pc = pc + op.getSize();
    }

    static void handleGetVarUndef(Opcode op, ExecutionContext executionContext) {
        handleGetVar(op, executionContext, true);
    }

    static void handleMakeScopedRef(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int atomIndex = executionContext.operandI32();
        int refIndex = executionContext.bytecode.readU16(pc + 5);
        String atomName = executionContext.bytecode.getAtom(atomIndex);
        JSObject referenceObject = executionContext.virtualMachine.createReferenceObject(op, refIndex, atomName);
        executionContext.push(referenceObject);
        executionContext.push(new JSString(atomName));
        executionContext.pc = pc + op.getSize();
    }

    static void handleMakeVarRef(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        String atomName = executionContext.bytecode.readAtom(pc + 1);
        JSContext context = executionContext.virtualMachine.context;
        PropertyKey key = PropertyKey.fromString(atomName);
        JSValue baseObject;
        JSModuleEnvironment moduleEnvironment = executionContext.frame.getFunction().getModuleEnvironment();
        JSEvalOverlayBinding overlayBinding = resolveVisibleEvalOverlayBinding(executionContext, atomName);
        LexicalBinding lexicalBinding;
        if (findDynamicVarBindingFrame(executionContext, atomName) != null) {
            baseObject = context.getGlobalObject();
        } else if (overlayBinding != null && (overlayBinding.isDisplaced() || context.getGlobalObject().has(key))) {
            // Inside the eval, a caller binding shadows an import of the same name, as it does for reads.
            baseObject = overlayBinding.referenceBase();
        } else if ((lexicalBinding = findLexicalBinding(executionContext, atomName)) != null) {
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
        executionContext.push(baseObject);
        executionContext.push(new JSString(atomName));
        executionContext.pc = pc + op.getSize();
    }

    static void handlePutArg(Opcode op, ExecutionContext executionContext) {
        int argumentIndex = executionContext.indexOperand(op, Opcode.PUT_ARG0);
        JSValue argumentValue = executionContext.pop();
        executionContext.virtualMachine.setArgumentValue(argumentIndex, argumentValue);
        executionContext.advance(op);
    }

    /** {@code PUT_LOC} with a 16-bit index. Stack: value -> */
    static void handlePutLoc(Opcode op, ExecutionContext executionContext) {
        executionContext.locals[executionContext.operandU16()] = executionContext.pop();
        executionContext.pc += 3;
    }

    /** {@code PUT_LOC8} with an 8-bit index. Stack: value -> */
    static void handlePutLoc8(Opcode op, ExecutionContext executionContext) {
        executionContext.locals[executionContext.operandU8()] = executionContext.pop();
        executionContext.pc += 2;
    }

    static void handlePutLocCheck(Opcode op, ExecutionContext executionContext) {
        writeCheckedLocal(op, executionContext, true);
    }

    static void handlePutLocCheckInit(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int localIndex = executionContext.operandU16();
        JSValue[] localValues = executionContext.frame.getLocals();
        if (!executionContext.virtualMachine.isUninitialized(localValues[localIndex])) {
            executionContext.raiseReferenceError("'this' can be initialized only once");
            return;
        }
        localValues[localIndex] = executionContext.pop();
        executionContext.pc = pc + op.getSize();
    }

    static void handlePutRefValue(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue setValue = (JSValue) stack[--sp];
        JSValue propertyValue = (JSValue) stack[--sp];
        JSValue objectValue = (JSValue) stack[--sp];
        JSContext context = executionContext.virtualMachine.context;
        PropertyKey key = PropertyKey.fromValue(executionContext.virtualMachine.context, propertyValue);
        String variableName = key != null && key.isString() ? key.asString() : null;

        if (variableName != null && objectValue.isUndefined()) {
            if (writeDynamicReference(executionContext, variableName, key, setValue)) {
                executionContext.finishOpcode(op, sp);
                return;
            }
        }

        if (objectValue.isUndefined()) {
            if (executionContext.virtualMachine.context.isStrictMode()) {
                undefinedReference(executionContext.virtualMachine, key);
                executionContext.finishOpcode(op, sp);
                return;
            }
            objectValue = executionContext.virtualMachine.context.getGlobalObject();
        }

        JSObject targetObject = executionContext.virtualMachine.toObject(objectValue);
        if (targetObject == null) {
            executionContext.virtualMachine.pendingException = executionContext.virtualMachine.context
                    .throwTypeError("value has no property");
            executionContext.finishOpcode(op, sp);
            return;
        }

        if (targetObject == context.getGlobalObject() && variableName != null) {
            if (writeDynamicReference(executionContext, variableName, key, setValue)) {
                executionContext.finishOpcode(op, sp);
                return;
            }
            if (variableName != null && context.hasGlobalLexicalBinding(variableName)) {
                if (!context.isGlobalLexicalBindingInitialized(variableName)) {
                    executionContext.virtualMachine.pendingException = context
                            .throwReferenceError("Cannot access '" + variableName + "' before initialization");
                    executionContext.finishOpcode(op, sp);
                    return;
                }
                if (context.hasGlobalConstDeclaration(variableName)) {
                    executionContext.virtualMachine.pendingException = context
                            .throwTypeError("Assignment to constant variable.");
                    executionContext.finishOpcode(op, sp);
                    return;
                }
                context.writeGlobalLexicalBinding(variableName, setValue);
                executionContext.finishOpcode(op, sp);
                return;
            }
        }

        if (!targetObject.has(key) && executionContext.virtualMachine.context.isStrictMode()) {
            undefinedReference(executionContext.virtualMachine, key);
            executionContext.finishOpcode(op, sp);
            return;
        }

        // Set flag so import overlay setters can detect bare variable assignment
        // and throw TypeError (ES2024: import bindings are immutable).
        if (targetObject == context.getGlobalObject()) {
            context.setInBareVariableAssignment(true);
        }
        try {
            if (targetObject instanceof JSProxy proxy) {
                proxy.proxySet(executionContext.virtualMachine.context, key, setValue);
            } else {
                targetObject.set(key, setValue);
            }
        } finally {
            context.setInBareVariableAssignment(false);
        }
        executionContext.virtualMachine.capturePendingExceptionFromContext(targetObject.getContext());
        executionContext.finishOpcode(op, sp);
    }

    static void handlePutVar(Opcode op, ExecutionContext executionContext) {
        // The operand is always an atom; closure variables have their own opcodes (PUT_VAR_REF*).
        int pc = executionContext.pc;
        int atomIndex = executionContext.operandI32();
        String variableName = executionContext.bytecode.getAtom(atomIndex);
        JSValue value = executionContext.pop();
        JSContext context = executionContext.virtualMachine.context;
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(executionContext, variableName);
        if (dynamicBindingFrame != null) {
            dynamicBindingFrame.setDynamicVarBinding(variableName, value);
            if (context.hasEvalOverlayFrames() && context.hasEvalOverlayBinding(variableName)) {
                JSObject globalObject = context.getGlobalObject();
                PropertyKey variableKey = executionContext.bytecode.getCachedPropertyKey(atomIndex);
                globalObject.set(variableKey, value);
                executionContext.capturePendingException();
            }
            executionContext.pc = pc + op.getSize();
            return;
        }
        PropertyKey variableKey = executionContext.bytecode.getCachedPropertyKey(atomIndex);
        JSObject globalObject = context.getGlobalObject();
        JSEvalOverlayBinding overlayBinding = resolveVisibleEvalOverlayBinding(executionContext, variableName);
        if (overlayBinding != null && (overlayBinding.isDisplaced() || globalObject.has(variableKey))) {
            // Inside the eval, the caller's binding comes before the module's imports, in the order reads resolve
            // them: a local that shadows an import takes the assignment instead of the import rejecting it.
            overlayBinding.set(value);
            executionContext.capturePendingException();
            executionContext.pc = pc + op.getSize();
            return;
        }
        LexicalBinding lexicalBinding = findLexicalBinding(executionContext, variableName);
        if (lexicalBinding != null) {
            lexicalBinding.set(executionContext.virtualMachine, variableName, value);
            executionContext.pc = pc + op.getSize();
            return;
        }
        JSModuleEnvironment moduleEnvironment = executionContext.frame.getFunction().getModuleEnvironment();
        if (moduleEnvironment != null && moduleEnvironment.has(variableName)) {
            executionContext.virtualMachine.pendingException = context
                    .throwTypeError("Assignment to constant variable.");
            executionContext.pc = pc + op.getSize();
            return;
        }
        JSValue lexicalValue = context.lookupGlobalLexicalBinding(variableName);
        if (lexicalValue != null) {
            if (!JSContext.isUninitializedGlobalLexicalBinding(lexicalValue)
                    && context.hasGlobalConstDeclaration(variableName)) {
                executionContext.virtualMachine.pendingException = context
                        .throwTypeError("Assignment to constant variable.");
                executionContext.pc = pc + op.getSize();
                return;
            }
            context.writeGlobalLexicalBinding(variableName, value);
            executionContext.pc = pc + op.getSize();
            return;
        }
        if (context.consumeGlobalFunctionBindingInitialization(variableName)) {
            PropertyDescriptor functionDescriptor = new PropertyDescriptor();
            functionDescriptor.setValue(value);
            PropertyDescriptor existingDescriptor = globalObject.getOwnPropertyDescriptor(variableKey);
            if (existingDescriptor == null || existingDescriptor.isConfigurable()) {
                functionDescriptor.setWritable(true);
                functionDescriptor.setEnumerable(true);
                functionDescriptor.setConfigurable(context.isActiveGlobalFunctionBindingConfigurable());
            }
            globalObject.defineProperty(variableKey, functionDescriptor);
            executionContext.capturePendingException();
            executionContext.pc = pc + op.getSize();
            return;
        }
        if (overlayBinding == null && context.hasEvalOverlayBinding(variableName)) {
            // An active eval overlays the name for code other than this: the var or function declaration of a script
            // run meanwhile initializes the global property beneath. A binding the code sees, even one eval code has
            // deleted, is not beneath: an Annex B function of the eval code makes it again.
            context.setGlobalHiddenByEvalOverlay(variableName, value);
            executionContext.pc = pc + op.getSize();
            return;
        }
        if (context.isStrictMode() && !globalObject.has(variableKey)) {
            executionContext.virtualMachine.pendingException = context
                    .throwReferenceError(variableName + " is not defined");
            executionContext.pc = pc + op.getSize();
            return;
        }
        // Set flag so import overlay setters can detect bare variable assignment
        context.setInBareVariableAssignment(true);
        try {
            globalObject.set(variableKey, value);
        } finally {
            context.setInBareVariableAssignment(false);
        }
        executionContext.capturePendingException();
        executionContext.pc = pc + op.getSize();
    }

    static void handlePutVarInit(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int varRefIndex = executionContext.operandU16();
        JSValue value = executionContext.pop();
        executionContext.frame.setVarRef(varRefIndex, value);
        executionContext.pc = pc + op.getSize();
    }

    static void handlePutVarRef(Opcode op, ExecutionContext executionContext) {
        int varRefIndex = executionContext.indexOperand(op, Opcode.PUT_VAR_REF0);
        JSValue value = executionContext.pop();
        writeVarRefValue(executionContext, varRefIndex, value);
        executionContext.advance(op);
    }

    static void handlePutVarRefCheck(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int varRefIndex = executionContext.operandU16();
        JSValue currentValue = readVarRefValue(executionContext, varRefIndex);
        if (executionContext.virtualMachine.isUninitialized(currentValue)) {
            executionContext.virtualMachine.throwVariableUninitializedReferenceError();
        }
        writeVarRefValue(executionContext, varRefIndex, executionContext.pop());
        executionContext.pc = pc + op.getSize();
    }

    static void handlePutVarRefCheckInit(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int varRefIndex = executionContext.operandU16();
        JSValue currentValue = readVarRefValue(executionContext, varRefIndex);
        if (!executionContext.virtualMachine.isUninitialized(currentValue)) {
            executionContext.raiseReferenceError("variable is already initialized");
            return;
        }
        writeVarRefValue(executionContext, varRefIndex, executionContext.pop());
        executionContext.pc = pc + op.getSize();
    }

    static void handleSetArg(Opcode op, ExecutionContext executionContext) {
        int argumentIndex = executionContext.indexOperand(op, Opcode.SET_ARG0);
        executionContext.virtualMachine.setArgumentValue(argumentIndex, executionContext.peek(0));
        executionContext.advance(op);
    }

    /** {@code SET_LOC} with a 16-bit index. Stack: value -> value */
    static void handleSetLoc(Opcode op, ExecutionContext executionContext) {
        executionContext.locals[executionContext.operandU16()] = executionContext.peek(0);
        executionContext.pc += 3;
    }

    /** {@code SET_LOC8} with an 8-bit index. Stack: value -> value */
    static void handleSetLoc8(Opcode op, ExecutionContext executionContext) {
        executionContext.locals[executionContext.operandU8()] = executionContext.peek(0);
        executionContext.pc += 2;
    }

    static void handleSetLocCheck(Opcode op, ExecutionContext executionContext) {
        writeCheckedLocal(op, executionContext, false);
    }

    static void handleSetLocUninitialized(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int localIndex = executionContext.operandU16();
        // Entering the scope that declares this binding again — a loop body's next iteration — starts a new
        // binding; closures from the previous entry keep the old one.
        executionContext.frame.detachLocalVarRef(localIndex);
        executionContext.frame.getLocals()[localIndex] = VirtualMachine.UNINITIALIZED_MARKER;
        executionContext.pc = pc + op.getSize();
    }

    static void handleSetVarRef(Opcode op, ExecutionContext executionContext) {
        int varRefIndex = executionContext.indexOperand(op, Opcode.SET_VAR_REF0);
        executionContext.frame.setVarRef(varRefIndex, executionContext.peek(0));
        executionContext.advance(op);
    }

    /**
     * Whether a with statement's object binds a name: it has the property, and its {@code Symbol.unscopables} does not
     * block it (ES2024 Object Environment Records, HasBinding).
     */
    private static boolean hasWithBinding(JSObject withObject, String name) {
        PropertyKey key = PropertyKey.fromString(name);
        if (!withObject.has(key)) {
            return false;
        }
        return !(withObject.get(PropertyKey.fromSymbol(JSSymbol.UNSCOPABLES)) instanceof JSObject unscopables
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

    /** {@code PUT_LOC0}..{@code PUT_LOC3}. Stack: value -> */
    static void putLocal(ExecutionContext executionContext, int localIndex) {
        executionContext.locals[localIndex] = executionContext.pop();
        executionContext.pc++;
    }

    private static JSValue readNamedBindingValue(ExecutionContext executionContext, String variableName,
            JSValue value) {
        return value == VirtualMachine.UNINITIALIZED_MARKER
                ? uninitializedReference(executionContext.virtualMachine, variableName)
                : value;
    }

    private static JSValue readReference(ExecutionContext executionContext, JSValue receiver, JSValue property) {
        VirtualMachine vm = executionContext.virtualMachine;
        JSContext context = vm.context;
        PropertyKey key = PropertyKey.fromValue(context, property);
        String name = key != null && key.isString() ? key.asString() : null;
        boolean unresolved = receiver.isUndefined();
        JSObject object = unresolved ? null : vm.toObject(receiver);
        if (!unresolved && object == null) {
            vm.pendingException = context.throwTypeError("value has no property");
            return JSUndefined.INSTANCE;
        }
        if (name != null && (unresolved || object == context.getGlobalObject())) {
            StackFrame frame = findDynamicVarBindingFrame(executionContext, name);
            if (frame != null) {
                JSValue value = frame.getDynamicVarBinding(name);
                return value != null ? value : JSUndefined.INSTANCE;
            }
            LexicalBinding lexicalBinding = findLexicalBinding(executionContext, name);
            if (lexicalBinding != null) {
                return readNamedBindingValue(executionContext, name, lexicalBinding.get(name));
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

    private static JSValue readVariable(ExecutionContext executionContext, String variableName, PropertyKey propertyKey,
            boolean allowMissing) {
        StackFrame dynamicBindingFrame = findDynamicVarBindingFrame(executionContext, variableName);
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
        if (shouldScanClosureVarRefsForGetVar(executionContext)
                && (allowMissing || !executionContext.virtualMachine.context.hasEvalOverlayBinding(variableName))) {
            // Check the closure VarRefs the running code can see lexically, so that eval() inside class
            // member functions can resolve the class inner name binding.
            VarRef closureVarRef = findLexicalClosureVarRef(executionContext, variableName);
            if (closureVarRef != null) {
                return readNamedBindingValue(executionContext, variableName, closureVarRef.get());
            }
        }
        JSContext context = executionContext.virtualMachine.context;
        JSObject globalObject = context.getGlobalObject();
        JSEvalOverlayBinding overlayBinding = resolveVisibleEvalOverlayBinding(executionContext, variableName);
        if (overlayBinding != null) {
            JSValue overlayValue = overlayBinding.get();
            if (overlayValue != null) {
                return readNamedBindingValue(executionContext, variableName, overlayValue);
            }
        }
        LexicalBinding lexicalBinding = findLexicalBinding(executionContext, variableName);
        if (lexicalBinding != null) {
            return readNamedBindingValue(executionContext, variableName, lexicalBinding.get(variableName));
        }
        JSModuleEnvironment moduleEnvironment = executionContext.frame.getFunction().getModuleEnvironment();
        if (moduleEnvironment != null && moduleEnvironment.has(variableName)) {
            return moduleEnvironment.get(variableName);
        }
        JSValue lexicalValue = context.lookupGlobalLexicalBinding(variableName);
        if (lexicalValue != null) {
            return JSContext.isUninitializedGlobalLexicalBinding(lexicalValue)
                    ? uninitializedReference(executionContext.virtualMachine, variableName)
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
        if (!hasProperty && !shouldScanClosureVarRefsForGetVar(executionContext)) {
            VarRef closureVarRef = findLexicalClosureVarRef(executionContext, variableName);
            if (closureVarRef != null) {
                return readNamedBindingValue(executionContext, variableName, closureVarRef.get());
            }
        }
        if (!hasProperty && !allowMissing) {
            executionContext.virtualMachine.pendingException = context
                    .throwReferenceError(variableName + " is not defined");
            return JSUndefined.INSTANCE;
        }
        return variableValue;
    }

    private static JSValue readVarRefValue(ExecutionContext executionContext, int varRefIndex) {
        String capturedVarName = null;
        if (executionContext.frame.getFunction() instanceof JSBytecodeFunction bytecodeFunction) {
            capturedVarName = bytecodeFunction.getCapturedVarName(varRefIndex);
        }
        if (capturedVarName != null && executionContext.frame.hasDynamicVarBinding(capturedVarName)) {
            JSValue dynamicValue = executionContext.frame.getDynamicVarBinding(capturedVarName);
            return dynamicValue != null ? dynamicValue : JSUndefined.INSTANCE;
        }
        return executionContext.frame.getVarRef(varRefIndex);
    }

    private static StackFrame resolveEvalDynamicScopeFrameForCurrentFunction(ExecutionContext executionContext) {
        if (executionContext.frame == null
                || !(executionContext.frame.getFunction() instanceof JSBytecodeFunction currentBytecodeFunction)
                || !currentBytecodeFunction.isEvalDynamicScopeLookupEnabled()) {
            return null;
        }
        return currentBytecodeFunction.getEvalDynamicScopeFrame();
    }

    /**
     * The binding an active direct eval overlays for {@code name} as the running function sees it, or null. The
     * function sees an overlay when it is that eval's code, was created inside it, or runs an eval nested in it. A
     * function the eval merely calls, or one an earlier eval created, resolves its own free names, so a module's import
     * keeps its meaning there even while an unrelated overlay shadows the same name on the global object; and a
     * function created in an outer eval reads the outer caller's binding even while an inner eval's overlay holds the
     * global property for a local of its own.
     */
    private static JSEvalOverlayBinding resolveVisibleEvalOverlayBinding(ExecutionContext executionContext,
            String name) {
        JSFunction function = executionContext.frame != null ? executionContext.frame.getFunction() : null;
        JSEvalEnvironment environment = function != null ? function.getEvalEnvironment() : null;
        return environment == null
                ? null
                : executionContext.virtualMachine.context.resolveEvalOverlayBinding(name, environment);
    }

    /** {@code SET_LOC0}..{@code SET_LOC3}. Stack: value -> value */
    static void setLocal(ExecutionContext executionContext, int localIndex) {
        executionContext.locals[localIndex] = executionContext.peek(0);
        executionContext.pc++;
    }

    private static boolean shouldScanClosureVarRefsForGetVar(ExecutionContext executionContext) {
        JSContext context = executionContext.virtualMachine.context;
        if (context.hasEvalOverlayFrames()) {
            return true;
        } else {
            JSFunction currentFunction = executionContext.frame != null ? executionContext.frame.getFunction() : null;
            if (currentFunction instanceof JSBytecodeFunction currentBytecodeFunction) {
                return currentBytecodeFunction.isEvalDynamicScopeLookupEnabled();
            } else {
                return false;
            }
        }
    }

    private static void undefinedReference(VirtualMachine vm, PropertyKey key) {
        String name = key != null ? key.toPropertyString() : "variable";
        vm.pendingException = vm.context.throwReferenceError(name + " is not defined");
    }

    private static JSValue uninitializedReference(VirtualMachine vm, String name) {
        vm.pendingException = vm.context.throwReferenceError("Cannot access '" + name + "' before initialization");
        return JSUndefined.INSTANCE;
    }

    private static void writeCheckedLocal(Opcode op, ExecutionContext executionContext, boolean pop) {
        int pc = executionContext.pc;
        int localIndex = executionContext.operandU16();
        JSValue[] localValues = executionContext.frame.getLocals();
        if (executionContext.virtualMachine.isUninitialized(localValues[localIndex])) {
            executionContext.virtualMachine.throwVariableUninitializedReferenceError(
                    VirtualMachine.localVariableName(executionContext.frame, localIndex));
        }
        localValues[localIndex] = pop ? executionContext.pop() : executionContext.peek(0);
        executionContext.pc = pc + op.getSize();
    }

    private static boolean writeDynamicReference(ExecutionContext executionContext, String name, PropertyKey key,
            JSValue value) {
        StackFrame frame = findDynamicVarBindingFrame(executionContext, name);
        if (frame == null) {
            LexicalBinding lexicalBinding = findLexicalBinding(executionContext, name);
            if (lexicalBinding == null) {
                return false;
            }
            lexicalBinding.set(executionContext.virtualMachine, name, value);
            return true;
        }
        frame.setDynamicVarBinding(name, value);
        JSContext context = executionContext.virtualMachine.context;
        if (context.hasEvalOverlayFrames() && context.hasEvalOverlayBinding(name)) {
            context.getGlobalObject().set(key, value);
            executionContext.capturePendingException();
        }
        return true;
    }

    private static void writeVarRefValue(ExecutionContext executionContext, int varRefIndex, JSValue value) {
        String capturedVarName = null;
        if (executionContext.frame.getFunction() instanceof JSBytecodeFunction bytecodeFunction) {
            capturedVarName = bytecodeFunction.getCapturedVarName(varRefIndex);
        }
        if (capturedVarName != null && executionContext.frame.hasDynamicVarBinding(capturedVarName)) {
            executionContext.frame.setDynamicVarBinding(capturedVarName, value);
            return;
        }
        executionContext.frame.setVarRef(varRefIndex, value);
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
                return withObject.get(PropertyKey.fromString(name));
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
                withObject.set(PropertyKey.fromString(name), value);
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
