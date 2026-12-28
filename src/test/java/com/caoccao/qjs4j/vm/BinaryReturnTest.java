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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class BinaryReturnTest extends BaseJavetTest {
    private void assertInterruptBudget(JSBytecodeFunction caller, String source, int handlers, int expected) {
        JSBytecodeFunction callee = (JSBytecodeFunction) context.eval(source);
        JSValue[] args = {callee, JSNumber.of(8), JSNumber.of(2)};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int entry = 1 + caller.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        int cost = entry + 1 + callee.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        try {
            // The general call path copies both arguments into this buffer before entering the VM.
            JSValue[] buffer = virtualMachine.borrowArgsBuffer(2);
            buffer[0] = JSUndefined.INSTANCE;
            virtualMachine.interruptCounter = cost + handlers + 1;
            assertNumberValue(virtualMachine.execute(caller, JSUndefined.INSTANCE, args), expected);
            assertThat(buffer[0]).isSameAs(JSUndefined.INSTANCE);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            for (int untilPoll = cost; untilPoll <= cost + handlers; untilPoll++) {
                virtualMachine.interruptCounter = untilPoll;
                context.getRuntime().requestInterrupt();
                try {
                    assertThatThrownBy(() -> virtualMachine.execute(caller, JSUndefined.INSTANCE, args))
                            .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
                } finally {
                    context.getRuntime().clearInterrupt();
                }
                assertThat(virtualMachine.valueStack.getStackTop()).isZero();
                assertNumberValue(virtualMachine.execute(caller, JSUndefined.INSTANCE, args), expected);
            }
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testArgumentsAndOtherBytecode() {
        assertStringWithJavet("""
                (() => {
                  function square(n) { return n * n; }
                  function difference(a, b, c) { return c - a; }
                  function local(a) { var x; return a + x; }
                  function defaults(a, b = 6) { return a + b; }
                  const obj = { sub(a, b) { return b - a; } };
                  const compare = (a, b) => a < b;
                  const power = (a, b) => a ** b;
                  return [square(4), difference(1, 2, 8, 16), difference(1, 2),
                          local(3, 10), defaults(2), defaults(2, 4), obj.sub(2, 9),
                          compare(1, 2), power(2, 10)].join();
                })()
                """);
    }

    @Test
    public void testArithmeticAndBitwiseResults() {
        assertStringWithJavet("""
                (() => {
                  const operations = [
                    (a, b) => a + b, (a, b) => a - b, (a, b) => a * b,
                    (a, b) => a / b, (a, b) => a % b, (a, b) => a & b,
                    (a, b) => a | b, (a, b) => a ^ b, (a, b) => a << b, (a, b) => a >> b
                  ];
                  const inputs = [
                    [2147483647, 1], [-2147483648, -1], [2147483647, 2147483647],
                    [4294967297, 33], [-3.5, 2], [-4, 2], [-0, 3], [1, -0],
                    [0, 0], [Infinity, 2], [NaN, 1]
                  ];
                  return operations.map(op => inputs.map(([a, b]) => {
                    const result = op(a, b);
                    return Object.is(result, -0) ? '-0' : String(result);
                  }).join()).join(';');
                })()
                """);
    }

    @Test
    public void testCallDepthStillApplies() {
        context.setMaxCallDepth(2);
        assertEvalString("""
                function sum(a, b) { 'use strict'; return a + b; }
                function nested() { return sum(1, 2); }
                const log = [sum(2, 3)];
                try { nested(); } catch (e) { log.push(e.name); }
                const frozen = Object.freeze({});
                frozen.x = 1;
                log.concat(sum(3, 4)).join()
                """, "5,RangeError,7");
    }

    @Test
    public void testCoercionAndNonNumbers() {
        assertStringWithJavet("""
                (() => {
                  function add(a, b) { return a + b; }
                  const log = [];
                  const left = { valueOf() { log.push('left'); return 3; } };
                  const right = { valueOf() { log.push('right'); return 4; } };
                  log.push(add(1, 2), add(left, right), add('a', 2), add(2n, 3n));
                  try { add(2n, 1); } catch (e) { log.push(e.name); }
                  try { add(2, { valueOf() { throw 'stop'; } }); } catch (e) { log.push(e); }
                  return log.concat(add(-1, 2)).join();
                })()
                """);
    }

    @Test
    public void testInterruptBudget() {
        // The caller has no handler instructions. The callee pays for entry, plus one handler for DIV or MOD.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitIntOperand(Opcode.GET_LOC, 1);
        emitter.emitIntOperand(Opcode.GET_LOC, 2);
        emitter.emitIntOperand(Opcode.CALL, 2);
        emitter.emitOpcode(Opcode.RETURN);
        JSBytecodeFunction caller = new JSBytecodeFunction(context, emitter.build(3), "invoke", 3, JSValue.NO_ARGS,
                null, false, false, false, false, true, "function invoke(fn, a, b) { return fn(a, b); }");
        assertInterruptBudget(caller, "(a, b) => a + b", 0, 10);
        assertInterruptBudget(caller, "(a, b) => a / b", 1, 4);
        assertInterruptBudget(caller, "(a, b) => a % b", 1, 0);
    }
}
