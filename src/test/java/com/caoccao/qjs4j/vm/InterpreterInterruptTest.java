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

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How soon the interpreter sees a host interrupt or an expired deadline: it counts jumps back, handlers and calls, as
 * QuickJS does, and charges code that runs straight through when its activation starts, so a check comes every
 * {@link VirtualMachine#INTERRUPT_CHECK_INTERVAL} of those whether the code loops or not.
 */
public class InterpreterInterruptTest extends OpcodeTest {
    private void defineRequestInterrupt() {
        context.getGlobalObject().set("requestInterrupt",
                new JSNativeFunction(context, "requestInterrupt", 0, (callerContext, thisArg, args) -> {
                    callerContext.getRuntime().requestInterrupt();
                    return JSUndefined.INSTANCE;
                }));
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
}
