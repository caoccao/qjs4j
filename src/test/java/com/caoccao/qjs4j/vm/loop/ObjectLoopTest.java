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

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loops that create objects, change them and store into them. Compared with V8. */
public class ObjectLoopTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    private Integer[] operations(String source, String... arguments) {
        ValueLoop plan = plan(run(source, arguments));
        assertThat(plan).as(source).isNotNull();
        assertThat(plan.skip).as(source).isZero();
        return Arrays.stream(plan.steps).map(ValueLoop.Step::op).toArray(Integer[]::new);
    }

    /** Run a counted loop, which is the first one in a function, until it has a plan. */
    private JSBytecodeFunction run(String source, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(5000);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval(arguments[i]);
        }
        function.call(context, JSUndefined.INSTANCE, values);
        return function;
    }

    @Test
    public void testAliases() {
        assertStringWithJavet(
                """
                        const kept = [];
                        for (let i = 0; i < 2000; i++) {
                          const a = { i }, b = { l: [a] }, c = a;
                          a.b = b;
                          c.n = i * 2;
                          delete a.i;
                          kept[i & 3] = [a, b, c, a === c, a.b.l[0] === c];
                        }
                        kept.map(([a, b, c, ...same]) => [a === c, a.b === b, b.l[0] === a, Object.keys(a), a.n, same]).join(';')
                        """,
                """
                        const kept = [];
                        for (let i = 0; i < 2000; i++) {
                          const a = {}, l = [a, i];
                          a.l = l;
                          a.self = i & 1 ? a : null;
                          kept[i & 3] = l;
                        }
                        kept.map((l) => [l[0].l === l, l[0].self === l[0], l[1]]).join(';')
                        """, """
                        const kept = [];
                        for (let i = 0; i < 2000; i++) {
                          const o = { i };
                          kept[0] = o;
                          kept[1] = o;
                          o.i = -i;
                          kept[2] = [o, { o }];
                        }
                        [kept[0] === kept[1], kept[2][0] === kept[0], kept[2][1].o === kept[0], kept[0].i].join()
                        """, """
                        const o = { x: 0, y: 0 }, p = o, a = [1, 2, 3, 4], b = a;
                        let s = 0;
                        for (let i = 0; i < 2000; i++) {
                          o.x = i;
                          p.y += p.x;
                          a[i & 3] = i;
                          s = (s + b[i & 3] + b[(i + 1) & 3] + b.length) | 0;
                        }
                        [s, o.x, o.y, a].join()
                        """, """
                        const parent = { x: 0 }, child = Object.create(parent);
                        let s = 0;
                        for (let i = 0; i < 2000; i++) { parent.x = i; s += child.x; }
                        [s, Object.keys(child).length].join()
                        """);
    }

    @Test
    public void testCollections() {
        assertStringWithJavet("""
                const counts = new Map(), seen = new Set(), list = [];
                for (let i = 0; i < 2000; i++) {
                  counts.set(i % 7, (counts.get(i % 7) || 0) + 1);
                  seen.add('k' + (i % 11));
                  list.push(i * 2);
                }
                [[...counts], [...seen], list.length, list[1999]].join(';')
                """, """
                // A read after a store has to find it.
                const counts = new Map(), seen = new Set(), list = [];
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  counts.set(i & 7, i);
                  s += counts.get(i & 7) + (seen.add(i & 15).has(i & 15) ? 1 : 0);
                  s += list.push(i) + list.length;
                }
                [s, counts.size, seen.size, list.length].join()
                """, """
                const m = new Map();
                for (let i = 0; i < 1000; i++) m.set(i & 3, i).set('k', -i);
                [...m].join(';')
                """, """
                // The first kinds of elements, an append, a hole and an index that is none.
                const a = [], b = new Array(8), c = [1, 2, 3];
                for (let i = 0; i < 1500; i++) {
                  a[a.length] = i;
                  b[i & 7] = i;
                  c[i % 3] = i % 500 === 499 ? 'x' : i;
                  if (i > 1490) c[-1] = c[1.5] = i;
                }
                [a.length, a[1499], b, c, c[-1], c[1.5], Object.keys(c)].join(';')
                """, """
                const list = [];
                for (let i = 0; i < 1000; i++) { list.push(i); if (list.length > 100) list.length = 0; }
                [list.length, list[10]].join()
                """, """
                class Log extends Array { push(v) { return super.push(v * 2); } }
                const log = new Log(), plain = [];
                for (const target of [plain, log, plain]) for (let i = 0; i < 900; i++) target.push(i);
                [log.length, log[899], plain.length, plain[899]].join()
                """);
    }

    @Test
    public void testConditions() {
        assertStringWithJavet("""
                const kept = [], count = { odd: 0, even: 0 };
                for (let i = 0; i < 2000; i++) {
                  const o = { i, kind: '' };
                  if (i & 1) { o.kind = 'odd'; count.odd++; } else { o.kind = 'even'; count.even++; }
                  kept[i & 7] = o;
                }
                JSON.stringify([kept, count])
                """, """
                const kept = [];
                for (let i = 0; i < 2000; i++) {
                  const o = { i };
                  if (i % 3 === 0) o.third = true;
                  if (i % 5 === 0) delete o.i;
                  kept[i & 15] = o;
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 0, y: 1, z: null };
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  o.x ||= i;
                  o.y &&= i;
                  o.z ??= i;
                  s = (s + o.x + o.y + o.z + (o.w ??= 2)) | 0;
                  if (i % 50 === 3) { o.x = 0; o.z = null; }
                }
                [s, JSON.stringify(o)].join()
                """, """
                const o = { x: 1, y: 2 }, a = [1, 2];
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s + (o.x = o.y = i) + (a[0] = a[1] = i) + (o.x += 2) + o.x++ + --o.y + a[0]++ + ++a[1]) | 0;
                  s = (s + (o.x + (o.x = i) * 2 + o.x)) | 0;
                  o.x += (o.x = 5);
                }
                [s, JSON.stringify([o, a])].join()
                """);
    }

    @Test
    public void testCreatedObjects() {
        assertStringWithJavet("""
                const kept = [];
                for (let i = 0; i < 2000; i++) {
                  const o = { a: i, b: 'b' + i, a2: [i, [i]], n: null };
                  delete o.a;
                  o.c = o.b;
                  o.a = undefined;
                  delete o.missing;
                  o.b = -0;
                  kept[i & 3] = o;
                }
                kept.map((o) => [Object.keys(o), Object.values(o), Object.is(o.b, -0), 'a' in o]).join(';')
                """,
                """
                        const kept = [];
                        for (let i = 0; i < 2000; i++) {
                          const o = {};
                          o.toString = null;
                          o.constructor = i;
                          o.x = o.hasOwnProperty === Object.prototype.hasOwnProperty;
                          o.y = o.nothing;
                          kept[i & 3] = o;
                        }
                        kept.map((o) => [Object.keys(o), o.constructor, o.x, o.y, Object.getPrototypeOf(o) === Object.prototype]).join(';')
                        """,
                """
                        const kept = [];
                        for (let i = 0; i < 2000; i++) {
                          const o = { b: 1 };
                          o[1] = i;
                          o['0'] = 2;
                          const p = {};
                          p.__proto__ = null;
                          p.a = i;
                          kept[i & 3] = [o, p];
                        }
                        kept.map(([o, p]) => [Object.keys(o), Object.getPrototypeOf(p) === null, p.a]).join(';')
                        """, """
                        const kept = [];
                        for (let i = 0; i < 2000; i++) {
                          kept[i & 3] = [[], {}, [i, i, i, i, i], [NaN, -0, 'x', i], [i > 5, null, undefined]];
                        }
                        kept.map((l) => l.map((e) => JSON.stringify(e) + e.length)).join(';')
                        """,
                """
                        const make = (x, y) => ({ x, y }), sum = ({ x, y, z = 1 }) => x + y + z, move = (p, x) => { p.x += x; return p; };
                        const kept = [];
                        let s = 0;
                        for (let i = 0; i < 2000; i++) {
                          const p = move(make(i, 2), 3);
                          s = (s + sum(p) + sum({ y: i, x: 1, z: 2 })) | 0;
                          p.z = s;
                          kept[i & 3] = p;
                        }
                        [s, JSON.stringify(kept)].join()
                        """);
    }

    @Test
    public void testFailedIterationChangesNothing() {
        assertStringWithJavet("""
                // Each iteration stores before the step that fails.
                const log = [], o = { n: 0, last: null };
                let missing = 0;
                for (let i = 0; i < 3000; i++) {
                  o.n++;
                  log.push(i);
                  if (i % 100 === 99) { try { null.x; } catch (e) { missing++; o.n++; } }
                  o.last = i % 100 === 50 ? String(Symbol(i)) : i;
                }
                [o.n, o.last, log.length, new Set(log).size, missing].join()
                """,
                """
                        const log = [];
                        const run = () => { for (let i = 0; i < 3000; i++) { log.push(i); if (i === 2500) throw new Error('at ' + i); log[0]++; } };
                        try { run(); } catch (e) { log.push(e.message); }
                        [log.length, log[0], log[log.length - 1], log[log.length - 2]].join()
                        """,
                """
                        'use strict';
                        const out = [];
                        const run = (o, a, n) => { let i = 0; try { for (; i < n; i++) { a[1] = i; o.x = i; } } catch (e) { return e.name + i; } return i; };
                        const targets = [{ x: 1 }, Object.freeze({ x: 1 }), { set x(v) { out.push(v); } }, Object.defineProperty({}, 'x', { value: 1 }), Object.seal({ x: 1 }), new Proxy({ x: 1 }, {})];
                        for (const o of targets) for (const a of [[1, 2], Object.freeze([1, 2]), Object.seal([1, 2]), [1]]) out.push(run(o, a, 700), o.x, a);
                        out.length + ':' + out.slice(-40).join()
                        """,
                """
                        const a = [];
                        for (let i = 0; i < 3000; i++) { a.push(i); if (i === 1700) break; }
                        let k = 0;
                        while (true) { a[k] = -1; if (++k === 900) break; }
                        [a.length, a[899], a[900]].join()
                        """);
    }

    @Test
    public void testGlobalObject() {
        assertStringWithJavet("""
                var shared = 0;
                let s = 0;
                const self = globalThis;
                for (let i = 0; i < 6000; i++) { self.shared = i; s += shared; }
                for (let i = 0; i < 6000; i++) { shared = i; s += self.shared; self.shared++; }
                [s, shared].join()
                """,
                """
                        var shared = 0;
                        const run = (o, n) => { let s = 0; for (let i = 0; i < n; i++) { o.shared = i; s += shared; } return s; };
                        [run({ shared: 1 }, 6000), run(globalThis, 6000), run({ shared: 1 }, 6000), shared].join()
                        """);
    }

    @Test
    public void testInterrupts() {
        JSBytecodeFunction loop = run("(n, a, o) => { for (let i = 0; i < n; i++) { a.push(i); o.last = i; } }", "[]",
                "({ last: 0 })");
        GeneralValueLoop plan = (GeneralValueLoop) plan(loop);
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            JSArray list = (JSArray) context.eval("[]");
            JSObject target = (JSObject) context.eval("({ last: -1 })");
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE,
                    new JSValue[]{JSNumber.of(20000), list, target}, 3, null, null, 0);
            frame.activate(vm, null, 0, 0, false);
            frame.locals[3] = JSNumber.of(0);
            vm.interruptCounter = plan.handlerCost * INTERVAL + 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            // The call of push is the only handler.
            assertThat(plan.handlerCost).isOne();
            assertThat(vm.interruptCounter).isOne();
            assertThat(list.getLength()).isEqualTo(INTERVAL);
            vm.interruptCounter = 10000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            // The interrupted iteration has stored nothing.
            assertThat(list.getLength()).isEqualTo(INTERVAL);
            assertThat(target.get("last")).hasToString(Integer.toString(INTERVAL - 1));
            assertThat(frame.locals[3]).hasToString(Integer.toString(INTERVAL));
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testIteratedCollections() {
        assertStringWithJavet("""
                const a = Array.from({ length: 1500 }, (_, i) => i), b = [], objects = a.map((v) => ({ v, w: 0 }));
                for (const v of a) b.push(v + 1);
                for (const o of objects) o.w = o.v * 2;
                [b.length, b[1499], objects[1499].w].join()
                """, """
                const a = [1, 2, 3];
                for (const v of a) if (a.length < 1500) a.push(v + 1);
                [a.length, a[1499]].join()
                """, """
                const a = new Array(1500).fill(1);
                let k = 0, s = 0;
                for (const v of a) { s += v; if (++k < 1500) a[k] = v + 1; }
                for (const [i, v] of a.entries()) if (i + 1 < 1500) a[i + 1] = v - 1;
                [s, a[1499]].join()
                """, """
                const m = new Map(), u = new Set();
                for (let i = 0; i < 1500; i++) m.set(i, 1);
                let s = 0;
                for (const [k, v] of m) { s += v; if (k + 1 < 1600) m.set(k + 1, v + 1); u.add(k); }
                for (const v of u) if (u.size < 1700) u.add(v + 1000);
                [s, m.size, u.size].join()
                """, """
                const list = [1, 2, 3, 4], other = list, a = [0];
                let i = 0;
                while (i < a.length && a.length < 1500) { a.push(i); i++; }
                for (let k = 0; k < list.length && k < 1500; k++) other[list.length] = k;
                [i, a.length, list.length].join()
                """);
    }

    @Test
    public void testMethodsAndPrototypes() {
        assertStringWithJavet("""
                const o = { f(v) { return v; }, g(v) { return v * 2; } };
                let s = 0;
                for (let i = 0; i < 3000; i++) { s += o.f(i); if (i === 1500) o.f = o.g; }
                for (let i = 0; i < 3000; i++) { s += o.f(i); o.f = i & 1 ? o.g : Math.abs; }
                String(s)
                """, """
                class A { f() { return 1; } }
                const a = new A(), p = A.prototype, two = () => 2;
                let s = 0;
                for (let i = 0; i < 3000; i++) { s += a.f(); p.f = i & 256 ? two : p.f; }
                String(s)
                """,
                """
                        const run = (n) => { let kept = null; for (let i = 0; i < n; i++) { const o = {}; o.extra = i; kept = [o, o.other]; } return kept; };
                        const log = [run(2000)[0].extra];
                        let seen = 0;
                        Object.defineProperty(Object.prototype, 'extra', { set(v) { seen += v; }, configurable: true });
                        log.push(Object.keys(run(2000)[0]).length, seen);
                        delete Object.prototype.extra;
                        Object.prototype.other = 'inherited';
                        log.push(run(2000)[1]);
                        delete Object.prototype.other;
                        log.push(run(2000)[1], Object.keys(run(2000)[0]));
                        log.join()
                        """,
                """
                        const parent = Array.prototype, a = [];
                        try {
                          for (let i = 0; i < 1000; i++) { parent[0] = i; a[0] = -i; }
                          a.push(parent[0], parent.length);
                        } finally { parent.length = 0; }
                        a.join()
                        """);
    }

    @Test
    public void testMethodThatAnArgumentReplaces() {
        assertStringWithJavet("""
                function make() { return function self(v) { return self; }; }
                const fs = [make(), make(), make()], objects = [{ f: fs[0] }, { f: fs[1] }];
                let wrong = 0;
                for (let i = 0; i < 6000; i++) {
                  const o = objects[i & 1], old = o.f;
                  if (o.f(o.f = fs[i % 3]) !== old) wrong++;
                }
                String(wrong)
                """, """
                const o = { f: Math.abs };
                let s = 0;
                for (let i = 0; i < 6000; i++) { s += o.f(o.f = i & 1 ? Math.abs : Number, -1) ? 1 : 0; }
                String(s)
                """);
    }

    @Test
    public void testNestedLiteralsShareParts() {
        // Every level has two names for the one below.
        assertStringWithJavet(
                """
                        const levels = 'o = { x: o, y: o }; '.repeat(40);
                        const f = new Function('n', 'let s = 0; for (let i = 0; i < n; i++) { let o = {}; ' + levels + 'if (o.x) s++; } return s;');
                        String(f(6000))
                        """,
                """
                        const levels = 'o = [o, { o }, o]; '.repeat(30);
                        const f = new Function('n', 'let last; for (let i = 0; i < n; i++) { let o = { i }; ' + levels + 'last = o; } return last;');
                        let o = f(1500), depth = 0;
                        while (Array.isArray(o)) { depth += o[0] === o[2] && o[1].o === o[0] ? 1 : 0; o = o[0]; }
                        [depth, o.i].join()
                        """);
    }

    @Test
    public void testPatternsThatStoreIntoTheirSource() {
        assertStringWithJavet("""
                let s = 0;
                for (let i = 0; i < 6000; i++) { const a = [i, 2, 3]; [a[1], a[2]] = a; s += a[2]; }
                String(s)
                """, """
                let s = 0;
                for (let i = 0; i < 6000; i++) { const l = [undefined, i]; const [x = (l[1] = 7), y] = l; s += y; }
                String(s)
                """,
                """
                        let s = 0;
                        for (let i = 0; i < 6000; i++) { const l = [undefined, i, 1]; const [x = (l[1] = 7), ...r] = l; s += r[0] + r.length; }
                        String(s)
                        """,
                """
                        const kept = [];
                        for (let i = 0; i < 6000; i++) { const l = [undefined, { i }]; const [x = (kept[i & 1] = l), y] = l; y.i++; }
                        JSON.stringify(kept)
                        """,
                """
                        const a = [1, 2, 3];
                        for (let i = 0; i < 6000; i++) { [a[1], a[2]] = a; a[0] = i & 63; }
                        a.join()
                        """,
                """
                        const o = { x: 1, y: 2 };
                        let s = 0;
                        for (let i = 0; i < 6000; i++) { const p = { x: i, y: 2 }; ({ x: p.y, y: p.x } = p); ({ x: o.y, y: o.x } = o); o.x = i & 7; s += p.x + o.y; }
                        [s, o.x, o.y].join()
                        """);
    }

    @Test
    public void testPlans() {
        // A property that is deleted again never exists, and the object has its final layout from the start.
        assertThat(operations(
                "(n, h) => { for (let i = 0; i < n; i++) { const o = { a: i, b: i }; delete o.a; h[i & 7] = o; } }",
                "[1, 2, 3, 4, 5, 6, 7, 8]")).containsExactly(BranchingValueLoop.LESS, BranchingValueLoop.EXIT,
                        ValueLoop.AND, GeneralValueLoop.CREATE, GeneralValueLoop.PUT_ELEMENT, GeneralValueLoop.COMMIT,
                        ValueLoop.ADD, ValueLoop.BOX);
        // The stores come right after the last guard, and the counter can change in place then. It is never boxed.
        assertThat(
                operations("(n, o) => { for (let i = 0; i < n; i++) { o.x = i; o.y += i & 1; } }", "({ x: 0, y: 0 })"))
                .containsExactly(BranchingValueLoop.LESS, BranchingValueLoop.EXIT, GeneralValueLoop.PUT_VALUE,
                        ValueLoop.FIELD, ValueLoop.AND, ValueLoop.ADD, GeneralValueLoop.PUT_VALUE,
                        GeneralValueLoop.COMMIT, ValueLoop.ADD);
        // An object that stays in its iteration does not exist at all.
        assertThat(operations(
                "(n) => { let s = 0; for (let i = 0; i < n; i++) { const o = { a: i }; o.b = 2; s += o.a + o.b; } return s; }"))
                .containsExactly(ValueLoop.ADD, ValueLoop.ADD);
        // A stored value comes from its register. Another array has to be another object.
        assertThat(operations(
                "(n, a, b) => { let s = 0; for (let i = 0; i < n; i++) { a[1] = i; s += a[1] + b[1]; } return s; }",
                "[1, 2]", "[3, 4]")).contains(GeneralValueLoop.DISTINCT).containsOnlyOnce(ValueLoop.ELEMENT);
        // A path that is rarely taken, and adds a property, does not keep the others from the plan.
        assertThat(operations("(n, h) => { for (let i = 0; i < n; i++) { if (i === 700) h.fresh = 1; h.x = i; } }",
                "({ x: 1 })")).contains(GeneralValueLoop.PUT_VALUE);
        // The interpreter deletes a property of an object that exists.
        assertThat(plan(run("(n, o) => { for (let i = 0; i < n; i++) delete o.x; }", "({ x: 1 })"))).isNull();
        // What a batch looks up once must not change. The interpreter runs the iterations that would do that.
        assertThat(plan(run("(n, o) => { for (let i = 0; i < n; i++) { o.f(); o.f = o.g; } }", "({ f() {}, g() {} })")))
                .isNull();
        assertThat(operations("(n, o, a) => { for (let i = 0; i < n; i++) { a[0] = o.f(); if (i === 9) o.f = o.g; } }",
                "({ f() { return 1; }, g() { return 2; } })", "[0]")).contains(GeneralValueLoop.PUT_ELEMENT)
                .doesNotContain(GeneralValueLoop.PUT_VALUE);
    }

    @Test
    public void testReadsAfterStores() {
        // Each script has one reason why a step must not take what it reads from before the stores.
        assertStringWithJavet("""
                const o = { x: 0 }, p = { x: 5 };
                let s = 0;
                for (let i = 0; i < 6000; i++) { o.x = i; s += p.x; }
                String(s)
                """, """
                const o = { x: 0 }, p = o;
                let s = 0;
                for (let i = 0; i < 6000; i++) { o.x = i; s += p.x; }
                String(s)
                """, """
                const a = [1, 2, 3, 4], b = a;
                let s = 0;
                for (let i = 0; i < 6000; i++) { a[i & 3] = i; s += b[i & 3]; }
                String(s)
                """, """
                const a = [1, 2, 3, 4], b = a;
                let s = 0;
                for (let i = 0; i < 6000; i++) { a.push(i); s += b.length; }
                String(s)
                """, """
                const o = { n: 9000 };
                let s = 0;
                for (let i = 0; i < o.n; i++) { s++; o.n = 9000 - i; }
                String(s)
                """, """
                const o = { x: 1 };
                let s = 0, i = 0;
                while (i < 6000) { s += o.x; o.x = i++; }
                String(s)
                """, """
                const a = [1];
                let s = 0, i = 0;
                while (i < 6000) { s += a[0] + a.length; a[0] = i++; a.push(i); }
                String(s)
                """, """
                const o = { x: 1 }, k = 'x';
                let s = 0, i = 0;
                while (i < 6000) { s += o[k]; o.x = i++; }
                String(s)
                """, """
                const o = { x: 1 }, k = ['x', 'y'];
                let s = 0;
                for (let i = 0; i < 6000; i++) { o.x = i; s += o[k[0]]; }
                String(s)
                """, """
                const m = new Map();
                let s = 0;
                for (let i = 0; i < 6000; i++) { m.set(i & 7, i); s += m.get(i & 7); }
                String(s)
                """, """
                const u = new Set();
                let s = 0;
                for (let i = 0; i < 6000; i++) { u.add(i); if (u.has(i)) s++; }
                String(s)
                """, """
                const a = [0];
                let s = 0;
                for (let i = 0; i < 6000; i++) { if (i & 1) a[0] = i; s += a[0]; }
                String(s)
                """, """
                const o = { x: 0 };
                let s = 0;
                for (let i = 0; i < 6000; i++) { if (i & 1) o.x = i; else o.x = -i; s += o.x; }
                String(s)
                """, """
                const m = new Map([[0, 0]]);
                let s = 0;
                for (let i = 0; i < 6000; i++) { if (i & 1) m.set(0, i); s += m.get(0); }
                String(s)
                """, """
                const a = [1, 2];
                let s = 0;
                for (let i = 0; i < 6000; i++) { a[0] = i; const [x, y] = a; s += x + y; }
                String(s)
                """, """
                const g = (v) => v * 2, h = (v) => v + 1, o = { f: g };
                let s = 0;
                for (let i = 0; i < 6000; i++) { s += o.f(i); o.f = i & 1 ? g : h; }
                String(s)
                """, """
                const o = { f: Math.abs };
                let s = 0;
                for (let i = 0; i < 6000; i++) { s += o.f(-i); o.f = i & 1 ? Math.abs : Math.floor; }
                String(s)
                """);
        // The same for objects that the loop creates.
        assertStringWithJavet("""
                const kept = [];
                for (let i = 0; i < 6000; i++) { const a = { i }, b = { a }; a.b = b; kept[i & 3] = [a, b]; }
                kept.map(([a, b]) => [a.b === b, b.a === a]).join(';')
                """, """
                const kept = [];
                for (let i = 0; i < 6000; i++) { const a = { i }, b = { l: [[a]] }; a.b = b; kept[i & 3] = [a, b]; }
                kept.map(([a, b]) => [a.b === b, b.l[0][0] === a]).join(';')
                """, """
                const kept = [];
                for (let i = 0; i < 6000; i++) {
                  const o = { k: 0 }, p = o;
                  if (i & 1) o.k = i; else p.k = -i;
                  p.k++;
                  kept[i & 3] = [o, p];
                }
                kept.map(([o, p]) => [o === p, o.k]).join(';')
                """, """
                const kept = [];
                for (let i = 0; i < 6000; i++) {
                  const o = { k: 0 }, l = [o, i];
                  if (i & 1) o.k = i;
                  l[0].k++;
                  kept[i & 3] = l;
                }
                kept.map(([o]) => o.k).join(';')
                """, """
                Object.defineProperty(Object.prototype, 'extra', { set(v) { this.own = v; }, configurable: true });
                const kept = [];
                for (let i = 0; i < 6000; i++) { const o = {}; o.extra = i; kept[i & 3] = o; }
                delete Object.prototype.extra;
                kept.map((o) => Object.entries(o)).join(';')
                """,
                """
                        let s = 0;
                        for (let i = 0; i < 6000; i++) { const [{ x }, [y, { z }]] = [{ x: i }, [2, { z: 3 }]]; s += x + y + z; }
                        String(s)
                        """);
    }

    @Test
    public void testRealmsShareThePlan() {
        JSBytecodeFunction outer = (JSBytecodeFunction) context.eval("""
                (() => n => { let o; for (let i = 0; i < n; i++) { o = { i }; o.x = i; } return o; })
                """);
        try (JSContext other = context.getRuntime().createContext()) {
            JSBytecodeFunction foreign = new JSBytecodeFunction(other, outer.getBytecode(), "", 0, JSValue.NO_ARGS,
                    null, false, false, false, false, false, "");
            JSBytecodeFunction own = (JSBytecodeFunction) outer.call(context, JSUndefined.INSTANCE);
            JSBytecodeFunction shared = (JSBytecodeFunction) foreign.call(other, JSUndefined.INSTANCE);
            assertThat(shared.getTemplate()).isSameAs(own.getTemplate());
            for (int k = 0; k < 3; k++) {
                JSObject first = (JSObject) own.call(context, JSUndefined.INSTANCE, JSNumber.of(5000));
                assertThat(first.getPrototype()).isSameAs(context.getObjectPrototype());
                JSObject second = (JSObject) shared.call(other, JSUndefined.INSTANCE, JSNumber.of(5000));
                assertThat(second.getPrototype()).isSameAs(other.getObjectPrototype());
                assertThat(second.get("x")).hasToString("4999");
            }
        }
    }

    @Test
    public void testSpreadFromRegisters() {
        // Read the latest write to each index, including those before an unrelated write.
        assertThat(operations("""
                (n, a, f) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    a[2] = s; a[0] = i; a[1] = 4;
                    s = f(...a) | 0;
                  }
                  return s;
                }
                """, "[0, 0, 0]", "(x, y, z) => x + y + z"))
                .contains(GeneralValueLoop.PUT_ELEMENT, GeneralValueLoop.COMMIT)
                .doesNotContain(GeneralValueLoop.CREATE, ValueLoop.ELEMENT);
        assertThat(operations("""
                (n, a) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    a[1] = i; a[0] = i + 1;
                    s += a[1] + a[0];
                  }
                  return s;
                }
                """, "[1, 2]")).doesNotContain(ValueLoop.ELEMENT);
        assertStringWithJavet("""
                function sum(w, x, y, z) { return w + x + y + z; }
                function run(a, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    a[1] = i; a[0] = i + 1; a[1] = i - 1;
                    s += sum(1, ...a);
                  }
                  return [s, a].join();
                }
                [run([1, 2, 3], 5000), run([1, 2, 3, 4], 5000)].join()
                """, """
                function run(a, b) {
                  let s = 0;
                  for (let i = 0; i < 5000; i++) {
                    a[0] = i; b[1] = i + 2;
                    const copy = [...a, ...b];
                    s += copy[0] + copy[1] + copy[2] + copy[3];
                  }
                  return [s, a, b].join();
                }
                const a = [1, 2];
                [run(a, [3, 4]), run(a, a)].join()
                """, """
                const list = [1, 2];
                let s = 0;
                for (let i = 0; i < 5000; i++) {
                  const before = [...list];
                  list[0] = i;
                  const after = [...list];
                  s += before[0] + after[0];
                }
                [s, list].join()
                """);
    }

    @Test
    public void testSpreadGuards() {
        assertStringWithJavet("""
                function combine(x, y) { return x * 3 + y; }
                function run(a) {
                  let s = 0;
                  for (let i = 0; i < 4096; i++) {
                    a[0] = i; a[1] = i + 1;
                    s += combine(...a);
                  }
                  return [s, a[0], a[1]].join();
                }
                const a = [1, 2], first = run(a);
                let calls = 0;
                a[Symbol.iterator] = function* () { calls++; yield this[1]; yield this[0]; };
                [first, run(a), calls].join()
                """, """
                function count(...args) { return args.length; }
                function run(a) {
                  let s = 0;
                  for (let i = 0; i < 4096; i++) s += count(...a);
                  return s;
                }
                let gets = 0;
                const a = [1, 2, 3];
                const first = run(a);
                Object.defineProperty(a, 2, { get() { gets++; return 42; } });
                [first, run(a), gets, run([]), run([4]), run(new Array(40))].join()
                """, """
                function count(...args) { return args.length; }
                function run(a) {
                  let s = 0;
                  for (let i = 0; i < 4096; i++) {
                    a[2] = i;
                    s += count(...a);
                  }
                  return [s, a.length].join();
                }
                [run([1, 2, 3]), run([1, 2])].join()
                """, """
                function add(x, y) { return x + y; }
                const proto = Object.create(Array.prototype);
                let reads = 0;
                Object.defineProperty(proto, 1, {get() { return ++reads; }});
                const a = Object.setPrototypeOf([1, ,], proto);
                let sum = 0;
                for (let i = 0; i < 4096; i++) sum += add(...a);
                [sum, reads].join()
                """, """
                function run(a, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const x = [...a, ...a];
                    const y = [...x, ...x];
                    const z = [...y, ...y];
                    s += [...z, ...z].length;
                  }
                  return String(s);
                }
                run(Array(17).fill(1), 1024)
                """);
    }

    @Test
    public void testStoresOfTheCounter() {
        // What an iteration stores is what the variables held before the next one changes them.
        assertStringWithJavet("""
                const o = { i: 0, j: 0, k: 0 }, a = [0, 0, 0, 0];
                let j = 5, k = 'k', t = 0;
                for (let i = 0; i < 6000; i++) {
                  o.i = i;
                  a[i & 3] = j;
                  o.k = k;
                  [j, t] = [t, j];
                  j++;
                  k = i % 7 === 0 ? i : k;
                  o.j = j;
                }
                [o.i, o.j, o.k, a, j, k, t].join()
                """, """
                const o = { x: 0, last: null }, list = [];
                let i = 0, x = 1, name = 'a';
                while (i < 6000) {
                  o.x = x;
                  x = o.x + (i & 1 ? 0.5 : -0.25);
                  list.push(i);
                  if (i % 1000 === 999) { name = name + i; o.last = name; i += 2; continue; }
                  o.last = i;
                  i++;
                }
                [i, x, o.x, o.last, name, list.length, list[5000]].join()
                """, """
                const out = [];
                for (let i = 0, j = 100; i < 3000; i++, j--) { out[i] = j; if (j < 0) j = 50; }
                let s = 0;
                for (let i = out.length - 1; i >= 0; i--) { out[i] += i; s += out[i]; }
                [out.length, out[0], out[2999], s].join()
                """, """
                const cells = Array.from({ length: 4 }, () => ({ v: 0, w: '' }));
                let v = 0, w = 'x';
                for (let i = 0; i < 6000; i++) {
                  const c = cells[i & 3];
                  const old = c.v;
                  c.v = v;
                  c.w = w;
                  v = old + i;
                  w = i & 1 ? 'odd' : i;
                }
                JSON.stringify([cells, v, w])
                """);
    }

    @Test
    public void testStoresWaitForTheLastGuard() {
        assertStringWithJavet("""
                // The last read replaces a variable that the iteration has stored.
                const run = (n) => {
                  const rows = [3, 1, 4, 1, 5, 9, 2, 6], log = [], o = { x: 0 };
                  let x = 1, s = 0;
                  for (let i = 0; i < n; i++) { log.push(x); o.x = x; x = rows[i & 7]; }
                  for (let i = 0; i < n; i++) s = (s * 3 + log[i]) % 1000003;
                  return [s, log.length, o.x].join();
                };
                [run(6000), run(6000), run(700)].join(' ')
                """, """
                // The last read fails in some iterations, which the interpreter repeats.
                const run = (rows, n) => {
                  const list = [], o = { n: 0 };
                  let s = 0;
                  for (let i = 0; i < n; i++) { list.push(i); o.n++; s = (s + rows[i % 90 === 0 ? 2 : i & 1]) | 0; }
                  return [list.length, list[n - 1], o.n, s].join();
                };
                [run([1, 2, , 4], 6000), run([1, 2, 'x', 4], 6000), run([1, 2, { valueOf: () => 7 }], 6000)].join(' ')
                """);
    }

    /** The plan of the first loop, which is a counted one. */
    private static ValueLoop plan(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                CallLoop loop = function.getTemplate().getCaches()
                        .getCallLoop(pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1), pc);
                return loop == null ? null : loop.values;
            }
        }
        throw new AssertionError("No loop");
    }
}
