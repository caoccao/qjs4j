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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.utils.ByteArrayAccess;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.loop.CallLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.numeric.NumericRecursion;
import com.caoccao.qjs4j.vm.numeric.YieldLoop;
import com.caoccao.qjs4j.vm.opcode.CallOpcodes;
import com.caoccao.qjs4j.vm.opcode.NumericOpcodes;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;
import com.caoccao.qjs4j.vm.opcode.OpcodeHandler;
import com.caoccao.qjs4j.vm.opcode.PropertyOpcodes;

/**
 * The interpreter loop: the dispatch of QuickJS {@code JS_CallInternal}.
 * <p>
 * Each VM owns one interpreter. Its context and operand stack are stable across calls. Each activation supplies its own
 * {@link StackFrame} and keeps its hot registers in Java locals, so a call back into this interpreter needs no Java
 * object allocation to save or restore the dispatch state. Only the stack array can change on a nested call.
 * <p>
 * The loop switches on each instruction byte, as QuickJS does, and keeps the program counter, the operand stack depth
 * and the operand stack array in locals. The opcodes that make up most executed code run inline in the {@code switch}
 * on that state: locals, constants, branches, number arithmetic and comparisons, captured variables and the common
 * stack shuffles; named property access and global variables, through the inline caches of {@link FunctionCaches},
 * which the realm that first records into them owns; calls from one bytecode function to another, which go straight to
 * the VM; and returns. An inline case either completes the opcode or, before it has changed anything, leaves it to the
 * opcode's {@link Opcode#getHandler() handler}, which receives the state through the {@link StackFrame} and implements
 * the whole of the opcode's semantics: an operand that needs coercion, a binding in its temporal dead zone, a receiver
 * the cache does not know, a full operand stack. A direct call is the one inline case that can leave an exception
 * pending, and it goes back to the top of the loop, where exceptions are unwound; otherwise the loop looks for one only
 * after a handler.
 * <p>
 * Consecutive local loads feed the next operation in one dispatch. A local increment or decrement can consume its
 * following jump, and a numeric literal can consume consecutive numeric operations. The program counter advances past
 * each completed instruction so stack growth retries the right instruction. A cached global reference can consume a
 * simple assignment or a numeric update without pushing the reference and operands.
 * <p>
 * The interrupt counter is decremented on entry to an activation, every {@link #BACKWARD_JUMPS_PER_POLL} backward jumps
 * and before each handler, so a script cannot run without polling it: every loop jumps backwards and every recursion
 * enters an activation, as QuickJS polls on its jumps and calls. The decrement on entry is one for every
 * {@link #CODE_BYTES_PER_COUNT} bytes of code the activation can run going forward, which bounds code that runs
 * straight through as well. An instruction here does no more than count: other bookkeeping in the loop, such as
 * charging the distance of each jump back, changed how the JIT compiler compiled all of it, and every instruction
 * slowed down.
 * <p>
 * An engine defect in an inline case leaves the frame's program counter and operand stack depth at the instruction it
 * escaped from, which the VM reports.
 */
public final class Interpreter {
    /**
     * Backward jumps an activation takes between decrements of the VM's interrupt counter, each by this amount, so a
     * loop polls at the cadence it would by decrementing the counter on every jump, without a memory write per jump.
     * The first poll of an activation can come earlier to start a plan. It charges as much, so such a function checks
     * for interrupts more often than others, which costs next to nothing.
     */
    public static final int BACKWARD_JUMPS_PER_POLL = 256;
    /** GET_LOC, GET_LOC, a one-byte binary operator and RETURN. */
    public static final int BINARY_RETURN_BYTES = 2 * OpcodeCodes.SIZE_U16 + 2;
    /**
     * Bytes of an activation's code that count as one decrement of the interrupt counter as the activation starts:
     * about one instruction.
     */
    public static final int CODE_BYTES_PER_COUNT = 4;
    /** Bound how much of a field expression can be replayed when a later operation needs a frame. */
    private static final int MAX_FIELD_METHOD_BYTES = 32;

    /** Limit the number of self calls per expression as well as their nesting. */
    private static final int MAX_RECURSIVE_BYTES = 64;
    /** Bound both speculative work and Java stack use when following calls in a conditional expression. */
    private static final int MAX_RECURSIVE_DEPTH = 8;

    private final JSContext context;
    private final CallStack valueStack;
    private final VirtualMachine virtualMachine;

    Interpreter(VirtualMachine virtualMachine) {
        this.virtualMachine = virtualMachine;
        context = virtualMachine.context;
        valueStack = virtualMachine.valueStack;
    }

    /**
     * A property read through the instruction's inline cache, recording the receiver's layout on a miss.
     *
     * @return the value; null when the cache cannot answer, for the handler
     */
    private JSValue cachedField(StackFrame frame, int pc, JSValue receiver) {
        JSPropertyCache cache = frame.caches.getFieldReadCache(ByteArrayAccess.read32(frame.instructions, pc + 1));
        JSValue value = cache.get(context, receiver);
        return value != null ? value : cache.recordGet(context, receiver);
    }

    /**
     * A global variable read through the name's cache, while eval code has declared no var in the frame.
     *
     * @return the value; null when the cache cannot answer, for the handler
     */
    private JSValue cachedGlobal(StackFrame frame, int pc) {
        if (!frame.resolvesFreeNamesGlobally() || frame.hasDynamicVarBindings()) {
            return null;
        }
        GlobalVariableCache cache = frame.caches
                .getGlobalVariableCache(ByteArrayAccess.read32(frame.instructions, pc + 1));
        JSValue value = cache.get(context);
        return value != null ? value : cache.record(context);
    }

    /**
     * A property write through the instruction's inline cache, recording the receiver's layout on a miss.
     *
     * @return true when written; false when the cache cannot answer, for the handler
     */
    private boolean cachedPut(StackFrame frame, int pc, JSObject object, JSValue value) {
        JSPropertyCache cache = frame.caches.getFieldWriteCache(ByteArrayAccess.read32(frame.instructions, pc + 1));
        return cache.put(object, value) || cache.recordPut(context, object, value);
    }

    /** Publish the caller state before a call, reusing the callee position the dispatch loop already computed. */
    private JSValue callDirect(StackFrame frame, JSBytecodeFunction function, int argumentCount, int calleeSlot, int sp,
            int pc) {
        savePosition(frame, sp, pc);
        return CallOpcodes.callBytecode(frame, function, (JSValue) valueStack.stack[calleeSlot + 1], argumentCount,
                calleeSlot);
    }

    /**
     * Single error channel: an engine error raised as a Java exception from inside an opcode handler becomes a pending
     * exception so the loop can offer it to the script's own catch handlers. The operand stack stays where the handler
     * left it: the catch-offset markers pushed by TRY live below it, and unwinding discards whatever operands the
     * partially executed handler left behind.
     *
     * @param failure
     *            a {@link RuntimeException} or a {@link StackOverflowError}
     */
    public void captureHandlerException(StackFrame frame, Throwable failure) {
        if (failure instanceof RuntimeException exception) {
            if (!virtualMachine.captureHandlerException(exception)) {
                throw exception;
            }
        } else {
            virtualMachine.captureStackOverflow(frame, (StackOverflowError) failure);
        }
        frame.sp = valueStack.stackTop;
        frame.opcodeRequestedReturn = false;
    }

    /** Charge backward branches, including the branch consumed by a comparison or local increment. */
    private int countBackwardJump(int pc, int target, int remaining) {
        if (target <= pc && --remaining == 0) {
            pollInterrupt(BACKWARD_JUMPS_PER_POLL);
            return BACKWARD_JUMPS_PER_POLL;
        }
        return remaining;
    }

    /** Read the first operand without running script. A read of the target can reuse its resolution. */
    private JSValue globalOperand(StackFrame frame, int pc, int atom, JSValue current) {
        byte[] code = frame.instructions;
        if (code[pc] == OpcodeCodes.GET_REF_VALUE) {
            return current;
        }
        if (code[pc] == OpcodeCodes.GET_VAR && pc <= code.length - OpcodeCodes.SIZE_I32) {
            int source = ByteArrayAccess.read32(code, pc + 1);
            if (source == atom) {
                return current;
            }
            return source >= 0 && source < frame.bytecode.getAtoms().length
                    ? frame.caches.getGlobalVariableCache(source).get(context)
                    : null;
        }
        if (code[pc] == OpcodeCodes.GET_LOC && pc <= code.length - OpcodeCodes.SIZE_U16) {
            int index = ByteArrayAccess.read16(code, pc + 1);
            JSValue value = index < frame.locals.length ? frame.locals[index] : null;
            return value != VirtualMachine.UNINITIALIZED_MARKER ? value : null;
        }
        return null;
    }

