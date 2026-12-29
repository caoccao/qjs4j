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
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Loops that update the properties of objects, public and private ones. Compared with V8. */
public class FieldLoopTest extends BaseJavetTest {
    private void assertStays(ValueLoop plan, StackFrame frame, JSObject object) {
        JSFunction value = (JSFunction) object.get("value");
        JSValue before = value.call(context, object);
        JSValue[] locals = frame.locals.clone();
        plan.skip = 0;
        assertThat(plan.execute(frame, 0)).isZero();
        assertThat(value.call(context, object)).isSameAs(before);
        assertThat(frame.locals).containsExactly(locals);
    }

    /** Run a counted loop, which is the first one in a function, and return its plan. */
    private ValueLoop plan(String source, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(5000);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval(arguments[i]);
        }
        function.call(context, JSUndefined.INSTANCE, values);
        ValueLoop plan = LoopPlans.find(function);
        assertThat(plan).as(source).isNotNull();
        assertThat(plan.skip).as(source).isZero();
        return plan;
    }

    @Test
    public void testAliases() {
        assertStringWithJavet("""
                const o = { x: 0, y: 0 }, p = o;
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  o.x += i & 3;
                  s = (s + p.x) | 0;
                  p.x ^= 5;
                }
                [s, o.x].join()
                """, """
                const o = { x: 0 }, list = [o, { x: 1 }, { x: 2 }, { x: 3 }];
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  o.x += 1;
                  s = (s + list[i & 3].x) | 0;
                }
                [s, o.x].join()
                """, """
                const o = { x: 0 }, list = [{ x: 1 }, { x: 2 }, { x: 3 }, { x: 4 }];
                for (let i = 0; i < 2000; i++) {
                  if (i === 1000) list[2] = o;
                  o.x += 1;
                  list[i & 3].x = -i;
                }
                [o.x, JSON.stringify(list)].join()
                """, """
                const update = (o, p, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    o.x += 1;
                    s = (s + p.x) | 0;
                  }
                  return s;
                };
                const o = { x: 0 }, p = { x: 5 };
                [update(o, p, 2000), update(o, o, 2000), update(p, o, 2000), update(p, p, 2000), o.x, p.x].join()
                """, """
                const update = (o, p, n) => {
                  for (let i = 0; i < n; i++) {
                    o.x += 1;
                    p.x += 2;
                  }
                };
                const o = { x: 0 }, p = { x: 5 };
                update(o, p, 2000);
                update(o, o, 2000);
                [o.x, p.x].join()
                """, """
                const update = (o, list, n) => {
                  for (let i = 0; i < n; i++) {
                    o.x += 1;
                    list[i & 3].x = -i;
                  }
                };
                const o = { x: 0 }, list = [{ x: 1 }, { x: 2 }, { x: 3 }, { x: 4 }];
                update(o, list, 2000);
                list[2] = o;
                update(o, list, 2001);
                [o.x, JSON.stringify(list)].join()
                """, """
                // Which object the loop reads, and under which name, changes only once in a while.
                const o = { x: 0 }, list = [7];
                const holders = Array.from({ length: 1024 }, (_, i) => (i === 900 ? o : list));
                const names = Array.from({ length: 1024 }, (_, i) => (i === 900 ? 'x' : 0));
                let s = 0;
                for (let i = 0; i < 5000; i++) {
                  o.x += 1;
                  s = (s + holders[i & 1023][names[i & 1023]]) | 0;
                }
                [s, o.x].join()
                """, """
                const parent = { x: 0 }, child = Object.create(parent);
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  parent.x += 1;
                  s = (s + child.x) | 0;
                }
                [s, parent.x, Object.keys(child).length].join()
                """, """
                const o = { x: 0, y: 1 }, names = ['x', 'y'], other = { x: 7, y: 8 };
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  o.x += 1;
                  s = (s + o[names[i & 1]] + other[names[i & 1]]) | 0;
                }
                [s, o.x].join()
                """, """
                const o = { x: 0, y: 1 }, other = { x: 7 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  o.x += 1;
                  kept[i & 3] = [{ ...o }, Object.values(o), { ...other }, Object.keys(o)];
                }
                JSON.stringify([kept, o])
                """);
    }

    @Test
    public void testBatches() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((o, n, s) => {
                  for (let i = 0; i < n; i++) s = (s + o.step()) | 0;
                  return s;
                })
                """);
        JSObject object = (JSObject) context.eval("""
                new (class {
                  #x = 0;
                  step() { return ++this.#x; }
                  reset(x) { this.#x = x; }
                  value() { return this.#x; }
                })()
                """);
        JSFunction reset = (JSFunction) object.get("reset");
        JSFunction value = (JSFunction) object.get("value");
        JSValue step = object.get("step");
        JSValue[] arguments = {object, JSNumber.of(5000), JSNumber.of(0)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, arguments), 5000 * 5001 / 2);
        ValueLoop plan = LoopPlans.find(loop);
        reset.call(context, object, JSNumber.of(0));
        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, arguments, arguments.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[3] = JSNumber.of(0);
        int saved = virtualMachine.interruptCounter;
        int depth = context.getMaxCallDepth();
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        try {
            // The counter has to cover all iterations.
            virtualMachine.interruptCounter = interval * plan.handlerCost;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertNumberValue(value.call(context, object), interval);
            assertNumberValue(frame.locals[2], interval * (interval + 1) / 2);
            assertNumberValue(frame.locals[3], interval);
            virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
            // Nothing changes as long as the calls could not take place, or run another function.
            context.setMaxCallDepth(1);
            assertStays(plan, frame, object);
            context.setMaxCallDepth(depth);
            object.getPrototype().set("step",
                    context.eval("(class { #x; step() { return ++this.#x; } }).prototype.step"));
            assertStays(plan, frame, object);
            object.getPrototype().set("step", step);
            JSObject coercible = (JSObject) context.eval("({ calls: 0, valueOf() { return ++this.calls; } })");
            reset.call(context, object, coercible);
            assertStays(plan, frame, object);
            assertNumberValue(coercible.get("calls"), 0);
            reset.call(context, object, JSNumber.of(0.5));
            plan.skip = 0;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertNumberValue(value.call(context, object), interval + 0.5);
        } finally {
            context.setMaxCallDepth(depth);
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testChangesOfTheObject() {
        assertStringWithJavet("""
                const log = [];
                const run = (o) => {
                  for (let i = 0; i < 600; i++) o.x += 1;
                  return o.x;
                };
                const counter = { x: 0 };
                log.push(run(counter), run(counter));
                counter.added = 1;
                log.push(run(counter));
                Object.freeze(counter);
                log.push(run(counter));
                let calls = 0;
                log.push(run({ get x() { return ++calls; }, set x(value) { calls += value; } }), calls);
                log.push(run(Object.create({ x: 5 })), run({ x: 'a' }).length, run({ x: 1n === 1n ? 0.5 : 0 }));
                log.push(run({ x: null }), run({ x: undefined }), run({}), run([]), run(7), run(counter));
                log.join()
                """,
                """
                        const o = { x: 0, y: 0 }, log = [];
                        for (let i = 0; i < 4000; i++) {
                          if (i === 1000) o.x = 'text';
                          if (i === 1001) o.x = 0;
                          if (i === 1500) Object.defineProperty(o, 'x', { get() { return 7; }, set(value) { log.push(value); }, configurable: true });
                          if (i === 1504) Object.defineProperty(o, 'x', { value: 1, writable: true });
                          if (i === 2000) delete o.y;
                          if (i === 2500) o.y = 0.5;
                          if (i === 3000) Object.freeze(o);
                          o.x = o.x + 1;
                          o.y += 1;
                        }
                        [o.x, o.y, log].join()
                        """,
                """
                        let o = { x: 0 };
                        const first = o;
                        for (let i = 0; i < 2000; i++) {
                          o.x += 1;
                          if (i === 1200) o = { x: 100 };
                        }
                        [first.x, o.x].join()
                        """, """
                        'use strict';
                        const o = Object.defineProperty({ y: 0 }, 'x', { value: 1, writable: false });
                        let errors = 0;
                        for (let i = 0; i < 1000; i++) {
                          o.y++;
                          try { o.x = i; } catch (error) { errors++; }
                        }
                        [o.x, o.y, errors].join()
                        """);
    }

    @Test
    public void testExits() {
        assertStringWithJavet("""
                const find = (o, limit) => {
                  for (let i = 0; i < 5000; i++) {
                    o.x += 2;
                    if (o.x > limit) return i;
                    o.y = i;
                  }
                };
                const o = { x: 0, y: 0 };
                [find(o, 3000), o.x, o.y, find(o, 3001), o.x, o.y].join()
                """, """
                const o = { x: 0, y: 0 };
                let caught;
                try {
                  for (let i = 0; i < 5000; i++) {
                    o.x = i;
                    if (i === 3000) null.missing;
                    o.y = i;
                  }
                } catch (error) {
                  caught = error.constructor.name;
                }
                [o.x, o.y, caught].join()
                """, """
                const o = { n: 0 };
                outer: for (let i = 0; i < 100; i++) {
                  for (let j = 0; j < 100; j++) {
                    o.n++;
                    if (j === i) continue outer;
                  }
                }
                String(o.n)
                """);
    }

    @Test
    public void testGlobalObject() {
        assertStringWithJavet("""
                var x = 0;
                const o = globalThis;
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  o.x += 1;
                  s = (s + x) | 0;
                }
                [s, x].join()
                """, """
                var x = 0;
                const update = (o) => {
                  for (let i = 0; i < 2000; i++) {
                    o.x += 1;
                    x += 1;
                  }
                };
                const o = { x: 0 };
                update(o);
                update(globalThis);
                [x, o.x].join()
                """);
    }

    @Test
    public void testInterrupt() throws InterruptedException {
        context.eval("var o = { x: 0 }; function run(n) { for (let i = 0; i < n; i++) o.x += 1; }");
        context.eval("run(10000)");
        assertHostInterrupt(context, "run(Infinity)");
        context.getRuntime().clearInterrupt();
        // All completed iterations count, and the object can go on from there.
        double before = ((JSNumber) context.eval("o.x")).value();
        assertThat(before).isGreaterThanOrEqualTo(10000);
        context.eval("run(10000)");
        assertThat(((JSNumber) context.eval("o.x")).value()).isEqualTo(before + 10000);
    }

    @Test
    public void testMethods() {
        assertStringWithJavet("""
                const o = { x: 1, f() { return this.x; } }, other = { f() { return -this.x; } };
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s + o.f()) | 0;
                  o.f = i & 1 ? other.f : function () { return this.x * 2; };
                  o.x += 1;
                }
                [s, o.x].join()
                """, """
                const o = { a() { return 1; }, b() { return 2; }, m() { return 3; } };
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s * 3 + o.m()) | 0;
                  o.m = i & 1 ? o.a : o.b;
                  s = (s * 3 + o.m()) | 0;
                }
                String(s)
                """,
                """
                        const stats = { count: 0, sum: 0, max: -1, add(v) { this.count++; this.sum += v; if (v > this.max) this.max = v; } };
                        for (const v of Array.from({ length: 2000 }, (_, i) => i * 7 % 1000)) stats.add(v);
                        [1, 2, 3].forEach((v) => stats.add(v));
                        Array.from({ length: 1000 }, (_, i) => i / 2).forEach((v) => stats.add(v));
                        JSON.stringify(stats)
                        """,
                """
                        class Account {
                          static opened = 0;
                          balance = 0;
                          deposit(v) { this.balance += v; Account.opened++; return this; }
                        }
                        const account = new Account();
                        for (let i = 0; i < 2000; i++) account.deposit(i & 7).deposit(1);
                        [account.balance, Account.opened].join()
                        """);
    }

    @Test
    public void testOptionalObject() {
        // The loop has a plan from a call with an object when it runs without one.
        assertStringWithJavet(
                """
                        const sum = (list, stats) => {
                          let s = 0;
                          for (const item of list) {
                            if (stats) stats.count++;
                            s += item.count;
                          }
                          return s;
                        };
                        const list = Array.from({ length: 1000 }, (_, i) => ({ count: i }));
                        const stats = { count: 0 }, log = [];
                        for (const object of [stats, stats, null, undefined, 0, 7, '', 'text', 7n, Symbol.iterator, stats, list[5]]) {
                          log.push(sum(list, object));
                        }
                        log.push(stats.count, list[5].count, 7..count);
                        log.join()
                        """,
                """
                        const write = (o, p, n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (o && i % 2 === 0) o.x = i;
                            s += p.x;
                          }
                          return s;
                        };
                        const o = { x: 1 }, p = { x: 2 }, log = [];
                        log.push(write(o, p, 2000), write(null, p, 2000), write(7, p, 2000), write(undefined, p, 2000));
                        log.push(write('', p, 2000), write(p, p, 2000), o.x, p.x, 7..x);
                        log.join()
                        """, """
                        class Statistics {
                          #count = 0;
                          add() { this.#count++; }
                          get count() { return this.#count; }
                          static collect(list, first, second) {
                            let s = 0;
                            for (const item of list) {
                              if (first) first.#count += item;
                              if (second) second.#count += 1;
                              s += item;
                            }
                            return s;
                          }
                        }
                        const list = Array.from({ length: 1000 }, (_, i) => i);
                        const a = new Statistics(), b = new Statistics(), log = [];
                        for (const [first, second] of [[a, b], [a, b], [null, b], [a], [], [b, b], [undefined, a]]) {
                          log.push(Statistics.collect(list, first, second));
                        }
                        log.push(a.count, b.count);
                        log.join()
                        """);
    }

    @Test
    public void testPlans() {
        // A field of an object that stays the same takes no store in the loop.
        for (String source : new String[]{"""
                function (n, o) {
                  for (let i = 0; i < n; i++) o.x += i;
                }
                """, """
                function (n, o) {
                  for (let i = 0; i < n; i++) { o.x = (o.x + o.y) | 0; o.y ^= i; }
                }
                """, """
                function (n, o, counter) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + counter.increment()) | 0;
                  return s;
                }
                """}) {
            ValueLoop plan = plan(source, "({ x: 1, y: 2 })",
                    "new (class { #count = 0; increment() { return ++this.#count; } })()");
            assertThat(plan).as(source).isNotInstanceOf(GeneralValueLoop.class);
            assertThat(Arrays.stream(plan.inputs).map(input -> input.variable().source())).as(source)
                    .contains(ValueLoop.Source.PROPERTY);
        }
        // Other objects get their values at the end of each iteration.
        for (String source : new String[]{"""
                function (n, list) {
                  for (let i = 0; i < n; i++) { list[i & 1].x = i; list[i & 1].y = -i; }
                }
                """, """
                function (n, list, counters) {
                  for (let i = 0; i < n; i++) counters[i & 1].increment();
                }
                """}) {
            ValueLoop plan = plan(source, "[{ x: 1, y: 1 }, { x: 2, y: 2 }]", """
                    (() => {
                      class Counter { #count = 0; increment() { return ++this.#count; } }
                      return [new Counter(), new Counter()];
                    })()
                    """);
            assertThat(Arrays.stream(plan.steps).map(ValueLoop.Step::opcode)).as(source)
                    .contains(GeneralValueLoop.PUT_VALUE);
        }
    }

    @Test
    public void testPrivateFields() {
        assertStringWithJavet("""
                class Counter {
                  #count = 0;
                  #step = 1;
                  total = 0;
                  next() { this.#count += this.#step; return this.#count; }
                  turn(v) { const old = this.#step; this.#step = v; this.total += this.#count; return old; }
                  take(other) { this.#count += other.#count & 3; other.#step = 2; return other.#step; }
                  get value() { return [this.#count, this.#step, this.total].join('/'); }
                }
                const a = new Counter(), b = new Counter(), c = a, list = [a, b, new Counter(), a];
                let s = 0;
                for (let i = 0; i < 2000; i++) s = (s + a.next()) | 0;
                for (let i = 0; i < 2000; i++) s = (s + a.next() + b.turn(i & 3) + c.next()) | 0;
                for (let i = 0; i < 2000; i++) s = (s + list[i & 3].next() + a.turn(1)) | 0;
                for (let i = 0; i < 2000; i++) s = (s + a.take(b) + b.take(list[i & 3])) | 0;
                [s, ...list.map((counter) => counter.value)].join()
                """,
                """
                        // The field has another place in the objects of each subclass.
                        class Base { constructor(names) { for (const name of names) this[name] = name; } }
                        class Tally extends Base { #n = 0; add() { return ++this.#n; } }
                        const list = [new Tally(''), new Tally('a'), new Tally('ab'), new Tally('abc'), new Tally('abcd'), new Tally('b')];
                        let s = 0;
                        for (let i = 0; i < 6000; i++) s = (s * 3 + list[i % 6].add()) | 0;
                        [s, JSON.stringify(list)].join()
                        """,
                """
                        class Locked { #n = 0; pub = 0; add() { this.#n++; try { this.pub++; } catch { } return this.#n; } }
                        const locked = Object.freeze(new Locked()), open = new Locked();
                        let s = 0;
                        for (let i = 0; i < 2000; i++) s = (s + locked.add() + open.add()) | 0;
                        [s, locked.pub, open.pub].join()
                        """,
                """
                        class Secret {
                          #hidden = 1;
                          #double() { return this.#hidden * 2; }
                          get #level() { return this.#hidden & 7; }
                          set #level(v) { this.#hidden = v; }
                          step() { this.#hidden += 1; this.#level = this.#double() + this.#level; return this.#hidden; }
                          static read(o) { return #hidden in o ? o.#hidden : -1; }
                        }
                        const secret = new Secret();
                        let s = 0;
                        for (let i = 0; i < 40; i++) s = (s + (secret.step() | 0)) | 0;
                        [s, Secret.read(secret), Secret.read({})].join()
                        """);
        assertErrorWithJavet("""
                class A { #n = 0; static add(o) { o.#n += 1; return o.#n; } }
                const list = [new A(), new A()];
                for (let i = 0; i < 2000; i++) {
                  A.add(list[i & 1]);
                  if (i === 1500) list[1] = {};
                }
                """);
    }
}
