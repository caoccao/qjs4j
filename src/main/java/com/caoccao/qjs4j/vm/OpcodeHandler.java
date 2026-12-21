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

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.utils.ByteArrayAccess;

import java.util.IdentityHashMap;
import java.util.Set;

public final class OpcodeHandler {

    /** Limit the work that a failed attempt at a protected numeric expression can repeat. */
    private static final int MAX_TRY_EXPRESSION_BYTES = 32;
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

    /**
     * Two signed 32-bit operands produce a magnitude at most 2^62, so Long.MIN_VALUE can signal an unsupported
     * operation. Widen before division as well, since Integer.MIN_VALUE / -1 must produce 2147483648.
     */
    private static long bigIntImmediate(int opcode, int left, int right) {
        return switch (opcode) {
            case OpcodeCodes.ADD -> (long) left + right;
            case OpcodeCodes.SUB -> (long) left - right;
            case OpcodeCodes.MUL -> (long) left * right;
            case OpcodeCodes.DIV -> right == 0 ? Long.MIN_VALUE : (long) left / right;
            case OpcodeCodes.MOD -> right == 0 ? Long.MIN_VALUE : left % right;
            case OpcodeCodes.AND -> left & right;
            case OpcodeCodes.OR -> left | right;
            case OpcodeCodes.XOR -> left ^ right;
            default -> Long.MIN_VALUE;
        };
    }

