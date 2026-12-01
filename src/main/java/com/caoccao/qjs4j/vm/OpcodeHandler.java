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
import com.caoccao.qjs4j.core.error.JSStackFrame;
import com.caoccao.qjs4j.core.regexp.JSRegExp;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import java.util.IdentityHashMap;
import java.util.Set;

public final class OpcodeHandler {

    private static final JSString TYPEOF_BIGINT = new JSString("bigint");
    private static final JSString TYPEOF_BOOLEAN = new JSString("boolean");
    private static final JSString TYPEOF_FUNCTION = new JSString("function");
    private static final JSString TYPEOF_NUMBER = new JSString("number");
    private static final JSString TYPEOF_OBJECT = new JSString("object");
    private static final JSString TYPEOF_STRING = new JSString("string");
    private static final JSString TYPEOF_SYMBOL = new JSString("symbol");
    private static final JSString TYPEOF_UNDEFINED = new JSString("undefined");

    private OpcodeHandler() {
    }

    static void branchIf(Opcode op, ExecutionContext ctx, boolean expected, boolean shortOffset) {
        int pc = ctx.pc;
        int next = pc + op.getSize();
        if (JSTypeChecking.isTruthy(ctx.pop()) == expected) {
            next += shortOffset ? ctx.instructions[pc + 1] : ctx.bytecode.readU32(pc + 1);
        }
        ctx.pc = next;
    }

    /**
     * Create VarRef array from capture source info during FCLOSURE. For LOCAL sources, creates/reuses a VarRef pointing
     * to the parent's local slot: for a function the parameter list creates, one of its own that an eval in the body
     * can part from the body's (StackFrame.getOrCreateParameterVarRef). For VAR_REF sources, shares the parent's
     * existing VarRef.
     */
    private static VarRef[] createVarRefsFromCaptures(int[] captureInfos, StackFrame parentFrame,
            boolean createdByParameterList) {
        VarRef[] varRefs = new VarRef[captureInfos.length];
        for (int i = 0; i < captureInfos.length; i++) {
            int info = captureInfos[i];
            if (info >= 0) {
                // LOCAL capture: create/reuse VarRef pointing to parent's local slot
                varRefs[i] = createdByParameterList
                        ? parentFrame.getOrCreateParameterVarRef(info)
                        : parentFrame.getOrCreateLocalVarRef(info);
            } else {
                // VAR_REF capture: share parent's existing VarRef
                int varRefIndex = -(info + 1);
                VarRef parentRef = parentFrame.getVarRefCell(varRefIndex);
                if (parentRef != null) {
                    varRefs[i] = parentRef;
                } else {
                    // Fallback: create standalone VarRef with current value
                    varRefs[i] = new VarRef(parentFrame.getVarRef(varRefIndex));
                }
            }
        }
        return varRefs;
    }

    /**
     * The private-name remap of the class being defined in this frame, found on the frame's own operand stack, or the
     * remap the running function was created with.
     * <p>
     * Only a frame that has started defining a class with private names searches its operand stack: in any other frame
     * no remap there belongs to a class being defined, and searching made creating each of n callbacks in one argument
     * list visit the n - 1 created before it. The search stops at the frame's stack base: below it are the callers'
     * operand stacks, and walking them would make creating a closure cost time in proportion to the call depth and
     * could pick up a remap from an unrelated class definition further up the stack.
     */
    private static IdentityHashMap<JSSymbol, JSSymbol> getActivePrivateSymbolRemap(ExecutionContext executionContext,
            int sp) {
        if (executionContext.frame.isDefiningPrivateNameClass()) {
            JSStackValue[] stack = executionContext.stack();
            for (int i = sp - 1; i >= executionContext.frameStackBase; i--) {
                if (stack[i] instanceof JSBytecodeFunction stackFunction) {
                    IdentityHashMap<JSSymbol, JSSymbol> stackRemap = stackFunction.getClassPrivateSymbolRemap();
                    if (stackRemap != null && !stackRemap.isEmpty()) {
                        return stackRemap;
                    }
                }
            }
        }
        if (executionContext.frame.getFunction() instanceof JSBytecodeFunction frameFunction) {
            IdentityHashMap<JSSymbol, JSSymbol> frameRemap = frameFunction.getClassPrivateSymbolRemap();
            if (frameRemap != null && !frameRemap.isEmpty()) {
                return frameRemap;
            }
        }
        return null;
    }