    /**
     * Stack: ... -> ... global name [value], or unchanged if a store consumed the reference. A local or a cached global
     * can supply the first operand without running script. Return the next pc and leave the new stack depth in the
     * frame, or return zero to run the handler.
     */
    private int globalReference(StackFrame frame, int pc, int sp) {
        JSStackValue[] stack = valueStack.stack;
        if (sp + 1 >= stack.length || !frame.resolvesFreeNamesGlobally() || frame.hasDynamicVarBindings()) {
            return 0;
        }
        byte[] code = frame.instructions;
        int atom = ByteArrayAccess.read32(code, pc + 1);
        GlobalVariableCache cache = frame.caches.getGlobalVariableCache(atom);
        int next = pc + OpcodeCodes.SIZE_I32;
        int pushed = 2;
        JSValue current = cache.get(context);
        if (current == null) {
            cache.record(context);
            if (!cache.isGlobalReference(context)) {
                return 0;
            }
        } else if (sp + 2 < stack.length && next < code.length) {
            JSValue left = globalOperand(frame, next, atom, current);
            if (left != null) {
                next += switch (code[next]) {
                    case OpcodeCodes.GET_VAR -> OpcodeCodes.SIZE_I32;
                    case OpcodeCodes.GET_LOC -> OpcodeCodes.SIZE_U16;
                    default -> 1; // GET_REF_VALUE
                };
                int end = tryGlobalStore(frame, next, cache, left, sp + 3 < stack.length);
                if (end != 0) {
                    frame.sp = sp;
                    return end;
                }
                pushed = 3;
                stack[sp + 2] = left;
            }
        }
        frame.globalReference = cache;
        stack[sp] = context.getGlobalObject();
        stack[sp + 1] = cache.getNameValue();
        frame.sp = sp + pushed;
        return next;
    }

    /**
     * Read a global reference that {@link #globalReference} made, when it is still the one on the stack.
     *
     * @return the value; null for the handler
     */
    private JSValue globalReferenceValue(StackFrame frame, int sp) {
        JSStackValue[] stack = valueStack.stack;
        GlobalVariableCache cache = frame.globalReference;
        if (!frame.resolvesFreeNamesGlobally() || cache == null || stack[sp - 1] != cache.getNameValue()
                || frame.hasDynamicVarBindings() || stack[sp - 2] != context.getGlobalObject()) {
            return null;
        }
        return cache.get(context);
    }

    /** Whether generated code has only paused at the header of its loop. */
    private boolean isAt(StackFrame frame, int header, int sp) {
        return frame.pc == header && frame.sp == sp && virtualMachine.pendingException == null
                && frame.caches.getProfile().isPaused();
    }

    /** The budget with which to go on where generated code has ended. It is negative to request a reload. */
    private int leaveRegion(StackFrame frame) {
        return frame.caches.getProfile().isPaused() && virtualMachine.pendingException == null
                ? frame.pollAfter(1, 0) - BACKWARD_JUMPS_PER_POLL
                : -BACKWARD_JUMPS_PER_POLL;
    }

    private void pollInterrupt(int count) {
        virtualMachine.interruptCounter -= count;
        if (virtualMachine.interruptCounter <= 0) {
            virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            virtualMachine.checkExecutionInterruptOfInterval();
        }
    }

    private boolean pushCapture(StackFrame frame, int pc, int sp, int opcode) {
        VarRef varRef = directVarRef(frame, pc);
        if (varRef == null) {
            return false;
        }
        JSValue operand = varRef.get();
        if (opcode == OpcodeCodes.GET_VAR_REF_CHECK && operand == VirtualMachine.UNINITIALIZED_MARKER) {
            return false;
        }
        valueStack.stack[sp] = operand;
        return true;
    }

    /**
     * A number or a string needs neither a private-name remap nor a realm prototype.
     *
     * @return the number of operators consumed, or -1 to leave the constant to its handler
     */
    private int pushConstant(StackFrame frame, int pc, int sp) {
        byte[] code = frame.instructions;
        JSStackValue[] stack = valueStack.stack;
        JSValue[] constants = frame.bytecode.getConstants();
        int base = frame.frameStackBase;
        JSValue value = constants[ByteArrayAccess.read32(code, pc + 1)];
        if (value instanceof JSNumber number) {
            if (sp > base && sp < stack.length) {
                int count = tryNumericChain(code, pc + OpcodeCodes.SIZE_I32, stack, sp, number.value(), base);
                if (count > 0) {
                    return count;
                }
            }
        } else if (!(value instanceof JSString)) {
            return -1;
        }
        stack[sp] = value;
        return 0;
    }

    private boolean putCapture(StackFrame frame, int pc, int sp, int opcode) {
        VarRef varRef = directVarRef(frame, pc);
        if (varRef == null
                || opcode == OpcodeCodes.PUT_VAR_REF_CHECK && varRef.get() == VirtualMachine.UNINITIALIZED_MARKER) {
            return false;
        }
        varRef.set(value(valueStack.stack[sp - 1]));
        return true;
    }

    /**
     * Write a global reference that {@link #globalReference} made, when it is still the one on the stack.
     *
     * @return true when written; false for the handler
     */
    private boolean putGlobalReferenceValue(StackFrame frame, int sp) {
        JSStackValue[] stack = valueStack.stack;
        GlobalVariableCache cache = frame.globalReference;
        return frame.resolvesFreeNamesGlobally() && cache != null && stack[sp - 2] == cache.getNameValue()
                && !frame.hasDynamicVarBindings() && stack[sp - 3] == context.getGlobalObject()
                && cache.put(context, value(stack[sp - 1]));
    }

    /** Leave the frame with the value on top of the stack, and hand it to execute(), as the RETURN handler does. */
    private JSValue returnFrom(StackFrame frame, int sp, int pc) {
        valueStack.stackTop = sp;
        JSValue returnValue = (JSValue) valueStack.stack[sp - 1];
        frame.sp = sp - 1;
        frame.pc = pc;
        virtualMachine.lastConstructorThisArg = frame.thisArg;
        virtualMachine.finalizeExecuteReturn(frame);
        frame.returnValue = returnValue;
        frame.opcodeRequestedReturn = true;
        return returnValue;
    }

    private JSValue returnUndefined(StackFrame frame, int sp, int pc) {
        savePosition(frame, sp, pc);
        OpcodeHandler.handleReturnUndef(Opcode.RETURN_UNDEF, frame);
        return JSUndefined.INSTANCE;
    }