    /** Return null for the ordinary handler, including division by zero at the operator's own PC. */
    private static JSBigInt bigIntImmediate(int opcode, JSBigInt left, int value) {
        return switch (opcode) {
            case OpcodeCodes.ADD -> left.add(new JSBigInt(value));
            case OpcodeCodes.SUB -> left.subtract(new JSBigInt(value));
            case OpcodeCodes.MUL -> left.multiply(new JSBigInt(value));
            case OpcodeCodes.DIV -> value == 0 ? null : left.divide(new JSBigInt(value));
            case OpcodeCodes.MOD -> value == 0 ? null : left.remainder(new JSBigInt(value));
            case OpcodeCodes.AND -> left.and(new JSBigInt(value));
            case OpcodeCodes.OR -> left.or(new JSBigInt(value));
            case OpcodeCodes.XOR -> left.xor(new JSBigInt(value));
            default -> null;
        };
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

    private static void finishCatch(StackFrame frame, int next, int sp, JSValue result) {
        // Stack: marker ... result -> result. When a normal try exit jumps over the catch block
        // to DROP, discard the result here. Backward jumps must still poll for interrupts.
        byte[] code = frame.instructions;
        if (next <= code.length - OpcodeCodes.SIZE_I32 && code[next] == OpcodeCodes.GOTO) {
            int target = next + OpcodeCodes.SIZE_I32 + frame.bytecode.readI32(next + 1);
            if (target >= next + OpcodeCodes.SIZE_I32 && target < code.length && code[target] == OpcodeCodes.DROP) {
                frame.finishOpcode(target + 1, sp);
                return;
            }
        }
        frame.stack()[sp] = result;
        frame.finishOpcode(next, sp + 1);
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
    private static IdentityHashMap<JSSymbol, JSSymbol> getActivePrivateSymbolRemap(StackFrame frame, int sp) {
        if (frame.isDefiningPrivateNameClass()) {
            JSStackValue[] stack = frame.stack();
            for (int i = sp - 1; i >= frame.frameStackBase; i--) {
                if (stack[i] instanceof JSBytecodeFunction stackFunction) {
                    IdentityHashMap<JSSymbol, JSSymbol> stackRemap = stackFunction.getClassPrivateSymbolRemap();
                    if (stackRemap != null && !stackRemap.isEmpty()) {
                        return stackRemap;
                    }
                }
            }
        }
        if (frame.getFunction() instanceof JSBytecodeFunction frameFunction) {
            IdentityHashMap<JSSymbol, JSSymbol> frameRemap = frameFunction.getClassPrivateSymbolRemap();
            if (frameRemap != null && !frameRemap.isEmpty()) {
                return frameRemap;
            }
        }
        return null;
    }

    static void handleAddBrand(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleArrayFrom(Opcode op, StackFrame frame) {
        int count = frame.operandU16();
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;

        JSValue[] elements = new JSValue[count];
        for (int i = count - 1; i >= 0; i--) {
            elements[i] = (JSValue) stack[--sp];
        }
        // The array takes the operand copy as its dense storage instead of appending each element. With no elements
        // the opcode grows the stack, so the array goes through the checked push.
        frame.sp = sp;
        frame.push(frame.virtualMachine.context.createJSArray(elements, true));
        frame.advance(op);
    }

    static void handleCatch(Opcode op, StackFrame frame) {
        int start = frame.pc + op.getSize();
        // A load or literal can start a protected numeric expression. Other blocks need their marker directly.
        if (start < frame.instructions.length) {
            int first = frame.instructions[start];
            if ((first == OpcodeCodes.GET_LOC || first == OpcodeCodes.GET_LOC_CHECK || first == OpcodeCodes.PUSH_I32)
                    && tryNumericBlock(frame, start)) {
                return;
            }
        }
        frame.pushStackValue(frame.caches.getCatchOffsetMarker(frame.pc));
        frame.pc = start;
    }

    static void handleCheckBrand(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleCheckCtor(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleCheckCtorReturn(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleCopyDataProperties(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int mask = frame.operandU8();
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue targetValue = (JSValue) stack[sp - 1 - (mask & BytecodeOperands.COPY_DATA_PROPERTIES_TARGET_MASK)];
        JSValue sourceValue = (JSValue) stack[sp - 1 - ((mask >> BytecodeOperands.COPY_DATA_PROPERTIES_SOURCE_SHIFT)
                & BytecodeOperands.COPY_DATA_PROPERTIES_OFFSET_MASK)];
        JSValue excludeListValue = (JSValue) stack[sp - 1
                - ((mask >> BytecodeOperands.COPY_DATA_PROPERTIES_EXCLUDED_SHIFT)
                        & BytecodeOperands.COPY_DATA_PROPERTIES_OFFSET_MASK)];
        frame.virtualMachine.copyDataProperties(targetValue, sourceValue, excludeListValue);
        frame.pc = pc + op.getSize();
    }

    static void handleFclosure(Opcode op, StackFrame frame) {
        pushClosure(op, frame, frame.bytecode.readU32(frame.pc + 1), true);
    }

    static void handleFclosure8(Opcode op, StackFrame frame) {
        pushClosure(op, frame, frame.bytecode.readU8(frame.pc + 1), false);
    }

    static void handleGosub(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int offset = frame.operandI32();
        // Push return address (instruction after this GOSUB) onto the stack
        int returnAddress = pc + op.getSize();
        frame.pushStackValue(frame.caches.getReturnAddressMarker(pc, returnAddress));
        // Jump to the finally block
        frame.pc = pc + op.getSize() + offset;
    }

    static void handleIfFalse(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int next = pc + 5;
        if (!JSTypeChecking.isTruthy(frame.pop())) {
            next += frame.bytecode.readU32(pc + 1);
        }
        frame.pc = next;
    }

    static void handleIfFalse8(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int next = pc + 2;
        if (!JSTypeChecking.isTruthy(frame.pop())) {
            next += frame.instructions[pc + 1];
        }
        frame.pc = next;
    }

    static void handleIfTrue(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int next = pc + 5;
        if (JSTypeChecking.isTruthy(frame.pop())) {
            next += frame.bytecode.readU32(pc + 1);
        }
        frame.pc = next;
    }

    static void handleIfTrue8(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int next = pc + 2;
        if (JSTypeChecking.isTruthy(frame.pop())) {
            next += frame.instructions[pc + 1];
        }
        frame.pc = next;
    }

    static void handleIn(Opcode op, StackFrame frame) {
        int resultSlot = frame.sp - 2;
        JSStackValue[] stack = frame.stack();
        if (resultSlot < 0 || !(stack[resultSlot] instanceof JSValue left)
                || !(stack[resultSlot + 1] instanceof JSValue right)) {
            throw new JSEngineInvariantException("Invalid operands for in");
        }
        // Key conversion and proxy traps can re-enter the VM and replace the backing array.
        VirtualMachine vm = frame.virtualMachine;
        vm.valueStack.stackTop = resultSlot;
        if (!(right instanceof JSObject object)) {
            frame.failStackTypeError(op, "Cannot use 'in' operator to search for '" + JSCall.describeValue(left)
                    + "' in " + JSCall.describeValue(right));
            return;
        }
        boolean result = object.hasComputedProperty(vm.context, left);
        frame.finishWithResult(op, resultSlot,
                frame.capturePendingException() ? JSUndefined.INSTANCE : JSBoolean.valueOf(result));
    }

    /** Stack: value constructor -> boolean. */
    static void handleInstanceof(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        VirtualMachine vm = frame.virtualMachine;
        if (sp >= 2 && stack[sp - 1] instanceof JSFunction constructor && stack[sp - 2] instanceof JSValue value
                && vm.pendingException == null && !vm.context.hasPendingException()) {
            JSBoolean result = frame.caches.getInstanceOfCache(frame.pc, vm.context).test(vm.context, constructor,
                    value);
            if (result != null) {
                // Preserve the interrupt check at entry to the intrinsic @@hasInstance call.
                vm.checkExecutionInterrupt();
                stack[sp - 2] = result;
                frame.finishOpcode(op, sp - 1);
                return;
            }
        }
        handleInstanceofFallback(op, frame);
    }

    private static void handleInstanceofFallback(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();

        // Per ECMAScript spec, right must be an object
        if (!(right instanceof JSObject constructor)) {
            frame.failStackTypeError(op, "Right-hand side of instanceof is not an object");
            return;
        }

        JSValue hasInstanceMethod = constructor.get(JSPropertyKey.SYMBOL_HAS_INSTANCE);
        if (frame.capturePendingException()) {
            operandStack.push(JSUndefined.INSTANCE);
            frame.finishStackOpcode(op);
            return;
        }
        if (!(hasInstanceMethod instanceof JSUndefined) && !(hasInstanceMethod instanceof JSNull)) {
            if (!(hasInstanceMethod instanceof JSFunction hasInstanceFunction)) {
                frame.failStackTypeError(op, "@@hasInstance is not callable");
                return;
            }
            JSValue result = hasInstanceFunction.call(frame.virtualMachine.context, right,
                    frame.virtualMachine.singleArg(left));
            if (frame.capturePendingException()) {
                operandStack.push(JSUndefined.INSTANCE);
                frame.finishStackOpcode(op);
                return;
            }
            operandStack.push(JSTypeConversions.toBoolean(result) == JSBoolean.TRUE ? JSBoolean.TRUE : JSBoolean.FALSE);
        } else {
            boolean callable = right instanceof JSFunction;
            if (right instanceof JSProxy proxy && JSTypeChecking.isFunction(proxy.getTarget())) {
                callable = true;
            }
            if (!callable) {
                frame.failStackTypeError(op, "Right-hand side of instanceof is not callable");
                return;
            }
            try {
                operandStack
                        .push(frame.virtualMachine.ordinaryHasInstance(right, left) ? JSBoolean.TRUE : JSBoolean.FALSE);
            } catch (JSVirtualMachineException e) {
                frame.virtualMachine.captureVMException(e);
                operandStack.push(JSUndefined.INSTANCE);
            }
        }
        frame.finishStackOpcode(op);
    }

    static void handleInvalid(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleIsNull(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(value.isNull());
        frame.advance(op);
    }

    static void handleIsUndefined(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(value.isUndefined());
        frame.advance(op);
    }

    static void handleIsUndefinedOrNull(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(JSTypeChecking.isNullish(value));
        frame.advance(op);
    }

    static void handleLogicalNot(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        boolean result = JSTypeConversions.toBoolean(operand) == JSBoolean.FALSE;
        operandStack.push(JSBoolean.valueOf(result));
        frame.finishStackOpcode(op);
    }

    static void handleNip1(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleNipCatch(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue result = (JSValue) stack[--sp];
        while (sp > frame.frameStackBase) {
            if (!(stack[--sp] instanceof JSCatchOffset)) {
                continue;
            }
            finishCatch(frame, frame.pc + op.getSize(), sp, result);
            return;
        }
        frame.setErrorAsPending(frame.virtualMachine.context.throwError("nip_catch"));
    }

    static void handleNop(Opcode op, StackFrame frame) {
        frame.advance(op);
    }

    static void handleNull(Opcode op, StackFrame frame) {
        frame.push(JSNull.INSTANCE);
        frame.pc++;
    }

    static void handleObjectNew(Opcode op, StackFrame frame) {
        frame.push(frame.virtualMachine.context.createJSObject());
        frame.advance(op);
    }

    static void handlePush0(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(0));
        frame.pc++;
    }

    static void handlePush1(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(1));
        frame.pc++;
    }

    static void handlePush2(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(2));
        frame.pc++;
    }

    static void handlePush3(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(3));
        frame.pc++;
    }

    static void handlePush4(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(4));
        frame.pc++;
    }

    static void handlePush5(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(5));
        frame.pc++;
    }

    static void handlePush6(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(6));
        frame.pc++;
    }

    static void handlePush7(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(7));
        frame.pc++;
    }