    static void handleArrayFrom(Opcode op, ExecutionContext executionContext) {
        int count = executionContext.operandU16();
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;

        JSValue[] elements = new JSValue[count];
        for (int i = count - 1; i >= 0; i--) {
            elements[i] = (JSValue) stack[--sp];
        }
        // The array takes the operand copy as its dense storage instead of appending each element. With no elements
        // the opcode grows the stack, so the array goes through the checked push.
        executionContext.sp = sp;
        executionContext.push(executionContext.virtualMachine.context.createJSArray(elements, true));
        executionContext.advance(op);
    }

    static void handleCatch(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int rawCatchOffset = executionContext.bytecode.readI32(pc + 1);
        boolean isFinally = (rawCatchOffset & BytecodeOperands.CATCH_FINALLY_FLAG) != 0;
        int catchOffset = rawCatchOffset & ~BytecodeOperands.CATCH_FINALLY_FLAG;
        int catchHandlerProgramCounter = pc + op.getSize() + catchOffset;
        executionContext.pushStackValue(
                executionContext.bytecode.getCatchOffsetMarker(pc, catchHandlerProgramCounter, isFinally));
        executionContext.pc = pc + op.getSize();
    }

    static void handleCopyDataProperties(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int mask = executionContext.operandU8();
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue targetValue = (JSValue) stack[sp - 1 - (mask & BytecodeOperands.COPY_DATA_PROPERTIES_TARGET_MASK)];
        JSValue sourceValue = (JSValue) stack[sp - 1 - ((mask >> BytecodeOperands.COPY_DATA_PROPERTIES_SOURCE_SHIFT)
                & BytecodeOperands.COPY_DATA_PROPERTIES_OFFSET_MASK)];
        JSValue excludeListValue = (JSValue) stack[sp - 1
                - ((mask >> BytecodeOperands.COPY_DATA_PROPERTIES_EXCLUDED_SHIFT)
                        & BytecodeOperands.COPY_DATA_PROPERTIES_OFFSET_MASK)];
        executionContext.virtualMachine.copyDataProperties(targetValue, sourceValue, excludeListValue);
        executionContext.pc = pc + op.getSize();
    }

    static void handleFclosure(Opcode op, ExecutionContext executionContext) {
        pushClosure(op, executionContext, executionContext.bytecode.readU32(executionContext.pc + 1), true);
    }

    static void handleFclosure8(Opcode op, ExecutionContext executionContext) {
        pushClosure(op, executionContext, executionContext.bytecode.readU8(executionContext.pc + 1), false);
    }

    static void handleGosub(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int offset = executionContext.operandI32();
        // Push return address (instruction after this GOSUB) onto the stack
        int returnAddress = pc + op.getSize();
        executionContext.pushStackValue(executionContext.bytecode.getReturnAddressMarker(pc, returnAddress));
        // Jump to the finally block
        executionContext.pc = pc + op.getSize() + offset;
    }

    static void handleIn(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        if (!(right instanceof JSObject jsObj)) {
            executionContext.failStackTypeError(op, "invalid 'in' operand");
            return;
        }
        PropertyKey key = PropertyKey.fromValue(executionContext.virtualMachine.context, left);
        if (executionContext.capturePendingException()) {
            operandStack.push(JSUndefined.INSTANCE);
        } else {
            boolean result = jsObj.has(key);
            if (executionContext.capturePendingException()) {
                operandStack.push(JSUndefined.INSTANCE);
            } else {
                operandStack.push(JSBoolean.valueOf(result));
            }
        }
        executionContext.finishStackOpcode(op);
    }

