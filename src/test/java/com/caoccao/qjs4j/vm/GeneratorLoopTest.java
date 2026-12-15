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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class GeneratorLoopTest extends BaseJavetTest {
    @Test
    public void testCapturesAcrossResumes() {
        assertStringWithJavet("""
                (() => {
                  let adjust, read;
                  function* gen(limit) {
                    var i = 0;
                    adjust = (counter, end) => { i = counter; limit = end; };
                    read = () => i;
                    for (; i < limit; i++) yield i;
                    return i;
                  }
                  function nested(it) { return it.next().value; }
                  const it = gen(10);
                  const log = [it.next().value, nested(it), read()];
                  adjust(4, 7);
                  log.push(nested(it), read());
                  adjust({ valueOf() { log.push('step'); return 5; } }, 7);
                  log.push(it.next().value, it.next().value, read(), it.next().done);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testCounterAndBound() {
        assertStringWithJavet(
                """
                        (() => {
                          function* up(i, end) { for (; i < end; i++) yield i; return i; }
                          function* down(i, end) { for (; i >= end; i--) yield i; return i; }
                          function* repeat(value) { for (let i = 0; i <= 2; i++) yield value; }
                          const object = {};
                          const it = up(2147483646, 2147483649);
                          const first = it.next(), second = it.next(100), third = it.next(null), last = it.next();
                          return [first.value, second.value, third.value, first !== second, last.value, last.done,
                                  ...down(-2147483647, -2147483649), ...up(-1.5, 1), ...[...down(1, -1)].map(x => Object.is(x, -0)),
                                  ...[...repeat(object)].map(x => x === object), ...up(1, NaN)].join();
                        })()
                        """);
    }

    @Test
    public void testInterruptAtEntryAndYield() {
        JSBytecodeFunction function = (JSBytecodeFunction) context
                .eval("(function* (n) { for (let i = 0; i < n; i++) yield i; })");
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            for (int handler = 0; handler <= 1; handler++) {
                JSGeneratorState state = new JSGeneratorState(function, JSUndefined.INSTANCE,
                        new JSValue[]{JSNumber.of(10)});
                vm.executeGenerator(state);
                JSGenerator generator = new JSGenerator(context, state);
                assertThat(generator.step()).isEqualTo(JSNumber.of(0));
                int pc = state.getSuspendedProgramCounter();
                int entry = 1 + (function.getBytecode().getLength() - pc) / Interpreter.CODE_BYTES_PER_COUNT;
                YieldResult first = state.getLastYieldResult();
                vm.interruptCounter = entry + 2;
                assertThat(generator.step()).isEqualTo(JSNumber.of(1));
                assertThat(vm.interruptCounter).isEqualTo(1);
                assertThat(state.getSuspendedProgramCounter()).isEqualTo(pc);
                assertThat(state.getLastYieldResult().value()).isEqualTo(JSNumber.of(1));
                assertThat(first.value()).isEqualTo(JSNumber.of(0));
                assertThat(state.hasPendingResumeRecord()).isFalse();
                vm.interruptCounter = entry + handler;
                context.getRuntime().requestInterrupt();
                try {
                    assertThatThrownBy(generator::step).isInstanceOf(JSTerminationException.class)
                            .hasMessage("execution interrupted");
                } finally {
                    context.getRuntime().clearInterrupt();
                }
                assertThat(vm.getCurrentFrame()).isNull();
                assertThat(vm.valueStack.getStackTop()).isZero();
                assertThat(context.eval("1 + 2")).isEqualTo(JSNumber.of(3));
            }
        } finally {
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testLoopExitAndAbruptResume() {
        assertStringWithJavet("""
                (() => {
                  function* gen(n) { for (let i = 0; i < n; i++) yield i; return 42; }
                  function* protectedLoop(n) {
                    try { for (let i = 0; i < n; i++) yield i; }
                    catch (e) { yield e; }
                    finally { yield 'finally'; }
                  }
                  const out = [];
                  for (const f of [gen, protectedLoop]) {
                    const a = f(5), b = f(5);
                    out.push(a.next(), a.next(), a.return(17), a.next(), b.next(), b.next());
                    try { out.push(b.throw(23)); } catch (e) { out.push(e); }
                    out.push(b.next(), b.next());
                  }
                  return JSON.stringify(out);
                })()
                """);
    }

    @Test
    public void testObservableSteps() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  function* sequence(n) { for (let i = 0; i < n; i++) yield i; }
                  const bound = { valueOf() { log.push('test'); return 3; } };
                  for (const value of sequence(bound)) log.push(value);
                  function* big(n) { for (let i = 0n; i < n; i++) yield i; }
                  for (const value of big(3n)) log.push(value);
                  function* input(n) { for (let i = 0; i < n; i++) log.push(10 + (yield i)); }
                  const it = input(2);
                  log.push(it.next().value, it.next(20).value, it.next(30).done);
                  function* nested(n) { for (let i = 0; i < n; i++) yield* sequence(i); }
                  for (const value of nested(4)) log.push(value);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testStackSpaceAndFallbackLeaveLocalsIntact() {
        JSBytecodeFunction function = (JSBytecodeFunction) context
                .eval("(function* (n) { for (let i = 0; i < n; i++) yield i; })");
        VirtualMachine vm = context.getVirtualMachine();
        JSGeneratorState state = new JSGeneratorState(function, JSUndefined.INSTANCE, new JSValue[]{JSNumber.of(3)});
        vm.executeGenerator(state);
        JSGenerator generator = new JSGenerator(context, state);
        assertThat(generator.step()).isEqualTo(JSNumber.of(0));
        int saved = vm.interruptCounter;
        int base = vm.valueStack.stackTop;
        try {
            vm.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            StackFrame frame = state.getSuspendedFrame();
            int resume = state.getSuspendedProgramCounter();
            vm.valueStack.stackTop = vm.valueStack.stack.length - 1;
            assertThat(Interpreter.tryYieldLoop(vm, frame, resume)).isNull();
            assertThat(vm.interruptCounter).isEqualTo(VirtualMachine.INTERRUPT_CHECK_INTERVAL);
            vm.valueStack.stackTop = base;
            assertThat(Interpreter.tryYieldLoop(vm, frame, resume)).isEqualTo(JSNumber.of(1));
            assertThat(generator.step()).isEqualTo(JSNumber.of(2));
            assertThat(Interpreter.tryYieldLoop(vm, frame, resume)).isNull();
            assertThat(generator.next(JSUndefined.INSTANCE).get("done")).isEqualTo(JSBoolean.TRUE);
        } finally {
            vm.valueStack.stackTop = base;
            vm.interruptCounter = saved;
        }
    }
}
