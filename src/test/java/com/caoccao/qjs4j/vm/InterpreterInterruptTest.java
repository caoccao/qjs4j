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

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBigInt;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUint8Array;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeTest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How soon the interpreter sees a host interrupt or an expired deadline: it counts jumps back, handlers and calls, as
 * QuickJS does, and charges code that runs straight through when its activation starts, so a check comes every
 * {@link VirtualMachine#INTERRUPT_CHECK_INTERVAL} of those whether the code loops or not.
 */
public class InterpreterInterruptTest extends OpcodeTest {
    private void assertHandlerInterruptCharges(BytecodeEmitter emitter, int handlers, JSValue expected) {
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int entry = 1 + emitter.currentOffset() / Interpreter.CODE_BYTES_PER_COUNT;
        try {
            virtualMachine.interruptCounter = entry + handlers + 1;
            assertThat(execute(emitter, 0)).isEqualTo(expected);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);

            // Put the poll at each handler in turn, including those normally skipped by the interpreter.
            for (int untilPoll = 1; untilPoll <= handlers; untilPoll++) {
                virtualMachine.interruptCounter = entry + untilPoll;
                context.getRuntime().requestInterrupt();
                try {
                    assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSTerminationException.class)
                            .hasMessage("execution interrupted");
                } finally {
                    context.getRuntime().clearInterrupt();
                }
                assertThat(virtualMachine.valueStack.getStackTop()).isZero();
                assertThat(execute(emitter, 0)).isEqualTo(expected);
            }
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    private void defineRequestInterrupt() {
        context.getGlobalObject().set("requestInterrupt",
                new JSNativeFunction(context, "requestInterrupt", 0, (callerContext, thisArg, args) -> {
                    callerContext.getRuntime().requestInterrupt();
                    return JSUndefined.INSTANCE;
                }));
    }

    @Test
    public void testBackwardCatchExitStillChargesTheJump() {
        // NIP_CATCH followed by a backward GOTO to DROP must count the back edge as well as both handlers.
        int turns = Interpreter.BACKWARD_JUMPS_PER_POLL;
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, turns + 1);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        emitter.emitOpcode(Opcode.UNDEFINED);
        int loop = emitter.currentOffset();
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitOpcodeU8(Opcode.DEC_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        int done = emitter.emitJump(Opcode.IF_FALSE);
        int handler = emitter.emitJump(Opcode.CATCH);
        emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.NIP_CATCH);
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), loop);
        emitter.patchJump(handler, emitter.currentOffset());
        emitter.emitOpcode(Opcode.THROW);
        emitter.patchJump(done, emitter.currentOffset());
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.RETURN);

        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            int entry = 1 + emitter.currentOffset() / Interpreter.CODE_BYTES_PER_COUNT;
            virtualMachine.interruptCounter = entry + 3 * turns + 1;
            assertNumberValue(execute(emitter, 1), 0);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testBackwardStringCaseStillChargesTheJump() {
        int turns = Interpreter.BACKWARD_JUMPS_PER_POLL;
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, turns + 1);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        JSString discriminant = new JSString("a");
        emitter.emitPushConstant(discriminant);
        int loop = emitter.currentOffset();
        emitter.emitOpcodeU8(Opcode.DEC_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        int done = emitter.emitJump(Opcode.IF_FALSE);
        // A forward miss leads to a second test whose backward miss must still be counted.
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitPushConstant(new JSString("c"));
        emitter.emitOpcode(Opcode.STRICT_EQ);
        int nextCase = emitter.emitJump(Opcode.IF_FALSE);
        emitter.emitOpcode(Opcode.RETURN);
        emitter.patchJump(nextCase, emitter.currentOffset());
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitPushConstant(new JSString("b"));
        emitter.emitOpcode(Opcode.STRICT_EQ);
        emitter.patchJump(emitter.emitJump(Opcode.IF_FALSE), loop);
        emitter.patchJump(done, emitter.currentOffset());
        emitter.emitOpcode(Opcode.RETURN);

        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            int entry = 1 + emitter.currentOffset() / Interpreter.CODE_BYTES_PER_COUNT;
            virtualMachine.interruptCounter = entry + turns + 1;
            assertThat(execute(emitter, 1)).isSameAs(discriminant);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testBigIntLiteralInterruptCharges() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 7);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 3);
        emitter.emitOpcode(Opcode.MUL);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 1);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 5);
        emitter.emitOpcode(Opcode.MOD);
        // The last literal is consumed, but POW must still run and pay for its own poll.
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 3);
        emitOpcodes(emitter, Opcode.POW, Opcode.RETURN);

        assertHandlerInterruptCharges(emitter, 9, new JSBigInt(8));
    }

    @Test
    public void testCapturedArrayFieldInterruptCharge() {
        JSBytecodeFunction read = (JSBytecodeFunction) context.eval("""
                (() => {
                  const rows = [{x: 17}, {}];
                  return function read(i) { return rows[i & 7].x; };
                })()
                """);
        byte[] code = read.getBytecode().getInstructions();
        assertThat(Opcode.decode(code[Opcode.GET_VAR_REF_CHECK.getSize()])).isEqualTo(Opcode.GET_LOC8);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int entry = 1 + code.length / Interpreter.CODE_BYTES_PER_COUNT;
        try {
            // Warm the field cache. The hit charges both GET_LOC8 and GET_ARRAY_EL.
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, JSNumber.of(8)), 17);
            virtualMachine.interruptCounter = entry + 4;
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, JSNumber.of(8)), 17);
            assertThat(virtualMachine.interruptCounter).isEqualTo(2);

            // The cache knows as well that the other object has no such property.
            virtualMachine.interruptCounter = entry + 4;
            assertThat(read.call(context, JSUndefined.INSTANCE, JSNumber.of(9))).isSameAs(JSUndefined.INSTANCE);
            assertThat(virtualMachine.interruptCounter).isEqualTo(2);

            for (int untilPoll = 1; untilPoll <= 2; untilPoll++) {
                virtualMachine.interruptCounter = entry + untilPoll;
                context.getRuntime().requestInterrupt();
                try {
                    assertThatThrownBy(() -> read.call(context, JSUndefined.INSTANCE, JSNumber.of(9)))
                            .isInstanceOf(JSTerminationException.class);
                } finally {
                    context.getRuntime().clearInterrupt();
                }
                assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            }
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testCatchMarkerInterruptCharges() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 42);
        int handler = emitter.emitJump(Opcode.CATCH);
        // The exit must also remove temporaries between the marker and the completion.
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        emitter.emitIntOperand(Opcode.PUSH_I32, 99);
        emitter.emitOpcode(Opcode.NIP_CATCH);
        int exit = emitter.emitJump(Opcode.GOTO);
        emitter.patchJump(handler, emitter.currentOffset());
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        emitter.patchJump(exit, emitter.currentOffset());
        emitOpcodes(emitter, Opcode.DROP, Opcode.RETURN);

        assertHandlerInterruptCharges(emitter, 2, JSNumber.of(42));
    }

    @Test
    public void testCompactNegativeIndexUsesNamedProperty() {
        JSArray array = context.createJSArray();
        array.set("-1", context.eval("({ x: 3 })"));
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, -1);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        emitter.emitPushConstant(array);
        emitter.emitIntOperand(Opcode.GET_LOC8, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, -1);
        emitOpcodes(emitter, Opcode.AND, Opcode.GET_ARRAY_EL);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "x");
        emitter.emitOpcode(Opcode.RETURN);

        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            // PUSH_CONST, GET_LOC8 and the indexed property lookup each charge one poll.
            virtualMachine.interruptCounter = 1 + emitter.currentOffset() / Interpreter.CODE_BYTES_PER_COUNT + 4;
            assertNumberValue(execute(emitter, 1), 3);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testDenseIndexInterruptCharges() {
        JSValue array = context.eval("[11, 17]");
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitPushConstant(array);
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        emitter.emitPushConstant(array);
        emitter.emitIntOperand(Opcode.PUSH_I32, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, 1);
        emitOpcodes(emitter, Opcode.AND, Opcode.GET_ARRAY_EL, Opcode.ADD, Opcode.RETURN);

        // PUSH_CONST of an array and GET_ARRAY_EL each charge one poll, even on a dense hit.
        assertHandlerInterruptCharges(emitter, 4, JSNumber.of(28));
    }

    @Test
    public void testDenseWritePollPrecedesTheStore() {
        JSArray array = context.createJSArray(JSNumber.of(11));
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitPushConstant(array);
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 17);
        emitOpcodes(emitter, Opcode.PUT_ARRAY_EL, Opcode.DROP, Opcode.RETURN_UNDEF);

        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            // Charge entry and PUSH_CONST, then interrupt at PUT_ARRAY_EL.
            virtualMachine.interruptCounter = 1 + emitter.currentOffset() / Interpreter.CODE_BYTES_PER_COUNT + 2;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSTerminationException.class)
                    .hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
        assertNumberValue(array.get(0), 11);
        assertHandlerInterruptCharges(emitter, 2, JSUndefined.INSTANCE);
        assertNumberValue(array.get(0), 17);
    }

    @Test
    public void testEveryJumpBackIsCharged() {
        // Code that asks for the interrupt itself, then loops forever: through a backward IF_TRUE, a comparison
        // feeding one, a backward GOTO, and GOTO8 to itself, which no inline case runs and the handler path counts.
        defineRequestInterrupt();
        Opcode[][] loops = {{Opcode.PUSH_TRUE, Opcode.IF_TRUE},
                {Opcode.PUSH_0, Opcode.PUSH_1, Opcode.LT, Opcode.IF_TRUE}, {Opcode.GOTO}, {Opcode.GOTO8}};
        for (Opcode[] loop : loops) {
            BytecodeEmitter emitter = new BytecodeEmitter();
            emitter.emitOpcodeAtom(Opcode.GET_VAR, "requestInterrupt");
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitIntOperand(Opcode.CALL, 0);
            emitter.emitOpcode(Opcode.DROP);
            int start = emitter.currentOffset();
            for (int i = 0; i < loop.length - 1; i++) {
                emitter.emitOpcode(loop[i]);
            }
            Opcode jump = loop[loop.length - 1];
            if (jump == Opcode.GOTO8) {
                emitter.emitOpcode(jump);
                emitter.emitU8(start - emitter.currentOffset() - 1);
            } else {
                emitter.patchJump(emitter.emitJump(jump), start);
            }
            try {
                assertThatThrownBy(() -> execute(emitter, 0)).as(jump.name()).isInstanceOf(JSTerminationException.class)
                        .hasMessage("execution interrupted");
            } finally {
                context.getRuntime().clearInterrupt();
            }
        }
    }

    @Test
    public void testFunctionLongerThanTheIntervalIsCheckedOnEntry() {
        // 140,000 instructions without a branch, a call or an instruction the loop leaves to a handler.
        BytecodeEmitter emitter = new BytecodeEmitter();
        for (int i = 0; i < 70_000; i++) {
            emitter.emitIntOperand(Opcode.PUSH_I32, i);
            emitter.emitOpcode(Opcode.DROP);
        }
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        emitter.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(emitter, 0), 7);
        context.getRuntime().requestInterrupt();
        try {
            assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSTerminationException.class)
                    .hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
        }
        context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() - 1);
        try {
            assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSTerminationException.class)
                    .hasMessage("execution timeout");
        } finally {
            context.getVirtualMachine().setExecutionDeadline(0);
        }
        assertNumberValue(execute(emitter, 0), 7);
        // A deadline too far away to express in nanoseconds is far away, not already past.
        context.getVirtualMachine().setExecutionDeadline(Long.MAX_VALUE);
        try {
            assertNumberValue(execute(emitter, 0), 7);
        } finally {
            context.getVirtualMachine().setExecutionDeadline(0);
        }
    }

    @Test
    public void testInterruptAtDepthLimitLeavesFullDepthForNextEval() {
        defineRequestInterrupt();
        context.setMaxCallDepth(32);
        try {
            assertThatThrownBy(() -> context.eval("""
                    function descend(n, interrupt) {
                      if (n > 0) return 1 + descend(n - 1, interrupt);
                      if (interrupt) {
                        requestInterrupt();
                        for (let i = 0; i < 100000; ++i) {}
                      }
                      return 0;
                    }
                    descend(30, true);
                    """)).isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
        }
        assertNumberValue(context.eval("descend(30, false)"), 30);
    }

    @Test
    public void testInterruptedNestedEvalRestoresItsCaller() {
        defineRequestInterrupt();
        context.getGlobalObject().set("runNested",
                new JSNativeFunction(context, "runNested", 0, (callerContext, thisArg, args) -> {
                    VirtualMachine virtualMachine = callerContext.getVirtualMachine();
                    StackFrame caller = virtualMachine.getCurrentFrame();
                    int stackTop = virtualMachine.valueStack.getStackTop();
                    try {
                        assertThatThrownBy(() -> callerContext.eval("""
                                (function inner(n) {
                                  "use strict";
                                  if (n > 0) return 1 + inner(n - 1);
                                  requestInterrupt();
                                  for (let i = 0; i < 100000; ++i) {}
                                })(4);
                                """)).isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
                    } finally {
                        callerContext.getRuntime().clearInterrupt();
                    }
                    assertThat(virtualMachine.getCurrentFrame()).isSameAs(caller);
                    assertThat(virtualMachine.valueStack.getStackTop()).isEqualTo(stackTop);
                    assertThat(callerContext.isStrictMode()).isFalse();
                    return JSNumber.of(2);
                }));
        assertNumberValue(context.eval("function outer() { return 40 + runNested(); } outer();"), 42);
    }

    @Test
    public void testLoopsCheckWithinTheInterval() {
        // The code asks for the interrupt on the hundredth iteration, and the check comes within 65,535 more jumps
        // back, before the loop would have finished. The loops keep their state in locals and an object, so only
        // their own jumps back can see the request.
        defineRequestInterrupt();
        context.eval("var progress = { backwardBranch: 0, comparisonBranch: 0, jump: 0 };");
        String[] loops = {"""
                (() => {
                  let n = 100000;
                  do {
                    if (++progress.backwardBranch === 100) {
                      requestInterrupt();
                    }
                    let s = (n * 3 + 1) ^ (n >> 2);
                    s = (s + (s & 255) - (s | 1)) | 0;
                    s = (s * 7 - (s >> 3) + (s ^ 9)) | 0;
                  } while (--n);
                })()""", """
                (() => {
                  let i = 0;
                  do {
                    if (++progress.comparisonBranch === 100) {
                      requestInterrupt();
                    }
                    let s = (i * 3 + 1) ^ (i >> 2);
                    s = (s + (s & 255) - (s | 1)) | 0;
                    s = (s * 7 - (s >> 3) + (s ^ 9)) | 0;
                  } while (++i < 100000);
                })()""", """
                (() => {
                  for (let i = 0; i < 100000; i++) {
                    if (++progress.jump === 100) {
                      requestInterrupt();
                    }
                    let s = (i * 3 + 1) ^ (i >> 2);
                    s = (s + (s & 255) - (s | 1)) | 0;
                    s = (s * 7 - (s >> 3) + (s ^ 9)) | 0;
                  }
                })()"""};
        for (String loop : loops) {
            try {
                assertThatThrownBy(() -> context.eval(loop)).isInstanceOf(JSTerminationException.class)
                        .hasMessage("execution interrupted");
            } finally {
                context.getRuntime().clearInterrupt();
            }
        }
        assertThat(((JSNumber) context.eval("progress.backwardBranch")).value()).isBetween(100.0, 99_999.0);
        assertThat(((JSNumber) context.eval("progress.comparisonBranch")).value()).isBetween(100.0, 99_999.0);
        assertThat(((JSNumber) context.eval("progress.jump")).value()).isBetween(100.0, 99_999.0);
    }

    @Test
    public void testMaskedOffsetInterruptCharges() {
        JSBytecodeFunction update = (JSBytecodeFunction) context.eval("""
                (function update(a, i) { a[0] = (a[(i + 1) & 3] + i) & 255; })
                """);
        byte[] code = update.getBytecode().getInstructions();
        int offset = 3 * Opcode.GET_LOC.getSize() + Opcode.PUSH_I32.getSize();
        assertThat(Opcode.decode(code[offset])).isEqualTo(Opcode.PUSH_I8);
        JSUint8Array array = context.createJSUint8Array(4);
        array.setElement(2, 41);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int entry = 1 + code.length / Interpreter.CODE_BYTES_PER_COUNT;
        try {
            // PUSH_I8, GET_ARRAY_EL and PUT_ARRAY_EL each charge one poll.
            virtualMachine.interruptCounter = entry + 4;
            update.call(context, JSUndefined.INSTANCE, array, JSNumber.of(1));
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertThat(array.getElement(0)).isEqualTo(42);
            for (int untilPoll = 1; untilPoll <= 3; untilPoll++) {
                array.setElement(0, 0);
                virtualMachine.interruptCounter = entry + untilPoll;
                context.getRuntime().requestInterrupt();
                try {
                    assertThatThrownBy(() -> update.call(context, JSUndefined.INSTANCE, array, JSNumber.of(1)))
                            .isInstanceOf(JSTerminationException.class);
                } finally {
                    context.getRuntime().clearInterrupt();
                }
                assertThat(array.getElement(0)).isZero();
                assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            }
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testNumericConstantAndMaskInterruptCharges() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        emitter.emitIntOperand(Opcode.PUSH_I32, 9);
        emitter.emitPushConstant(JSNumber.of(0.5));
        emitOpcodes(emitter, Opcode.MUL, Opcode.DUP, Opcode.ADD);
        emitter.emitIntOperand(Opcode.PUSH_I32, 3);
        emitOpcodes(emitter, Opcode.AND, Opcode.SUB, Opcode.RETURN);

        // 7 - ((4.5 + 4.5) & 3), where 4.5 is 9 * 0.5. All operators run inline.
        assertHandlerInterruptCharges(emitter, 0, JSNumber.of(6));
    }

    @Test
    public void testNumericLiteralInterruptCharges() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 81);
        emitter.emitIntOperand(Opcode.PUSH_I32, 3);
        emitter.emitIntOperand(Opcode.PUSH_I32, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, -31);
        emitOpcodes(emitter, Opcode.SAR, Opcode.ADD, Opcode.MOD, Opcode.RETURN);

        // 81 % (3 + (5 >> -31)). Only MOD runs through a handler and pays for a poll.
        assertHandlerInterruptCharges(emitter, 1, JSNumber.of(1));
    }

    @Test
    public void testProtectedNumericExpressionKeepsCompletionAndPollsOnExit() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        int handler = emitter.emitJump(Opcode.CATCH);
        emitter.emitIntOperand(Opcode.PUSH_I32, 8);
        emitter.emitIntOperand(Opcode.PUSH_I32, 3);
        emitOpcodes(emitter, Opcode.SUB, Opcode.NIP_CATCH, Opcode.ADD, Opcode.RETURN);
        emitter.patchJump(handler, emitter.currentOffset());
        emitter.emitOpcode(Opcode.THROW);

        assertHandlerInterruptCharges(emitter, 2, JSNumber.of(12));
    }

    @Test
    public void testStraightLineCodeIsChargedOnEntry() {
        // 10,000 instructions in 30,006 bytes, without a branch, a call or an instruction the loop leaves to a
        // handler. Each run is charged 7,502 on entry, so the check comes by the tenth run; counting calls alone would
        // take 65,535 of them.
        BytecodeEmitter emitter = new BytecodeEmitter();
        for (int i = 0; i < 5_000; i++) {
            emitter.emitIntOperand(Opcode.PUSH_I32, i);
            emitter.emitOpcode(Opcode.DROP);
        }
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        emitter.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(emitter, 0), 7);
        context.getRuntime().requestInterrupt();
        try {
            assertThatThrownBy(() -> {
                for (int run = 0; run < 10; run++) {
                    execute(emitter, 0);
                }
            }).isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
        }
    }

    @Test
    public void testTerminationReachesJavaCallerWithOriginalSignal() {
        JSTerminationException signal = new JSTerminationException("stopped by host");
        context.getGlobalObject().set("stop",
                new JSNativeFunction(context, "stop", 0, (callerContext, thisArg, args) -> {
                    throw signal;
                }));
        JSFunction descend = (JSFunction) context.eval("""
                var handlersRun = 0;
                (function descend(n) {
                  try {
                    if (n === 0) stop();
                    return 1 + descend(n - 1);
                  } catch (e) {
                    ++handlersRun;
                  } finally {
                    ++handlersRun;
                  }
                });
                """);
        assertThatThrownBy(() -> descend.call(context, JSUndefined.INSTANCE, JSNumber.of(15))).isSameAs(signal);
        assertThat(context.getVirtualMachine().getCurrentFrame()).isNull();
        assertNumberValue(context.eval("handlersRun"), 0);
    }

    @Test
    public void testUnaryMathChecksInterruptAtNativeEntry() {
        JSBytecodeFunction caller = (JSBytecodeFunction) context.eval("(function (f) { return f(9); })");
        JSValue[] args = {context.eval("Math.sqrt")};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            // The interpreter's periodic poll is not due. The native entry must still notice the request.
            virtualMachine.interruptCounter = 1000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> virtualMachine.execute(caller, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
        assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        assertNumberValue(virtualMachine.execute(caller, JSUndefined.INSTANCE, args), 3);
    }
}