    static void handlePushAtomValue(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int atomIndex = frame.operandI32();
        // Emitted only for a program's or eval's top-level var initialization, which runs once: no cache.
        frame.push(new JSString(frame.bytecode.getAtom(atomIndex)));
        frame.pc = pc + op.getSize();
    }

    /**
     * Combine consecutive literal/operator pairs when both operands are BigInts. The operators cannot invoke user code,
     * so only the final result needs to go back on the stack.
     */
    static void handlePushBigintI32(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        int pc = frame.pc;
        // The literal still needs a free slot. Leave stack growth and overflow to the checked push.
        if (sp > frame.frameStackBase && sp < stack.length && stack[sp - 1] instanceof JSBigInt left
                && vm.pendingException == null && !vm.context.hasPendingException()) {
            byte[] code = frame.instructions;
            // Keep compact intermediates unboxed. A wide result promotes once and continues with exact arithmetic.
            long compact = left.int32ValueOr(Long.MIN_VALUE);
            // Dispatch already charged the first push. Each subsequent pair costs two handler calls.
            // Stop before a poll so it sees the ordinary stack and PC at the instruction that owes it.
            int charge = 1;
            while (vm.interruptCounter > charge && pc < code.length - OpcodeCodes.SIZE_I32) {
                int next = pc + OpcodeCodes.SIZE_I32;
                int value = frame.bytecode.readI32(pc + 1);
                int opcode = code[next] & 0xFF;
                boolean supported;
                if (compact != Long.MIN_VALUE) {
                    long result = bigIntImmediate(opcode, (int) compact, value);
                    supported = result != Long.MIN_VALUE;
                    if (supported) {
                        if ((int) result == result) {
                            compact = result;
                        } else {
                            left = new JSBigInt(result);
                            compact = Long.MIN_VALUE;
                        }
                    }
                } else {
                    JSBigInt result = bigIntImmediate(opcode, left, value);
                    supported = result != null;
                    if (supported) {
                        left = result;
                    }
                }
                if (!supported) {
                    if (pc == frame.pc) {
                        // No operation consumed the original operand. A host callback can observe its identity.
                        break;
                    }
                    // Keep the decoded literal. The operator will pay for its own poll.
                    vm.interruptCounter -= charge - 1;
                    frame.push(new JSBigInt(value));
                    pc = next;
                    break;
                }
                vm.interruptCounter -= charge;
                pc = next + 1;
                if (pc >= code.length || (code[pc] & 0xFF) != op.getCode()) {
                    break;
                }
                charge = 2;
            }
            if (pc != frame.pc) {
                stack[sp - 1] = compact == Long.MIN_VALUE ? left : new JSBigInt(compact);
                frame.pc = pc;
                return;
            }
        }
        frame.push(new JSBigInt(frame.bytecode.readI32(pc + 1)));
        frame.advance(op);
    }