    static void handleInstanceof(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();

        // Per ECMAScript spec, right must be an object
        if (!(right instanceof JSObject constructor)) {
            executionContext.failStackTypeError(op, "Right-hand side of instanceof is not an object");
            return;
        }

        JSValue hasInstanceMethod = constructor.get(PropertyKey.SYMBOL_HAS_INSTANCE);
        if (executionContext.capturePendingException()) {
            operandStack.push(JSUndefined.INSTANCE);
            executionContext.finishStackOpcode(op);
            return;
        }
        if (!(hasInstanceMethod instanceof JSUndefined) && !(hasInstanceMethod instanceof JSNull)) {
            if (!(hasInstanceMethod instanceof JSFunction hasInstanceFunction)) {
                executionContext.failStackTypeError(op, "@@hasInstance is not callable");
                return;
            }
            JSValue result = hasInstanceFunction.call(executionContext.virtualMachine.context, right,
                    executionContext.virtualMachine.singleArg(left));
            if (executionContext.capturePendingException()) {
                operandStack.push(JSUndefined.INSTANCE);
                executionContext.finishStackOpcode(op);
                return;
            }
            operandStack.push(JSTypeConversions.toBoolean(result) == JSBoolean.TRUE ? JSBoolean.TRUE : JSBoolean.FALSE);
        } else {
            boolean callable = right instanceof JSFunction;
            if (right instanceof JSProxy proxy && JSTypeChecking.isFunction(proxy.getTarget())) {
                callable = true;
            }
            if (!callable) {
                executionContext.failStackTypeError(op, "Right-hand side of instanceof is not callable");
                return;
            }
            try {
                operandStack.push(executionContext.virtualMachine.ordinaryHasInstance(right, left)
                        ? JSBoolean.TRUE
                        : JSBoolean.FALSE);
            } catch (JSVirtualMachineException e) {
                executionContext.virtualMachine.captureVMException(e);
                operandStack.push(JSUndefined.INSTANCE);
            }
        }
        executionContext.finishStackOpcode(op);
    }

    static void handleInvalid(Opcode op, ExecutionContext executionContext) {
        // A byte that decodes to no instruction means miscompiled or corrupted bytecode. That is an
        // engine defect, so it must not be routed to the script's catch handlers as if it were a
        // guest error. Report the surrounding bytes: 0x00 doubles as the extended-opcode prefix, so
        // a trailing 0x00 and a truncated two-byte instruction look identical without them.
        int pc = executionContext.pc;
        byte[] instructions = executionContext.instructions;
        StringBuilder message = new StringBuilder("Internal engine error: invalid opcode at pc=").append(pc)
                .append(" (bytes:");
        for (int offset = pc; offset < Math.min(instructions.length, pc + 4); offset++) {
            message.append(String.format(" %02x", instructions[offset] & 0xFF));
        }
        message.append(", length=").append(instructions.length).append(')');
        throw new JSTerminationException(message.toString());
    }

    static void handleIsNull(Opcode op, ExecutionContext executionContext) {
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(value.isNull());
        executionContext.advance(op);
    }

    static void handleIsUndefined(Opcode op, ExecutionContext executionContext) {
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(value.isUndefined());
        executionContext.advance(op);
    }

    static void handleIsUndefinedOrNull(Opcode op, ExecutionContext executionContext) {
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(JSTypeChecking.isNullish(value));
        executionContext.advance(op);
    }

    static void handleLogicalNot(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue operand = operandStack.pop();
        boolean result = JSTypeConversions.toBoolean(operand) == JSBoolean.FALSE;
        operandStack.push(JSBoolean.valueOf(result));
        executionContext.finishStackOpcode(op);
    }

    static void handleNipCatch(Opcode op, ExecutionContext executionContext) {
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue returnValue = (JSValue) stack[--sp];
        boolean foundCatchMarker = false;
        while (sp > executionContext.frameStackBase) {
            JSStackValue stackValue = stack[--sp];
            if (stackValue instanceof JSCatchOffset) {
                foundCatchMarker = true;
                break;
            }
        }
        if (!foundCatchMarker) {
            executionContext.setErrorAsPending(executionContext.virtualMachine.context.throwError("nip_catch"));
            return;
        }
        stack[sp++] = returnValue;
        executionContext.finishOpcode(op, sp);
    }

    static void handleNop(Opcode op, ExecutionContext executionContext) {
        executionContext.advance(op);
    }

    static void handleNull(Opcode op, ExecutionContext executionContext) {
        executionContext.push(JSNull.INSTANCE);
        executionContext.pc++;
    }

    static void handleObjectNew(Opcode op, ExecutionContext executionContext) {
        executionContext.push(executionContext.virtualMachine.context.createJSObject());
        executionContext.advance(op);
    }

