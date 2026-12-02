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

/**
 * The interpreter loop: the dispatch of QuickJS {@code JS_CallInternal}.
 * <p>
 * The loop switches on each instruction byte, as QuickJS does, and keeps the program counter, the operand stack depth
 * and the operand stack array in locals. The opcodes that make up most executed code run inline in the {@code switch}
 * on that state: locals, constants, branches, number arithmetic and comparisons, captured variables and the common
 * stack shuffles; named property access and global variables, through the inline caches of {@link Bytecode}, which the
 * realm that first records into them owns; calls from one bytecode function to another, which go straight to the VM;
 * and returns. An inline case either completes the opcode or, before it has changed anything, leaves it to the opcode's
 * {@link Opcode#getHandler() handler}, which receives the state through the {@link StackFrame} and implements the whole
 * of the opcode's semantics: an operand that needs coercion, a binding in its temporal dead zone, a receiver the cache
 * does not know, a full operand stack. A direct call is the one inline case that can leave an exception pending, and it
 * goes back to the top of the loop, where exceptions are unwound; otherwise the loop looks for one only after a
 * handler.
 * <p>
 * The inline set is kept to the opcodes the compiler emits and programs execute most, and the arithmetic, local and
 * branch cases call nothing the JIT compiler might decline to inline: a large loop method compiles to slower code, and
 * a call out of the loop makes the compiled code spill its state around the call. Operands are decoded in place, and
 * the helpers here — boxing a number, {@code ToInt32}, {@code ToBoolean} — are small enough to be inlined at every
 * site, reaching the general conversion only for an operand the fast case does not cover. The hottest cases come first,
 * because the compiler inlines in bytecode order until its budget runs out. A push does not check the operand stack's
 * room: it stores before it moves the stack pointer, and the array's own bounds check sends an instruction that finds
 * the stack full to its handler, which grows the stack.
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
final class Interpreter {
    /**
     * Backward jumps an activation takes between decrements of the VM's interrupt counter, each by this amount, so a
     * loop polls at the cadence it would by decrementing the counter on every jump, without a memory write per jump.
     */
    static final int BACKWARD_JUMPS_PER_POLL = 256;
    /**
     * Bytes of an activation's code that count as one decrement of the interrupt counter as the activation starts:
     * about one instruction.
     */
    static final int CODE_BYTES_PER_COUNT = 4;

    private Interpreter() {
    }

    /** ToInt32 of a number, without a call when it already holds an int32. */
    private static int int32(double value) {
        int intValue = (int) value;
        return intValue == value ? intValue : JSTypeConversions.toInt32(value);
    }

    /** Box a number, through the small-integer cache without a call when it holds a nonzero int. */
    private static JSNumber number(double value) {
        int intValue = (int) value;
        return intValue == value && intValue != 0 ? JSNumber.of(intValue) : JSNumber.of(value);
    }

    private static void pollInterrupt(VirtualMachine vm, int count) {
        vm.interruptCounter -= count;
        if (vm.interruptCounter <= 0) {
            vm.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            vm.checkExecutionInterrupt();
        }
    }

    /** Whether a free name resolves in the global scope alone, which the global variable caches need. */
    private static boolean resolvesFreeNamesGlobally(StackFrame frame) {
        return frame.getFunction() instanceof JSBytecodeFunction function && function.resolvesFreeNamesGlobally();
    }

    /**
     * Run the current activation of a frame until it returns, suspends or hands over to a tail call.
     *
     * @param vm
     *            the VM running the activation
     * @param frame
     *            the frame, activated with its program counter and operand stack depth
     * @return the activation's result: its return value, the value it yielded or awaited, or what an uncaught exception
     *         left as the frame's return value
     */
    static JSValue run(VirtualMachine vm, StackFrame frame) {
        final byte[] code = frame.instructions;
        final JSValue[] locals = frame.locals;
        final VarRef[] varRefs = frame.varRefs;
        final Bytecode bytecode = frame.bytecode;
        final JSValue[] constants = bytecode.getConstants();
        final JSContext context = vm.context;
        final CallStack valueStack = vm.valueStack;
        JSStackValue[] stack = valueStack.stack;
        int sp = frame.sp;
        int pc = frame.pc;
        int backwardJumps = BACKWARD_JUMPS_PER_POLL;
        pollInterrupt(vm, 1 + (code.length - pc) / CODE_BYTES_PER_COUNT);
        activation : while (true) {
            if (vm.pendingException != null) {
                valueStack.stackTop = sp;
                frame.sp = sp;
                frame.pc = pc;
                if (ExceptionUnwinder.unwind(frame) == VirtualMachine.PendingExceptionAction.RETURN) {
                    return frame.returnValue;
                }
                sp = frame.sp;
                pc = frame.pc;
                stack = valueStack.stack;
                continue;
            }
            while (true) {
                try {
                    switch (code[pc] & 0xFF) {
                        case OpcodeCodes.GET_LOC :
                            stack[sp] = locals[((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF)];
                            sp++;
                            pc += 3;
                            continue;
                        case OpcodeCodes.DROP :
                            sp--;
                            pc++;
                            continue;
                        case OpcodeCodes.PUSH_I32 :
                            stack[sp] = JSNumber.of((code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                    | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF));
                            sp++;
                            pc += 5;
                            continue;
                        case OpcodeCodes.PUT_LOC :
                            locals[((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF)] = (JSValue) stack[--sp];
                            pc += 3;
                            continue;
                        case OpcodeCodes.IF_FALSE :
                        case OpcodeCodes.IF_TRUE :
                            if (truthy(stack[--sp]) == ((code[pc] & 0xFF) == OpcodeCodes.IF_TRUE)) {
                                int offset = (code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                        | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF);
                                pc += 5 + offset;
                                if (offset < 0 && --backwardJumps <= 0) {
                                    backwardJumps = BACKWARD_JUMPS_PER_POLL;
                                    pollInterrupt(vm, BACKWARD_JUMPS_PER_POLL);
                                }
                            } else {
                                pc += 5;
                            }
                            continue;
                        // The checked forms leave a binding in its temporal dead zone to the handler, which throws.
                        case OpcodeCodes.GET_LOC_CHECK : {
                            JSValue value = locals[((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF)];
                            if (value != VirtualMachine.UNINITIALIZED_MARKER) {
                                stack[sp] = value;
                                sp++;
                                pc += 3;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.GOTO : {
                            int offset = (code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                    | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF);
                            pc += 5 + offset;
                            if (offset < 0 && --backwardJumps <= 0) {
                                backwardJumps = BACKWARD_JUMPS_PER_POLL;
                                pollInterrupt(vm, BACKWARD_JUMPS_PER_POLL);
                            }
                            continue;
                        }
                        case OpcodeCodes.LT :
                        case OpcodeCodes.LTE :
                        case OpcodeCodes.GT :
                        case OpcodeCodes.GTE :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                double x = a.value();
                                double y = b.value();
                                int opcode = code[pc] & 0xFF;
                                boolean result = opcode == OpcodeCodes.LT
                                        ? x < y
                                        : opcode == OpcodeCodes.LTE
                                                ? x <= y
                                                : opcode == OpcodeCodes.GT ? x > y : x >= y;
                                int next = code[pc + 1] & 0xFF;
                                if (next == OpcodeCodes.IF_FALSE || next == OpcodeCodes.IF_TRUE) {
                                    // The branch that consumes the comparison, taken here without its operand.
                                    sp -= 2;
                                    pc++;
                                    if (result == (next == OpcodeCodes.IF_TRUE)) {
                                        int offset = (code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                                | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF);
                                        pc += 5 + offset;
                                        if (offset < 0 && --backwardJumps <= 0) {
                                            backwardJumps = BACKWARD_JUMPS_PER_POLL;
                                            pollInterrupt(vm, BACKWARD_JUMPS_PER_POLL);
                                        }
                                    } else {
                                        pc += 5;
                                    }
                                    continue;
                                }
                                stack[sp - 2] = result ? JSBoolean.TRUE : JSBoolean.FALSE;
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.CLOSE_LOC :
                            frame.closeLocal(((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF));
                            pc += 3;
                            continue;
                        case OpcodeCodes.POST_INC :
                            // a -> a a+1
                            if (stack[sp - 1] instanceof JSNumber a) {
                                stack[sp] = number(a.value() + 1);
                                sp++;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.ADD :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = number(a.value() + b.value());
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.GET_VAR_REF_CHECK : {
                            // Eval code can declare a var a captured name then denotes; the handler resolves it.
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            if (index < varRefs.length && !frame.hasDynamicVarBindings()) {
                                JSValue value = varRefs[index].get();
                                if (value != VirtualMachine.UNINITIALIZED_MARKER) {
                                    stack[sp] = value;
                                    sp++;
                                    pc += 3;
                                    continue;
                                }
                            }
                            break;
                        }
                        case OpcodeCodes.AND :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = JSNumber.of(int32(a.value()) & int32(b.value()));
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.SET_LOC_CHECK : {
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            if (locals[index] != VirtualMachine.UNINITIALIZED_MARKER) {
                                locals[index] = (JSValue) stack[sp - 1];
                                // An assignment statement drops the value it kept: do both.
                                if (code[pc + 3] == OpcodeCodes.DROP) {
                                    sp--;
                                    pc += 4;
                                } else {
                                    pc += 3;
                                }
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.OR :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = JSNumber.of(int32(a.value()) | int32(b.value()));
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.SWAP : {
                            JSStackValue value = stack[sp - 1];
                            stack[sp - 1] = stack[sp - 2];
                            stack[sp - 2] = value;
                            pc++;
                            continue;
                        }
                        case OpcodeCodes.PUSH_CONST : {
                            // A number or a string needs neither a private-name remap nor a realm prototype.
                            JSValue constant = constants[(code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                    | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF)];
                            if ((constant instanceof JSString || constant instanceof JSNumber)) {
                                stack[sp] = constant;
                                sp++;
                                pc += 5;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.CALL :
                        case OpcodeCodes.CALL_METHOD : {
                            // func receiver args -> result. An ordinary bytecode function is called with nothing
                            // between this loop and the VM; any other callee goes through the handler.
                            int argumentCount = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            int calleeSlot = sp - argumentCount - 2;
                            if (stack[calleeSlot] instanceof JSBytecodeFunction function
                                    && function.isDirectlyCallable(context)) {
                                valueStack.stackTop = sp;
                                frame.sp = sp;
                                frame.pc = pc;
                                JSValue result = CallOpcodes.callBytecode(frame, function, argumentCount);
                                // The callee can have replaced the backing array.
                                stack = valueStack.stack;
                                stack[calleeSlot] = result;
                                sp = calleeSlot + 1;
                                pc += 3;
                                if (vm.pendingException != null) {
                                    continue activation;
                                }
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.RETURN : {
                            // As the handler: leave the frame and hand the value to execute().
                            valueStack.stackTop = sp;
                            JSValue returnValue = (JSValue) stack[--sp];
                            frame.sp = sp;
                            frame.pc = pc;
                            vm.lastConstructorThisArg = frame.getThisArg();
                            vm.finalizeExecuteReturn(frame);
                            frame.returnValue = returnValue;
                            frame.opcodeRequestedReturn = true;
                            return returnValue;
                        }
                        // Named properties, through the instruction's inline cache. A miss looks the property up
                        // without side effects and records it; what the cache cannot answer goes to the handler.
                        case OpcodeCodes.GET_FIELD :
                        case OpcodeCodes.GET_FIELD2 : {
                            PropertyCache cache = bytecode
                                    .getGetFieldCache((code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                            | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF));
                            JSValue receiver = (JSValue) stack[sp - 1];
                            JSValue value = cache.get(context, receiver);
                            if (value == null) {
                                value = cache.recordGet(context, receiver);
                            }
                            if (value != null) {
                                if ((code[pc] & 0xFF) == OpcodeCodes.GET_FIELD) {
                                    stack[sp - 1] = value;
                                } else {
                                    // GET_FIELD2 keeps the receiver below the value, for a method call.
                                    stack[sp] = value;
                                    sp++;
                                }
                                pc += 5;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.PUT_FIELD :
                            // value obj -> value
                            if (stack[sp - 1] instanceof JSObject object) {
                                PropertyCache cache = bytecode
                                        .getPutFieldCache((code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                                | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF));
                                JSValue value = (JSValue) stack[sp - 2];
                                if (cache.put(object, value) || cache.recordPut(context, object, value)) {
                                    sp--;
                                    pc += 5;
                                    continue;
                                }
                            }
                            break;
                        case OpcodeCodes.DEFINE_FIELD :
                            // obj value -> obj
                            if (stack[sp - 2] instanceof JSObject object && bytecode
                                    .getDefineFieldCache((code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                            | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF))
                                    .define(context, object, (JSValue) stack[sp - 1])) {
                                sp--;
                                pc += 5;
                                continue;
                            }
                            break;

                        // Global variables, through the name's cache, for code whose free names resolve in the
                        // global scope alone, while eval code has declared no var in the frame a name could denote.
                        case OpcodeCodes.GET_VAR :
                        case OpcodeCodes.GET_VAR_UNDEF :
                            if (resolvesFreeNamesGlobally(frame) && !frame.hasDynamicVarBindings()) {
                                GlobalVariableCache cache = bytecode
                                        .getGlobalVariableCache((code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                                | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF));
                                JSValue value = cache.get(context);
                                if (value == null) {
                                    value = cache.record(context);
                                }
                                if (value != null) {
                                    stack[sp] = value;
                                    sp++;
                                    pc += 5;
                                    continue;
                                }
                            }
                            break;
                        case OpcodeCodes.MAKE_VAR_REF :
                            // -> global name: a reference whose base is the global object. It takes two slots, and
                            // the handler runs it when the operand stack has fewer free.
                            if (sp + 1 < stack.length && resolvesFreeNamesGlobally(frame)
                                    && !frame.hasDynamicVarBindings()) {
                                GlobalVariableCache cache = bytecode
                                        .getGlobalVariableCache((code[pc + 1] << 24) | ((code[pc + 2] & 0xFF) << 16)
                                                | ((code[pc + 3] & 0xFF) << 8) | (code[pc + 4] & 0xFF));
                                if (!cache.isGlobalReference(context)) {
                                    cache.record(context);
                                }
                                if (cache.isGlobalReference(context)) {
                                    stack[sp] = context.getGlobalObject();
                                    stack[sp + 1] = cache.getNameValue();
                                    sp += 2;
                                    // The reference's later read and write find the cache through its name.
                                    frame.globalReference = cache;
                                    pc += 5;
                                    continue;
                                }
                            }
                            break;
                        case OpcodeCodes.GET_REF_VALUE : {
                            // global name -> global name value
                            GlobalVariableCache cache = frame.globalReference;
                            if (cache != null && stack[sp - 1] == cache.getNameValue()
                                    && resolvesFreeNamesGlobally(frame) && !frame.hasDynamicVarBindings()
                                    && stack[sp - 2] == context.getGlobalObject()) {
                                JSValue value = cache.get(context);
                                if (value != null) {
                                    stack[sp] = value;
                                    sp++;
                                    pc++;
                                    continue;
                                }
                            }
                            break;
                        }
                        case OpcodeCodes.PUT_REF_VALUE : {
                            // global name value ->
                            GlobalVariableCache cache = frame.globalReference;
                            if (cache != null && stack[sp - 2] == cache.getNameValue()
                                    && resolvesFreeNamesGlobally(frame) && !frame.hasDynamicVarBindings()
                                    && stack[sp - 3] == context.getGlobalObject()
                                    && cache.put(context, (JSValue) stack[sp - 1])) {
                                sp -= 3;
                                pc++;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.DUP :
                            stack[sp] = stack[sp - 1];
                            sp++;
                            pc++;
                            continue;
                        case OpcodeCodes.UNDEFINED :
                            stack[sp] = JSUndefined.INSTANCE;
                            sp++;
                            pc++;
                            continue;
                        case OpcodeCodes.SUB :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = number(a.value() - b.value());
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.MUL :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = number(a.value() * b.value());
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.PUSH_THIS :
                            // A derived constructor's this is in its temporal dead zone until super() returns.
                            if (frame.getDerivedThisRef() == null) {
                                stack[sp] = frame.getThisArg();
                                sp++;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.STRICT_EQ :
                        case OpcodeCodes.STRICT_NEQ : {
                            JSStackValue left = stack[sp - 2];
                            JSStackValue right = stack[sp - 1];
                            boolean equal;
                            if (left instanceof JSNumber a && right instanceof JSNumber b) {
                                equal = a.value() == b.value();
                            } else if (left == right) {
                                // The same value, and not a number: NaN is the one value unequal to itself.
                                equal = true;
                            } else {
                                equal = JSTypeConversions.strictEquals((JSValue) left, (JSValue) right);
                            }
                            stack[sp - 2] = equal == ((code[pc] & 0xFF) == OpcodeCodes.STRICT_EQ)
                                    ? JSBoolean.TRUE
                                    : JSBoolean.FALSE;
                            sp--;
                            pc++;
                            continue;
                        }
                        case OpcodeCodes.INC :
                            if (stack[sp - 1] instanceof JSNumber a) {
                                stack[sp - 1] = number(a.value() + 1);
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.DEC :
                            if (stack[sp - 1] instanceof JSNumber a) {
                                stack[sp - 1] = number(a.value() - 1);
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.SET_LOC_UNINITIALIZED : {
                            // Entering the scope that declares the binding again starts a new one; closures from the
                            // previous entry keep the old one.
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            frame.detachLocalVarRef(index);
                            locals[index] = VirtualMachine.UNINITIALIZED_MARKER;
                            pc += 3;
                            continue;
                        }
                        case OpcodeCodes.PUT_VAR_REF_CHECK : {
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            if (index < varRefs.length && !frame.hasDynamicVarBindings()) {
                                VarRef varRef = varRefs[index];
                                if (varRef.get() != VirtualMachine.UNINITIALIZED_MARKER) {
                                    varRef.set((JSValue) stack[--sp]);
                                    pc += 3;
                                    continue;
                                }
                            }
                            break;
                        }
                        case OpcodeCodes.GET_VAR_REF : {
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            if (index < varRefs.length && !frame.hasDynamicVarBindings()) {
                                stack[sp] = varRefs[index].get();
                                sp++;
                                pc += 3;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.PUT_VAR_REF : {
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            if (index < varRefs.length && !frame.hasDynamicVarBindings()) {
                                varRefs[index].set((JSValue) stack[--sp]);
                                pc += 3;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.SET_LOC :
                            locals[((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF)] = (JSValue) stack[sp - 1];
                            pc += 3;
                            continue;
                        case OpcodeCodes.PUT_LOC_CHECK : {
                            int index = ((code[pc + 1] & 0xFF) << 8) | (code[pc + 2] & 0xFF);
                            if (locals[index] != VirtualMachine.UNINITIALIZED_MARKER) {
                                locals[index] = (JSValue) stack[--sp];
                                pc += 3;
                                continue;
                            }
                            break;
                        }
                        case OpcodeCodes.XOR :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = JSNumber.of(int32(a.value()) ^ int32(b.value()));
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.SHL :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = JSNumber.of(int32(a.value()) << int32(b.value()));
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.SAR :
                            if (stack[sp - 2] instanceof JSNumber a && stack[sp - 1] instanceof JSNumber b) {
                                stack[sp - 2] = JSNumber.of(int32(a.value()) >> int32(b.value()));
                                sp--;
                                pc++;
                                continue;
                            }
                            break;
                        case OpcodeCodes.NULL :
                            stack[sp] = JSNull.INSTANCE;
                            sp++;
                            pc++;
                            continue;
                        case OpcodeCodes.PUSH_FALSE :
                            stack[sp] = JSBoolean.FALSE;
                            sp++;
                            pc++;
                            continue;
                        case OpcodeCodes.PUSH_TRUE :
                            stack[sp] = JSBoolean.TRUE;
                            sp++;
                            pc++;
                            continue;
                        case OpcodeCodes.LNOT :
                            stack[sp - 1] = truthy(stack[sp - 1]) ? JSBoolean.FALSE : JSBoolean.TRUE;
                            pc++;
                            continue;
                        default :
                            break;
                    }
                } catch (ArrayIndexOutOfBoundsException | ClassCastException | NullPointerException e) {
                    // A push that found the operand stack full: each stores its value before moving the stack
                    // pointer, so nothing has changed, and the handler runs the instruction, growing the stack or
                    // raising the RangeError a stack at its ceiling gets. Any other failure of an inline case's own
                    // array accesses, casts and dereferences is an engine defect, which leaves the loop from this
                    // instruction.
                    if (!(e instanceof ArrayIndexOutOfBoundsException) || sp < stack.length) {
                        valueStack.stackTop = sp;
                        frame.sp = sp;
                        frame.pc = pc;
                        throw e;
                    }
                }

                // Every other opcode, and the operands an inline case left alone, go to the opcode's handler.
                Opcode op = Opcode.decode(code[pc]);
                valueStack.stackTop = sp;
                frame.sp = sp;
                frame.pc = pc;
                pollInterrupt(vm, 1);
                frame.opcodeRequestedReturn = false;
                try {
                    // A call, the commonest opcode a handler runs, without the indirect dispatch.
                    if (op == Opcode.CALL || op == Opcode.CALL_METHOD) {
                        CallOpcodes.handleCall(op, frame);
                    } else {
                        op.getHandler().call(op, frame);
                    }
                } catch (RuntimeException e) {
                    // Single error channel: an engine error raised as a Java exception from inside an opcode handler
                    // becomes a pending exception so the loop can offer it to the script's own catch handlers. The
                    // operand stack stays where the handler left it: the catch-offset markers pushed by TRY live below
                    // it, and unwinding discards whatever operands the partially executed handler left behind.
                    if (!vm.captureHandlerException(e)) {
                        throw e;
                    }
                    sp = valueStack.stackTop;
                    pc = frame.pc;
                    stack = valueStack.stack;
                    break;
                }
                if (frame.opcodeRequestedReturn) {
                    return frame.returnValue;
                }
                sp = frame.sp;
                pc = frame.pc;
                stack = valueStack.stack;
                if (vm.pendingException != null) {
                    break;
                }
            }
        }
    }

    /** ToBoolean, answering a comparison's result without a call: most conditions are one. */
    private static boolean truthy(JSStackValue value) {
        if (value == JSBoolean.TRUE) {
            return true;
        }
        return value != JSBoolean.FALSE && JSTypeChecking.isTruthy((JSValue) value);
    }
}
