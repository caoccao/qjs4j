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
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code for...of} loops over built-in collections and array patterns, whose values go to registers without an iterator
 * result, an entry array or an iterator. Compared with V8.
 */
public class IterationLoopTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    private JSBytecodeFunction run(String source, String argument) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        function.call(context, JSUndefined.INSTANCE, context.eval(argument), JSNumber.of(5000));
        return function;
    }

    @Test
    public void testArrayPatterns() {
        assertStringWithJavet("""
                let x = 1, y = 2, a = 0n, b = 1n, c = 0, d = 1;
                for (let i = 0; i < 1001; i++) [x, y] = [y, x];
                for (let i = 0; i < 700; i++) { [a, b] = [b, a + b]; [c, d] = [d, (c + d) % 1e9]; }
                [x, y, a, c].join()
                """, """
                const pairs = [[1, 2], [3, 4, 5], ['a', 'b'], [null, undefined]];
                let s = '', h = 0;
                for (let i = 0; i < 3000; i++) {
                  const [p, q] = pairs[i & 3];
                  const [, second = 'none', third = i] = pairs[(i + 1) & 3];
                  h = (h * 31 + String(p).length + String(second).charCodeAt(0) + third) | 0;
                  if (i > 2990) s += [p, q, second, third].join() + ';';
                }
                h + s
                """, """
                let s = 0, t = '';
                for (let i = 0; i < 2000; i++) {
                  const [[a, b], [c = 7], ...rest] = [[i, 1], [], 5, 6];
                  s += a * b + c + rest.length;
                  const [p, , q, r] = [i, i, i & 1 ? undefined : 'q'];
                  if (i > 1990) t += p + '/' + q + '/' + r + ' ';
                }
                s + t
                """, """
                let x = 1, y = 2, z = 0;
                for (let i = 0; i < 1500; i++) {
                  [x, y] = i % 3 ? [y, x] : [x + 1, y];
                  [x, z = 9] = i % 2 ? [x] : [x, z];
                }
                [x, y, z].join()
                """, """
                const o = {}; let s = 0, x = 0; var g = 1;
                for (let i = 0; i < 1500; i++) { [o.a, o['b']] = [i, i + 1]; [x, g] = [g, x + 1]; s += o.a + o.b; }
                [s, x, g].join()
                """);
    }

    @Test
    public void testArraysThatAreNotPlain() {
        assertStringWithJavet("""
                const own = [3, 4];
                own[Symbol.iterator] = function* () { yield 'g'; yield 'h'; };
                class Sub extends Array { *[Symbol.iterator]() { yield 7; yield 8; } }
                class Plain extends Array {}
                const list = [[1, 2], own, Sub.of(5, 6), Plain.of(9, 10), 'xy', new Set([11, 12])];
                let s = '';
                for (let i = 0; i < 3000; i++) { const [a, b] = list[i % 6]; if (i > 2980) s += a + '' + b + ' '; }
                String(s)
                """, """
                const list = [[1, , 3], [, 2, 3], [], [4, 5, 6, 7]];
                let s = '';
                for (let i = 0; i < 3000; i++) {
                  const [a, b = 'd', c] = list[i & 3];
                  if (i > 2990) s += [a, b, c].join() + ';';
                }
                Array.prototype[1] = 'P';
                for (let i = 0; i < 3000; i++) { const [a, b] = list[i & 3]; if (i > 2990) s += a + '/' + b + ';'; }
                delete Array.prototype[1];
                String(s)
                """, """
                let reads = 0, s = 0;
                const list = [1, 2];
                Object.defineProperty(list, 1, { get() { return ++reads; } });
                for (let i = 0; i < 1000; i++) { const [a, b] = list; s += a * b; }
                for (let i = 0; i < 1000; i++) for (const v of list) s += v;
                s + ' ' + reads
                """,
                """
                        const match = /(\\w)(\\d)/.exec('a1');
                        let s = '';
                        for (let i = 0; i < 1000; i++) { const [all, letter, digit] = match; if (i > 996) s += all + letter + digit; }
                        String(s)
                        """);
    }

    @Test
    public void testChangedIteration() {
        // Every use asks again whether iterating an array runs script.
        assertStringWithJavet(
                """
                        const prototype = Object.getPrototypeOf([][Symbol.iterator]());
                        let closed = 0, s = 0;
                        const first = (a) => { const [x] = a; return x; };
                        const loop = (a, n) => { let t = 0; for (let i = 0; i < n; i++) { const [x, y] = a; t += x * y; } return t; };
                        for (let i = 0; i < 3000; i++) {
                          if (i === 1000) prototype.return = function () { closed++; return {}; };
                          if (i === 1500) delete prototype.return;
                          if (i === 2000) Object.prototype.return = function () { closed++; return {}; };
                          if (i === 2500) delete Object.prototype.return;
                          s += first([i, 1]) + (i % 100 ? 0 : loop([i, 2], 600));
                        }
                        s + ' ' + closed
                        """,
                """
                        const prototype = Object.getPrototypeOf([][Symbol.iterator]()), next = prototype.next;
                        const pairs = Array.from({ length: 700 }, (_, i) => [i, i * 2]);
                        let calls = 0;
                        const sum = () => { let t = 0; for (const [a, b] of pairs) t += a - b; return t; };
                        let s = sum() + sum();
                        prototype.next = function () { calls++; return next.call(this); };
                        s += sum();
                        prototype.next = next;
                        s + sum() + ' ' + calls
                        """,
                """
                        const values = Array.prototype[Symbol.iterator];
                        let calls = 0;
                        const swap = (x, y) => { for (let i = 0; i < 601; i++) [x, y] = [y, x]; return x + ',' + y + ' '; };
                        let s = swap(1, 2) + swap(1, 2);
                        Array.prototype[Symbol.iterator] = function* () { calls++; yield 1; yield 2; };
                        s += swap(3, 4);
                        Array.prototype[Symbol.iterator] = values;
                        s + swap(5, 6) + calls
                        """,
                """
                        const descriptor = Object.getOwnPropertyDescriptor(Array.prototype, Symbol.iterator);
                        let reads = 0;
                        const swap = (x, y) => { for (let i = 0; i < 601; i++) [x, y] = [y, x]; return x + ',' + y + ' '; };
                        let s = swap(1, 2);
                        Object.defineProperty(Array.prototype, Symbol.iterator, { configurable: true, get() { reads++; return descriptor.value; } });
                        s += swap(3, 4);
                        Object.defineProperty(Array.prototype, Symbol.iterator, descriptor);
                        s + swap(5, 6) + reads
                        """,
                """
                        const prototype = Object.getPrototypeOf([][Symbol.iterator]()), parent = Object.getPrototypeOf(prototype);
                        let closed = 0, s = 0;
                        const first = (a) => { const [x] = a; return x; };
                        for (let i = 0; i < 900; i++) {
                          if (i === 300) Object.setPrototypeOf(prototype, { __proto__: parent, return() { closed++; return {}; } });
                          if (i === 600) Object.setPrototypeOf(prototype, parent);
                          s += first([i, 1]);
                        }
                        s + ' ' + closed
                        """);
    }

    @Test
    public void testCodeInsideOfAPattern() {
        // A default, a computed target and a setter run in the middle of a pattern and can change what it reads next.
        assertStringWithJavet("""
                const list = [];
                const [a, b = (list.push(1, 2, 3), 5), c] = list;
                const other = [1];
                const [d, e = (other.push(7, 8), 6), f] = other;
                const grown = [undefined, undefined];
                const [g = grown.push(9), h, i] = grown;
                [a, b, c, d, e, f, g, h, i].join()
                """,
                """
                        const prototype = Object.getPrototypeOf([][Symbol.iterator]());
                        let closed = 0, s = '';
                        const f = (list) => { const [a, b = (prototype.return = function () { closed++; return {}; }, 1)] = list; return a + b; };
                        for (const list of [[1, 2], [1, undefined, 3], [1]]) { s += f(list) + ' '; s += f([4, 5]) + ' '; delete prototype.return; }
                        s + closed
                        """,
                """
                        const prototype = Object.getPrototypeOf([][Symbol.iterator]()), next = prototype.next;
                        let calls = 0;
                        const o = { set x(v) { prototype.next = function () { calls++; return next.call(this); }; } };
                        let y, z;
                        [o.x, y, z] = [1, 2, 3];
                        prototype.next = next;
                        const list = [1, 2, 3];
                        [list[2], list[1], z] = list;
                        [y, z, calls, list].join()
                        """,
                """
                        let closed = 0;
                        const values = { [Symbol.iterator]: () => ({ next: () => ({ done: false, value: undefined }), return() { closed++; return {}; } }) };
                        const fail = () => { throw new Error('x'); };
                        try { const [a = fail()] = values; } catch (e) { closed += 10; }
                        try { const [{ b }] = values; } catch (e) { closed += 100; }
                        const [c] = values;
                        function* paused() { const [d = yield 1, e = yield 2] = values; }
                        const generator = paused(); generator.next(); generator.next(); generator.return();
                        String(closed)
                        """);
    }

    @Test
    public void testCollectionsChangeDuringTheLoop() {
        assertStringWithJavet("""
                const map = new Map(Array.from({ length: 900 }, (_, i) => [i, i]));
                let s = 0, n = 0;
                for (const [k, v] of map) {
                  n++;
                  s += v;
                  if (k % 100 === 50) { map.delete(k + 1); map.delete(k + 7); if (n < 2000) map.set(k + 10000, v); }
                  if (n > 3000) break;
                }
                [s, n, map.size].join()
                """,
                """
                        const list = Array.from({ length: 800 }, (_, i) => i);
                        let s = 0, n = 0;
                        for (const v of list) { n++; s += v; if (v === 500) list.push(1, 2, 3); if (v === 700) list.length = 750; }
                        const set = new Set(list);
                        for (const v of set) { if (v === 400) set.delete(401); if (v === 749) set.add('new'); s += v; }
                        [s, n].join()
                        """,
                """
                        const entries = new Map(Array.from({ length: 1500 }, (_, i) => [i, i + 1])).entries();
                        let s = 0, n = 0;
                        entries.return = function () { n += 1000; return {}; };
                        for (const [k, v] of entries) { s += v; if (++n === 700) break; }
                        s += entries.next().value[0];
                        for (const [k, v] of entries) s += k;
                        [s, n, entries.next().done].join()
                        """);
    }

    @Test
    public void testControlFlow() {
        assertStringWithJavet("""
                const map = new Map(Array.from({ length: 1000 }, (_, i) => [i, i * 2]));
                let s = 0;
                outer: for (let k = 0; k < 3; k++) {
                  for (const [a, b] of map) {
                    if (a % 3 === 0) continue;
                    if (k === 1 && a === 700) continue outer;
                    s += b;
                  }
                }
                String(s)
                """, """
                const list = Array.from({ length: 1000 }, (_, i) => i % 250 === 9 ? null : { v: i });
                let s = 0, c = 0;
                for (const o of list) { try { s += o.v; } catch { c++; } finally { s++; } }
                s + ' ' + c
                """,
                """
                        const closures = [];
                        for (const [a, b] of new Map(Array.from({ length: 600 }, (_, i) => [i, -i]))) if (a % 200 === 0) closures.push(() => a + b * 2);
                        function* large(map) { for (const [a, b] of map) { const r = a + b; if (r % 500 === 0) yield r; } }
                        closures.map((f) => f()).join() + [...large(new Map(Array.from({ length: 2000 }, (_, i) => [i, i])))]
                        """,
                """
                        const list = Array.from({ length: 1000 }, (_, i) => i === 900 ? 5 : [i, 1]);
                        let s = 0, n = 0;
                        try { for (const [a, b] of list) s += a * b; } catch (e) { s += e.name; }
                        try { for (let i = 0; i < 1000; i++) { const [] = i < 900 ? [] : i; n++; } } catch (e) { s += e.name + n; }
                        String(s)
                        """,
                """
                        var k, v; let n = 0;
                        for ([k, v] of new Map(Array.from({ length: 700 }, (_, i) => [i, i + 1]))) n += v;
                        for (const small of [[], [1], [1, 2, 3]]) for (let i = 0; i < 400; i++) for (const e of small) n += e;
                        [k, v, n].join()
                        """);
    }

    @Test
    public void testEntriesAsArrays() {
        assertStringWithJavet(
                """
                        const map = new Map(Array.from({ length: 600 }, (_, i) => ['k' + i, i]));
                        let last, same = 0, s = 0;
                        for (const e of map) { const [k, v] = e; s += v + k.length + e.length; if (e === last) same++; last = e; }
                        last.push('x');
                        [s, last, same, map.size, Array.isArray(last)].join()
                        """,
                """
                        let a, b, same = 0, s = 0;
                        for (let i = 0; i < 900; i++) { a = b = [i, i + 1]; if (a === b) same++; s += a[1] + b.length; }
                        a.push(1);
                        [same, s, b].join()
                        """);
    }

    @Test
    public void testInterruptInTheMiddleOfABatch() {
        // A pure function that asks for an interrupt in its 2000th call, the 1000th of the second loop.
        int[] calls = new int[1];
        JSNativeCallback.Pure tick = new JSNativeCallback.Pure() {
            @Override
            public JSValue call(JSContext context, JSValue receiver, JSValue... arguments) {
                return evaluate(context, receiver, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
            }

            @Override
            public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
                if (++calls[0] == 2000) {
                    context.getRuntime().requestInterrupt();
                }
                return JSNumber.of(1);
            }
        };
        context.getGlobalObject().set("tick", new JSNativeFunction(context, "tick", 0, tick));
        context.eval("var seen = -1;");
        String values = "Array.from({ length: 1000 }, (_, i) => i).keys()";
        JSBytecodeFunction function = run(
                "(c, n) => { let s = 0; for (const v of c) { s += tick(); seen = v; } return s; }", values);
        JSIterator iterator = (JSIterator) context.eval(values);
        try {
            assertThatThrownBy(() -> function.call(context, JSUndefined.INSTANCE, iterator, JSNumber.of(0)))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
        // The iterator has given the values of the completed iterations and no other.
        assertThat(calls[0]).isEqualTo(2000);
        assertNumberValue(context.eval("seen"), 998);
        assertNumberValue(iterator.next().get("value"), 999);
    }

    @Test
    public void testOtherRealms() {
        try (JSContext other = context.getRuntime().createContext()) {
            other.eval("var calls = 0; const values = Array.prototype[Symbol.iterator];"
                    + "Array.prototype[Symbol.iterator] = function () { calls++; return values.call(this); };");
            JSFunction sum = (JSFunction) context.eval("""
                    (function (pair, pairs) {
                      let s = 0;
                      for (let i = 0; i < 1000; i++) { const [a, b] = pair; s += a * b; }
                      for (const [a, b] of pairs) s += a - b;
                      return s + [...pair].length;
                    })""");
            JSValue pair = other.eval("[2, 3]");
            JSValue pairs = other.eval("new Map(Array.from({ length: 1000 }, (_, i) => [i, i + 1]))");
            assertNumberValue(sum.call(context, JSUndefined.INSTANCE, pair, pairs), 6000 - 1000 + 2);
            // Each pattern and the spread find the method of the array's own realm.
            assertThat(((JSNumber) other.eval("calls")).value()).isGreaterThanOrEqualTo(1001);
        }
    }

    @Test
    public void testPlans() {
        // An entry has two registers and no array.
        JSBytecodeFunction sum = run("(c, n) => { let s = 0; for (const [k, v] of c) s += k + v; return s; }",
                "new Map(Array.from({ length: 1000 }, (_, i) => [i, i]))");
        GeneralValueLoop plan = plan(sum, true);
        assertThat(plan.steps).extracting(ValueLoop.Step::op).containsExactly(GeneralValueLoop.NEXT,
                GeneralValueLoop.NEXT_SECOND, ValueLoop.ADD, ValueLoop.ADD, BranchingValueLoop.COPY);
        assertThat(plan(sum, false)).isNull();
        // The same code takes apart the arrays that an array gives.
        sum.call(context, JSUndefined.INSTANCE, context.eval("Array.from({ length: 1000 }, (_, i) => [i, i])"));
        assertThat(intrinsics(plan(sum, false))).containsExactly(ArrayOperation.ITEM, ArrayOperation.ITEM);
        assertThat(plan(sum, true)).isSameAs(plan);
        // An unused key is not read, and an entry that the body keeps is created.
        plan = plan(run("(c, n) => { let s = 0; for (const [, v] of c) s += v; return s; }",
                "new Map(Array.from({ length: 1000 }, (_, i) => [i, i]))"), true);
        assertThat(plan.steps).extracting(ValueLoop.Step::op).containsExactly(GeneralValueLoop.NEXT_SECOND,
                ValueLoop.ADD);
        plan = plan(run("(c, n) => { let last; for (const e of c) last = e; return last; }",
                "new Set(Array.from({ length: 1000 }, (_, i) => i)).entries()"), true);
        assertThat(plan.steps).extracting(ValueLoop.Step::op).contains(GeneralValueLoop.CREATE);
        // The assignment to a global goes through a reference. The literal is not created either.
        context.eval("var x = 1, y = 2;");
        JSBytecodeFunction swap = run("(c, n) => { for (let i = 0; i < n; i++) [x, y] = [y, x]; }", "null");
        ValueLoop swapping = values(swap);
        assertThat(intrinsics(swapping)).isEmpty();
        assertThat(swapping.outputs).hasSize(2);
        // A return leaves the loop, so the plan is ready for the next one.
        JSBytecodeFunction find = run("(c, n) => { for (const v of c) if (v.id === n) return v; }",
                "Array.from({ length: 1000 }, (_, id) => ({ id }))");
        find.call(context, JSUndefined.INSTANCE, context.eval("Array.from({ length: 1000 }, (_, id) => ({ id }))"),
                JSNumber.of(775));
        assertThat(plan(find, false).isFinished()).isTrue();
        assertThat(plan(find, false).skip).isZero();
        // A loop that deletes a property needs the interpreter, which stops asking at every poll.
        assertThat(loop(run("(c, n) => { const o = {}; for (const [v] of c) delete o.last; return o; }",
                "Array.from({ length: 1000 }, (_, i) => [i])"))).isNull();
    }

    @Test
    public void testSources() {
        assertStringWithJavet(
                """
                        const list = Array.from({ length: 1000 }, (_, i) => i), text = 'a\\u{1F600}b\\uD800'.repeat(300);
                        const count = (c) => { let n = 0, last; for (const v of c) { n++; last = v; } return n + ':' + escape(String(last)); };
                        const make = () => [
                          list, new Set(list), new Map(list.map((i) => [i, -i])), list.keys(), list.entries(), new Set(list).entries(),
                          new Map(list.map((i) => [i, -i])).keys(), new Map(list.map((i) => [i, -i])).values(), text, new Uint8Array(1000).fill(3),
                          new Float64Array(list).entries(), new BigInt64Array(600).fill(5n), new Int8Array(700).keys(),
                          (function* () { yield* list; })(), (function () { return arguments; })(...list.slice(0, 500)),
                          { [Symbol.iterator]: () => list.values() }, { [Symbol.iterator]() { let i = 0; return { next: () => ({ done: i > 600, value: i++ }) }; } },
                        ];
                        const out = [];
                        for (let k = 0; k < 3; k++) for (const c of make()) out.push(count(c));
                        out.join(' ')
                        """,
                """
                        const list = Array.from({ length: 1000 }, (_, i) => i);
                        const read = (c) => { let n = 0, s = ''; for (const [a, b = 'z'] of c) { n++; if (n > 996) s += a + '-' + b + ' '; } return n + ':' + s; };
                        const make = () => [
                          list.map((i) => [i]), new Map(list.map((i) => [i, i % 3 ? i : undefined])), list.entries(), new Set(list).entries(),
                          list.map((i) => 'x' + i), new Set(list.map((i) => [i, i])), new Float32Array(1000).entries(), Object.entries({ p: 1, q: 2 }),
                        ];
                        const out = [];
                        for (let k = 0; k < 3; k++) for (const c of make()) out.push(read(c));
                        out.join(' ')
                        """,
                """
                        const typed = new Uint8Array(600).fill(1);
                        Object.defineProperty(typed, 'length', { value: 3 });
                        let n = 0;
                        for (const v of typed) n++;
                        for (const v of typed.keys()) n++;
                        for (const v of Array.prototype.values.call(typed)) n++;
                        for (const [v] of Array.prototype.entries.call(typed)) n++;
                        String(n)
                        """);
    }

    @Test
    public void testSourceThatRunsScript() {
        // The plan stops in front of a value that a getter or the prototype chain has, and goes on after it.
        assertStringWithJavet("""
                const list = Array.from({ length: 2000 }, (_, i) => i);
                let reads = 0, s = 0;
                delete list[500];
                delete list[1500];
                Array.prototype[1500] = 7;
                for (const v of list) { if (v === undefined) s += 0.5; else s += v; }
                delete Array.prototype[1500];
                Object.defineProperty(list, 900, { get() { return ++reads; } });
                for (const [i, v] of list.entries()) s += v === undefined ? i : v;
                [s, reads].join()
                """);
    }

    private static JSNativeCallback.Pure[] intrinsics(ValueLoop plan) {
        return Arrays.stream(plan.steps).map(ValueLoop.Step::intrinsic).filter(ArrayOperation.class::isInstance)
                .toArray(JSNativeCallback.Pure[]::new);
    }

    private static NumericLoop loop(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                return function.getTemplate().getCaches().sampleLoop(header, pc);
            }
        }
        throw new AssertionError("No loop");
    }

    /** The plan of the first loop for iterators that give entries, or for all others. */
    private static GeneralValueLoop plan(JSBytecodeFunction function, boolean pairs) {
        NumericLoop loop = loop(function);
        NumericLoop.Iteration single = (NumericLoop.Iteration) (loop instanceof NumericLoop.ForOf
                ? loop.alternate
                : loop);
        return pairs ? ((NumericLoop.Iteration) single.alternate).values : single.values;
    }

    /** The plan of the first loop if that is a counted one. */
    private static ValueLoop values(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                return function.getTemplate().getCaches().getCallLoop(pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1),
                        pc).values;
            }
        }
        throw new AssertionError("No loop");
    }
}