    static void handlePushConst(Opcode op, StackFrame frame) {
        pushConstant(frame, frame.operandI32(), frame.pc + OpcodeCodes.SIZE_I32);
    }

    static void handlePushConst8(Opcode op, StackFrame frame) {
        pushConstant(frame, frame.operandU8(), frame.pc + 2);
    }

    static void handlePushEmptyString(Opcode op, StackFrame frame) {
        frame.push(JSString.EMPTY);
        frame.pc++;
    }

    static void handlePushFalse(Opcode op, StackFrame frame) {
        frame.push(JSBoolean.FALSE);
        frame.pc++;
    }

    static void handlePushMinus1(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(-1));
        frame.pc++;
    }

    static void handlePushThis(Opcode op, StackFrame frame) {
        VarRef derivedThisRef = frame.getDerivedThisRef();
        if (derivedThisRef != null) {
            JSValue thisValue = derivedThisRef.get();
            if (frame.virtualMachine.isUninitialized(thisValue)) {
                frame.raiseReferenceError(
                        "Must call super constructor in derived class before accessing 'this' or returning from derived constructor");
                frame.push(JSUndefined.INSTANCE);
                frame.advance(op);
                return;
            }
            frame.push(thisValue);
        } else {
            frame.push(frame.getThisArg());
        }
        frame.advance(op);
    }

    static void handlePushTrue(Opcode op, StackFrame frame) {
        frame.push(JSBoolean.TRUE);
        frame.pc++;
    }

    static void handleRegexp(Opcode op, StackFrame frame) {
        // Read constant index from instruction argument
        int pc = frame.pc;
        int constIndex = frame.operandI32();
        JSValue template = frame.bytecode.getConstants()[constIndex];
        if (template instanceof JSRegExp templateRegExp) {
            // Create a new JSRegExp from the template's pattern and flags
            JSRegExp newRegExp = frame.virtualMachine.context.createJSRegExp(templateRegExp.getPattern(),
                    templateRegExp.getFlags());
            frame.push(newRegExp);
        } else {
            throw new JSEngineInvariantException("REGEXP constant is not a JSRegExp");
        }
        frame.pc = pc + op.getSize();
    }

    static void handleRest(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int firstRestArgumentIndex = frame.operandU16();
        int argumentCount = frame.getArgumentCount();
        JSContext context = frame.virtualMachine.context;
        JSArray restArray;
        if (firstRestArgumentIndex >= argumentCount) {
            restArray = context.createJSArray();
        } else if (firstRestArgumentIndex == 0) {
            // The array constructor copies the values. The frame retains its original arguments.
            restArray = context.createJSArray(frame.getArguments());
        } else {
            JSValue[] tail = new JSValue[argumentCount - firstRestArgumentIndex];
            System.arraycopy(frame.getArguments(), firstRestArgumentIndex, tail, 0, tail.length);
            restArray = context.createJSArray(tail, true);
        }
        frame.push(restArray);
        frame.pc = pc + op.getSize();
    }

    static void handleRet(Opcode op, StackFrame frame) {
        // Pop the GOSUB return address from the stack and jump to it
        JSStackValue stackValue = frame.popStackValue();
        if (stackValue instanceof JSInternalValue internalValue
                && internalValue.value() instanceof Integer returnAddress) {
            frame.pc = returnAddress;
        } else {
            throw new JSEngineInvariantException("Invalid ret value");
        }
    }

    static void handleReturn(Opcode op, StackFrame frame) {
        JSValue returnValue = frame.pop();
        frame.virtualMachine.lastConstructorThisArg = frame.getThisArg();
        frame.virtualMachine.finalizeExecuteReturn(frame);
        frame.returnValue = returnValue;
        frame.opcodeRequestedReturn = true;
    }

    static void handleReturnAsync(Opcode op, StackFrame frame) {
        JSValue returnValue = frame.pop();
        frame.virtualMachine.finalizeExecuteReturn(frame);
        frame.returnValue = returnValue;
        frame.opcodeRequestedReturn = true;
    }

    static void handleReturnUndef(Opcode op, StackFrame frame) {
        // A dropped operand can still occupy the slot a value return would have overwritten and cleared.
        JSStackValue[] stack = frame.stack();
        if (frame.sp < stack.length) {
            stack[frame.sp] = null;
        }
        frame.virtualMachine.lastConstructorThisArg = frame.getThisArg();
        frame.virtualMachine.finalizeExecuteReturn(frame);
        frame.returnValue = JSUndefined.INSTANCE;
        frame.opcodeRequestedReturn = true;
    }

    static void handleSpecialObject(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int objectType = frame.operandU8();
        JSValue specialObject = frame.virtualMachine.createSpecialObject(objectType, frame);
        frame.push(specialObject);
        frame.pc = pc + op.getSize();
    }

    static void handleThrow(Opcode op, StackFrame frame) {
        JSValue exceptionValue = frame.pop();
        frame.virtualMachine.pendingException = exceptionValue;
        frame.virtualMachine.context.setPendingException(exceptionValue);
        // PC intentionally unchanged. Exception unwinding loop handles control transfer.
    }

    static void handleThrowError(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int throwAtom = frame.operandI32();
        int throwType = frame.bytecode.readU8(pc + 5);
        String throwName = frame.bytecode.getAtoms()[throwAtom];
        // The messages are V8's; QuickJS says, for instance, "'x' is read-only" for an assignment to a constant.
        switch (throwType) {
            case BytecodeOperands.THROW_ERROR_ASSIGN_TO_CONSTANT ->
                frame.virtualMachine.context.throwTypeError("Assignment to constant variable.");
            case BytecodeOperands.THROW_ERROR_REDECLARATION -> frame.virtualMachine.context
                    .throwSyntaxError("Identifier '" + throwName + "' has already been declared");
            case BytecodeOperands.THROW_ERROR_UNINITIALIZED -> frame.virtualMachine.context
                    .throwReferenceError("Cannot access '" + throwName + "' before initialization");
            case BytecodeOperands.THROW_ERROR_DELETE_SUPER ->
                frame.virtualMachine.context.throwReferenceError("Unsupported reference to 'super'");
            case BytecodeOperands.THROW_ERROR_ITERATOR_THROW ->
                frame.virtualMachine.context.throwTypeError("The iterator does not provide a 'throw' method.");
            case BytecodeOperands.THROW_ERROR_REFERENCE -> frame.virtualMachine.context.throwReferenceError(throwName);
            default -> throw new JSEngineInvariantException("invalid throw_error type: " + throwType);
        }
        frame.virtualMachine.pendingException = frame.virtualMachine.context.getPendingException();
        // PC intentionally unchanged. Exception unwinding loop handles control transfer.
    }

    static void handleToObject(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue value = (JSValue) stack[sp - 1];
        if (value instanceof JSObject source && sp - 2 >= frame.frameStackBase && stack[sp - 2] == source
                && pc + 1 < frame.instructions.length && frame.instructions[pc + 1] == OpcodeCodes.DROP) {
            initializeObjectBindings(frame, source);
            return;
        }
        JSObject object = frame.virtualMachine.toObject(value);
        if (object == null) {
            // An object pattern's check carries V8's message, which names the pattern's source and its first property.
            String template = frame.bytecode.getMetadata().getCallDescription(pc);
            frame.virtualMachine.context.throwTypeError(template != null
                    ? template.replace("%s", value instanceof JSNull ? "null" : "undefined")
                    : "Cannot convert undefined or null to object");
            frame.virtualMachine.pendingException = frame.virtualMachine.context.getPendingException();
            frame.sp = sp;
            frame.pc = pc;
            return;
        }
        stack[sp - 1] = object;
        frame.pc = pc + op.getSize();
    }

    static void handleToPropKey(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue rawKey = (JSValue) stack[--sp];
        JSValue key;
        try {
            key = frame.virtualMachine.toPropertyKeyValue(rawKey);
        } catch (JSVirtualMachineException e) {
            frame.virtualMachine.captureVMException(e);
            frame.sp = sp;
            frame.pc = pc;
            return;
        }
        // The conversion can call toString or valueOf, which can replace the backing array.
        frame.finishWithResult(op, sp, key);
    }

    static void handleTypeof(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        operandStack.push(typeofString(JSTypeChecking.typeof(operand)));
        frame.finishStackOpcode(op);
    }

    static void handleTypeofIsFunction(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(JSKeyword.FUNCTION.equals(JSTypeChecking.typeof(value)));
        frame.advance(op);
    }

    static void handleTypeofIsUndefined(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        JSValue value = (JSValue) stack[sp - 1];
        stack[sp - 1] = JSBoolean.valueOf(JSKeyword.UNDEFINED.equals(JSTypeChecking.typeof(value)));
        frame.advance(op);
    }

    static void handleUndefined(Opcode op, StackFrame frame) {
        frame.push(JSUndefined.INSTANCE);
        frame.pc++;
    }

    static void handleWithDeleteVar(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleWithGetRef(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleWithGetVar(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleWithMakeRef(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    static void handleWithPutVar(Opcode op, StackFrame frame) {
        throw invalidOpcode(frame);
    }

    /**
     * Attach lexical state and realm metadata shared by both closure opcodes. Stack: unchanged; the caller pushes the
     * initialized closure.
     */
    private static void initializeClosure(StackFrame activeFrame, JSBytecodeFunction closureTemplate,
            JSBytecodeFunction closureFunction, IdentityHashMap<JSSymbol, JSSymbol> symbolRemap) {
        if (symbolRemap != null && !symbolRemap.isEmpty()) {
            closureFunction.setClassPrivateSymbolRemap(symbolRemap);
        }
        StackFrame evalDynamicScopeFrame = resolveEvalDynamicScopeFrame(activeFrame);
        if (evalDynamicScopeFrame == null && closureTemplate.getTemplate().getAnalysis().hasDirectEvalCall()) {
            evalDynamicScopeFrame = activeFrame;
        }
        if (evalDynamicScopeFrame != null) {
            closureFunction.setEvalDynamicScopeLookupEnabled(true);
            closureFunction.setEvalDynamicScopeFrame(evalDynamicScopeFrame);
            evalDynamicScopeFrame.retainForEvalDynamicScope();
        }
        String importMetaFilename = null;
        JSFunction enclosingFunction = activeFrame.getFunction();
        if (enclosingFunction != null) {
            importMetaFilename = enclosingFunction.getImportMetaFilename();
            closureFunction.setModuleEnvironment(enclosingFunction.getModuleEnvironment());
            // A function defined by eval code is located in that eval in a stack trace, and it belongs to the
            // eval's lexical environment.
            closureFunction.setEvalOrigin(enclosingFunction.getEvalOrigin());
            closureFunction.setEvalEnvironment(enclosingFunction.getEvalEnvironment());
        }
        if (importMetaFilename == null || importMetaFilename.isEmpty()) {
            JSStackFrame currentStackFrame = activeFrame.virtualMachine.context.getCurrentStackFrame();
            if (currentStackFrame != null) {
                importMetaFilename = currentStackFrame.filename();
            }
        }
        closureFunction.setImportMetaFilename(importMetaFilename);
        // Arrow functions capture this, new.target, active function, and home object from the enclosing scope; the
        // arguments binding of the function they are in is a capture like any other
        if (closureFunction.isArrow()) {
            VarRef derivedThisRef = activeFrame.getDerivedThisRef();
            if (derivedThisRef != null) {
                closureFunction.setCapturedDerivedThisRef(derivedThisRef);
            }
            closureFunction.setCapturedThisArg(activeFrame.getThisArg());
            // Capture new.target and active function lexically from enclosing function
            JSFunction enclosingFunc = activeFrame.getFunction();
            if (enclosingFunc instanceof JSBytecodeFunction enclosingBf
                    && (enclosingBf.isArrow() || enclosingBf.isEvalSuperCallAllowed())) {
                // Nested arrow or arrow inside eval: propagate captured values from parent
                closureFunction.setCapturedNewTarget(enclosingBf.getCapturedNewTarget());
                closureFunction.setCapturedActiveFunction(enclosingBf.getCapturedActiveFunction());
                // Propagate home object for super access
                if (enclosingBf.getHomeObject() != null) {
                    closureFunction.setHomeObject(enclosingBf.getHomeObject());
                }
            } else {
                // Direct arrow inside a regular function: capture from current frame, which always has a function
                closureFunction.setCapturedNewTarget(activeFrame.getNewTarget());
                closureFunction.setCapturedActiveFunction(enclosingFunc);
                // Capture home object for super property access
                if (enclosingFunc.getHomeObject() != null) {
                    closureFunction.setHomeObject(enclosingFunc.getHomeObject());
                }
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
        closureFunction.initializePrototypeChain(activeFrame.virtualMachine.context);
    }

    /**
     * The pattern's TO_OBJECT and DROP check a duplicate of the source. Each following DUP, GET_FIELD, PUT_LOC can
     * reuse that slot, so a cache hit can initialize the local directly. Leave the source for the interpreter on a
     * miss.
     */
    private static void initializeObjectBindings(StackFrame frame, JSObject source) {
        byte[] code = frame.instructions;
        int pc = frame.pc + 2;
        JSPropertyCache.Bindings bindings = frame.caches.getObjectBindings(frame.pc, source);
        if (bindings != null) {
            int initialized = bindings.initialize(frame.virtualMachine.context, source, frame.locals);
            pc += initialized * FunctionCaches.OBJECT_BINDING_SIZE;
        }
        JSStackValue[] stack = frame.stack();
        int limit = frame.sp;
        int sp = limit - 1;
        stack[sp] = null;
        if (pc < code.length && code[pc] == OpcodeCodes.DROP) {
            stack[--sp] = null;
            pc++;
            // Both source slots are now free. Reuse them for checked reads without growing the stack.
            // Leave an uninitialized binding for GET_LOC_CHECK to throw at its own position.
            while (sp < limit && pc <= code.length - OpcodeCodes.SIZE_U16 && code[pc] == OpcodeCodes.GET_LOC_CHECK) {
                JSValue value = frame.locals[ByteArrayAccess.read16(code, pc + 1)];
                if (value == VirtualMachine.UNINITIALIZED_MARKER) {
                    break;
                }
                stack[sp++] = value;
                pc += OpcodeCodes.SIZE_U16;
            }
        }
        frame.finishOpcode(pc, sp);
    }

    private static JSTerminationException invalidOpcode(StackFrame frame) {
        // A byte that decodes to no instruction means miscompiled or corrupted bytecode. That is an
        // engine defect, so it must not be routed to the script's catch handlers as if it were a
        // guest error. Report the surrounding bytes: 0x00 doubles as the extended-opcode prefix, so
        // a trailing 0x00 and a truncated two-byte instruction look identical without them.
        int pc = frame.pc;
        byte[] instructions = frame.instructions;
        StringBuilder message = new StringBuilder("Internal engine error: invalid opcode at pc=").append(pc)
                .append(" (bytes:");
        for (int offset = pc; offset < Math.min(instructions.length, pc + 4); offset++) {
            message.append(String.format(" %02x", instructions[offset] & 0xFF));
        }
        message.append(", length=").append(instructions.length).append(')');
        return new JSTerminationException(message.toString());
    }

    static void jumpI16(Opcode op, StackFrame frame) {
        frame.pc += 3 + (short) frame.operandU16();
    }

    // The common 32-bit form has a fixed width on the VM loop hot path.
    static void jumpI32(Opcode op, StackFrame frame) {
        frame.pc += 5 + frame.operandI32();
    }

    static void jumpI8(Opcode op, StackFrame frame) {
        frame.pc += 2 + frame.instructions[frame.pc + 1];
    }

    private static void pushClosure(Opcode op, StackFrame frame, int functionIndex, boolean bindSelf) {
        int pc = frame.pc;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue functionValue = frame.bytecode.getConstants()[functionIndex];
        if (functionValue instanceof JSBytecodeFunction templateFunction) {
            IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = resolvePrivateSymbolRemap(frame, templateFunction, pc, op,
                    sp);
            JSBytecodeFunction closureTemplate = templateFunction;
            if (symbolRemap != null && !symbolRemap.isEmpty()) {
                closureTemplate = templateFunction.copyTemplateWithRemappedPrivateSymbols(symbolRemap);
            }
            int[] captureInfos = closureTemplate.getCaptureSourceInfos();
            JSBytecodeFunction closureFunction;
            if (captureInfos != null) {
                VarRef[] capturedVarRefs = createVarRefsFromCaptures(captureInfos, frame,
                        closureTemplate.getEvalDynamicScope().isInParameterList());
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
            initializeClosure(frame, closureTemplate, closureFunction, symbolRemap);
            functionValue = closureFunction;
        } else {
            if (functionValue instanceof JSFunction function) {
                function.initializePrototypeChain(frame.virtualMachine.context);
            }
        }
        // A closure with no closure variables on the stack grows it by one.
        frame.sp = sp;
        frame.push(functionValue);
        frame.pc = pc + op.getSize();
    }

    private static void pushConstant(StackFrame frame, int constIndex, int nextPc) {
        JSValue constantValue = frame.bytecode.getConstants()[constIndex];
        if (constantValue instanceof JSSymbol symbol) {
            IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = getActivePrivateSymbolRemap(frame, frame.sp);
            if (symbolRemap != null) {
                JSSymbol remappedSymbol = symbolRemap.get(symbol);
                if (remappedSymbol != null) {
                    symbol = remappedSymbol;
                }
            }
            if (ClassPropertyOpcodes.tryPrivateField(frame, symbol, constIndex, nextPc)) {
                return;
            }
            constantValue = symbol;
        }
        frame.virtualMachine.initializeConstantValueIfNeeded(constantValue);
        frame.push(constantValue);
        frame.pc = nextPc;
    }

    static void pushI16(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of((short) frame.operandU16()));
        frame.pc += 3;
    }

    static void pushI32(Opcode op, StackFrame frame) {
        frame.push(JSNumber.of(frame.operandI32()));
        frame.pc += 5;
    }

    static void pushI8(Opcode op, StackFrame frame) {
        int value = frame.instructions[frame.pc + 1];
        int next = frame.pc + OpcodeCodes.SIZE_U8;
        if (!PropertyOpcodes.tryOffsetIndex(frame, next, value)) {
            frame.push(JSNumber.of(value));
            frame.pc = next;
        }
    }

    private static StackFrame resolveEvalDynamicScopeFrame(StackFrame activeFrame) {
        if (activeFrame == null || !(activeFrame.getFunction() instanceof JSBytecodeFunction currentBytecodeFunction)) {
            return null;
        }
        // The creating frame owns eval-local let and const bindings, and the frames that enclose it lexically supply
        // the outer scopes (StackFrame.getLexicalParentFrame), whether or not it has a caller.
        JSContext context = activeFrame.virtualMachine.context;
        return context.hasEvalOverlayFrames() || currentBytecodeFunction.isEvalDynamicScopeLookupEnabled()
                ? activeFrame
                : null;
    }

    private static IdentityHashMap<JSSymbol, JSSymbol> resolvePrivateSymbolRemap(StackFrame frame,
            JSBytecodeFunction templateFunction, int pc, Opcode op, int sp) {
        IdentityHashMap<JSSymbol, JSSymbol> activeRemap = getActivePrivateSymbolRemap(frame, sp);
        Set<JSSymbol> classPrivateSymbols = templateFunction.getClassPrivateSymbols();
        if (classPrivateSymbols != null && !classPrivateSymbols.isEmpty() && startsClassDefinition(frame, pc, op)) {
            frame.markDefiningPrivateNameClass();
            IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = new IdentityHashMap<>();
            if (activeRemap != null && !activeRemap.isEmpty()) {
                symbolRemap.putAll(activeRemap);
            }
            for (JSSymbol privateSymbol : classPrivateSymbols) {
                symbolRemap.put(privateSymbol, privateSymbol.freshClassKey());
            }
            return symbolRemap;
        }
        return activeRemap;
    }

    private static boolean startsClassDefinition(StackFrame frame, int pc, Opcode op) {
        int nextPc = pc + op.getSize();
        if (nextPc >= frame.instructions.length) {
            return false;
        }
        Opcode nextOpcode = Opcode.decode(frame.instructions[nextPc]);
        return nextOpcode == Opcode.DEFINE_CLASS || nextOpcode == Opcode.DEFINE_CLASS_COMPUTED;
    }

    /**
     * A protected numeric expression can complete without installing a catch marker. Only initialized numbers, integer
     * literals and the interpreter's non-throwing binary operators are allowed. Delay the optional local store until
     * the entire expression and its exit are known, so a miss can start at the original CATCH.
     */
    private static boolean tryNumericBlock(StackFrame frame, int pc) {
        // Keep room for the marker and two operands. A poll at NIP_CATCH needs the real stack and PC.
        if (frame.sp > frame.stack().length - 3 || frame.virtualMachine.interruptCounter <= 1) {
            return false;
        }
        byte[] code = frame.instructions;
        int end = pc + Math.min(code.length - pc, MAX_TRY_EXPRESSION_BYTES);
        JSNumber result = null;
        while (pc < end) {
            int op = code[pc] & 0xFF;
            double right;
            if ((op == OpcodeCodes.GET_LOC || op == OpcodeCodes.GET_LOC_CHECK) && pc < end - OpcodeCodes.SIZE_U16) {
                int index = frame.bytecode.readU16(pc + 1);
                if (index >= frame.locals.length || !(frame.locals[index] instanceof JSNumber number)) {
                    return false;
                }
                pc += OpcodeCodes.SIZE_U16;
                if (result == null) {
                    result = number;
                    continue;
                }
                right = number.value();
            } else if (op == OpcodeCodes.PUSH_I32 && pc < end - OpcodeCodes.SIZE_I32) {
                int immediate = frame.bytecode.readI32(pc + 1);
                pc += OpcodeCodes.SIZE_I32;
                if (result == null) {
                    result = JSNumber.of(immediate);
                    continue;
                }
                right = immediate;
            } else {
                break;
            }
            result = Interpreter.binaryNumber(code[pc++] & 0xFF, result.value(), right);
            if (result == null) {
                return false;
            }
        }
        if (result == null || pc >= end) {
            return false;
        }
        int store = -1;
        if (code[pc] == OpcodeCodes.SET_LOC || code[pc] == OpcodeCodes.SET_LOC_CHECK) {
            if (pc >= end - OpcodeCodes.SIZE_U16) {
                return false;
            }
            store = frame.bytecode.readU16(pc + 1);
            if (store >= frame.locals.length || frame.locals[store] == VirtualMachine.UNINITIALIZED_MARKER) {
                return false;
            }
            pc += OpcodeCodes.SIZE_U16;
        }
        if (code[pc] != Opcode.NIP_CATCH.getCode()) {
            return false;
        }
        if (store >= 0) {
            frame.locals[store] = result;
        }
        frame.virtualMachine.interruptCounter--;
        finishCatch(frame, pc + 1, frame.sp, result);
        return true;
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