    static void handlePushAtomValue(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int atomIndex = executionContext.operandI32();
        // Emitted only for a program's or eval's top-level var initialization, which runs once: no cache.
        executionContext.push(new JSString(executionContext.bytecode.getAtom(atomIndex)));
        executionContext.pc = pc + op.getSize();
    }

    static void handlePushBigintI32(Opcode op, ExecutionContext executionContext) {
        executionContext.push(new JSBigInt(executionContext.bytecode.readI32(executionContext.pc + 1)));
        executionContext.advance(op);
    }

    static void handlePushConst(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int constIndex = op == Opcode.PUSH_CONST8
                ? executionContext.bytecode.readU8(pc + 1)
                : executionContext.bytecode.readU32(pc + 1);
        JSValue constantValue = executionContext.bytecode.getConstants()[constIndex];
        if (constantValue instanceof JSSymbol symbol) {
            IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = getActivePrivateSymbolRemap(executionContext,
                    executionContext.sp);
            if (symbolRemap != null) {
                JSSymbol remappedSymbol = symbolRemap.get(symbol);
                if (remappedSymbol != null) {
                    constantValue = remappedSymbol;
                }
            }
        }
        executionContext.virtualMachine.initializeConstantValueIfNeeded(constantValue);
        executionContext.push(constantValue);
        executionContext.pc = pc + op.getSize();
    }

    static void handlePushEmptyString(Opcode op, ExecutionContext executionContext) {
        executionContext.push(JSString.EMPTY);
        executionContext.pc++;
    }

    static void handlePushFalse(Opcode op, ExecutionContext executionContext) {
        executionContext.push(JSBoolean.FALSE);
        executionContext.pc++;
    }

    static void handlePushThis(Opcode op, ExecutionContext executionContext) {
        VarRef derivedThisRef = executionContext.frame.getDerivedThisRef();
        if (derivedThisRef != null) {
            JSValue thisValue = derivedThisRef.get();
            if (executionContext.virtualMachine.isUninitialized(thisValue)) {
                executionContext.raiseReferenceError(
                        "Must call super constructor in derived class before accessing 'this' or returning from derived constructor");
                executionContext.push(JSUndefined.INSTANCE);
                executionContext.advance(op);
                return;
            }
            executionContext.push(thisValue);
        } else {
            executionContext.push(executionContext.frame.getThisArg());
        }
        executionContext.advance(op);
    }

    static void handlePushTrue(Opcode op, ExecutionContext executionContext) {
        executionContext.push(JSBoolean.TRUE);
        executionContext.pc++;
    }

    static void handleRegexp(Opcode op, ExecutionContext executionContext) {
        // Read constant index from instruction argument
        int pc = executionContext.pc;
        int constIndex = executionContext.operandI32();
        JSValue template = executionContext.bytecode.getConstants()[constIndex];
        if (template instanceof JSRegExp templateRegExp) {
            // Create a new JSRegExp from the template's pattern and flags
            JSRegExp newRegExp = executionContext.virtualMachine.context.createJSRegExp(templateRegExp.getPattern(),
                    templateRegExp.getFlags());
            executionContext.push(newRegExp);
        } else {
            throw new JSEngineInvariantException("REGEXP constant is not a JSRegExp");
        }
        executionContext.pc = pc + op.getSize();
    }

    static void handleRest(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int firstRestArgumentIndex = executionContext.operandU16();
        JSValue[] functionArguments = executionContext.frame.getArguments();
        int argumentCount = functionArguments.length;
        int restStartIndex = Math.min(firstRestArgumentIndex, argumentCount);
        int restCount = argumentCount - restStartIndex;
        JSValue[] restArguments = new JSValue[restCount];
        System.arraycopy(functionArguments, restStartIndex, restArguments, 0, restCount);
        JSArray restArray = executionContext.virtualMachine.context.createJSArray(restArguments);
        executionContext.push(restArray);
        executionContext.pc = pc + op.getSize();
    }

    static void handleRet(Opcode op, ExecutionContext executionContext) {
        // Pop the GOSUB return address from the stack and jump to it
        JSStackValue stackValue = executionContext.popStackValue();
        if (stackValue instanceof JSInternalValue internalValue
                && internalValue.value() instanceof Integer returnAddress) {
            executionContext.pc = returnAddress;
        } else {
            throw new JSEngineInvariantException("Invalid ret value");
        }
    }

