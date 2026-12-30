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
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeTest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class InterpreterDispatchTest extends OpcodeTest {
    @Test
    public void testBackwardJumpInterruptBudget() {
        int turns = Interpreter.BACKWARD_JUMPS_PER_POLL;
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, turns + 1);
        emitter.emitIntOperand(Opcode.PUT_LOC, 1);
        int test = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 1);
        emitter.emitOpcode(Opcode.LT);
        int done = emitter.emitJump(Opcode.IF_FALSE);
        emitter.emitIntOperand(Opcode.GET_LOC_CHECK, 0);
        emitter.emitIntOperand(Opcode.PUT_LOC_CHECK, 2);
        emitter.emitOpcodeU8(Opcode.INC_LOC, 0);
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), test);
        emitter.patchJump(done, emitter.currentOffset());
        emitter.emitIntOperand(Opcode.GET_LOC, 2);
        emitter.emitOpcode(Opcode.RETURN);

        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int entry = 1 + emitter.currentOffset() / Interpreter.CODE_BYTES_PER_COUNT;
        try {
            virtualMachine.interruptCounter = entry + turns + 1;
            assertNumberValue(execute(emitter, 3), turns);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            virtualMachine.interruptCounter = entry + turns;
            context.getRuntime().requestInterrupt();
            try {
                assertThatThrownBy(() -> execute(emitter, 3)).isInstanceOf(JSTerminationException.class);
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue(execute(emitter, 3), turns);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testCapturedBindingAfterReentry() {
        assertNumberValue(context.eval("""
                (() => {
                  let total = 1;
                  function update(n) {
                    if (n > 0) update(n - 1);
                    total += n;
                    return total;
                  }
                  return 20 + update(6);
                })()
                """), 42);
    }

    @Test
    public void testComparisonNeedsTwoStackSlots() {
        // Enter through the increment and return on the first successful comparison.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 2);
        emitter.emitIntOperand(Opcode.PUT_LOC, 1);
        int start = emitter.emitJump(Opcode.GOTO);
        int test = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 1);
        emitter.emitOpcode(Opcode.LT);
        int done = emitter.emitJump(Opcode.IF_FALSE);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.RETURN);
        emitter.patchJump(start, emitter.currentOffset());
        emitter.emitOpcodeU8(Opcode.INC_LOC, 0);
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), test);
        emitter.patchJump(done, emitter.currentOffset());
        emitter.emitOpcode(Opcode.RETURN_UNDEF);

        CallStack stack = context.getVirtualMachine().valueStack;
        JSStackValue[] original = stack.stack;
        try {
            stack.stack = new JSStackValue[1];
            assertNumberValue(execute(emitter, 2), 1);
            assertThat(stack.stack.length).isGreaterThanOrEqualTo(2);
            assertThat(stack.getStackTop()).isZero();
        } finally {
            stack.stack = original;
        }
    }

    @Test
    public void testComputedCaseAfterLiteralMiss() {
        // Only the literal prefix can run without pushing a duplicate. The computed case calls back
        // into the same function and must see the original discriminant when it returns.
        assertThat(context.eval("""
                (() => {
                  let log = '';
                  function select(s) {
                    switch (s) {
                      case 'first': log += 'a'; return 'match';
                      case 'second': log += 'b'; return 'miss';
                      case select('first'): log += 'c'; return s;
                      default: log += 'd'; return s;
                    }
                  }
                  return select('match') + select('other') + log;
                })()
                """).toJavaObject()).isEqualTo("matchotheracad");
    }

    @Test
    public void testIteratorJumpAndHandlerInterruptBudget() {
        disableCompiledFunctions();
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.FOR_OF_START);
        int step = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.FOR_OF_NEXT, 0);
        int done = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitIntOperand(Opcode.PUT_LOC, 1);
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), step);
        emitter.patchJump(done, emitter.currentOffset());
        emitOpcodes(emitter, Opcode.DROP, Opcode.ITERATOR_CLOSE, Opcode.RETURN_UNDEF);

        int turns = Interpreter.BACKWARD_JUMPS_PER_POLL;
        JSValue empty = context.eval("[]");
        JSValue values = context.eval("new Array(" + turns + ").fill(1)");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            // Both calls set up and finish an iterator. Each additional element costs one handler and one jump.
            virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            execute(emitter, 2, JSValue.NO_ARGS, JSUndefined.INSTANCE, empty);
            int afterEmpty = virtualMachine.interruptCounter;
            virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            execute(emitter, 2, JSValue.NO_ARGS, JSUndefined.INSTANCE, values);
            assertThat(afterEmpty - virtualMachine.interruptCounter).isEqualTo(2 * turns);
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testLoopBoundChangesType() {
        assertThat(context.eval("""
                ((end) => {
                  let log = '', sum = 0;
                  for (let i = 0; i < end; i++) {
                    if (i === 1) end = { valueOf() { log += 'v'; return 4; } };
                    sum += i;
                  }
                  return log + sum;
                })(5)
                """).toJavaObject()).isEqualTo("vvv6");
    }

    @Test
    public void testLoopComparisons() {
        assertThat(context.eval("""
                ((lo, hi) => {
                  let log = '';
                  for (let i = lo; i < hi; i++) log += i;
                  for (let i = lo; i <= hi; i++) log += i;
                  for (let i = hi; i > lo; i--) log += i;
                  for (let i = hi; i >= lo; i--) log += i;
                  return log;
                })(1, 3)
                """).toJavaObject()).isEqualTo("1212332321");
    }

    @Test
    public void testReentrantCallGrowsStack() {
        CallStack stack = context.getVirtualMachine().valueStack;
        context.getGlobalObject().set("nested", new JSNativeFunction(context, "nested", 0, (caller, receiver, args) -> {
            stack.ensureCapacity(stack.stack.length + 1);
            return caller.eval("""
                    (() => {
                      try { throw 7; } catch (e) { return e * 2; }
                    })()
                    """);
        }));
        assertNumberValue(context.eval("""
                (() => {
                  function add(n) { return n + nested(); }
                  return 20 + add(8);
                })()
                """), 42);
        assertThat(stack.getStackTop()).isZero();
    }
}
