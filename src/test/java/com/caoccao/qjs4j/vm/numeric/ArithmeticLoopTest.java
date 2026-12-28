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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ArithmeticLoopTest extends BaseJavetTest {
    @Test
    public void testArithmeticAndBitwiseExpressions() {
        assertStringWithJavet("""
                (() => {
                  function update(x, step, mask, n) {
                    for (let i = 0; i < n; ++i)
                      x = ((x * step + (x ^ mask)) % 65521n - 37n) / 3n | (x & 511n);
                    return x;
                  }
                  return [update(5n, 7n, 123n, 1703), update(-19n, -31n, 155n, 2001),
                          update(1n << 65n, 17n, 66n, 3703)].join();
                })()
                """, """
                (() => {
                  function update(x, step, divisor, n) {
                    for (let i = n, stop = 0; i > stop; --i) x = (x - step) % divisor;
                    return x;
                  }
                  return [update(3.5, 1, 13, 1309), update(4n, -3n, -7n, 3029),
                          update(2, 3, 0, 2048), update(-7n, 3n, 13n, 2512)].join();
                })()
                """);
    }

    @Test
    public void testExactPromotionAndExceptionAtFirstUnfinishedIteration() {
        assertStringWithJavet("""
                (() => {
                  function grow(x, step, n) {
                    for (let i = 0; i < n; ++i) x = x + step;
                    return x;
                  }
                  function shrink(x, n) {
                    for (let i = 0; i < n; ++i) x = (x * 2147483647n) % 14731n;
                    return x;
                  }
                  function divide(x, divisor, n) {
                    for (let i = 0; i < n; ++i) x = x / divisor;
                    return x;
                  }
                  return [grow(2147483000n, 1n, 1600), grow(-2147483000n, -1n, 1600),
                          shrink(17n, 2009), divide(-2147483648n, -1n, 1337)].join();
                })()
                """, """
                (() => {
                  function untilZero(x, n) {
                    try {
                      for (let i = 0; i < n; ++i) x = x - 1n + 0n / x;
                    } catch (e) { return e.name + ':' + x; }
                  }
                  return untilZero(811n, 1200);
                })()
                """);
    }

    @Test
    public void testInterruptAndStackGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((x, n) => { for (let i = 0; i < n; ++i) x = x + 1n; return x; })
                """);
        NumericLoop plan = decode(loop);
        assertThat(plan).isInstanceOf(NumericLoop.CompactBigInt.class);
        assertThat(plan.handlerCost).isEqualTo(2);
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            JSValue[] args = {new JSBigInt(Integer.MAX_VALUE - 37), JSNumber.of(4 * interval)};
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            frame.locals[2] = JSNumber.of(0);
            virtualMachine.interruptCounter = interval * 2;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 1)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(37);
            assertThat(frame.locals[0]).isEqualTo(new JSBigInt(Integer.MAX_VALUE));
            assertNumberValue(frame.locals[2], 37);
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval * 2 + 1 - 37 * 2);
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertNumberValue(frame.locals[2], 37);

            int entry = 1 + loop.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            virtualMachine.interruptCounter = entry + 3 * interval * 3 + 17;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(
                    () -> loop.call(context, JSUndefined.INSTANCE, new JSBigInt(1), JSNumber.of(4 * interval)))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testMixedOperandsAndObservableConversions() {
        assertStringWithJavet("""
                (() => {
                  function add(x, y, n) {
                    for (let i = 0; i < n; ++i) x = x + y;
                    return x;
                  }
                  let calls = 0;
                  let operand = {valueOf() { calls++; return 7n; }};
                  const results = [add(1n, 5n, 1555), add(2, 3, 1517), add(3n, operand, 1511), calls];
                  try { add(1n, 2, 1024); } catch (e) { results.push(e.name); }
                  return results.join();
                })()
                """);
        for (String script : new String[]{"((x, n) => { for (let i = 0; i < n; ++i) x = x + 1n + 2; return x; })",
                "((x, n) => { for (let i = 0; i < n; ++i) x = x + i + 1n; return x; })",
                "((x, n) => { for (let i = 0; i < n; ++i) x = x + n + 1n; return x; })",
                "((x, n, a) => { for (let i = 0; i < n; ++i) x = x + a[i] + 1n; return x; })",
                "((x, n, f) => { for (let i = 0; i < n; ++i) x = x + f(1n); return x; })",
                "((x, n) => { for (let i = 0; i < n; ++i) x = (x + 1n) | 0; return x; })",
                "((x, n) => { for (let i = 0; i < n; ++i) x = x >> 1n; return x; })"}) {
            assertThat(decode((JSBytecodeFunction) context.eval(script))).as(script).isNull();
        }
    }

    @Test
    public void testNumberDivision() {
        assertStringWithJavet("""
                (() => {
                  function divide(x, y, n) {
                    for (let i = 0; i < n; ++i) x = x / y;
                    return Object.is(x, -0) ? '-0' : String(x);
                  }
                  return [divide(0, -1, 1501), divide(0, -1, 1502), divide(1, 0, 1537),
                          divide(1, -0, 1537), divide(-10, Infinity, 1600), divide(0, 0, 1600)].join();
                })()
                """);
    }

    @Test
    public void testNumberShiftConversions() {
        assertStringWithJavet("""
                (() => {
                  function fold(n, distance) {
                    let result = 0;
                    for (let i = 0; i < n; ++i)
                      result = result ^ ((i + 0.75) << distance) ^ ((0.5 - i) >> distance);
                    return result;
                  }
                  return [fold(2051, 33.5), fold(1538, -1.75), fold(1307, 4294967299.25)].join();
                })()
                """);
    }

    @Test
    public void testTypeDependentHandlerCharges() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((x, y, n) => { for (let i = 0; i < n; ++i) x = (x + y) - y; return x; })
                """);
        NumericLoop plan = decode(loop);
        assertThat(plan).isInstanceOf(NumericLoop.Counted.class);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
            JSValue[] args = {new JSBigInt(1), new JSBigInt(2), JSNumber.of(3 * interval)};
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            frame.locals[3] = JSNumber.of(0);
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(frame.locals[0]).isEqualTo(new JSBigInt(1));
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            frame.locals[0] = JSNumber.of(-0.25);
            frame.locals[1] = JSNumber.of(2);
            virtualMachine.interruptCounter = 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertNumberValue(frame.locals[0], -0.25);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertNumberValue(frame.locals[3], 2 * interval);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    private static NumericLoop decode(JSBytecodeFunction loop) {
        Bytecode code = loop.getBytecode();
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.GOTO) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                return NumericLoopDecoder.decode(code, header, pc, loop.getTemplate().getCaches());
            }
            pc += opcode.getSize();
        }
        throw new AssertionError("Missing loop back edge");
    }
}