    static void handleReturn(Opcode op, ExecutionContext executionContext) {
        JSValue returnValue = executionContext.pop();
        executionContext.virtualMachine.lastConstructorThisArg = executionContext.frame.getThisArg();
        executionContext.virtualMachine.finalizeExecuteReturn(executionContext);
        executionContext.returnValue = returnValue;
        executionContext.opcodeRequestedReturn = true;
    }

    static void handleReturnAsync(Opcode op, ExecutionContext executionContext) {
        JSValue returnValue = executionContext.pop();
        executionContext.virtualMachine.finalizeExecuteReturn(executionContext);
        executionContext.returnValue = returnValue;
        executionContext.opcodeRequestedReturn = true;
    }

    static void handleReturnUndef(Opcode op, ExecutionContext executionContext) {
        executionContext.virtualMachine.lastConstructorThisArg = executionContext.frame.getThisArg();
        executionContext.virtualMachine.finalizeExecuteReturn(executionContext);
        executionContext.returnValue = JSUndefined.INSTANCE;
        executionContext.opcodeRequestedReturn = true;
    }

    static void handleSpecialObject(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int objectType = executionContext.operandU8();
        JSValue specialObject = executionContext.virtualMachine.createSpecialObject(objectType, executionContext.frame);
        executionContext.push(specialObject);
        executionContext.pc = pc + op.getSize();
    }

    static void handleThrow(Opcode op, ExecutionContext executionContext) {
        JSValue exceptionValue = executionContext.pop();
        executionContext.virtualMachine.pendingException = exceptionValue;
        executionContext.virtualMachine.context.setPendingException(exceptionValue);
        // PC intentionally unchanged. Exception unwinding loop handles control transfer.
    }

    static void handleThrowError(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int throwAtom = executionContext.operandI32();
        int throwType = executionContext.bytecode.readU8(pc + 5);
        String throwName = executionContext.bytecode.getAtoms()[throwAtom];
        // The messages are V8's; QuickJS says, for instance, "'x' is read-only" for an assignment to a constant.
        switch (throwType) {
            case BytecodeOperands.THROW_ERROR_ASSIGN_TO_CONSTANT ->
                executionContext.virtualMachine.context.throwTypeError("Assignment to constant variable.");
            case BytecodeOperands.THROW_ERROR_REDECLARATION -> executionContext.virtualMachine.context
                    .throwSyntaxError("Identifier '" + throwName + "' has already been declared");
            case BytecodeOperands.THROW_ERROR_UNINITIALIZED -> executionContext.virtualMachine.context
                    .throwReferenceError("Cannot access '" + throwName + "' before initialization");
            case BytecodeOperands.THROW_ERROR_DELETE_SUPER ->
                executionContext.virtualMachine.context.throwReferenceError("Unsupported reference to 'super'");
            case BytecodeOperands.THROW_ERROR_ITERATOR_THROW -> executionContext.virtualMachine.context
                    .throwTypeError("The iterator does not provide a 'throw' method.");
            case BytecodeOperands.THROW_ERROR_REFERENCE ->
                executionContext.virtualMachine.context.throwReferenceError(throwName);
            default -> throw new JSEngineInvariantException("invalid throw_error type: " + throwType);
        }
        executionContext.virtualMachine.pendingException = executionContext.virtualMachine.context
                .getPendingException();
        // PC intentionally unchanged. Exception unwinding loop handles control transfer.
    }

    static void handleToObject(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue value = (JSValue) stack[sp - 1];
        JSObject object = executionContext.virtualMachine.toObject(value);
        if (object == null) {
            executionContext.virtualMachine.context.throwTypeError("Cannot convert undefined or null to object");
            executionContext.virtualMachine.pendingException = executionContext.virtualMachine.context
                    .getPendingException();
            executionContext.sp = sp;
            executionContext.pc = pc;
            return;
        }
        stack[sp - 1] = object;
        executionContext.pc = pc + op.getSize();
    }

