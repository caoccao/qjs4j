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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loops with any test and any step, whose whole iteration runs on a register plan. */
public class LoopFormTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    private JSBytecodeFunction loop(String source) {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue numbers = context.eval("Array.from({ length: 9000 }, (_, i) => i)");
        JSValue argument = source.contains("charCodeAt") ? new JSString("a") : numbers;
        loop.call(context, JSUndefined.INSTANCE, argument, JSNumber.of(9000));
        return loop;
    }

    @Test
    public void testBreakAndContinue() {
        assertStringWithJavet("""
                function run(n) {
                  let i = 0, s = 0, skipped = 0;
                  while (i < n) {
                    i++;
                    if (i % 3 === 0) { skipped++; continue; }
                    if (i % 5 === 0) continue;
                    s += i;
                  }
                  return [i, s, skipped].join();
                }
                [run(0), run(1), run(700), run(5000)].join('|')
                """, """
                function run(n) {
                  let i = 0, s = 0;
                  for (;;) { if (i >= n) break; s += i; i += 1; if (s > 1e6) break; }
                  return [i, s].join();
                }
                [run(0), run(300), run(5000)].join('|')
                """, """
                function run(n) {
                  let s = 0, t = 0;
                  outer: for (let i = 0; i < n; i += 2) {
                    for (let k = 0; k < 40; k += 1) {
                      if (k === 37) continue outer;
                      if (i === 900) break outer;
                      s += k;
                    }
                    t++;
                  }
                  return [s, t].join();
                }
                run(3000)
                """, """
                function run(n) {
                  let i = n, s = 0;
                  do { s += i; i -= 1; } while (i > 0);
                  while (true) { if (++i > n) return [s, i].join(); s++; }
                }
                run(5000)
                """, """
                function run(n) {
                  let i = 0, s = 0;
                  while (i < n) { try { i++; if (i % 4 === 1) continue; s += i; } finally { s ^= 1; } }
                  return s;
                }
                String(run(5000))
                """);
    }

    @Test
    public void testCounters() {
        assertStringWithJavet("""
                var i = 0, total = 0;
                for (i = 0; i < 5000; i++) total += i;
                const first = [i, total].join();
                for (var j = 10; j > -3000; j -= 3) total -= j;
                let k = 0;
                while (k < 2000) k += 0.75;
                [first, j, k, total].join('|')
                """, """
                const run = ((i, n) => (limit) => {
                  n = limit;
                  let s = 0;
                  for (i = 0; i < n; i++) { s += i; if (i === 4000) n = 4500; }
                  return [i, s].join();
                })();
                [run(300), run(20000)].join('|')
                """, """
                function run(n) {
                  let s = 0, b = 5n;
                  for (let i = 0; i < n; i++) { if (i % 9 === 8) i += 2; s += i; }
                  for (let i = '0'; i < n; i++) s++;
                  for (let i = 0n; i < 1000n; i++) b += i;
                  return [s, b].join();
                }
                [run(100), run(5000)].join('|')
                """);
    }

    @Test
    public void testDecodedPlans() {
        GeneralValueLoop plan = plan(
                loop("(a, n) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i]; return s; }"));
        assertThat(plan.invariants).extracting(ValueLoop.Step::opcode).containsExactly(ValueLoop.LENGTH);
        assertThat(plan.steps).extracting(ValueLoop.Step::opcode).containsExactly(BranchingValueLoop.LESS,
                BranchingValueLoop.EXIT, ValueLoop.ELEMENT, ValueLoop.ADD, ValueLoop.ADD);
        // An array that the body replaces can have another length.
        plan = plan(loop(
                "(a, n) => { let s = 0; for (let i = 0; i < a.length; i += 1) { s++; a = a; a = i < 0 ? '' : a; } }"));
        assertThat(plan.invariants).isEmpty();
        // A read behind a condition stays there. Not every iteration may be able to do it.
        plan = plan(loop(
                "(a, n) => { let s = 0; for (let i = 0; i < 9000; i++) { if (i > 0) s += a.length; } return s; }"));
        assertThat(plan.invariants).isEmpty();
        plan = plan(loop("(a, n) => { let i = 0; while (i < 9000) i++; return i; }"));
        assertThat(plan.outputs).extracting(output -> output.variable.index()).containsExactly(2);
        assertThat(plan(loop("(a, n) => { let i = 0; while (i < 9000) { i++; delete a.first; } }"))).isNull();
        // A store can change what the loop test reads.
        plan = plan(loop("(a, n) => { let s = 0; for (let i = 0; i < a.length; i++) { a[i] = 0; s += n; } }"));
        assertThat(plan.invariants).isEmpty();
        plan = plan(loop("(a, n) => { let s = { v: 1 }; for (let i = 0; i < a.length; i++) { s.v = a[i]; } }"));
        assertThat(plan.invariants).extracting(ValueLoop.Step::opcode).containsExactly(ValueLoop.LENGTH);
        assertThat(plan(loop("(a, n) => { for (const k in a) n = k; }"))).isNull();
    }

    @Test
    public void testInterrupts() {
        JSBytecodeFunction loop = loop(
                "(a, n) => { let s = 0; for (let i = 0; i < n; i += 1) { s += a.charCodeAt(0); } return s; }");
        GeneralValueLoop plan = plan(loop);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = frame(virtualMachine, loop, new JSString("a"), JSNumber.of(300));
            virtualMachine.interruptCounter = plan.handlerCost * INTERVAL;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            assertThat(virtualMachine.interruptCounter).isOne();
            virtualMachine.interruptCounter = 10000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertNumberValue(frame.locals[2], 97 * INTERVAL);
            assertNumberValue(frame.locals[3], INTERVAL);
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(300 - INTERVAL);
            assertThat(plan.isFinished()).isTrue();
            assertThat(plan.skip).isZero();
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000 - plan.handlerCost * (300 - INTERVAL));
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
        // An endless loop still ends at an interrupt.
        JSBytecodeFunction endless = (JSBytecodeFunction) context.eval("(() => { let i = 0; while (true) i++; })");
        Thread stop = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            context.getRuntime().requestInterrupt();
        });
        stop.start();
        try {
            assertThatThrownBy(() -> endless.call(context, JSUndefined.INSTANCE))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
    }

    @Test
    public void testInvariantReads() {
        assertStringWithJavet("""
                const log = [];
                function sum(a) { let s = 0; for (let i = 0; i < a.length; i++) s += a[i]; return s; }
                const numbers = Array.from({ length: 3000 }, (_, i) => i), holes = numbers.slice();
                delete holes[1700];
                log.push(sum(numbers), sum(holes), sum(new Float64Array(2000).fill(1.5)), sum('1'.repeat(1000)).length);
                let reads = 0;
                log.push(sum({ get length() { reads++; return 2000; } }), reads);
                log.push(sum(new Proxy(numbers, {})), sum([]), sum({ length: '1500', 1: 5 }));
                log.join()
                """,
                """
                        function grow(a) { let n = 0; for (let i = 0; i < a.length; i++) { n++; if (a.length < 4000) a.push(i); } return n; }
                        function shrink(a) { let n = 0; for (let i = 0; i < a.length; i++) { n++; if (i % 3 === 0) a.pop(); } return n; }
                        [grow([1]), shrink(Array.from({ length: 5000 }, () => 1))].join()
                        """,
                """
                        const o = { n: 3000, inner: { step: 1 } };
                        function run(o) { let s = 0; for (let i = 0; i < o.n; i += o.inner.step) { s += o.n; } return s; }
                        const before = run(o);
                        o.inner = { step: 2, other: 1 };
                        const after = run(o);
                        o.inner = { get step() { return 3; } };
                        [before, after, run(o)].join()
                        """,
                """
                        let list = null;
                        for (let i = 0; i < 3000; i++) list = { v: i, next: list };
                        function total(node) { let s = 0; while (node) { s += node.v; node = node.next; } return s; }
                        function last(node) { while (node.next !== null) node = node.next; return node.v; }
                        [total(list), total(null), last(list)].join()
                        """);
    }

    @Test
    public void testNestedLoopEntersThePlanAgain() {
        // The inner loop has as many iterations as four batches, so it ends where a batch does.
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (n => {
                  let s = 0;
                  for (let k = 0; k < n; k++) for (let i = 0; i < 1024; i += 1) s = (s + i) | 0;
                  return s;
                })
                """);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(40)), 40 * 1023 * 512);
        NumericLoop inner = null;
        Bytecode code = loop.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (inner == null && code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                inner = loop.getTemplate().caches.sampleLoop(pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1), pc);
            }
        }
        assertThat(inner).isInstanceOf(NumericLoop.General.class);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame frame = frame(virtualMachine, loop, JSNumber.of(40));
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 100000;
            for (int batch = 0; batch < 4; batch++) {
                assertThat(inner.execute(frame, 0)).isEqualTo(INTERVAL);
            }
            // Nothing is left to run. The loop around this one polls with its next jump, which charges a whole
            // interval.
            assertThat(inner.execute(frame, 0)).isEqualTo(INTERVAL - 1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(100000);
            assertThat(Byte.toUnsignedInt(frame.unspentJumps)).isEqualTo(INTERVAL - 1);
            // The plan returns what the loop did not use. The loop around it also polls after one that is over at once,
            // because it may be worth a plan for both.
            assertThat(inner.execute(frame, 0)).isEqualTo(INTERVAL - 1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(100000 + INTERVAL - 1);
            assertThat(Byte.toUnsignedInt(frame.unspentJumps)).isEqualTo(INTERVAL - 1);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testShortFunctionsPayForTheirLoops() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context
                .eval("(n => { let i = 0; while (i < n) i++; return i; })");
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000));
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 5000;
            // The loop ends soon after its only poll, and no later one returns the rest of the interval.
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(INTERVAL + 40));
            assertThat(virtualMachine.interruptCounter).isLessThanOrEqualTo(5000 - INTERVAL);
            // The same goes for each activation of a generator.
            JSBytecodeFunction generator = (JSBytecodeFunction) context.eval("""
                    (function* (n) { for (;;) { let i = 0; while (i < n) i++; yield i; } })
                    """);
            JSObject steps = (JSObject) generator.call(context, JSUndefined.INSTANCE, JSNumber.of(INTERVAL + 40));
            JSFunction next = (JSFunction) steps.get("next");
            for (int k = 0; k < 4; k++) {
                next.call(context, steps);
            }
            virtualMachine.interruptCounter = 5000;
            next.call(context, steps);
            next.call(context, steps);
            assertThat(virtualMachine.interruptCounter).isLessThanOrEqualTo(5000 - 2 * INTERVAL);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testShortLoops() {
        assertStringWithJavet("""
                const log = [];
                (() => { let i = 0; try { for (;;) { i++; if (i > 3000) throw i; } } catch (e) { log.push(e); } })();
                (() => { for (let i = 0; i < 3000; i++); })();
                (() => { let i = 5000; while (i--); log.push(i); })();
                (() => { let i = 5000; while (--i); log.push(i); })();
                (() => { let x = 3000; for (; x;) x--; log.push(x); })();
                ((n) => { while (n > 0) n -= 1; log.push(n); })(3000);
                log.join()
                """);
    }

    private static StackFrame frame(VirtualMachine virtualMachine, JSBytecodeFunction loop, JSValue... args) {
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        for (int i = args.length; i < frame.locals.length; i++) {
            frame.locals[i] = JSNumber.of(0);
        }
        return frame;
    }

    private static GeneralValueLoop plan(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                return function.getTemplate().caches.sampleLoop(header, pc) instanceof NumericLoop.General general
                        ? general.values
                        : null;
            }
        }
        throw new AssertionError("No loop");
    }
}