    /**
     * Run the current activation of a frame until it returns, suspends or hands over to a tail call.
     *
     * @param frame
     *            the frame, activated with its program counter and operand stack depth
     * @return the activation's result: its return value, the value it yielded or awaited, or what an uncaught exception
     *         left as the frame's return value
     */
    public JSValue run(StackFrame frame) {
        final byte[] code = frame.instructions;
        final JSValue[] locals = frame.locals;
        JSStackValue[] stack = valueStack.stack;
        int sp = frame.sp;
        int pc = frame.pc;
        int backwardJumps = frame.caches.getFirstPoll();
        pollInterrupt(1 + (code.length - pc) / CODE_BYTES_PER_COUNT);
        activation : while (true) {
            if (virtualMachine.pendingException != null) {
                savePosition(frame, sp, pc);
                if (ExceptionUnwinder.unwind(frame) == VirtualMachine.PendingExceptionAction.RETURN) {
                    return frame.returnValue;
                }
                sp = frame.sp;
                pc = frame.pc;
                stack = valueStack.stack;
                continue;
            }
            while (true) {
                // Only an opcode that leaves the inline loop needs a handler. Carry a decoded argument count
                // straight to its dispatch without initializing a flag on every inline instruction.
                int callCount;
                inline : try {
                    int opcode = code[pc] & 0xFF;
                    // A run of local loads feeds the next operation without redispatching each load.
                    // Advance after each successful push so a full stack retries just that instruction.
                    while (opcode == OpcodeCodes.GET_LOC) {
                        stack[sp] = locals[ByteArrayAccess.read16(code, pc + 1)];
                        sp++;
                        pc += OpcodeCodes.SIZE_U16;
                        opcode = code[pc] & 0xFF;
                    }
                    switch (opcode) {
                        case OpcodeCodes.DROP :
                            sp--;
                            pc++;
                            continue;
                        case OpcodeCodes.PUSH_I32 :
                            // The literal adds one slot, each folded instruction removes one.
                            int count = pushInteger(code, pc, stack, sp, frame);
                            pc += OpcodeCodes.SIZE_I32 + count;
                            sp += 1 - count;
                            continue;
                        case OpcodeCodes.PUT_LOC :
                            locals[ByteArrayAccess.read16(code, pc + 1)] = value(stack[--sp]);
                            pc += OpcodeCodes.SIZE_U16;
                            continue;
                        case OpcodeCodes.IF_FALSE :
                        case OpcodeCodes.IF_TRUE : {
                            int target = truthy(stack[--sp]) == (opcode == OpcodeCodes.IF_TRUE)
                                    ? jumpTarget(code, pc)
                                    : pc + OpcodeCodes.SIZE_I32;
                            backwardJumps = countBackwardJump(pc, target, backwardJumps);
                            pc = target;
                            continue;
                        }
                        case OpcodeCodes.GOTO : {
                            int target = jumpTarget(code, pc);
                            if (target <= pc && --backwardJumps == 0) {
                                backwardJumps = runHotLoop(frame, target, pc, sp);
                                if (backwardJumps < 0) {
                                    backwardJumps = -backwardJumps;
                                    sp = frame.sp;
                                    pc = frame.pc;
                                    stack = valueStack.stack;
                                    continue activation;
                                }
                            }
                            pc = target;
                            continue;
                        }
                        // The checked forms leave a binding in its temporal dead zone to the handler, which throws.
                        case OpcodeCodes.GET_LOC_CHECK : {
                            JSValue value = locals[ByteArrayAccess.read16(code, pc + 1)];
                            if (value != VirtualMachine.UNINITIALIZED_MARKER) {
                                stack[sp] = value;
                                sp++;
                                pc += OpcodeCodes.SIZE_U16;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.LT :
                        case OpcodeCodes.LTE :
                        case OpcodeCodes.GT :
                        case OpcodeCodes.GTE : {
                            JSNumber leftNumber = asNumber(stack[sp - 2]);
                            JSNumber rightNumber = asNumber(stack[sp - 1]);
                            if (leftNumber != null && rightNumber != null) {
                                boolean result = compare(opcode, leftNumber.value(), rightNumber.value());
                                int next = code[pc + 1] & 0xFF;
                                if (next != OpcodeCodes.IF_FALSE && next != OpcodeCodes.IF_TRUE) {
                                    stack[sp - 2] = result ? JSBoolean.TRUE : JSBoolean.FALSE;
                                    sp--;
                                    pc++;
                                    continue;
                                }
                                // The branch that consumes the comparison, taken here without its operand.
                                sp -= 2;
                                int target = result == (next == OpcodeCodes.IF_TRUE)
                                        ? jumpTarget(code, pc + 1)
                                        : pc + 1 + OpcodeCodes.SIZE_I32;
                                backwardJumps = countBackwardJump(pc, target, backwardJumps);
                                pc = target;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.CLOSE_LOC :
                            frame.closeLocal(ByteArrayAccess.read16(code, pc + 1));
                            pc += OpcodeCodes.SIZE_U16;
                            continue;
                        case OpcodeCodes.ADD :
                        case OpcodeCodes.SUB :
                        case OpcodeCodes.MUL :
                        case OpcodeCodes.AND :
                        case OpcodeCodes.OR :
                        case OpcodeCodes.XOR :
                        case OpcodeCodes.SHL :
                        case OpcodeCodes.SAR : {
                            JSNumber leftNumber = asNumber(stack[sp - 2]);
                            JSNumber rightNumber = asNumber(stack[sp - 1]);
                            if (leftNumber != null && rightNumber != null) {
                                // Apply a mask such as (x + y) | 0 before boxing the sum.
                                if (code[pc + 1] == OpcodeCodes.PUSH_I32 && opcode == OpcodeCodes.ADD) {
                                    JSNumber masked = tryMask(code, pc + 1, leftNumber.value() + rightNumber.value());
                                    if (masked != null) {
                                        stack[sp - 2] = masked;
                                        sp--;
                                        pc += OpcodeCodes.SIZE_I32 + 2;
                                        continue;
                                    }
                                }
                                stack[sp - 2] = binaryNumber(opcode, leftNumber.value(), rightNumber.value());
                                sp--;
                                pc++;
                                if (code[pc] == OpcodeCodes.RETURN) {
                                    return returnFrom(frame, sp, pc);
                                }
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.INC :
                        case OpcodeCodes.DEC : {
                            // a -> a+1 or a-1: DEC and INC are consecutive codes, so the step needs no branch.
                            JSNumber number = asNumber(stack[sp - 1]);
                            if (number != null) {
                                stack[sp - 1] = number(number.value() + ((opcode - OpcodeCodes.DEC) * 2 - 1));
                                pc++;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.POST_INC : {
                            // a -> a a+1
                            JSNumber number = asNumber(stack[sp - 1]);
                            if (number != null) {
                                stack[sp] = number(number.value() + 1);
                                sp++;
                                pc++;
                                continue;
                            }
                            break;
                        }
                        // A statement's x++ or x-- on a local: updated in place, with no copy on the stack. DEC_LOC and
                        // INC_LOC are consecutive codes, so the step needs no branch.
                        case OpcodeCodes.INC_LOC :
                        case OpcodeCodes.DEC_LOC : {
                            int index = code[pc + 1] & 0xFF;
                            JSNumber number = asNumber(locals[index]);
                            if (number != null) {
                                JSNumber updated = number(number.value() + ((opcode - OpcodeCodes.DEC_LOC) * 2 - 1));
                                locals[index] = updated;
                                pc += OpcodeCodes.SIZE_U8;
                                // A loop increment commonly jumps straight back to the condition.
                                if ((code[pc] & 0xFF) == OpcodeCodes.GOTO) {
                                    int target = jumpTarget(code, pc);
                                    if (target <= pc && --backwardJumps == 0) {
                                        backwardJumps = runCountedLoop(frame, target, pc, sp);
                                        if (backwardJumps < 0) {
                                            backwardJumps = -backwardJumps;
                                            sp = frame.sp;
                                            pc = frame.pc;
                                            stack = valueStack.stack;
                                            continue activation;
                                        }
                                        pc = target;
                                    } else {
                                        pc = tryLoopTest(frame, target, sp, index, updated);
                                    }
                                }
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.GET_VAR_REF :
                        case OpcodeCodes.GET_VAR_REF_CHECK :
                            if (pushCapture(frame, pc, sp, opcode)) {
                                sp++;
                                pc += OpcodeCodes.SIZE_U16;
                                continue;
                            }
                            break;
                        case OpcodeCodes.PUT_VAR_REF :
                        case OpcodeCodes.PUT_VAR_REF_CHECK :
                            if (putCapture(frame, pc, sp, opcode)) {
                                sp--;
                                pc += OpcodeCodes.SIZE_U16;
                                continue;
                            }
                            break;
                        case OpcodeCodes.SET_LOC :
                            locals[ByteArrayAccess.read16(code, pc + 1)] = value(stack[sp - 1]);
                            pc += OpcodeCodes.SIZE_U16;
                            continue;
                        case OpcodeCodes.SET_LOC_CHECK :
                        case OpcodeCodes.PUT_LOC_CHECK : {
                            int index = ByteArrayAccess.read16(code, pc + 1);
                            if (locals[index] != VirtualMachine.UNINITIALIZED_MARKER) {
                                if (opcode == OpcodeCodes.SET_LOC_CHECK) {
                                    locals[index] = value(stack[sp - 1]);
                                } else {
                                    locals[index] = value(stack[--sp]);
                                }
                                pc += OpcodeCodes.SIZE_U16;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.SWAP : {
                            JSStackValue value = stack[sp - 1];
                            stack[sp - 1] = stack[sp - 2];
                            stack[sp - 2] = value;
                            pc++;
                            continue;
                        }
                        case OpcodeCodes.DUP :
                        case OpcodeCodes.PUSH_CONST : {
                            if (opcode == OpcodeCodes.DUP) {
                                stack[sp] = stack[sp - 1];
                                sp++;
                                pc++;
                                if (code[pc] != OpcodeCodes.PUSH_CONST) {
                                    continue;
                                }
                                int next = tryStringCases(frame, pc, sp);
                                if (next != pc) {
                                    pc = next;
                                    sp--;
                                    continue;
                                }
                            }
                            int consumed = pushConstant(frame, pc, sp);
                            if (consumed >= 0) {
                                pc += OpcodeCodes.SIZE_I32 + consumed;
                                sp += 1 - consumed;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.UNDEFINED :
                        case OpcodeCodes.NULL :
                        case OpcodeCodes.PUSH_FALSE :
                        case OpcodeCodes.PUSH_TRUE :
                            stack[sp] = literal(opcode);
                            sp++;
                            pc++;
                            continue;
                        case OpcodeCodes.CALL :
                        case OpcodeCodes.CALL_METHOD : {
                            // Both layouts put the callee and receiver below the evaluated arguments.
                            int argumentCount = ByteArrayAccess.read16(code, pc + 1);
                            int calleeSlot = sp - argumentCount - 2;
                            if (stack[calleeSlot] instanceof JSBytecodeFunction function
                                    && function.isDirectlyCallable(context)) {
                                JSValue result = callDirect(frame, function, argumentCount, calleeSlot, sp, pc);
                                // The callee can have replaced the backing array.
                                stack = valueStack.stack;
                                stack[calleeSlot] = result;
                                sp = calleeSlot + 1;
                                pc += OpcodeCodes.SIZE_U16;
                                if (virtualMachine.pendingException != null) {
                                    continue activation;
                                }
                                continue;
                            }
                            callCount = argumentCount;
                            break inline;
                        }
                        case OpcodeCodes.RETURN :
                            return returnFrom(frame, sp, pc);
                        case OpcodeCodes.RETURN_UNDEF :
                            return returnUndefined(frame, sp, pc);
                        case OpcodeCodes.MAKE_VAR_REF : {
                            int next = globalReference(frame, pc, sp);
                            if (next != 0) {
                                sp = frame.sp;
                                pc = next;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.GET_FIELD2 : {
                            int next = tryGetField2(frame, stack, sp, pc);
                            if (next != pc) {
                                sp++;
                                pc = next;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.GET_FIELD :
                        case OpcodeCodes.PUT_FIELD :
                        case OpcodeCodes.DEFINE_FIELD :
                        case OpcodeCodes.GET_VAR :
                        case OpcodeCodes.GET_VAR_UNDEF : {
                            int nextSp = tryCachedName(frame, sp, pc, opcode);
                            if (nextSp >= 0) {
                                sp = nextSp;
                                pc += OpcodeCodes.SIZE_I32;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.GET_REF_VALUE : {
                            // global name -> global name value
                            JSValue value = globalReferenceValue(frame, sp);
                            if (value != null) {
                                stack[sp] = value;
                                sp++;
                                pc++;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.PUT_REF_VALUE :
                            // global name value ->
                            if (putGlobalReferenceValue(frame, sp)) {
                                sp -= 3;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.PUSH_THIS : {
                            // A derived constructor's this is in its temporal dead zone until super() returns.
                            JSValue self = frame.thisArg;
                            if (self != null) {
                                stack[sp] = self;
                                sp++;
                                pc++;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.STRICT_EQ :
                        case OpcodeCodes.STRICT_NEQ :
                            stack[sp - 2] = strictEquals(stack[sp - 2],
                                    stack[sp - 1]) == (opcode == OpcodeCodes.STRICT_EQ)
                                            ? JSBoolean.TRUE
                                            : JSBoolean.FALSE;
                            sp--;
                            pc++;
                            continue;
                        case OpcodeCodes.SET_LOC_UNINITIALIZED : {
                            // Entering the scope that declares the binding again starts a new one; closures from the
                            // previous entry keep the old one.
                            int index = ByteArrayAccess.read16(code, pc + 1);
                            frame.detachLocalVarRef(index);
                            locals[index] = VirtualMachine.UNINITIALIZED_MARKER;
                            pc += OpcodeCodes.SIZE_U16;
                            continue;
                        }
                        case OpcodeCodes.LNOT :
                            stack[sp - 1] = truthy(stack[sp - 1]) ? JSBoolean.FALSE : JSBoolean.TRUE;
                            pc++;
                            continue;
                        default :
                            break;
                    }
                    callCount = -1;
                } catch (ArrayIndexOutOfBoundsException | ClassCastException | NullPointerException e) {
                    // A push that found the operand stack full: each stores its value before moving the stack
                    // pointer, so nothing has changed, and the handler runs the instruction, growing the stack or
                    // raising the RangeError a stack at its ceiling gets. Any other failure of an inline case's own
                    // array accesses, casts and dereferences is an engine defect, which leaves the loop from this
                    // instruction.
                    if (!(e instanceof ArrayIndexOutOfBoundsException) || sp < stack.length) {
                        savePosition(frame, sp, pc);
                        throw e;
                    }
                    callCount = -1;
                }

                // Every other opcode, and the operands an inline case left alone, go to the opcode's handler.
                savePosition(frame, sp, pc);
                Opcode opcode = Opcode.decode(code[pc]);
                pollInterrupt(1);
                frame.opcodeRequestedReturn = false;
                try {
                    if (callCount >= 0) {
                        CallOpcodes.dispatchByArity(opcode, frame, callCount);
                    } else {
                        opcode.getHandler().call(opcode, frame);
                    }
                } catch (RuntimeException | StackOverflowError e) {
                    captureHandlerException(frame, e);
                }
                if (frame.opcodeRequestedReturn) {
                    return frame.returnValue;
                }
                sp = frame.sp;
                pc = frame.pc;
                stack = valueStack.stack;
                if (virtualMachine.pendingException != null) {
                    break;
                }
            }
        }
    }

    /** A call can replace the operand stack or throw. A negative budget requests a reload of all three registers. */
    private int runCountedLoop(StackFrame frame, int header, int jump, int sp) {
        boolean reload = false;
        while (true) {
            int remaining = runPlan(frame, header, jump, sp);
            CallLoop calls = remaining == BACKWARD_JUMPS_PER_POLL ? frame.caches.getCallLoop(header, jump) : null;
            if (calls != null) {
                int budget = calls.execute(frame, sp);
                if (budget != 0 && (!isStuck(budget) || frame.pc != header || frame.sp != sp)) {
                    // The plan has gone on, or it has left the loop somewhere else than at its header.
                    return -budget;
                }
                reload = true;
                if (budget == 0) {
                    // Reconsider unboxed execution at the same polls as the interpreter.
                    continue;
                }
            }
            if (!isStuck(remaining) || !runRegion(frame, header, sp)) {
                remaining = remaining == BACKWARD_JUMPS_PER_POLL ? frame.caches.getPollWithoutPlan() : remaining;
                if (reload && remaining > 0) {
                    savePosition(frame, sp, header);
                    return -remaining;
                }
                return remaining;
            }
            reload = true;
            if (!isAt(frame, header, sp)) {
                return leaveRegion(frame);
            }
        }
    }

    /**
     * Sample loops only when the back edge already owes a poll. A decoded loop returns to its header, with the same
     * jump budget as if the interpreter had executed each of the completed iterations. A negative budget requests a
     * reload of the position, as for {@link #runCountedLoop}.
     */
    private int runHotLoop(StackFrame frame, int header, int jump, int sp) {
        boolean reload = false;
        while (true) {
            int remaining = runPlan(frame, header, jump, sp);
            if (!isStuck(remaining) || !runRegion(frame, header, sp)) {
                remaining = remaining == BACKWARD_JUMPS_PER_POLL ? frame.caches.getPollWithoutPlan() : remaining;
                if (reload && remaining > 0) {
                    savePosition(frame, sp, header);
                    return -remaining;
                }
                return remaining;
            }
            reload = true;
            if (!isAt(frame, header, sp)) {
                return leaveRegion(frame);
            }
        }
    }

    /** Run the plan of a loop, if there is one, as long as it completes whole intervals. */
    private int runPlan(StackFrame frame, int header, int jump, int sp) {
        pollInterrupt(BACKWARD_JUMPS_PER_POLL);
        NumericLoop plan = frame.caches.sampleLoop(header, jump);
        if (plan == null) {
            frame.caches.observeMissingPlan(jump);
        } else {
            while (true) {
                int completed = plan.execute(frame, sp);
                frame.caches.observeLoop(completed, plan.hasGeneratedCode());
                if (completed < 0) {
                    if (completed < -1) {
                        // The frame has the position where the plan has left a nest of loops.
                        return completed + 1;
                    }
                    frame.caches.deferLoop(jump);
                    break;
                }
                if (completed < BACKWARD_JUMPS_PER_POLL) {
                    return BACKWARD_JUMPS_PER_POLL - completed;
                }
                pollInterrupt(BACKWARD_JUMPS_PER_POLL);
            }
        }
        return BACKWARD_JUMPS_PER_POLL;
    }

    /** Go on with a loop that has no plan in the generated code of its function. Return false if there is none. */
    private boolean runRegion(StackFrame frame, int header, int sp) {
        savePosition(frame, sp, header);
        return frame.caches.runRegion(frame);
    }

    private void savePosition(StackFrame frame, int sp, int pc) {
        valueStack.stackTop = sp;
        frame.sp = sp;
        frame.pc = pc;
    }

    /**
     * Try the inline cache of an instruction with a four-byte name operand. Returns the new stack depth on a hit, or -1
     * to run the full handler at the same instruction.
     */
    private int tryCachedName(StackFrame frame, int sp, int pc, int opcode) {
        JSStackValue[] stack = valueStack.stack;
        switch (opcode) {
            case OpcodeCodes.GET_FIELD : {
                JSValue value = cachedField(frame, pc, value(stack[sp - 1]));
                if (value != null) {
                    stack[sp - 1] = value;
                    return sp;
                }
                return -1;
            }
            case OpcodeCodes.PUT_FIELD :
                // value obj -> value
                if (stack[sp - 1] instanceof JSObject object && cachedPut(frame, pc, object, value(stack[sp - 2]))) {
                    return sp - 1;
                }
                return -1;
            case OpcodeCodes.DEFINE_FIELD :
                // obj value -> obj
                if (stack[sp - 2] instanceof JSObject object
                        && frame.caches.getFieldDefinitionCache(ByteArrayAccess.read32(frame.instructions, pc + 1))
                                .define(context, object, value(stack[sp - 1]))) {
                    return sp - 1;
                }
                return -1;
            // Global variables, through the name's cache, for code whose free names resolve in the
            // global scope alone, while eval code has declared no var in the frame a name could denote.
            case OpcodeCodes.GET_VAR :
            case OpcodeCodes.GET_VAR_UNDEF : {
                JSValue value = cachedGlobal(frame, pc);
                if (value != null) {
                    stack[sp] = value;
                    return sp + 1;
                }
                return -1;
            }
            default :
                return -1;
        }
    }

    /** Compare a supplied parameter with an integer literal or another parameter, then follow IF_TRUE or IF_FALSE. */
    private JSValue tryConditionalReturn(JSBytecodeFunction function, byte[] code, JSValue[] args, int supplied) {
        int pc = OpcodeCodes.SIZE_U16;
        // Allow for the longer of the two second operands, the comparison and the whole branch.
        if (code.length < pc + OpcodeCodes.SIZE_I32 + 1 + OpcodeCodes.SIZE_I32 || code[0] != OpcodeCodes.GET_LOC) {
            return null;
        }
        int left = ByteArrayAccess.read16(code, 1);
        if (left >= supplied || !(args[left] instanceof JSNumber number)) {
            return null;
        }
        double right;
        if (code[pc] == OpcodeCodes.PUSH_I32) {
            right = ByteArrayAccess.read32(code, pc + 1);
            pc += OpcodeCodes.SIZE_I32;
        } else if (code[pc] == OpcodeCodes.GET_LOC) {
            int index = ByteArrayAccess.read16(code, pc + 1);
            if (index >= supplied || !(args[index] instanceof JSNumber operand)) {
                return null;
            }
            right = operand.value();
            pc += OpcodeCodes.SIZE_U16;
        } else {
            return null;
        }
        int comparison = code[pc++] & 0xFF;
        int branch = code[pc];
        if (comparison < OpcodeCodes.LT || comparison > OpcodeCodes.GTE
                || (branch != OpcodeCodes.IF_FALSE && branch != OpcodeCodes.IF_TRUE)) {
            return null;
        }
        pc = compare(comparison, number.value(), right) == (branch == OpcodeCodes.IF_TRUE)
                ? jumpTarget(code, pc)
                : pc + OpcodeCodes.SIZE_I32;
        JSValue result = simpleReturn(code, pc, args, supplied);
        if (result != null || supplied != 1 || code[OpcodeCodes.SIZE_U16] != OpcodeCodes.PUSH_I32) {
            return result;
        }
        return tryRecursiveExpression(function, code, number, right, pc);
    }

    /**
     * Stack: receiver -> receiver value. A following SWAP puts the method below its receiver for CALL_METHOD. On a
     * miss, the handler performs the read at the original instruction, including any getter or proxy trap.
     */
    private int tryGetField2(StackFrame frame, JSStackValue[] stack, int sp, int pc) {
        JSValue receiver = value(stack[sp - 1]);
        JSValue field = cachedField(frame, pc, receiver);
        if (field == null) {
            return pc;
        }
        byte[] code = frame.instructions;
        int next = pc + OpcodeCodes.SIZE_I32;
        if (next < code.length && code[next] == OpcodeCodes.SWAP) {
            // Write the new slot first so a full stack retries with the receiver intact.
            stack[sp] = receiver;
            stack[sp - 1] = field;
            return next + 1;
        }
        stack[sp] = field;
        return next;
    }

    /**
     * Skip pushing the reference and operands for a simple assignment or a numeric update. A second operand needs
     * another free slot so stack growth still occurs at the right instruction. On a miss or a rejected store, the
     * caller keeps the reference and first operand on the stack and resumes at pc.
     */
    private int tryGlobalStore(StackFrame frame, int pc, GlobalVariableCache cache, JSValue value,
            boolean roomForRight) {
        byte[] code = frame.instructions;
        if (pc < code.length && code[pc] == OpcodeCodes.PUT_REF_VALUE) {
            return cache.put(context, value) ? pc + 1 : 0;
        }
        JSNumber left = asNumber(value);
        if (!roomForRight || left == null) {
            return 0;
        }
        double right;
        if (pc < code.length - OpcodeCodes.SIZE_U16 && code[pc] == OpcodeCodes.GET_LOC) {
            int index = ByteArrayAccess.read16(code, pc + 1);
            JSNumber local = index < frame.locals.length ? asNumber(frame.locals[index]) : null;
            if (local == null) {
                return 0;
            }
            right = local.value();
            pc += OpcodeCodes.SIZE_U16;
        } else if (pc < code.length - OpcodeCodes.SIZE_I32 && code[pc] == OpcodeCodes.PUSH_I32) {
            right = ByteArrayAccess.read32(code, pc + 1);
            pc += OpcodeCodes.SIZE_I32;
        } else {
            return 0;
        }
        int operator = code[pc++] & 0xFF;
        if (pc >= code.length) {
            return 0;
        }
        JSNumber result;
        if (code[pc] == OpcodeCodes.PUT_REF_VALUE) {
            result = binaryNumber(operator, left.value(), right);
        } else if (operator == OpcodeCodes.ADD && code[pc] == OpcodeCodes.PUSH_I32) {
            int store = pc + OpcodeCodes.SIZE_I32 + 1;
            if (store >= code.length || code[store] != OpcodeCodes.PUT_REF_VALUE) {
                return 0;
            }
            result = tryMask(code, pc, left.value() + right);
            pc = store;
        } else {
            return 0;
        }
        return result != null && cache.put(context, result) ? pc + 1 : 0;
    }

    /**
     * A counted loop often jumps back to GET_LOC counter, GET_LOC limit, LT, IF_FALSE. Use the value just stored by the
     * step. On any other header, a taken branch, a non-number or a full stack, dispatch the original loads. They handle
     * stack growth, coercion and any second backward jump.
     */
    private int tryLoopTest(StackFrame frame, int pc, int sp, int index, JSNumber updated) {
        final int comparison = 2 * OpcodeCodes.SIZE_U16;
        final int size = comparison + 1 + OpcodeCodes.SIZE_I32;
        byte[] code = frame.instructions;
        // Match the eight-byte header in two little-endian reads. The first word contains both GET_LOC
        // opcodes around the counter index. The second holds the limit index followed by LT and IF_FALSE.
        int loads = OpcodeCodes.GET_LOC | (index << 8) | (OpcodeCodes.GET_LOC << 24);
        if (pc < 0 || pc > code.length - size || sp > valueStack.stack.length - 2
                || ByteArrayAccess.read32(code, pc) != loads) {
            return pc;
        }
        int test = ByteArrayAccess.read32(code, pc + Integer.BYTES);
        if ((test >>> 16) != (OpcodeCodes.LT | (OpcodeCodes.IF_FALSE << 8))) {
            return pc;
        }
        int limit = test & 0xFFFF;
        return limit < frame.locals.length && frame.locals[limit] instanceof JSNumber bound
                && updated.value() < bound.value() ? pc + size : pc;
    }

    /**
     * Try only short functions near the comparison boundary. A long recurrence would otherwise replay the same prefix
     * before falling back at every level. The distance test favors unit steps and is only a cost heuristic. Each nested
     * call spends its own interrupt charge. On a miss the real calls spend those charges instead.
     */
    private JSNumber tryRecursiveExpression(JSBytecodeFunction function, byte[] code, JSNumber argument, double limit,
            int pc) {
        if (code.length > MAX_RECURSIVE_BYTES || !Double.isFinite(argument.value())
                || Math.abs(argument.value() - limit) > MAX_RECURSIVE_DEPTH || virtualMachine.currentFrame == null
                || !function.isDirectlyCallable(context) || function.isArrow()) {
            return null;
        }
        int depth = Math.min(MAX_RECURSIVE_DEPTH,
                context.getMaxCallDepth() - virtualMachine.currentFrame.getFrameDepth());
        int budget = virtualMachine.interruptCounter;
        CallStack stack = valueStack;
        NumericRecursion plan = function.getTemplate().getCaches().getNumericRecursion();
        JSNumber result = plan.evaluate(virtualMachine, function, argument, pc, depth,
                stack.stack.length - stack.stackTop);
        if (result == null) {
            virtualMachine.interruptCounter = budget;
        }
        return result;
    }

    /**
     * A recursive call can return a parameter, a literal or a short numeric expression without a frame. Leave coercion,
     * parameter binding, depth errors, stack growth and interrupt polls to the normal activation.
     *
     * @return the result or null to run the call normally, with the interrupt budget untouched
     */
    JSValue tryRecursiveReturn(JSBytecodeFunction function, JSValue[] args, int count) {
        Bytecode bytecode = function.getBytecode();
        byte[] code = bytecode.getInstructions();
        int charge = 1 + code.length / CODE_BYTES_PER_COUNT;
        CallStack stack = valueStack;
        // An ordinary function may run under a suspended or async caller. Only the callee's kind matters here.
        if (virtualMachine.interruptCounter <= charge || stack.stackTop > stack.stack.length - 2
                || function.isGenerator() || function.isAsync() || function.getSelfLocalIndex() >= 0 || count <= 0
                || count > args.length) {
            return null;
        }
        // Extra arguments cannot initialize body locals.
        int supplied = Math.min(count,
                Math.min(StackFrame.positionalParameterCount(function), bytecode.getLocalCount()));
        JSValue result = tryConditionalReturn(function, code, args, supplied);
        if (result != null) {
            // The comparison would have overwritten both popped call operands, including the receiver.
            stack.stack[stack.stackTop] = null;
            stack.stack[stack.stackTop + 1] = null;
            virtualMachine.interruptCounter -= charge;
        }
        return result;
    }

    /**
     * The first DUP of a switch has already run. Each PUSH_CONST, STRICT_EQ, IF_FALSE consumes the duplicate, leaving
     * the discriminant on either path. Follow consecutive literal tests while their jumps go forward. On a partial
     * match resume at the next DUP, before it changes the stack.
     */
    private int tryStringCases(StackFrame frame, int pc, int sp) {
        byte[] code = frame.instructions;
        JSStackValue[] stack = valueStack.stack;
        JSValue[] constants = frame.bytecode.getConstants();
        // The preceding DUP has already pushed an identical operand.
        if (sp >= stack.length || !(stack[sp - 1] instanceof JSString string)) {
            return pc;
        }
        return isStringCase(code, pc) ? scanStringCases(code, constants, pc, string) : pc;
    }

    /**
     * Resume a counted loop from one yield statement to the same yield. The input is dropped, the counter is stepped,
     * and a numeric test falls through to a single local load and YIELD. No user code can run in between. Leave the
     * frame untouched on any other path, including the last step, which can run arbitrary exit code. Stack: empty at
     * both suspensions, at most two operands in between.
     */
    JSValue tryYieldLoop(StackFrame frame, int resume) {
        YieldLoop.Plan plan = frame.caches.getYieldLoop(resume);
        int base = valueStack.stackTop;
        if (plan == null || virtualMachine.interruptCounter <= plan.charge() || base > valueStack.stack.length - 2
                || virtualMachine.pendingException != null || context.hasPendingException()) {
            return null;
        }
        return plan.step(virtualMachine, frame, base);
    }

    /**
     * An operand as a number, or null. Every number test of the inline cases goes through here: a type test is profiled
     * where it is written, and one that has seen a single class is compiled to expect only it and deoptimizes the whole
     * loop when another arrives, as the first string an ADD meets does; here the tests share one profile.
     */
    private static JSNumber asNumber(JSStackValue operand) {
        return operand instanceof JSNumber number ? number : null;
    }

    /** Keep the less common integer conversions out of the arithmetic path in binaryNumber. */
    private static JSNumber binaryBitwise(int opcode, double x, double y) {
        return switch (opcode) {
            case OpcodeCodes.AND -> JSNumber.of(int32(x) & int32(y));
            case OpcodeCodes.OR -> JSNumber.of(int32(x) | int32(y));
            case OpcodeCodes.XOR -> JSNumber.of(int32(x) ^ int32(y));
            case OpcodeCodes.SHL -> JSNumber.of(int32(x) << int32(y));
            case OpcodeCodes.SAR -> JSNumber.of(int32(x) >> int32(y));
            default -> null;
        };
    }

    /** a b -> a op b for two numbers, or null for an operator left to the regular dispatch loop. */
    public static JSNumber binaryNumber(int opcode, double x, double y) {
        if (opcode == OpcodeCodes.ADD || opcode == OpcodeCodes.SUB) {
            return number(opcode == OpcodeCodes.ADD ? x + y : x - y);
        }
        if (opcode == OpcodeCodes.MUL) {
            return number(x * y);
        }
        return binaryBitwise(opcode, x, y);
    }

    /**
     * A shift or XOR with an integer literal starts with an int result. Keep it in integer arithmetic through
     * consecutive bitwise operators. Only the left operand needs ToInt32. Java masks int shift counts to five bits. As
     * in tryNumericChain, stop before a non-number so normal dispatch can perform coercion.
     */
    private static int bitwiseChain(byte[] code, int pc, JSStackValue[] stack, int sp, int right, int base) {
        int count = 0;
        int limit = Math.min(sp - base, code.length - pc);
        operators : while (count < limit) {
            JSNumber left = asNumber(stack[sp - count - 1]);
            if (left == null) {
                break;
            }
            int opcode = code[pc + count] & 0xFF;
            switch (opcode) {
                case OpcodeCodes.SHL -> right = int32(left.value()) << right;
                case OpcodeCodes.SAR -> right = int32(left.value()) >> right;
                case OpcodeCodes.AND -> right &= int32(left.value());
                case OpcodeCodes.OR -> right |= int32(left.value());
                case OpcodeCodes.XOR -> right ^= int32(left.value());
                case OpcodeCodes.ADD, OpcodeCodes.SUB, OpcodeCodes.MUL -> {
                    // Arithmetic needs a double. Finish here if this is the last operand.
                    if (count + 1 == limit) {
                        stack[sp - count - 1] = binaryNumber(opcode, left.value(), right);
                        return count + 1;
                    }
                    return count + tryNumericChain(code, pc + count, stack, sp - count, right, base);
                }
                default -> {
                    break operators;
                }
            }
            count++;
        }
        if (count != 0) {
            stack[sp - count] = JSNumber.of(right);
        }
        return count;
    }

    /** The relational operators on two numbers. */
    public static boolean compare(int opcode, double x, double y) {
        return switch (opcode) {
            case OpcodeCodes.LT -> x < y;
            case OpcodeCodes.LTE -> x <= y;
            case OpcodeCodes.GT -> x > y;
            default -> x >= y;
        };
    }

    /**
     * The captured variable an instruction names, when no eval code has declared a var in the frame that the name could
     * denote instead.
     *
     * @return the variable; null for the handler
     */
    private static VarRef directVarRef(StackFrame frame, int pc) {
        VarRef[] varRefs = frame.varRefs;
        byte[] code = frame.instructions;
        int index = ByteArrayAccess.read16(code, pc + 1);
        return index < varRefs.length && !frame.hasDynamicVarBindings() ? varRefs[index] : null;
    }

    /**
     * A straight-line expression starting with a cached read of this.x. The accumulator and each right operand fit in
     * the two slots the call already occupied. Only data reads and numeric operations may precede the return or final
     * assignment, so a miss can restart the function without repeating any observable work.
     */
    private static JSValue fieldExpression(StackFrame caller, JSBytecodeFunction function, JSObject receiver,
            int firstArgument) {
        FunctionCaches caches = function.getTemplate().getCaches();
        byte[] code = function.getBytecode().getInstructions();
        JSContext context = caller.virtualMachine.context;
        JSValue value = PropertyOpcodes.readCachedField(caches, context, code, 1, receiver);
        int pc = 1 + OpcodeCodes.SIZE_I32;
        while (value != null && pc < code.length) {
            int opcode = code[pc] & 0xFF;
            if (opcode == OpcodeCodes.RETURN) {
                return value;
            }
            if (opcode == OpcodeCodes.PUSH_THIS && pc + 1 < code.length && code[pc + 1] == OpcodeCodes.PUT_FIELD) {
                return finishFieldAssignment(caches, code, pc + 1, receiver, value);
            }
            if (!(value instanceof JSNumber left)) {
                return null;
            }
            double right;
            if (opcode == OpcodeCodes.PUSH_I32 && pc + OpcodeCodes.SIZE_I32 < code.length) {
                right = ByteArrayAccess.read32(code, pc + 1);
                pc += OpcodeCodes.SIZE_I32;
            } else if (opcode == OpcodeCodes.GET_LOC && pc + OpcodeCodes.SIZE_U16 < code.length) {
                int index = ByteArrayAccess.read16(code, pc + 1);
                JSNumber argument = numericParameter(caller, function, firstArgument, index);
                if (argument == null) {
                    return null;
                }
                right = argument.value();
                pc += OpcodeCodes.SIZE_U16;
            } else if (opcode == OpcodeCodes.PUSH_THIS && PropertyOpcodes.readCachedField(caches, context, code, pc + 1,
                    receiver) instanceof JSNumber field) {
                right = field.value();
                pc += 1 + OpcodeCodes.SIZE_I32;
            } else {
                return null;
            }
            value = binaryNumber(code[pc++] & 0xFF, left.value(), right);
        }
        return null;
    }

    /** Check the completion before committing the only write. A cache miss leaves the receiver untouched. */
    private static JSValue finishFieldAssignment(FunctionCaches caches, byte[] code, int pc, JSObject receiver,
            JSValue value) {
        int end = pc + OpcodeCodes.SIZE_I32;
        if (end >= code.length) {
            return null;
        }
        boolean discard = code[end] == OpcodeCodes.DROP && end + 1 < code.length
                && code[end + 1] == OpcodeCodes.RETURN_UNDEF;
        if (!discard && code[end] != OpcodeCodes.RETURN) {
            return null;
        }
        JSPropertyCache cache = caches.findFieldWriteCache(ByteArrayAccess.read32(code, pc + 1));
        if (cache == null || !cache.put(receiver, value)) {
            return null;
        }
        return discard ? JSUndefined.INSTANCE : value;
    }

    /** ToInt32 of a number, without a call when it already holds an int32. */
    public static int int32(double value) {
        int intValue = (int) value;
        return intValue == value ? intValue : JSTypeConversions.toInt32(value);
    }

    /** The caller has already checked PUSH_CONST at the start of the test. */
    private static boolean isStringCase(byte[] code, int pc) {
        return pc <= code.length - (2 * OpcodeCodes.SIZE_I32 + 1) && ByteArrayAccess.read16(code,
                pc + OpcodeCodes.SIZE_I32) == (OpcodeCodes.STRICT_EQ | (OpcodeCodes.IF_FALSE << 8));
    }

    /** Whether a plan has left more to do than it is worth, by the jumps until the next poll. */
    private static boolean isStuck(int remaining) {
        return remaining > BACKWARD_JUMPS_PER_POLL - ValueLoop.MIN_PROGRESS;
    }

    /** The target of the jump at {@code pc}, from its 32-bit offset relative to the next instruction. */
    private static int jumpTarget(byte[] code, int pc) {
        return pc + OpcodeCodes.SIZE_I32 + ByteArrayAccess.read32(code, pc + 1);
    }

    /** The value UNDEFINED, NULL, PUSH_FALSE or PUSH_TRUE pushes. */
    private static JSValue literal(int opcode) {
        return switch (opcode) {
            case OpcodeCodes.UNDEFINED -> JSUndefined.INSTANCE;
            case OpcodeCodes.NULL -> JSNull.INSTANCE;
            case OpcodeCodes.PUSH_FALSE -> JSBoolean.FALSE;
            default -> JSBoolean.TRUE;
        };
    }

    /** Box a number, through the small-integer cache without a call when it holds a nonzero int. */
    public static JSNumber number(double value) {
        int intValue = (int) value;
        return intValue == value && intValue != 0 ? JSNumber.of(intValue) : JSNumber.of(value);
    }

    /** Only supplied positional parameters have the same value in the caller's operands and the callee's locals. */
    private static JSNumber numericParameter(StackFrame caller, JSBytecodeFunction function, int firstArgument,
            int index) {
        return index < caller.sp - firstArgument && index < function.getBytecode().getLocalCount()
                && index < StackFrame.positionalParameterCount(function)
                        ? asNumber(caller.stack()[firstArgument + index])
                        : null;
    }

    /**
     * Push an integer literal and fold numeric operators or a dense array read that consume it. At capacity the store
     * must still reach the stack growth or RangeError path at the original push instruction.
     *
     * @return the number of one-byte instructions consumed, zero for an ordinary push
     */
    private static int pushInteger(byte[] code, int pc, JSStackValue[] stack, int sp, StackFrame frame) {
        int value = ByteArrayAccess.read32(code, pc + 1);
        int next = pc + OpcodeCodes.SIZE_I32;
        if (sp > frame.frameStackBase && sp < stack.length && next < code.length) {
            int count = tryNumericImmediate(code, next, stack, sp, value, frame);
            if (count > 0) {
                return count;
            }
        }
        stack[sp] = JSNumber.of(value);
        return 0;
    }

    /** Scan the chain as one unit so C2 can inline the label comparisons and forward jumps together. */
    private static int scanStringCases(byte[] code, JSValue[] constants, int pc, JSString string) {
        int literal = pc;
        final int branchOffset = OpcodeCodes.SIZE_I32 + 1;
        do {
            int index = ByteArrayAccess.read32(code, literal + 1);
            if (index < 0 || index >= constants.length || !(constants[index] instanceof JSString label)) {
                break;
            }
            int branch = literal + branchOffset;
            if (string.length() == label.length() && string.equals(label)) {
                return branch + OpcodeCodes.SIZE_I32;
            }
            int next = jumpTarget(code, branch);
            if (next <= branch || next >= code.length) {
                break;
            }
            pc = next;
            if (pc + 1 >= code.length
                    || ByteArrayAccess.read16(code, pc) != (OpcodeCodes.DUP | (OpcodeCodes.PUSH_CONST << 8))) {
                break;
            }
            literal = pc + 1;
        } while (isStringCase(code, literal));
        return pc;
    }

    /** A single load followed by RETURN or a jump to a shared RETURN. */
    private static JSValue simpleReturn(byte[] code, int pc, JSValue[] args, int supplied) {
        if (pc < 0 || pc >= code.length) {
            return null;
        }
        int load = code[pc];
        int size = switch (load) {
            case OpcodeCodes.GET_LOC -> OpcodeCodes.SIZE_U16;
            case OpcodeCodes.PUSH_I32 -> OpcodeCodes.SIZE_I32;
            case OpcodeCodes.UNDEFINED, OpcodeCodes.NULL, OpcodeCodes.PUSH_FALSE, OpcodeCodes.PUSH_TRUE -> 1;
            default -> 0;
        };
        if (size == 0 || pc >= code.length - size) {
            return null;
        }
        int end = pc + size;
        if (code[end] == OpcodeCodes.GOTO && end <= code.length - OpcodeCodes.SIZE_I32) {
            end = jumpTarget(code, end);
        }
        if (end < 0 || end >= code.length || code[end] != OpcodeCodes.RETURN) {
            return null;
        }
        // Only materialize an integer after checking that no other instruction consumes it.
        if (load == OpcodeCodes.GET_LOC) {
            int index = ByteArrayAccess.read16(code, pc + 1);
            return index < supplied ? args[index] : null;
        }
        return load == OpcodeCodes.PUSH_I32 ? JSNumber.of(ByteArrayAccess.read32(code, pc + 1)) : literal(load);
    }

    /** IsStrictlyEqual, answering two numbers and the same value without a call. */
    public static boolean strictEquals(JSStackValue left, JSStackValue right) {
        JSNumber leftNumber = asNumber(left);
        JSNumber rightNumber = asNumber(right);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.value() == rightNumber.value();
        }
        // The same value, and not a number: NaN is the one value unequal to itself.
        return left == right || JSTypeConversions.strictEquals((JSValue) left, (JSValue) right);
    }

    /** ToBoolean, answering a comparison's result without a call: most conditions are one. */
    public static boolean truthy(JSStackValue value) {
        if (value == JSBoolean.TRUE) {
            return true;
        }
        return value != JSBoolean.FALSE && JSTypeChecking.isTruthy((JSValue) value);
    }

    /**
     * Return a binary operation on two numeric parameters without copying arguments or entering a frame. The caller has
     * checked that the body is exactly {@link #BINARY_RETURN_BYTES} bytes. The two popped call slots cover both loads.
     * Any coercion, depth error or due interrupt needs the real call.
     */
    public static JSNumber tryBinaryReturn(StackFrame caller, JSBytecodeFunction function, JSValue receiver,
            int firstArgument) {
        Bytecode body = function.getBytecode();
        int operator = 2 * OpcodeCodes.SIZE_U16;
        if (body.readOpcode(0) != OpcodeCodes.GET_LOC || body.readOpcode(OpcodeCodes.SIZE_U16) != OpcodeCodes.GET_LOC
                || body.readOpcode(operator + 1) != OpcodeCodes.RETURN) {
            return null;
        }
        VirtualMachine virtualMachine = caller.virtualMachine;
        int opcode = body.readOpcode(operator);
        // DIV and MOD go through a handler, which costs one poll count in addition to entry.
        boolean division = opcode == OpcodeCodes.DIV || opcode == OpcodeCodes.MOD;
        int charge = 1 + BINARY_RETURN_BYTES / CODE_BYTES_PER_COUNT + (division ? 1 : 0);
        if (virtualMachine.interruptCounter <= charge
                || caller.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()
                || function.getSelfLocalIndex() >= 0 || function.isDerivedConstructor()
                || function.getCapturedDerivedThisRef() != null || virtualMachine.context.hasPendingException()) {
            return null;
        }
        JSNumber left = numericParameter(caller, function, firstArgument, body.readU16(1));
        JSNumber right = numericParameter(caller, function, firstArgument, body.readU16(OpcodeCodes.SIZE_U16 + 1));
        if (left == null || right == null) {
            return null;
        }
        JSNumber result;
        if (division) {
            result = opcode == OpcodeCodes.DIV
                    ? JSNumber.of(left.value() / right.value())
                    : NumericOpcodes.remainder(left.value(), right.value());
        } else {
            result = binaryNumber(opcode, left.value(), right.value());
        }
        if (result != null) {
            virtualMachine.lastConstructorThisArg = function.getCallReceiver(virtualMachine.context, receiver);
            virtualMachine.interruptCounter -= charge;
        }
        return result;
    }

    /**
     * Replace the array with its dense element before boxing a literal or masked index. Only charge GET_ARRAY_EL on a
     * hit. Misses and due interrupt polls must run the handler with the original receiver and computed key.
     */
    private static boolean tryDenseIndex(StackFrame frame, JSStackValue[] stack, int slot, int index) {
        if (index >= 0 && stack[slot] instanceof JSArray array && frame.virtualMachine.interruptCounter > 1) {
            JSValue element = array.getDenseElement(index);
            if (element != null) {
                frame.virtualMachine.interruptCounter--;
                stack[slot] = element;
                return true;
            }
        }
        return false;
    }

    /**
     * Try an ordinary directly callable method without constructing a frame. Leave depth errors, interrupt polls and
     * special receiver bindings to the normal activation. A null result requests that activation.
     */
    public static JSValue tryFieldMethod(StackFrame caller, JSBytecodeFunction function, JSObject receiver,
            int firstArgument) {
        byte[] code = function.getBytecode().getInstructions();
        if (code.length < 2 || code.length > MAX_FIELD_METHOD_BYTES || code[0] != OpcodeCodes.PUSH_THIS
                || code[1] != OpcodeCodes.GET_FIELD) {
            return null;
        }
        VirtualMachine virtualMachine = caller.virtualMachine;
        int charge = 1 + code.length / CODE_BYTES_PER_COUNT;
        if (virtualMachine.interruptCounter <= charge
                || caller.getFrameDepth() >= virtualMachine.context.getMaxCallDepth() || function.isArrow()
                || function.isDerivedConstructor() || function.getCapturedDerivedThisRef() != null
                || function.getSelfLocalIndex() >= 0 || virtualMachine.context.hasPendingException()) {
            return null;
        }
        JSValue result = fieldExpression(caller, function, receiver, firstArgument);
        if (result != null) {
            virtualMachine.interruptCounter -= charge;
            virtualMachine.lastConstructorThisArg = receiver;
        }
        return result;
    }

    /** The binary operation has freed the slot needed to push the mask. */
    public static JSNumber tryMask(byte[] code, int pc, double value) {
        int next = pc + OpcodeCodes.SIZE_I32;
        if (next >= code.length) {
            return null;
        }
        int opcode = code[next] & 0xFF;
        if (opcode != OpcodeCodes.AND && opcode != OpcodeCodes.OR) {
            return null;
        }
        int mask = ByteArrayAccess.read32(code, pc + 1);
        int left = int32(value);
        return JSNumber.of(opcode == OpcodeCodes.AND ? left & mask : left | mask);
    }

    /**
     * Each operator takes its left operand from the stack and the previous result as its right operand. Keep the result
     * unboxed until the first non-number or unsupported operator. Only the operators that run inline without a handler
     * or interrupt poll can be consumed here.
     */
    public static int tryNumericChain(byte[] code, int pc, JSStackValue[] stack, int sp, double immediate, int base) {
        int count = 0;
        double right = immediate;
        operators : while (count < sp - base && count < code.length - pc) {
            JSNumber left = asNumber(stack[sp - count - 1]);
            if (left == null) {
                break;
            }
            double x = left.value();
            switch (code[pc + count] & 0xFF) {
                case OpcodeCodes.ADD -> right = x + right;
                case OpcodeCodes.SUB -> right = x - right;
                case OpcodeCodes.MUL -> right = x * right;
                case OpcodeCodes.SHL -> right = int32(x) << int32(right);
                case OpcodeCodes.SAR -> right = int32(x) >> int32(right);
                case OpcodeCodes.AND -> right = int32(x) & int32(right);
                case OpcodeCodes.OR -> right = int32(x) | int32(right);
                case OpcodeCodes.XOR -> right = int32(x) ^ int32(right);
                default -> {
                    break operators;
                }
            }
            count++;
        }
        if (count != 0) {
            stack[sp - count] = number(right);
        }
        return count;
    }

    /**
     * The frame has a left operand and room for the literal. Keep masks such as x & 255 and x | 0 in integer
     * arithmetic.
     */
    private static int tryNumericImmediate(byte[] code, int pc, JSStackValue[] stack, int sp, int immediate,
            StackFrame frame) {
        int base = frame.frameStackBase;
        int opcode = code[pc] & 0xFF;
        if (opcode == OpcodeCodes.AND || opcode == OpcodeCodes.OR) {
            JSNumber number = asNumber(stack[sp - 1]);
            if (number == null) {
                return 0;
            }
            int left = int32(number.value());
            int result = opcode == OpcodeCodes.AND ? left & immediate : left | immediate;
            if (pc + 1 < code.length && code[pc + 1] == OpcodeCodes.GET_ARRAY_EL && sp - 2 >= base
                    && tryDenseIndex(frame, stack, sp - 2, result)) {
                return 2;
            }
            stack[sp - 1] = JSNumber.of(result);
            return 1;
        }
        if (opcode == OpcodeCodes.GET_ARRAY_EL) {
            return tryDenseIndex(frame, stack, sp - 1, immediate) ? 1 : 0;
        }
        // A step such as n - 1 needs only one operation. Leave the chain scan for shifts and XOR.
        if (opcode == OpcodeCodes.ADD || opcode == OpcodeCodes.SUB || opcode == OpcodeCodes.MUL) {
            JSNumber left = asNumber(stack[sp - 1]);
            if (left == null) {
                return 0;
            }
            stack[sp - 1] = binaryNumber(opcode, left.value(), immediate);
            return 1;
        }
        if (opcode != OpcodeCodes.SAR && opcode != OpcodeCodes.SHL && opcode != OpcodeCodes.XOR) {
            return 0;
        }
        return bitwiseChain(code, pc, stack, sp, immediate, base);
    }

    /**
     * An operand as a value: every store from the operand stack into a local, a captured variable or a property casts
     * through here. A cast is profiled where it is written, and a cast site that has seen one or two classes is
     * compiled to expect only those and deoptimizes the whole loop when another arrives; here every store shares one
     * profile, which soon covers the value classes a program uses.
     */
    private static JSValue value(JSStackValue operand) {
        return (JSValue) operand;
    }
}