    static void handleToPropKey(Opcode op, ExecutionContext executionContext) {
        int pc = executionContext.pc;
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue rawKey = (JSValue) stack[--sp];
        JSValue key;
        try {
            key = executionContext.virtualMachine.toPropertyKeyValue(rawKey);
        } catch (JSVirtualMachineException e) {
            executionContext.virtualMachine.captureVMException(e);
            executionContext.sp = sp;
            executionContext.pc = pc;
            return;
        }
        // The conversion can call toString or valueOf, which can replace the backing array.
        executionContext.finishWithResult(op, sp, key);
    }

    static void handleTypeof(Opcode op, ExecutionContext executionContext) {
        CallStack operandStack = executionContext.beginStackOpcode();
        JSValue operand = operandStack.pop();
        operandStack.push(typeofString(JSTypeChecking.typeof(operand)));
        executionContext.finishStackOpcode(op);
    }

    static void handleTypeofIsFunction(Opcode op, ExecutionContext executionContext) {
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(JSKeyword.FUNCTION.equals(JSTypeChecking.typeof(value)));
        executionContext.advance(op);
    }

    static void handleTypeofIsUndefined(Opcode op, ExecutionContext executionContext) {
        int sp = executionContext.sp;
        JSStackValue[] stack = executionContext.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(JSKeyword.UNDEFINED.equals(JSTypeChecking.typeof(value)));
        executionContext.advance(op);
    }

    static void handleUndefined(Opcode op, ExecutionContext executionContext) {
        executionContext.push(JSUndefined.INSTANCE);
        executionContext.pc++;
    }

    /**
     * Attach lexical state and realm metadata shared by both closure opcodes. Stack: unchanged; the caller pushes the
     * initialized closure.
     */
    private static void initializeClosure(ExecutionContext executionContext, JSBytecodeFunction closureTemplate,
            JSBytecodeFunction closureFunction, IdentityHashMap<JSSymbol, JSSymbol> symbolRemap) {
        if (symbolRemap != null && !symbolRemap.isEmpty()) {
            closureFunction.setClassPrivateSymbolRemap(symbolRemap);
        }
        StackFrame evalDynamicScopeFrame = resolveEvalDynamicScopeFrame(executionContext);
        if (evalDynamicScopeFrame == null && closureTemplate.getBytecode().hasDirectEvalCall()) {
            evalDynamicScopeFrame = executionContext.frame;
        }
        if (evalDynamicScopeFrame != null) {
            closureFunction.setEvalDynamicScopeLookupEnabled(true);
            closureFunction.setEvalDynamicScopeFrame(evalDynamicScopeFrame);
            evalDynamicScopeFrame.retainForEvalDynamicScope();
        }
        String importMetaFilename = null;
        JSFunction enclosingFunction = executionContext.frame.getFunction();
        if (enclosingFunction != null) {
            importMetaFilename = enclosingFunction.getImportMetaFilename();
            closureFunction.setModuleEnvironment(enclosingFunction.getModuleEnvironment());
            // A function defined by eval code is located in that eval in a stack trace, and it belongs to the
            // eval's lexical environment.
            closureFunction.setEvalOrigin(enclosingFunction.getEvalOrigin());
            closureFunction.setEvalEnvironment(enclosingFunction.getEvalEnvironment());
        }
        if (importMetaFilename == null || importMetaFilename.isEmpty()) {
            JSStackFrame currentStackFrame = executionContext.virtualMachine.context.getCurrentStackFrame();
            if (currentStackFrame != null) {
                importMetaFilename = currentStackFrame.filename();
            }
        }
        closureFunction.setImportMetaFilename(importMetaFilename);
        // Arrow functions capture this, arguments, new.target, active function, and home object from the enclosing
        // scope
        if (closureFunction.isArrow()) {
            VarRef derivedThisRef = executionContext.frame.getDerivedThisRef();
            if (derivedThisRef != null) {
                closureFunction.setCapturedDerivedThisRef(derivedThisRef);
            }
            closureFunction.setCapturedThisArg(executionContext.frame.getThisArg());
            // Capture new.target and active function lexically from enclosing function
            JSFunction enclosingFunc = executionContext.frame.getFunction();
            if (enclosingFunc instanceof JSBytecodeFunction enclosingBf
                    && (enclosingBf.isArrow() || enclosingBf.isEvalSuperCallAllowed())) {
                // Nested arrow or arrow inside eval: propagate captured values from parent
                closureFunction.setCapturedArguments(enclosingBf.getCapturedArguments());
                closureFunction.setCapturedNewTarget(enclosingBf.getCapturedNewTarget());
                closureFunction.setCapturedActiveFunction(enclosingBf.getCapturedActiveFunction());
                // Propagate home object for super access
                if (enclosingBf.getHomeObject() != null) {
                    closureFunction.setHomeObject(enclosingBf.getHomeObject());
                }
            } else if (enclosingFunc != null) {
                // Direct arrow inside a regular function: capture from current frame, unless the parser found that
                // nothing in the enclosing function (this arrow included) refers to arguments or calls eval, in which
                // case materializing the object would only cost an allocation per call and, in sloppy mode, force
                // every parameter into a VarRef. The frame running FCLOSURE is running bytecode.
                if (((JSBytecodeFunction) enclosingFunc).getBytecode().isArgumentsReferenced()) {
                    boolean mapped = executionContext.virtualMachine.shouldUseMappedArguments(enclosingFunc);
                    closureFunction.setCapturedArguments(executionContext.virtualMachine
                            .createArgumentsObject(executionContext.frame, enclosingFunc, mapped));
                }
                closureFunction.setCapturedNewTarget(executionContext.frame.getNewTarget());
                closureFunction.setCapturedActiveFunction(enclosingFunc);
                // Capture home object for super property access
                if (enclosingFunc.getHomeObject() != null) {
                    closureFunction.setHomeObject(enclosingFunc.getHomeObject());
                }
            } else {
                closureFunction.setCapturedNewTarget(executionContext.frame.getNewTarget());
            }
        }
        // Set newTargetAllowed: regular functions always allow new.target,
        // arrows inherit from enclosing function (for eval() to check).
        if (closureFunction.isArrow()) {
            if (enclosingFunction instanceof JSBytecodeFunction enclosingBf) {
                closureFunction.setNewTargetAllowed(enclosingBf.isNewTargetAllowed());
            }
        } else {
            closureFunction.setNewTargetAllowed(true);
        }
        closureFunction.initializePrototypeChain(executionContext.virtualMachine.context);
    }

