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
    public void testForOfCapturedNextAndObservableResumes() {
        assertStringWithJavet("""
                (() => {
                  function sum(it) {
                    let s = 0;
                    for (const x of it) s = (s + x) | 0;
                    return s;
                  }
                  function* range(n) { for (let i = 0; i < n; i++) yield i; }
                  const log = [sum(range(262144))];
                  const it = range(1700), next = it.next;
                  let calls = 0;
                  it.next = function() {
                    if (++calls === 7) this.next = next;
                    return next.call(this);
                  };
                  log.push(sum(it), calls);
                  let resumes = 0;
                  function* inputs(n) {
                    for (let i = 0; i < n; i++) {
                      if ((yield i) !== undefined) throw 'unexpected input';
                      resumes++;
                    }
                  }
                  let tests = 0;
                  log.push(sum(inputs(4000)), resumes);
                  log.push(sum(range({valueOf() { tests++; return 4001; }})), tests);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testForOfExitAndLiveBindings() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  function fold(it, factor) {
                    let s = 0;
                    for (const v of it) s = (s + v * factor) | 0;
                    return s;
                  }
                  function* down(i, end) {
                    for (; i >= end; i--) yield i;
                    log.push('exit', i);
                    yield 13;
                  }
                  function* repeat(value) {
                    for (let i = 0; i < 1100; i++) yield value;
                  }
                  log.push(fold(down(262144, 1), 2), fold(down(1000.5, 0), 3), fold(repeat(4), 5));
                  let set;
                  function* range(n) {
                    var i = 0;
                    set = (start, end) => { i = start; n = end; };
                    for (; i < n; i++) yield i;
                    log.push(i);
                  }
                  const a = range(3), b = range(1700);
                  a.next();
                  set(40, 1358);
                  log.push(fold(b, 1), fold(a, 2), a.next().done);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testForOfInterruptLeavesGeneratorAtLastYield() {
        JSBytecodeFunction sum = (JSBytecodeFunction) context.eval("""
                (function(it) {
                  let s = 0;
                  for (const x of it) s = s + x;
                  return s;
                })
                """);
        JSBytecodeFunction function = (JSBytecodeFunction) context
                .eval("(function* (n) { for (let i = 0; i < n; i++) yield i; })");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            // Exercise the batch path after the consumer has decoded the loop.
            JSValue warm = function.call(context, JSUndefined.INSTANCE, JSNumber.of(262144));
            assertNumberValue(sum.call(context, JSUndefined.INSTANCE, warm), 262143.0 * 131072);
            int steps = 4 * Interpreter.BACKWARD_JUMPS_PER_POLL;
            JSGeneratorState state = new JSGeneratorState(function, JSUndefined.INSTANCE,
                    new JSValue[]{JSNumber.of(steps + 5)});
            virtualMachine.executeGenerator(state);
            JSGenerator generator = new JSGenerator(context, state);
            generator.setPrototype((JSObject) function.get(JSPropertyKey.PROTOTYPE));
            assertThat(generator.step()).isEqualTo(JSNumber.of(0));
            int pc = state.getSuspendedProgramCounter();
            int entry = 1 + (function.getBytecode().getLength() - pc) / Interpreter.CODE_BYTES_PER_COUNT;
            YieldResult first = state.getLastYieldResult();
            pollLate(sum);
            generator.set(JSPropertyKey.SYMBOL_ITERATOR,
                    new JSNativeFunction(context, "values", 0, (context, self, args) -> {
                        // Each step owes FOR_OF_NEXT, generator entry, YIELD and the consumer's back edge.
                        virtualMachine.interruptCounter = steps * (entry + 3);
                        context.getRuntime().requestInterrupt();
                        return generator;
                    }));
            assertThatThrownBy(() -> sum.call(context, JSUndefined.INSTANCE, generator))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertThat(state.getSuspendedProgramCounter()).isEqualTo(pc);
            assertThat(state.getLastYieldResult().value()).isEqualTo(JSNumber.of(steps));
            assertThat(first.value()).isEqualTo(JSNumber.of(0));
            assertThat(state.hasPendingResumeRecord()).isFalse();
            assertThat(generator.step()).isEqualTo(JSNumber.of(steps + 1));
            assertThat(generator.returnMethod(JSNumber.of(42)).get("value")).isEqualTo(JSNumber.of(42));
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testForOfThrowAfterNumericPrefix() {
        assertStringWithJavet("""
                (() => {
                  function consume(it) {
                    let s = 0;
                    try { for (const x of it) s = s + x; }
                    catch (e) { return s + ':' + e; }
                  }
                  function* gen(n) {
                    for (let i = 0; i < n; i++) yield i;
                    throw 'end';
                  }
                  const it = gen(1367);
                  return [consume(gen(262144)), consume(it), it.next().done].join();
                })()
                """);
    }

    @Test
    public void testInterruptAtEntryAndYield() {
        JSBytecodeFunction function = (JSBytecodeFunction) context
                .eval("(function* (n) { for (let i = 0; i < n; i++) yield i; })");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            for (int handler = 0; handler <= 1; handler++) {
                JSGeneratorState state = new JSGeneratorState(function, JSUndefined.INSTANCE,
                        new JSValue[]{JSNumber.of(10)});
                virtualMachine.executeGenerator(state);
                JSGenerator generator = new JSGenerator(context, state);
                assertThat(generator.step()).isEqualTo(JSNumber.of(0));
                int pc = state.getSuspendedProgramCounter();
                int entry = 1 + (function.getBytecode().getLength() - pc) / Interpreter.CODE_BYTES_PER_COUNT;
                YieldResult first = state.getLastYieldResult();
                virtualMachine.interruptCounter = entry + 2;
                assertThat(generator.step()).isEqualTo(JSNumber.of(1));
                assertThat(virtualMachine.interruptCounter).isEqualTo(1);
                assertThat(state.getSuspendedProgramCounter()).isEqualTo(pc);
                assertThat(state.getLastYieldResult().value()).isEqualTo(JSNumber.of(1));
                assertThat(first.value()).isEqualTo(JSNumber.of(0));
                assertThat(state.hasPendingResumeRecord()).isFalse();
                virtualMachine.interruptCounter = entry + handler;
                context.getRuntime().requestInterrupt();
                try {
                    assertThatThrownBy(generator::step).isInstanceOf(JSTerminationException.class)
                            .hasMessage("execution interrupted");
                } finally {
                    context.getRuntime().clearInterrupt();
                }
                assertThat(virtualMachine.getCurrentFrame()).isNull();
                assertThat(virtualMachine.valueStack.getStackTop()).isZero();
                assertThat(context.eval("1 + 2")).isEqualTo(JSNumber.of(3));
            }
        } finally {
            virtualMachine.interruptCounter = saved;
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
        VirtualMachine virtualMachine = context.getVirtualMachine();
        JSGeneratorState state = new JSGeneratorState(function, JSUndefined.INSTANCE, new JSValue[]{JSNumber.of(3)});
        virtualMachine.executeGenerator(state);
        JSGenerator generator = new JSGenerator(context, state);
        assertThat(generator.step()).isEqualTo(JSNumber.of(0));
        int saved = virtualMachine.interruptCounter;
        int base = virtualMachine.valueStack.stackTop;
        try {
            virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            StackFrame frame = state.getSuspendedFrame();
            int resume = state.getSuspendedProgramCounter();
            virtualMachine.valueStack.stackTop = virtualMachine.valueStack.stack.length - 1;
            assertThat(virtualMachine.interpreter.tryYieldLoop(frame, resume)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(VirtualMachine.INTERRUPT_CHECK_INTERVAL);
            virtualMachine.valueStack.stackTop = base;
            assertThat(virtualMachine.interpreter.tryYieldLoop(frame, resume)).isEqualTo(JSNumber.of(1));
            assertThat(generator.step()).isEqualTo(JSNumber.of(2));
            assertThat(virtualMachine.interpreter.tryYieldLoop(frame, resume)).isNull();
            assertThat(generator.next(JSUndefined.INSTANCE).get("done")).isEqualTo(JSBoolean.TRUE);
        } finally {
            virtualMachine.valueStack.stackTop = base;
            virtualMachine.interruptCounter = saved;
        }
    }
}
