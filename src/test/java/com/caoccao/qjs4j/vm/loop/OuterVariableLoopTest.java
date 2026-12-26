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
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loops that assign captures and globals, which a register plan loads and stores once per batch. */
public class OuterVariableLoopTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    private int charge(String source, int iterations) {
        // Too few iterations for a plan.
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        vm.interruptCounter = 100000;
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(iterations));
        int charge = 100000 - vm.interruptCounter;
        vm.interruptCounter = saved;
        return charge;
    }

    @Test
    public void testAssignmentForms() {
        assertStringWithJavet("""
                var total = 0, count = 0, last, text = '';
                let sum = 0, down = 0;
                function run(n) {
                  total = count = sum = down = 0;
                  for (let i = 0; i < n; i++) {
                    total = (total + i) | 0;
                    sum += i * 2;
                    count++;
                    --down;
                    const old = count++;
                    last = text = 'v' === old ? 'a' : 'b';
                    down -= old - ++count;
                  }
                  return [total, sum, count, down, last, text].join();
                }
                [run(0), run(1), run(300), run(5000)].join('|')
                """, """
                const run = ((total, count, last) => (n) => {
                  total = count = 0;
                  for (let i = 0; i < n; i++) {
                    total = (total + i) | 0;
                    count++;
                    const old = count--;
                    ++count;
                    last = total = total + old;
                  }
                  return [total, count, last].join();
                })();
                [run(0), run(1), run(300), run(5000)].join('|')
                """, """
                var a = 1, b = 2;
                let c = 'c', d = 'd';
                function run(n) {
                  for (let i = 0; i < n; i++) {
                    const t = a;
                    a = b;
                    b = t;
                    const u = c;
                    c = d;
                    d = u;
                  }
                  return [a, b, c, d].join();
                }
                [run(1), run(5000), run(5001)].join('|')
                """, """
                var last;
                for (let i = 0; i < 5000; i++) { var doubled = i * 2; last = doubled; }
                [last, doubled].join()
                """, """
                var total = '';
                function run(n) {
                  for (let i = 0; i < n; i++) total += i & 1;
                  return total.length;
                }
                [run(3000), (total = 0, run(3000)), total].join()
                """);
    }

    @Test
    public void testAssignmentsThatRestoreTheValue() {
        // The variable ends each iteration with the value it had, but the assignments in between still have to fail.
        assertStringWithJavet("""
                Object.defineProperty(globalThis, 'G', { value: 1, writable: false });
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const old = G; G = i; s += G; G = old; }
                  return s;
                }
                try { String(run(5000)); } catch (e) { e.name; }
                """, """
                const LIMIT = 10;
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i > 4000) LIMIT = LIMIT; s++; }
                  return s;
                }
                try { run(5000); } catch (e) { e.message; }
                """, """
                Object.defineProperty(globalThis, 'H', { value: 1, writable: false });
                function run(n) {
                  'use strict';
                  let i = 0;
                  while (i < n) { i += 1; if (i > 4000) H = H; }
                  return i;
                }
                try { run(5000); } catch (e) { e.name; }
                """);
    }

    @Test
    public void testAssignmentsWherePathsMeet() {
        // A string makes the variable doubtful, so each path tests it for itself. The assignment behind the condition
        // does not test it on behalf of the other path.
        assertStringWithJavet("""
                var G = 0;
                const a = [1, 2, 3, 'x'];
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i % 100 === 99) { s += G & 7; G = 1; }
                    G = a[i & 3];
                  }
                  return s;
                }
                const first = run(20000);
                Object.defineProperty(globalThis, 'G', { writable: false });
                let second;
                try { second = run(5000); } catch (e) { second = e.name; }
                [first, second, G].join()
                """, """
                const a = [1, 2, 3, 'x'];
                function make(early) {
                  const run = (n) => {
                    let s = 0;
                    for (let i = 0; i < n; i++) {
                      if (i % 100 === 99) { s += c & 7; c = 1; }
                      c = a[i & 3];
                    }
                    return s;
                  };
                  let result;
                  try { result = early ? run(5000) : 'late'; } catch (e) { result = e.name; }
                  let c = 0;
                  return [result, run(20000), c].join();
                }
                [make(false), make(false), make(true), make(true)].join('|')
                """);
    }

    @Test
    public void testConditionalAssignments() {
        assertStringWithJavet("""
                var max = -Infinity, index = -1, name = null;
                let seen = 0;
                const values = [3, 9, 2, 9.5, 4, -1, 7, 8];
                function run(n) {
                  for (let i = 0; i < n; i++) {
                    const v = values[i & 7] + (i >> 9);
                    if (v > max) { max = v; index = i; name = 'n'; } else if (v < 0) seen++;
                    if (name === null) continue;
                    if (i === 4000) break;
                  }
                  return [max, index, name, seen].join();
                }
                [run(10), run(5000)].join('|')
                """, """
                var flag = 'none';
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try { if (i % 700 === 699) flag = i; s += flag === 'none' ? 1 : 2; } finally { flag = flag; }
                  }
                  return [s, flag].join();
                }
                run(5000)
                """);
    }

    @Test
    public void testGlobalsAndPropertiesOfTheSameName() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                var total = 0;
                ((rows, n) => { for (let i = 0; i < n; i++) total += rows[i & 1].total; })
                """);
        JSValue rows = context.eval("[{ total: 1 }, { total: 2 }]");
        loop.call(context, JSUndefined.INSTANCE, rows, JSNumber.of(5000));
        assertNumberValue(context.eval("total"), 7500);
        ValueLoop plan = plan(loop);
        VirtualMachine vm = context.getVirtualMachine();
        assertThat(plan.execute(frame(vm, loop, rows, JSNumber.of(300)), 0)).isEqualTo(INTERVAL);
        assertNumberValue(context.eval("total"), 7500 + 384);
        // The global object is one of the rows. Its property is the variable, whose value only the register has.
        JSValue mixed = context.eval("total = 1; [{ total: 2 }, globalThis]");
        assertThat(plan.execute(frame(vm, loop, mixed, JSNumber.of(300)), 0)).isOne();
        assertNumberValue(context.eval("total"), 3);
        // An object inherits from the global object. The plan can only find the property after the read cache has.
        JSValue heirs = context.eval("total = 0; const heir = Object.create(globalThis); [heir, { total: 1 }]");
        loop.call(context, JSUndefined.INSTANCE, heirs, JSNumber.of(12));
        assertNumberValue(context.eval("total"), 63);
        plan.skip = 0;
        assertThat(plan.execute(frame(vm, loop, heirs, JSNumber.of(300)), 0)).isZero();
        loop.call(context, JSUndefined.INSTANCE, rows, JSNumber.of(5000));
        assertNumberValue(context.eval("total"), 63 + 7500);
    }

    @Test
    public void testGlobalsSeenAsProperties() {
        assertStringWithJavet("""
                var total = 0;
                const self = globalThis, heir = Object.create(globalThis), keys = ['total', 'other'];
                var other = 5;
                function run(n) {
                  let named = 0, computed = 0, inherited = 0;
                  total = 0;
                  for (let i = 0; i < n; i++) {
                    total = total + 1;
                    named += self.total;
                  }
                  for (let i = 0; i < n; i++) {
                    total = total + 1;
                    computed += self[keys[i & 1]];
                  }
                  for (let i = 0; i < n; i++) {
                    total = total + 1;
                    inherited += heir.total + self.other;
                  }
                  let other = 0, rows = [{ total: 1 }, { total: 2 }, self, heir];
                  for (let i = 0; i < n; i++) {
                    total = total + 1;
                    other += rows[i < n - 9 ? i & 1 : i & 3].total;
                  }
                  return [total, named, computed, inherited, other].join();
                }
                run(5000)
                """, """
                var total = 0;
                const table = { a: 1, b: 2 }, keys = ['a', 'b'];
                function run(n) {
                  for (let i = 0; i < n; i++) total += table[keys[i & 1]];
                  return total;
                }
                String(run(5000))
                """, """
                String.prototype.unit = 3;
                var unit = 0;
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { unit = unit + 1; s += 'x'.unit; }
                  delete String.prototype.unit;
                  return [unit, s].join();
                }
                run(5000)
                """);
    }

    @Test
    public void testGlobalsThatChange() {
        // A getter, a deletion, a lock and a new lexical binding each end the use of the old property.
        assertStringWithJavet("""
                var g = 0;
                const log = [];
                function add(n) { for (let i = 0; i < n; i++) g = g + 1; }
                add(5000);
                log.push(g);
                let stored = 0, writes = 0;
                Object.defineProperty(globalThis, 'h', { configurable: true, writable: true, value: 1 });
                function addH(n) { for (let i = 0; i < n; i++) h = h + 1; }
                addH(5000);
                log.push(h);
                Object.defineProperty(globalThis, 'h', {
                  configurable: true, get() { return stored; }, set(v) { stored = v; writes++; }
                });
                addH(5000);
                log.push(h, writes);
                delete globalThis.h;
                try { addH(10); } catch (e) { log.push(e.message); }
                h = 1;
                addH(5000);
                log.push(h);
                Object.defineProperty(globalThis, 'h', { writable: false });
                addH(5000);
                log.push(h);
                log.join()
                """, """
                const FIXED = 1;
                const log = [];
                function run(n, change) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i === change) FIXED = i; s += FIXED; }
                  return s;
                }
                log.push(run(20000, -1));
                try { run(20000, 15000); } catch (e) { log.push(e.message); }
                function create(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i === n - 5) created = i; s++; }
                  return [s, typeof created === 'undefined' ? 'none' : created].join();
                }
                log.push(create(20000), create(20005));
                log.join('|')
                """,
                """
                        const log = [];
                        function early(n) { for (let i = 0; i < n; i++) { if (i >= 0) late = i; } }
                        try { early(5000); } catch (e) { log.push(e.message); }
                        let late = 0;
                        early(5000);
                        log.push(late);
                        (() => { 'use strict'; try { for (let i = 0; i < 5000; i++) nowhere = i; } catch (e) { log.push(e.message); } })();
                        log.join('|')
                        """);
    }

    @Test
    public void testHandlerCost() {
        for (String source : new String[]{"""
                var g = 0;
                (n => { for (let i = 0; i < n; i++) { g = (g + i) | 0; } })
                """, """
                var g = 0;
                (n => { for (let i = 0; i < n; i++) { g += i; g++; } })
                """, """
                var g = 0;
                (n => { let s = 0; for (let i = 0; i < n; i++) { s = g = s + 1; const t = g--; s += t; } })
                """, """
                ((c, d) => n => { let s = 0; for (let i = 0; i < n; i++) { c++; d = c; s = ++d; } })(1, 2)
                """}) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000));
            int perInterval = charge(source, INTERVAL + 44) - charge(source, 44);
            assertThat(plan(loop).handlerCost * INTERVAL + INTERVAL).as(source).isEqualTo(perInterval);
        }
    }

    @Test
    public void testInterruptsPublishWholeIterations() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                var total = 0, text = 'abc';
                let seen = 0;
                (n => { for (let i = 0; i < n; i++) { total += text.charCodeAt(1); seen = total + i; } })
                """);
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000));
        ValueLoop plan = plan(loop);
        VirtualMachine vm = context.getVirtualMachine();
        StackFrame frame = frame(vm, loop, JSNumber.of(300));
        int saved = vm.interruptCounter;
        try {
            context.eval("total = 0; seen = 0;");
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            assertNumberValue(context.eval("total"), 98 * INTERVAL);
            assertNumberValue(context.eval("seen"), 98 * INTERVAL + INTERVAL - 1);
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            // The iteration that was stopped has stored nothing.
            assertNumberValue(context.eval("total"), 98 * INTERVAL);
            assertNumberValue(context.eval("seen"), 98 * INTERVAL + INTERVAL - 1);
            // A string where the plan has a number leaves the variables alone as well.
            context.eval("total = 'x'; seen = 1;");
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(context.eval("total + seen").toString()).isEqualTo("x1");
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testPlansStoreOncePerBatch() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context
                .eval("""
                        var g = 0;
                        let l = 0;
                        (c => n => { for (let i = 0; i < n; i++) { g = (g + i) | 0; l++; c = c + 2; } return [g, l, c].join(); })(0)
                        """);
        assertThat(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000)).toString())
                .isEqualTo("12497500,5000,10000");
        ValueLoop plan = plan(loop);
        assertThat(plan.getClass()).isSameAs(ValueLoop.class);
        assertThat(plan.outputs).extracting(output -> output.variable.source())
                .containsExactlyInAnyOrder(ValueLoop.Source.GLOBAL, ValueLoop.Source.GLOBAL, ValueLoop.Source.CAPTURE);
        assertThat(plan.outputs).allMatch(output -> output.number);
        StackFrame frame = frame(context.getVirtualMachine(), loop, JSNumber.of(300));
        context.eval("g = 0; l = 0;");
        assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
        assertNumberValue(context.eval("g"), INTERVAL * (INTERVAL - 1) / 2);
        assertNumberValue(context.eval("l"), INTERVAL);
    }

    @Test
    public void testRareAssignmentKeepsThePlan() {
        // The variable that an iteration would have to create or change does not stop the iterations that leave it.
        for (String source : new String[]{"""
                const FIXED = 1;
                (n => { let s = 0; for (let i = 0; i < n; i++) { if (i < 0) FIXED = i; s = s + 1; } return s; })
                """, """
                (n => { let s = 0; for (let i = 0; i < n; i++) { if (i < 0) nowhere = i; s = s + 1; } return s; })
                """, """
                (n => {
                  let s = 0;
                  const set = (m) => { for (let i = 0; i < m; i++) { if (i < 0) late = i; s = s + 1; } return s; };
                  set(n);
                  let late;
                  return s;
                })
                """}) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000)), 20000);
            JSBytecodeFunction inner = loop;
            for (JSValue constant : loop.getBytecode().getConstants()) {
                inner = constant instanceof JSBytecodeFunction function ? function : inner;
            }
            if (inner == loop) {
                StackFrame frame = frame(context.getVirtualMachine(), loop, JSNumber.of(300));
                assertThat(plan(loop).execute(frame, 0)).as(source).isEqualTo(INTERVAL);
            } else {
                assertThat(plan(inner).outputs).as(source).hasSize(1);
            }
        }
    }

    @Test
    public void testRealmsShareThePlan() {
        JSBytecodeFunction outer = (JSBytecodeFunction) context.eval("""
                var counter = 0, step = 1;
                (() => n => { for (let i = 0; i < n; i++) if (i >= 0) counter = counter + step; return counter; })
                """);
        try (JSContext other = context.getRuntime().createContext()) {
            other.eval("var counter = 0, step = 10;");
            JSBytecodeFunction foreign = new JSBytecodeFunction(other, outer.getBytecode(), "", 0, JSValue.NO_ARGS,
                    null, false, false, false, false, false, "");
            JSBytecodeFunction own = (JSBytecodeFunction) outer.call(context, JSUndefined.INSTANCE);
            JSBytecodeFunction shared = (JSBytecodeFunction) foreign.call(other, JSUndefined.INSTANCE);
            assertThat(shared.getTemplate()).isSameAs(own.getTemplate());
            for (int k = 1; k <= 3; k++) {
                assertNumberValue(own.call(context, JSUndefined.INSTANCE, JSNumber.of(20000)), 20000 * k);
                assertNumberValue(shared.call(other, JSUndefined.INSTANCE, JSNumber.of(20000)), 200000 * k);
            }
            // The realm that cannot use the plan has not spoiled it for the one that can.
            own.call(context, JSUndefined.INSTANCE, JSNumber.of(20000));
            assertThat(plan(own).outputs).hasSize(1);
        }
    }

    @Test
    public void testReferencesTakeTwoStackSlots() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                var g = 0, h = 0;
                (n => { for (let i = 0; i < n; i++) { g = g + i * 2; h = g = h + 1; } })
                """);
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000));
        // Two references, then two operands.
        assertThat(plan(loop).stackSpace).isEqualTo(6);
        StackFrame frame = frame(context.getVirtualMachine(), loop, JSNumber.of(300));
        assertThat(plan(loop).execute(frame, frame.stack().length - 5)).isZero();
        assertThat(plan(loop).execute(frame, frame.stack().length - 6)).isEqualTo(INTERVAL);
    }

    @Test
    public void testScriptsThatRunWhileALoopWaits() {
        assertStringWithJavet("""
                var total = 0;
                const log = [];
                function note() { log.push(total); total += 1000; }
                function run(n) {
                  for (let i = 0; i < n; i++) {
                    total++;
                    if (i % 1500 === 1499) note();
                  }
                  return total;
                }
                [run(5000), ...log].join()
                """,
                """
                        const make = () => {
                          let c = 0;
                          return [(n) => { for (let i = 0; i < n; i++) { c++; if (i === 2000) other(); } return c; }, () => c, () => { c = -5000; }];
                        };
                        const [run, read, other] = make(), [run2, read2] = make();
                        [run(3000), read(), run2(3000), read2()].join()
                        """,
                """
                        var steps = 0;
                        function* produce(n) { for (let i = 0; i < n; i++) { steps++; if (i % 1000 === 999) yield steps; } }
                        [...produce(5000), steps].join()
                        """);
    }

    private static StackFrame frame(VirtualMachine vm, JSBytecodeFunction loop, JSValue... args) {
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(vm, null, 0, 0, false);
        for (int i = args.length; i < frame.locals.length; i++) {
            frame.locals[i] = JSNumber.of(0);
        }
        return frame;
    }

    private static ValueLoop plan(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                return function.getTemplate().caches.getCallLoop(header, pc).values;
            }
        }
        throw new AssertionError("No loop");
    }
}