    static void jumpCompact(Opcode op, ExecutionContext ctx) {
        ctx.pc += op.getSize() + ctx.signedCompactOperand(op);
    }

    // The common 32-bit form has a fixed width on the VM loop hot path.
    static void jumpI32(Opcode op, ExecutionContext ctx) {
        ctx.pc += 5 + ctx.operandI32();
    }

    private static void pushClosure(Opcode op, ExecutionContext executionContext, int functionIndex, boolean bindSelf) {
        int pc = executionContext.pc;
        JSStackValue[] stack = executionContext.stack();
        int sp = executionContext.sp;
        JSValue functionValue = executionContext.bytecode.getConstants()[functionIndex];
        if (functionValue instanceof JSBytecodeFunction templateFunction) {
            IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = resolvePrivateSymbolRemap(executionContext,
                    templateFunction, pc, op, sp);
            JSBytecodeFunction closureTemplate = templateFunction;
            if (symbolRemap != null && !symbolRemap.isEmpty()) {
                closureTemplate = templateFunction.copyTemplateWithRemappedPrivateSymbols(symbolRemap);
            }
            int[] captureInfos = closureTemplate.getCaptureSourceInfos();
            JSBytecodeFunction closureFunction;
            if (captureInfos != null) {
                VarRef[] capturedVarRefs = createVarRefsFromCaptures(captureInfos, executionContext.frame,
                        closureTemplate.getBytecode().isCreatedByParameterList());
                closureFunction = closureTemplate.copyWithVarRefs(capturedVarRefs);
                int selfIndex = bindSelf ? closureTemplate.getSelfCaptureIndex() : -1;
                if (selfIndex >= 0 && selfIndex < capturedVarRefs.length) {
                    capturedVarRefs[selfIndex].set(closureFunction);
                }
            } else {
                int closureCount = closureTemplate.getClosureVars().length;
                JSValue[] capturedClosureVars = new JSValue[closureCount];
                for (int i = closureCount - 1; i >= 0; i--) {
                    capturedClosureVars[i] = (JSValue) stack[--sp];
                }
                closureFunction = closureTemplate.copyWithClosureVars(capturedClosureVars);
                int selfIndex = bindSelf ? closureTemplate.getSelfCaptureIndex() : -1;
                if (selfIndex >= 0 && selfIndex < capturedClosureVars.length) {
                    capturedClosureVars[selfIndex] = closureFunction;
                }
            }
            initializeClosure(executionContext, closureTemplate, closureFunction, symbolRemap);
            functionValue = closureFunction;
        } else {
            if (functionValue instanceof JSFunction function) {
                function.initializePrototypeChain(executionContext.virtualMachine.context);
            }
        }
        // A closure with no closure variables on the stack grows it by one.
        executionContext.sp = sp;
        executionContext.push(functionValue);
        executionContext.pc = pc + op.getSize();
    }

    static void pushCompactInteger(Opcode op, ExecutionContext ctx) {
        ctx.push(JSNumber.of(ctx.signedCompactOperand(op)));
        ctx.advance(op);
    }

    static void pushI32(Opcode op, ExecutionContext ctx) {
        ctx.push(JSNumber.of(ctx.operandI32()));
        ctx.pc += 5;
    }

    /** {@code PUSH_MINUS1} and {@code PUSH_0}..{@code PUSH_7}, each with its constant fixed. Stack: -> value */
    static void pushSmallInteger(ExecutionContext ctx, int value) {
        ctx.push(JSNumber.of(value));
        ctx.pc++;
    }

    private static StackFrame resolveEvalDynamicScopeFrame(ExecutionContext executionContext) {
        if (executionContext.frame == null
                || !(executionContext.frame.getFunction() instanceof JSBytecodeFunction currentBytecodeFunction)) {
            return null;
        }
        // The creating frame owns eval-local let and const bindings, and the frames that enclose it lexically supply
        // the outer scopes (StackFrame.getLexicalParentFrame), whether or not it has a caller.
        JSContext context = executionContext.virtualMachine.context;
        return context.hasEvalOverlayFrames() || currentBytecodeFunction.isEvalDynamicScopeLookupEnabled()
                ? executionContext.frame
                : null;
    }

    private static IdentityHashMap<JSSymbol, JSSymbol> resolvePrivateSymbolRemap(ExecutionContext executionContext,
            JSBytecodeFunction templateFunction, int pc, Opcode op, int sp) {
        IdentityHashMap<JSSymbol, JSSymbol> activeRemap = getActivePrivateSymbolRemap(executionContext, sp);
        if (startsClassDefinition(executionContext, pc, op)) {
            Set<JSSymbol> classPrivateSymbols = templateFunction.getClassPrivateSymbols();
            if (classPrivateSymbols != null && !classPrivateSymbols.isEmpty()) {
                executionContext.frame.markDefiningPrivateNameClass();
                IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = new IdentityHashMap<>();
                if (activeRemap != null && !activeRemap.isEmpty()) {
                    symbolRemap.putAll(activeRemap);
                }
                for (JSSymbol privateSymbol : classPrivateSymbols) {
                    symbolRemap.put(privateSymbol, new JSSymbol(privateSymbol.getDescription()));
                }
                return symbolRemap;
            }
        }
        return activeRemap;
    }

    private static boolean startsClassDefinition(ExecutionContext executionContext, int pc, Opcode op) {
        int nextPc = pc + op.getSize();
        if (nextPc >= executionContext.instructions.length) {
            return false;
        }
        Opcode nextOpcode = Opcode.decode(executionContext.instructions[nextPc]);
        return nextOpcode == Opcode.DEFINE_CLASS || nextOpcode == Opcode.DEFINE_CLASS_COMPUTED;
    }

    /**
     * The {@code typeof} result as one of the eight shared strings, so the operator allocates nothing.
     */
    private static JSString typeofString(String type) {
        return switch (type) {
            case "undefined" -> TYPEOF_UNDEFINED;
            case "object" -> TYPEOF_OBJECT;
            case "boolean" -> TYPEOF_BOOLEAN;
            case "number" -> TYPEOF_NUMBER;
            case "string" -> TYPEOF_STRING;
            case "symbol" -> TYPEOF_SYMBOL;
            case "bigint" -> TYPEOF_BIGINT;
            default -> TYPEOF_FUNCTION;
        };
    }

}
