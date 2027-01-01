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
package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSTypeErrorException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Functions that get generated code at their first call. Compared with V8. */
public class CompiledFunctionTest extends BaseJavetTest {
    /** The threshold with which a function gets its code after 500 calls. */
    private static final long WARM = 500 * 64;
    /** The runtimes generate a function's code at its first call if this is 0. */
    private long threshold;

    /** Whether a function has generated code after a call. */
    private boolean compiles(String source, JSValue... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        function.call(context, JSUndefined.INSTANCE, arguments);
        return function.getTemplate().compiled != null;
    }

    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(threshold));
    }

    /** The arguments object shares the parameters of sloppy functions, and what a caller leaves out is undefined. */
    @Test
    public void testArguments() {
        assertStringWithJavet(
                """
                        function count() { return arguments.length; }
                        function mapped(a, b) { arguments[0] = 9; b = 8; return [a, b, arguments[1], arguments.length].join('/'); }
                        function strict(a) { 'use strict'; arguments[0] = 9; a++; return [a, arguments[0]].join('/'); }
                        function rest(a, ...others) { others.push(a); return others.length + ':' + others.join('/'); }
                        function missing(a, b, c) { return [a, b, c].map((x) => typeof x).join('/'); }
                        const defaults = (a, b = a * 2, c = b + 1) => [a, b, c].join('/');
                        const many = (a, b, c, d, e, f, g) => [a, b, c, d, e, f, g].join('/');
                        const run = () => [count(), count(1, 2, 3), count(...[1, 2], 3, ...'ab'), mapped(1), mapped(1, 2), mapped(1, 2, 3), strict(1), strict(), rest(), rest(1), rest(1, 2, 3),
                          missing(), missing(1, 'a'), missing(1, 'a', null, 4), defaults(1), defaults(1, undefined, 5), defaults(1, null), many(1, 2, 3, 4, 5, 6, 7), many(1, 2, 3), many(1, 2, 3, 4, 5, 6, 7, 8)].join();
                        [run(), run(), run()].join('|')
                        """,
                """
                        const kept = [];
                        function keep(a, b) { kept.push(arguments, () => a++); a = 5; return arguments[0]; }
                        const log = [keep(1, 2), keep('x')];
                        kept[1]();
                        kept[3]();
                        kept[0][1] = 'other';
                        log.push(kept[0][0], kept[0][1], kept[0].length, kept[2][0], kept[2].length);
                        log.join()
                        """,
                """
                        const pick = (a, b, c) => c === undefined ? a + b : c;
                        const log = [];
                        function shown(a) { return JSON.stringify(shown.arguments) + shown.arguments[5]; }
                        function gathered(a, ...others) { a = 'changed'; return JSON.stringify(gathered.arguments) + others.length; }
                        function counted(a, b, c, d, e) { e = arguments.length; return JSON.stringify(counted.arguments) + e; }
                        try { log.push(gathered(1, 2), gathered(), counted(1, 2, 3, 4, 5), counted(1)); } catch (e) { log.push(e.name); }
                        try { log.push(shown(1, 2, 3, 4, 5, 6), shown(1), shown(...'abcdefg'), new (function () { this.all = shown(1, 2, 3, 4, 5); })().all); } catch (e) { log.push(e.name); }
                        for (let i = 0; i < 8; i++) log.push(pick.apply(null, [i, 1]), pick.call(null, i, 'x', i & 1 ? undefined : 'c'), pick.bind(null, i)(2, i & 2 ? null : undefined), Reflect.apply(pick, 0, [1, i]));
                        log.join()
                        """);
    }

    /** Operators on BigInts, small ones and others, and mixed with numbers. */
    @Test
    public void testBigInts() {
        threshold = WARM;
        assertStringWithJavet(
                """
                        const functions = [(x, y) => x + y, (x, y) => x - y, (x, y) => x * y, (x, y) => x / y, (x, y) => x % y, (x, y) => x < y, (x, y) => x <= y, (x, y) => x > y, (x, y) => x >= y, (x, y) => x == y, (x, y) => x != y, (x, y) => (x * 3n + y) % 1009n - x];
                        const values = [0n, 1n, -1n, 7n, 2147483647n, -2147483648n, 2n ** 40n, -(2n ** 70n), 3, 0, -0, 1.5, NaN, '7', null, true];
                        const attempt = (f, x, y) => { try { const r = f(x, y); return typeof r === 'bigint' ? r + 'n' : String(r); } catch (e) { return e.name + e.message; } };
                        const all = () => functions.map((f) => values.map((x) => values.map((y) => attempt(f, x, y)).join(' ')).join(' ')).join('|');
                        const run = (n) => { let b = 5n; for (let i = 0; i < n; i++) { b = functions[11](b, functions[i & 1](7n, 3n)); if (functions[5](b, 100n)) b = functions[0](b, 1n); } return b; };
                        [run(3000), all(), run(3000), all()].join('/')
                        """);
        for (String source : new String[]{"(x, y) => (x * y + 1n) % 1009n - x",
                "(x, y) => x < y ? x : x == y ? 0n : y"}) {
            JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
            for (int i = 0; i < 3000; i++) {
                function.call(context, JSUndefined.INSTANCE, new JSBigInt(i), new JSBigInt(17));
            }
            assertThat(function.getTemplate().compiled).as(source).isNotNull();
        }
    }

    /** The code of a function that has run for a while knows the built-ins and the layouts of the objects so far. */
    @Test
    public void testBuiltins() {
        threshold = WARM;
        assertStringWithJavet(
                """
                        const functions = [(x, y) => Math.floor(x) + Math.max(x, y, 3), (x, y) => Math.min(x, y) * Math.abs(x), (x) => Math.max(true, x) + Math.floor('3.7') + Math.abs(x > 1) + Math.min(null, x) + Math.round(undefined), (x) => Math.sqrt(x) + Math.sign(-x) + Math.trunc(x), (x) => [Math.pow(x), Math.max(), Math.min(), Math.max(x), Math.atan2(1), Math.hypot(), Math.hypot(x), Math.floor(), Math.abs(x, 5), Math.min(x, 1, 2, 3)].join(), (x, y) => Math.imul(x, y) ^ Math.clz32(x), (x) => Number.isInteger(x) ? 1 : 2,
                          (x, y) => 'abcdef'.charCodeAt(x) + 'abc'.indexOf('c', y), (x) => String.fromCharCode(97 + x) + 'xyz'.charAt(x) + 'a-b'.split('-').length, (x, y) => [x, y].includes(2) + [y, x].join('') + [x].concat(y).length,
                          (x, y) => { const list = [x]; list.push(y); list.push(x, y); return list.pop() + list.shift() + list.length; }, (x, y) => { const map = new Map([[x, y]]); map.set(y, x); return map.get(x) + ':' + map.has(y) + map.size; }, (x) => parseInt('1' + x) + Number('2') + isNaN(x), (x) => Object.keys({ x, y: x }).length + typeof Object.create(null)];
                        const run = (n, x, y) => { let last; for (let i = 0; i < n; i++) last = functions.map((f) => { try { return f(x, y); } catch (e) { return e.name; } }); return last.join('/'); };
                        const log = [run(600, 1, 2), run(3, 1.5, 0), run(3, -0, -7), run(3, NaN, 2), run(3, 2147483647, 2), run(3, '4', '0'), run(3, null, undefined), run(3, { valueOf: () => 3 }, [2]), run(3, 5n, 2)];
                        const { floor } = Math, { charCodeAt } = String.prototype, { push } = Array.prototype;
                        Math.floor = (x) => 'floor' + x; String.prototype.charCodeAt = function (i) { return this + i; }; Array.prototype.push = function (...list) { return push.apply(this, list.map((v) => v + '!')); };
                        try { log.push(run(3, 1, 2)); } finally { Math.floor = floor; String.prototype.charCodeAt = charCodeAt; Array.prototype.push = push; }
                        [...log, run(3, 1, 2)].join('|')
                        """,
                """
                        class A { constructor(v) { this.v = v; } get twice() { return this.v * 2; } plus(x) { return this.v + x; } }
                        class B extends A { constructor(v) { super(v); this.w = 1; } plus(x) { return super.plus(x) + 'b'; } }
                        const use = (o, x) => { o.v = x; o.count = (o.count || 0) + 1; return [o.twice, o.plus(x), o.v, o.w, o.count].join('/'); };
                        const make = (kind, v) => new kind(v);
                        const all = [new A(1), new B(2), { v: 0, plus: (x) => 'own' + x, twice: 'none' }, new Proxy(new A(5), {}), Object.freeze(new A(3)), Object.create(new B(6))];
                        for (let i = 0; i < 700; i++) { use(all[0], i); make(A, i); }
                        const log = [use(make(B, 5), 5), ...all.map((o) => use(o, 7)), ...all.map((o) => use(o, 'x'))];
                        Object.defineProperty(A.prototype, 'v', { set(v) { this.hidden = v; }, get() { return 'hidden ' + this.hidden; }, configurable: true });
                        log.push(use(make(A, 5), 5), use({ __proto__: A.prototype }, 6));
                        log.join('|')
                        """,
                """
                        const log = [];
                        const late = (o, i) => { let s = 0; try { s = o.a.b + i; } catch (e) { s = e.message; } return s; };
                        const pick = (list, i) => { const v = list[i]; if (v === undefined) return 'none'; return typeof v === 'number' ? v * 2 : v + '?'; };
                        const text = (a, b) => `${a}-${b}`.length + (a + b);
                        for (let i = 0; i < 600; i++) { late({ a: { b: 1 } }, i); pick([1, 2, 3], i % 3); text('a', 'b'); }
                        for (const o of [{ a: { b: 'x' } }, { a: null }, null, { a: 5 }, { get a() { throw new Error('getter'); } }, { a: { b: 2 } }]) log.push(late(o, 1));
                        for (const list of [[1, 2], ['a'], 'xy', new Float32Array([0.5]), { 0: 'zero' }, [, 1], [null], []]) log.push(pick(list, 0), pick(list, 1), pick(list, 5), pick(list, '0'), pick(list, -1));
                        for (const [a, b] of [[1, 2], [1.5, 'z'], [null, undefined], ['', []], [{}, 'o'], [1n, 'n']]) log.push(text(a, b));
                        log.join()
                        """);
    }

    /** What a script does with its own frames in loops and functions that call each other. */
    @Test
    public void testCalls() {
        assertStringWithJavet("""
                const ack = (m, n) => m === 0 ? n + 1 : n === 0 ? ack(m - 1, 1) : ack(m - 1, ack(m, n - 1));
                const even = (n) => n === 0 ? true : odd(n - 1), odd = (n) => n === 0 ? false : even(n - 1);
                const hanoi = (n, a, b, c) => n === 0 ? 0 : hanoi(n - 1, a, c, b) + 1 + hanoi(n - 1, c, b, a);
                const text = (n) => n < 2 ? '' + n : text(n - 1) + text(n - 2);
                [ack(2, 5), even(41), odd(41), hanoi(7, 'a', 'b', 'c'), text(7)].join()
                """,
                """
                        const sort = (list, low, high) => {
                          if (low >= high) return list;
                          const pivot = list[(low + high) >> 1];
                          let i = low, j = high;
                          while (i <= j) {
                            while (list[i] < pivot) i++;
                            while (list[j] > pivot) j--;
                            if (i <= j) { const t = list[i]; list[i++] = list[j]; list[j--] = t; }
                          }
                          sort(list, low, j);
                          return sort(list, i, high);
                        };
                        const mixed = Array.from({ length: 60 }, (_, i) => (i * 7919) % 101);
                        [sort(mixed, 0, 59).join(), sort(['pear', 'fig', 'apple', 'date'], 0, 3).join(), sort([3, 0.5, -0, 2 ** 40, -7], 0, 4).join()].join('|')
                        """,
                """
                        class Shape { constructor(size) { this.size = size; } area() { return 0; } describe() { return this.name + ':' + this.area(); } get name() { return 'shape'; } }
                        class Square extends Shape { area() { return this.size ** 2; } get name() { return 'square' + super.name; } }
                        class Circle extends Shape { area() { return Math.round(3 * this.size ** 2) + super.area(); } }
                        const describe = (shapes) => { let s = ''; for (const shape of shapes) s += shape.describe() + ' '; return s; };
                        const all = [new Shape(1), new Square(2), new Circle(3), new Square('4')];
                        let s = describe(all) + describe(all);
                        Square.prototype.area = function () { return 'changed'; };
                        s += describe(all);
                        all[2].area = () => 'own';
                        s + describe(all)
                        """,
                """
                        const attempt = (f) => { try { return f(); } catch (e) { return e.name + ': ' + e.message; } };
                        const o = { a: 1, s: 'text' }, none = undefined;
                        const calls = [() => o.missing(), () => o.a(), () => none(), () => none.x, () => null.x(1), () => o.s.missing(), () => (1).toFixed(1), () => 'abc'.charAt(1),
                          () => new o.a(), () => new (() => 1)(), () => o.a.b.c, () => { null.x = 1; }, () => [...none], () => none`x`, () => Symbol() + '', () => 1n + 1, () => ({}) instanceof 5];
                        calls.map(attempt).join('|') + calls.map(attempt).join('|')
                        """,
                """
                        const seen = [];
                        const proxy = new Proxy(function (a) { return a + 1; }, { apply(target, self, list) { seen.push(list.length); return target(...list); }, construct() { return { made: true }; } });
                        const run = (f, n) => { let s = 0; for (let i = 0; i < n; i++) s += f(i); return s; };
                        [run(proxy, 5), run((x) => x * 2, 5), run(Math.sqrt, 5) > 6, run(String, 3), run(proxy.bind(null, 1), 3), new proxy().made, seen.join('')].join()
                        """);
    }

    /** A function that has changed its mind about the types of its values does the same in the interpreter. */
    @Test
    public void testChangingTypes() {
        assertStringWithJavet(
                """
                        const values = [0, 1, -0, 2.5, NaN, Infinity, 2147483647, -2147483648, 4294967295, 2 ** 53, '7', '', 'x', null, undefined, true, [], [5], { valueOf: () => 3 }, { toString: () => '4' }];
                        const functions = [(a, b) => a + b, (a, b) => a - b, (a, b) => a * b, (a, b) => a / b, (a, b) => a % b, (a, b) => a ** b, (a, b) => a & b, (a, b) => a | b, (a, b) => a ^ b,
                          (a, b) => a << b, (a, b) => a >> b, (a, b) => a >>> b, (a, b) => a < b, (a, b) => a <= b, (a, b) => a > b, (a, b) => a >= b, (a, b) => a == b, (a, b) => a != b, (a, b) => a === b, (a, b) => a !== b,
                          (a) => -a, (a) => +a, (a) => ~a, (a) => !a, (a) => { a++; return a; }, (a) => a--, (a) => { let b = a; b += 1; return b; }, (a) => typeof a, (a, b) => a && b, (a, b) => a || b, (a, b) => a ?? b];
                        const show = (v) => Object.is(v, -0) ? '-0' : typeof v === 'object' && v ? 'o' : typeof v + v;
                        functions.map((f) => { let h = 0; for (const a of values) for (const b of values) { const s = show(f(a, b)); for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0; } return h; }).join()
                        """,
                """
                        const shift = (x) => [x >>> 0, x >>> 32, x >>> 4294967296, x >>> 1, x >>> 33, x << 32, x >> 4294967297, x >>> -1, x << 31].join('/');
                        const join = (flag, a, b) => { let v = flag ? a : b; if (flag === 2) v = v + 1; const w = v; for (let i = 0; i < 2; i++) v = flag ? w : [w]; return typeof v + v; };
                        [shift(-3), shift(3), shift(2147483648), shift('-1'), shift(1.9), join(1, 2, 'a'), join(0, 2, 'a'), join(2, 2.5, null), join(0, 1, undefined), join(2, 'z', 0), join(1, true, 1)].join()
                        """,
                """
                        const sum = (list) => { let s = 0; for (let i = 0; i < list.length; i++) s += list[i]; return s; };
                        const drain = (n, s) => { while (n > 0) { s += n; if (n === 3) s = s + 'x'; n--; } return s; };
                        const spin = (o) => { for (;;) { if (o.n-- <= 0) return o; o.s += o.n & 1 ? 1 : 'y'; } };
                        const step = (n) => { let i = 2147483640, s = 0; while (n-- > 0) { i++; s = i; } return s; };
                        const down = (n) => { let i = -2147483645; while (n-- > 0) i--; return i; };
                        const product = (n) => { let p = 1; for (let i = 1; i <= n; i++) p *= i; return p; };
                        [sum([1, 2, 3]), sum([1.5, 2]), sum(['a', 1]), sum([1, , 3]), sum([2147483647, 1]), sum([[1], 2]), sum('12'), sum({ length: 2, 0: 5, 1: 6 }), drain(6, 0), drain(5, 'a'), drain(4, 1.5), drain(0, null), spin({ n: 5, s: 0 }).s, spin({ n: 2, s: null }).s, step(20), down(20), product(12), product(13), product(25), product(171)].join()
                        """,
                """
                        const big = (a, b) => { const r = a * b + a; return r > b ? r - b : -r; };
                        const mixed = (a, b) => { try { return a + b; } catch (e) { return e.name; } };
                        [big(3n, 4n), big(3, 4), big(2n ** 70n, 5n), big(0.5, 9), mixed(1n, 2), mixed(1n, 2n), mixed('a', 2n), mixed(1n, '')].join()
                        """);
    }

    @Test
    public void testClosures() {
        assertStringWithJavet(
                """
                        const counter = () => { let n = 0; return { up: () => ++n, down: () => --n, read: () => n }; };
                        const a = counter(), b = counter();
                        for (let i = 0; i < 5; i++) { a.up(); if (i & 1) b.down(); }
                        const each = (n) => { const list = []; for (let i = 0; i < n; i++) { let j = i * 2; list.push(() => i + ':' + j++); } return list; };
                        const kept = each(4);
                        const compose = (...fs) => (x) => fs.reduce((v, f) => f(v), x);
                        const change = (x) => { const set = (y) => { x = y; }; set(x + 1); set(x + 'b'); return x; };
                        [a.read(), b.read(), kept.map((f) => f() + f()).join(), compose((x) => x + 1, (x) => x * 2, String)(4), change(1), change('a')].join('|')
                        """,
                """
                        const make = function self(n) { return n === 0 ? () => typeof self : self(n - 1); };
                        function Outer(x) { this.x = x; const inner = () => [this.x, typeof new.target, arguments.length].join('/'); return { inner, call() { return inner() + this.y; }, y: 'y' }; }
                        const made = new Outer(5, 6), called = Outer.call({ x: 'z' }, 1);
                        const seen = Reflect.construct(function () { this.t = (() => new.target === Array)(); }, [], Array);
                        [make(3)(), made.inner(), made.call(), called.inner(), seen.t].join()
                        """,
                """
                        const attempt = (f) => { try { return f(); } catch (e) { return e.name + ': ' + e.message; } };
                        const early = () => { const read = () => late; read(); let late = 1; };
                        const write = () => { const set = () => { fixed = 2; }; const fixed = 1; set(); };
                        const loop = () => { const list = []; for (let i = 0; i < 3; list.push(() => i), i++) list.push(() => i); return list.map((f) => f()).join(''); };
                        const nested = () => { let s = ''; for (const x of 'ab') { const f = () => { s += x; const g = () => { s += x + s.length; }; g(); }; f(); f(); } return s; };
                        [attempt(early), attempt(write), attempt(early), attempt(write), loop(), loop(), nested()].join('|')
                        """);
    }

    @Test
    public void testConstructors() {
        assertStringWithJavet(
                """
                        function Point(x, y) { if (!new.target) return new Point(x, y); this.x = x; this.y = y; if (x === 'other') return { x: 'replaced', y }; if (x === 'number') return 5; }
                        Point.prototype.sum = function () { return this.x + this.y; };
                        const list = [];
                        for (const x of [1, 2.5, 'a', 'other', 'number', null]) { const p = new Point(x, 1); list.push(p.sum ? p.sum() : p.x, p instanceof Point, Point(x, 2) instanceof Point); }
                        list.join()
                        """,
                """
                        class A { #secret = 1; static made = 0; list = [this.tag]; constructor(...args) { A.made += args.length; this.kind = new.target.name; } get tag() { return 'A'; } bump() { return this.#secret++; } static peek(o) { return #secret in o ? o.#secret : 'none'; } }
                        class B extends A { extra = this.kind + 1; get tag() { return 'B'; } constructor(a) { const arrow = () => super(a, a); arrow(); this.last = arrow.name; } bump() { return super.bump() + 100; } }
                        class C extends B { }
                        const all = [new A(), new B(1), new C(2), new A(1, 2, 3)];
                        [all.map((o) => [o.kind, o.list, o.extra, o.last, o.bump(), o.bump(), A.peek(o)].join('/')).join(), A.made, A.peek({})].join()
                        """,
                """
                        const attempt = (f) => { try { return f(); } catch (e) { return e.name + ': ' + e.message; } };
                        class A { constructor(x) { this.x = x; } }
                        class Late extends A { constructor() { this.x = 1; super(); } }
                        class Twice extends A { constructor() { super(1); super(2); } }
                        class Never extends A { constructor() { } }
                        class Odd extends A { constructor(v) { super(); return v; } }
                        const calls = [() => A(1), () => new Late(), () => new Twice(), () => new Never(), () => new Odd(1), () => new Odd({ x: 'o' }).x, () => new Odd().x, () => new A(7).x, () => Reflect.construct(A, [8], Odd) instanceof Odd];
                        calls.map(attempt).join('|') + calls.map(attempt).join('|')
                        """);
    }

    /** A host can use up the stack, or limit it. Nothing else than the usual error comes out of generated code. */
    @Test
    public void testEndOfTheStack() throws Exception {
        List<String> results = new ArrayList<>();
        for (int size = 300_000; size < 340_000; size += 7_777) {
            Thread thread = new Thread(null, () -> {
                try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                    results.add(context
                            .eval("""
                                    const functions = [];
                                    for (let k = 0; k < 3000; k++) functions.push(new Function('go', 'k', 'const x = ' + k + '; try { return go(k + 1) + x; } finally { go.done++; }'));
                                    const go = (k) => functions[k](go, k);
                                    go.done = 0;
                                    let name = '';
                                    try { go(0); } catch (e) { name = e.name; }
                                    const deep = (n) => { try { return deep(n + 1); } catch (e) { return e instanceof RangeError ? n : e; } };
                                    const plain = (n) => n === 0 ? 0 : 1 + plain(n - 1);
                                    let entered = 0, left = 0;
                                    const both = () => { entered++; try { both(); } finally { left++; } };
                                    try { both(); } catch (e) { name += e.name; }
                                    [name, go.done > 10, deep(0) > 10, plain(20), left > entered / 2].join()
                                    """)
                            .toString());
                } catch (Throwable e) {
                    results.add(e.toString());
                }
            }, "end of the stack", size);
            thread.start();
            thread.join();
        }
        assertThat(results).hasSize(6).containsOnly("RangeErrorRangeError,true,true,20,true");
        for (int depth : new int[]{50, 500}) {
            try (JSRuntime runtime = new JSRuntime(
                    new JSRuntimeOptions().setLoopCompilationThreshold(0).setMaxCallDepth(depth));
                    JSContext limited = runtime.createContext()) {
                assertThat(limited.eval("""
                        let calls = 0;
                        const forever = () => { calls++; forever(); };
                        let name;
                        try { forever(); } catch (e) { name = e.name; }
                        name + calls""").toString()).isEqualTo("RangeError" + (depth - 1));
            }
        }
    }

    /** The frames in a stack trace, and what a sloppy function shows of its caller. */
    @Test
    public void testFrames() {
        assertStringWithJavet(
                """
                        const lines = (e) => e.stack.split('\\n').slice(1, 5).map((line) => line.trim().replace(/\\(.*?(:\\d+:\\d+)\\)/, '$1')).join('/');
                        function inner(x) {
                          if (x > 1) throw new Error('inner');
                          return x;
                        }
                        const outer = (x) => { let s = 0; for (let i = 0; i <= x; i++)
                          s += inner(i);
                          return s; };
                        class Tree { visit(x) { return outer(x); } static start(x) { return new Tree().visit(x); } }
                        const log = [];
                        for (let i = 0; i < 4; i++) { try { log.push(Tree.start(i)); } catch (e) { log.push(lines(e)); } }
                        log.join('|')
                        """,
                """
                        function show() { return [show.arguments === null, show.arguments?.length, show.caller?.name].join('/'); }
                        function middle(a, b) { a = 'new'; const s = show(1, 2, 3); return s + [middle.arguments.length, middle.arguments[0], middle.arguments[1]].join('/'); }
                        let result;
                        try { result = [middle(1, 2), middle(1), middle.arguments, show()].join(); } catch (e) { result = e.name; }
                        result
                        """);
    }

    /** Some functions stay in the interpreter, and so do calls of the others from there. */
    @Test
    public void testFunctionsWithoutCode() {
        assertThat(compiles("(a, b) => a + b", JSNumber.of(1), JSNumber.of(2))).isTrue();
        assertThat(compiles(
                "function (a) { try { return a.b.c; } catch (e) { return [...arguments]; } finally { a = 1; } }"))
                .isTrue();
        assertThat(compiles("function (a) { return eval('a'); }")).isFalse();
        assertThat(compiles("function* () { yield 1; }")).isFalse();
        StringBuilder large = new StringBuilder("(a) => { let s = 0;");
        for (int i = 0; i < 2000; i++) {
            large.append(" if (a === ").append(i).append(") s += ").append(i).append(";");
        }
        assertThat(compiles(large.append(" return s; }").toString(), JSNumber.of(1999))).isFalse();
        assertStringWithJavet(
                """
                        const add = (a, b) => a + b;
                        function dynamic(code, a) { let local = 3; return add(eval(code), local); }
                        function* walk(n) { for (let i = 0; i < n; i++) { const got = yield add(i, n); if (got) i = add(i, got); } return add('done', n); }
                        const all = (n) => { const it = walk(n), list = []; for (let r = it.next(); !r.done; r = it.next(list.length === 2 ? 1 : 0)) list.push(r.value); return list.join('') + [...walk(2)].join(''); };
                        [dynamic('a + local', 1), dynamic('local = 10', 1), dynamic('"x"', 1), all(5), all(0)].join()
                        """,
                """
                        const log = [];
                        const add = (a, b) => { log.push(a); return a + b; };
                        const later = async (n) => { let s = 0; for (let i = 0; i < n; i++) s = add(s, await add(i, 1)); return s; };
                        const run = async () => { try { log.push(await later(4), await later('2')); await (async () => { throw add('e', 1); })(); } catch (e) { log.push(e); } finally { log.push('end'); } };
                        run().then(() => log.join())
                        """);
    }

    /** Host code can throw, handle an exception of the script, or ask for the variables of its caller. */
    @Test
    public void testHostFunctions() {
        JSObject global = context.getGlobalObject();
        JSNativeFunction fails = new JSNativeFunction(context, "fails", 0, (childContext, thisArg, arguments) -> {
            throw new JSTypeErrorException("boom");
        });
        global.set("fails", fails);
        global.set("attempt", new JSNativeFunction(context, "attempt", 1, (childContext, thisArg, arguments) -> {
            try {
                return ((JSFunction) arguments[0]).call(childContext, JSUndefined.INSTANCE, JSValue.NO_ARGS);
            } catch (JSVirtualMachineException e) {
                childContext.clearPendingException();
                return new JSString("handled");
            }
        }));
        global.set("look", new JSNativeFunction(context, "look", 1, (childContext, thisArg, arguments) -> childContext
                .evalDirect(arguments[0].toString(), "<host>", false)));
        assertThat(context
                .eval("""
                        const o = Object.defineProperty({}, 'bad', { get: fails, set: fails });
                        const attempts = [() => o.bad, () => { o.bad = 1; }, () => o['b' + 'ad'], () => { o['b' + 'ad'] = 1; }, () => { const { bad } = o; return bad; }, () => fails(), () => [1].map(fails), () => `${{ toString: fails }}`];
                        const run = (f) => { try { return f(); } catch (e) { return e.name + e.message; } };
                        const log = attempts.map(run);
                        log.push(run(() => attempt(() => null.x)), run(() => attempt(() => { throw 1; })), run(() => attempt(() => 'fine')));
                        log.join()""")
                .toString()).isEqualTo("TypeErrorboom,".repeat(8) + "handled,handled,fine");
        assertThat(context
                .eval("""
                        const add = (a, b) => a + b;
                        const peek = (a, code) => { let hidden = add(a, 1); for (let i = 0; i < 300; i++) hidden += i & 1; return look(code) + ',' + hidden; };
                        [peek(1, 'hidden * 2'), peek(2, 'hidden = a'), peek(3, 'var more = 5; more')].join()""")
                .toString()).isEqualTo("304,152,2,2,5,154");
        // This function has lost its variables to generated code. The next one has not.
        context.getRuntime().close();
        context = createRuntime().createContext();
        context.getGlobalObject().set("look", new JSNativeFunction(context, "look", 0,
                (childContext, thisArg, arguments) -> childContext.evalDirect("local", "<host>", false)));
        assertThat(context.eval("""
                const o = Object.defineProperty({}, 'seen', { get: look });
                const read = (local) => { local++; try { return o.seen; } catch (e) { return e.name; } };
                [read(1), read(2)].join()""").toString()).isEqualTo("Error,3");
        assertThatThrownBy(() -> context.eval("const bad = () => missing.x; bad()")).isInstanceOf(JSException.class)
                .hasMessageContaining("missing is not defined");
    }

    /** A host stops a script in a loop or a recursion. The script cannot catch that. */
    @Test
    public void testInterrupts() {
        for (long hot : new long[]{0, WARM}) {
            threshold = hot;
            for (String source : new String[]{"const run = () => { let i = 0; while (true) i++; }; run",
                    "const run = () => { let i = 0; while (true) { try { i++; } catch (e) { return e; } finally { i--; } } }; run",
                    "const again = (n) => n === 0 ? 0 : again(n - 1); const run = () => { for (;;) { try { again(50); } catch (e) { } } }; run",
                    "const run = () => { for (const x of { [Symbol.iterator]() { return { next: () => ({ value: 1 }) }; } }) { x.y; } }; run",
                    "let text = 'a'; const find = (d) => d ? find(d - 1) : text.indexOf('b'); for (let i = 0; i < 700; i++) find(1); text = 'a'.repeat(1 << 20); const run = () => { let s = 0; for (let i = 0; i < 1e5; i++) s += find(2); return s; }; run",
                    "let text = 'a'; const change = (d) => d ? change(d - 1) : text.toUpperCase(); for (let i = 0; i < 700; i++) change(1); text = 'a'.repeat(1 << 20) + 'z'; const run = () => { let s = 0; for (let i = 0; i < 1e5; i++) s += change(2).length; return s; }; run"}) {
                try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                    JSBytecodeFunction run = (JSBytecodeFunction) context.eval(source);
                    Thread host = new Thread(() -> {
                        try {
                            Thread.sleep(50);
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                        runtime.requestInterrupt();
                    });
                    host.start();
                    assertThatThrownBy(() -> run.call(context, JSUndefined.INSTANCE)).as(source)
                            .isInstanceOf(JSTerminationException.class);
                    runtime.clearInterrupt();
                    assertThat(context.getVirtualMachine().valueStack.getStackTop()).isZero();
                    assertThat(context.eval("const f = (x) => x * 2; f(21)")).isEqualTo(JSNumber.of(42));
                }
            }
        }
    }

    @Test
    public void testIteration() {
        assertStringWithJavet(
                """
                        const source = (n, log) => ({ [Symbol.iterator]() { let i = 0; return { next() { log.push(i); if (i === 7) throw 'next'; return { value: i, done: i++ >= n }; }, return() { log.push('return'); if (n === 5) throw 'close'; return {}; } }; } });
                        const walk = (n, how) => {
                          const log = [];
                          const inner = () => { for (const x of source(n, log)) { if (x === 1 && how === 'break') break; if (x === 1 && how === 'return') return 'r' + x; if (x === 2 && how === 'throw') throw 'body'; if (how === 'continue') continue; log.push('b' + x); } return 'end'; };
                          try { log.push(inner()); } catch (e) { log.push(e); }
                          return log.join('');
                        };
                        ['none', 'break', 'return', 'throw', 'continue'].map((how) => [3, 5, 9].map((n) => walk(n, how)).join()).join('|')
                        """,
                """
                        const log = [];
                        const source = (n) => ({ [Symbol.iterator]() { let i = 0; return { next: () => ({ value: i, done: i++ >= n }), return: () => { log.push('close' + i); return {}; } }; } });
                        const take = (list) => { const [a, b = 'd', ...c] = list; return [a, b, c.length].join('/'); };
                        const two = (list) => { let a, b; [a, , b] = list; return a + '/' + b; };
                        const deep = ({ a: { b = 1 } = {}, ...rest }) => b + Object.keys(rest).join('');
                        log.push(take([1, 2, 3, 4]), take([]), take('ab'), take(new Set([7])), take(source(5)), two(source(5)), two([1]), two(source(1)), deep({ c: 1 }), deep({ a: { b: 5 }, d: 1, e: 2 }));
                        try { take(null); } catch (e) { log.push(e.message); }
                        try { deep(); } catch (e) { log.push(e.name); }
                        log.join()
                        """,
                """
                        const log = [];
                        const show = (f) => { try { log.push(f().join('/')); } catch (e) { log.push(e.name ?? e); } };
                        const choose = (c, o) => { let a, b, d; [a, b] = c || [3, 4]; [b, d] = o.range ?? [b, 10]; const [e, f = 7] = c ? [1] : [a, 2]; return [a, b, d, e, f]; };
                        const swap = (a, b, fails) => { try { if (fails) null.x; } catch (e) { [a, b] = [b, a]; } return [a, b]; };
                        for (let i = 0; i < 3; i++) { show(() => choose(0, {})); show(() => choose([5, 6], { range: [8, 9] })); show(() => swap(1, 2, i & 1)); }
                        const iterators = Object.getPrototypeOf([][Symbol.iterator]());
                        const target = (fails) => ({ set x(v) { log.push('x' + v); iterators.return = function () { log.push('return'); return {}; }; if (fails) throw 'E'; }, set y(v) { log.push('y' + v); } });
                        for (const store of [(o) => { [o.x, o.y] = [1]; }, (o) => { [o.x] = []; }, (o) => { [o.x, o.y] = [1, 2]; }, (o) => { [o.x, , o.y] = [1, 2, 3, 4]; }])
                          for (const fails of [false, true]) { try { store(target(fails)); } catch (e) { log.push(e); } finally { delete iterators.return; } }
                        log.join()
                        """,
                """
                        const total = (list) => { let s = 0; for (const x of list) s += x; return s; };
                        const pairs = (map) => { let s = ''; for (const [k, v] of map) s += k + v; return s; };
                        const names = (o) => { let s = ''; for (const k in o) { s += k; if (k === 'b') delete o.c; } return s; };
                        const log = [total([1, 2, 3]), total(new Set([1, 2])), total('abc'), total([1, , 3]), total(new Uint8Array([1, 300])), pairs(new Map([[1, 'a'], ['x', 2]])), pairs(Object.entries({ q: 1 })), names({ a: 1, b: 2, c: 3 }), names('xy'), names(null), names([5, 6])];
                        const growing = [1]; let s = 0;
                        const grow = () => { for (const x of growing) { s += x; if (growing.length < 6) growing.push(x + 1); } };
                        grow();
                        log.push(s);
                        const original = Array.prototype[Symbol.iterator];
                        Array.prototype[Symbol.iterator] = function () { return original.call(this.map((x) => x * 10)); };
                        try { log.push(total([1, 2, 3]), Math.max(...[1, 2])); } finally { Array.prototype[Symbol.iterator] = original; }
                        log.push(total([1, 2, 3]));
                        log.join()
                        """);
    }

    /** The interpreter hands a loop over in the middle of a function, and gets it back where the types change. */
    @Test
    public void testLoopsOfTheInterpreter() {
        assertStringWithJavet("""
                let text = '', total = 0;
                const items = [];
                class Item { constructor(v) { this.v = v; } get double() { return this.v * 2; } }
                for (let i = 0; i < 1500; i++) {
                  const item = new Item(i % 7 === 0 ? 'x' : i);
                  if (i % 100 === 99) items.push(() => item.v + i);
                  total += i > 1200 ? item.v : item.double || 0;
                  if (i % 500 === 0) text += typeof total;
                }
                [text, String(total).length, items.map((f) => f()).join()].join('|')
                """, """
                const log = [];
                outer: for (let i = 0; i < 700; i++) {
                  let j = 0;
                  while (true) {
                    try {
                      j++;
                      if (j === 3 && i % 3 === 0) continue outer;
                      if (j > 4) break;
                      if (i === 650 && j === 2) throw new Error('late');
                    } catch (e) {
                      log.push(e.message + i);
                      break outer;
                    } finally {
                      if (i % 200 === 199 && j === 1) log.push('f' + i);
                    }
                  }
                  if (i % 300 === 299) { log.push(j); }
                }
                log.join()
                """, """
                const run = (n, late) => {
                  let value = 0, list = [1, 2, 3, 4], key = 0;
                  for (let i = 0; i < n; i++) {
                    value += list[key];
                    key = (key + 1) & 3;
                    if (i === late) { list = ['a', 2.5, , null]; value = '' + value; }
                    if (i === late + 40) { value = value.length; list = { 0: 1, 1: 1, 2: 1, 3: 1 }; }
                  }
                  return value;
                };
                [run(900, -100), run(900, 500), run(900, 700), run(900, 5000)].join()
                """,
                """
                        const log = [];
                        const spin = (n, how) => {
                          for (let i = 0; i < 3; i++) {
                            try {
                              try { if (how === 1) return 'returned' + i; if (how === 2) throw 'thrown' + i; if (how === 3) continue; if (how === 4) break; }
                              finally { let s = 0; for (let j = 0; j < n; j++) s = (s + j) & 1023; log.push(s); }
                              log.push('after');
                            } catch (e) { log.push(e); } finally { for (const x of [1, 2, 3]) { if (x === 2 && how === 5) break; for (let k = 0; k < n; k += 2) log.last = k + x; } }
                          }
                          return 'end' + log.last;
                        };
                        for (const how of [0, 1, 2, 3, 4, 5]) log.push(spin(700, how));
                        log.join()
                        """);
    }

    @Test
    public void testObjects() {
        assertStringWithJavet(
                """
                        const read = (o, k) => o[k], write = (o, k, v) => { o[k] = v; return o[k]; };
                        const list = [1, , 'c', { d: 4 }];
                        const things = [list, 'text', new Uint8Array([9, 8]), { 0: 'zero', a: 'A', get b() { return this.a; } }, 5, new Map(), (x, y) => x];
                        const keys = [0, 1, 2, -1, 7, 1.5, '0', 'a', 'b', 'length', 'size', Symbol.iterator];
                        const show = (v) => typeof v === 'object' ? 'o' : typeof v === 'function' ? 'f' : String(v);
                        const reads = things.map((t) => keys.map((k) => show(read(t, k))).join('/')).join();
                        const writes = [write([1, 2], 0, 'x'), write([1, 2], 2, 3), write([1, 2], 9, 3), write([], -1, 4), write({}, 'a', 5), write(new Uint8Array(2), 0, 300), write(new Uint8Array(2), 5, 3), write([1.5], 0, null), write([1, 2, 3], 'length', 1)].map(show).join();
                        reads + '|' + writes
                        """,
                """
                        'use strict';
                        const attempt = (f) => { try { return String(f()); } catch (e) { return e.name + ': ' + e.message; } };
                        const frozen = Object.freeze({ a: 1, list: Object.freeze([1, 2]) });
                        const calls = [() => { frozen.a = 2; }, () => { frozen.b = 2; }, () => { frozen.list[0] = 5; }, () => { frozen.list[2] = 5; }, () => delete frozen.a, () => { ({ get x() { return 1; } }).x = 2; }, () => { undeclared = 1; }, () => { null.a = 1; }, () => { (5).a = 1; }, () => frozen.a + frozen.list[1]];
                        calls.map(attempt).join('|') + calls.map(attempt).join('|')
                        """,
                """
                        const make = (i) => ({ i, ['k' + i]: i * 2, get twice() { return this.i * 2; }, set twice(v) { this.i = v; }, method() { return this.i + 1; }, ...(i & 1 ? { odd: true } : null), nested: { list: [i, [i]] } });
                        const log = [];
                        for (let i = 0; i < 4; i++) {
                          const o = make(i);
                          o.twice = o.twice + 1;
                          o.count ??= 5; o.count += o.method(); o.none?.x.y; delete o['k' + i];
                          o.nested.list[1][0]++;
                          log.push(JSON.stringify(o), 'odd' in o, o?.nested?.list?.length, `${o.i}-${o.count}`);
                        }
                        log.join()
                        """,
                """
                        const log = [];
                        const key = (name) => ({ toString() { return name; } }), noted = (name) => ({ toString() { log.push('key ' + name); return name; } });
                        const change = (o, k) => { o[k]++; o[k] += 2; ++o[k]; o[k] ??= 5; o[k] ||= 'or'; return [o[k], o[k]--, delete o[k], k in o].join('/'); };
                        const once = (o, k) => [o[k], k in o, o[k] = 3, delete o[k], (({ [k]: x }) => x)(o)].join('/');
                        const attempt = (f) => { try { return f(); } catch (e) { return e.name + ': ' + e.message; } };
                        const run = () => [change({ a: 1 }, 'a'), change({ a: 1 }, key('a')), change([1, 2], 1), change([1, 2], '0'), change([1, 2], key('1')), change({}, 'b'), change({ c: -4 }, 'c'), change({ c: 'x' }, 'c'), change({ [Symbol.iterator]: 5 }, Symbol.iterator),
                          attempt(() => change(null, key('d'))), attempt(() => change(undefined, 'e')), once({ f: 6 }, noted('f')), once([1, 2], noted('1')), once({}, 'f')];
                        [...run(), ...run(), log].join()
                        """,
                """
                        class Box { #value = 1; static #made = 0; constructor() { Box.#made++; } #next() { return ++this.#value; } get #twice() { return this.#value * 2; } set #twice(v) { this.#value = v / 2; }
                          static read(o) { return o.#value; } static write(o, v) { o.#value = v; return o.#value; } static add(o) { return o.#value++ + ++o.#value; } static call(o) { return o.#next(); }
                          static half(o, v) { o.#twice = v; return o.#twice + o.#value; } static has(o) { return #value in o; } static replace(o) { o.#next = 1; } static get made() { return Box.#made; } }
                        const attempt = (f) => { try { return f(); } catch (e) { return e.name + ': ' + e.message; } };
                        const things = [new Box(), {}, null, 'text', new Box()];
                        const calls = [Box.read, (o) => Box.write(o, 5), Box.add, Box.call, (o) => Box.half(o, 7), Box.has, Box.replace];
                        const run = () => things.map((o) => calls.map((f) => attempt(() => f(o))).join('/')).join();
                        [run(), run(), Box.made].join('|')
                        """);
    }

    /** An exception that leaves the code of another realm is over once somebody has caught it. */
    @Test
    public void testRealms() {
        for (long hot : new long[]{0, WARM}) {
            threshold = hot;
            context.getRuntime().close();
            context = createRuntime().createContext();
            try (JSContext other = context.getRuntime().createContext()) {
                context.getGlobalObject().set("other", other
                        .eval("""
                                ({ Checked: class { constructor(v) { this.v = v; if (v === 'bad') null.y; } }, Plain: function (v) { if (v === 'bad') null.y; this.v = v; }, call: (f, x) => f(x), list: (n) => [n] })"""));
                assertThat(context
                        .eval("""
                                const test = (i) => {
                                  const { Checked, Plain, call, list } = other;
                                  class Sub extends Checked { }
                                  let s = '';
                                  for (const type of [Checked, Plain, Sub]) { s += new type(i).v; try { new type('bad'); s += 'none'; } catch (e) { s += e.name + (e instanceof TypeError); } }
                                  return s + call((x) => x + 1, i) + (list(i) instanceof Array);
                                };
                                const results = new Set();
                                for (let i = 0; i < 700; i++) results.add(test(5));
                                [...results].join()""")
                        .toString()).isEqualTo("5TypeErrorfalse5TypeErrorfalse5TypeErrorfalse6false");
            }
        }
    }

    /** A function whose operators work on something else than numbers gets other code instead of none. */
    @Test
    public void testTextComparisons() {
        threshold = WARM;
        assertStringWithJavet(
                """
                        const functions = [(x, y) => x < y ? -1 : x > y ? 1 : 0, (x, y) => x <= y, (x, y) => x >= y, (x, y) => x == y, (x, y) => x != y, (x, y) => x == y ? 1 : x < y ? 2 : 3];
                        const long = 'abc'.repeat(20) + 'd', values = ['a', 'b', 'ab', '', '10', '9', long, 'abc'.repeat(20) + 'e', 5, 10, null, undefined, true, NaN, 5n, { toString: () => 'b' }, ['a'], 'Z', 'ä', '\\u{1F600}', '\\uFFFF'];
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const x = values[i % 7], y = values[(i * 3 + 1) % 8];
                            for (const f of functions) s = (s * 3 + f(x, y)) | 0;
                          }
                          return s;
                        };
                        const all = () => values.map((x) => values.map((y) => functions.map((f) => Number(f(x, y))).join('')).join(' ')).join('/');
                        const errors = () => functions.map((f) => { try { return f(Symbol.iterator, 'a'); } catch (e) { return e.message; } }).join();
                        [run(3000), all(), run(3000), all(), errors()].join('|')
                        """);
        // The last one has more such operators than there are attempts with assumptions.
        for (String source : new String[]{"(x, y) => x < y ? -1 : x > y ? 1 : 0", "(x, y) => x == y", "(x) => +x",
                "(x, y) => [x < y, x > y, x <= y, x >= y, x - y, y - x, x * y, x / y, x % y, -x, +y, x & y, x | y, x ^ y, ~x, x << 1, y >> 1, x == y, x != y, x - 1]"}) {
            JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
            JSString left = new JSString("12");
            JSString right = new JSString("13");
            for (int i = 0; i < 3000; i++) {
                function.call(context, JSUndefined.INSTANCE, left, right);
            }
            assertThat(function.getTemplate().compiled).as(source).isNotNull();
        }
    }

    /** Leave blocks with {@code finally} in every way, also from inside of each other. */
    @Test
    public void testTryAndFinally() {
        assertStringWithJavet(
                """
                        const run = (how, log) => {
                          const inner = () => {
                            for (let i = 0; i < 3; i++) {
                              try {
                                try {
                                  if (how === 'return') return 'r' + i;
                                  if (how === 'continue') continue;
                                  if (how === 'break') break;
                                  if (how === 'throw') throw 't' + i;
                                  log.push(i);
                                } finally {
                                  log.push('f' + i);
                                  if (how === 'override') return 'o' + i;
                                  if (how === 'again') throw 'a' + i;
                                }
                              } catch (e) {
                                log.push('c' + e);
                                if (i === 1) return 'caught';
                              } finally {
                                log.push('g');
                              }
                            }
                            return 'end';
                          };
                          log.push(inner());
                          return log.join('');
                        };
                        ['none', 'return', 'continue', 'break', 'throw', 'override', 'again'].map((how) => run(how, [])).join('|')
                        """,
                """
                        var last = 0;
                        const run = (jobs, how) => {
                          for (let k = 0; k < 2; k++) {
                            try { jobs.push(1); last = jobs.length; if (how === 'return') return 'returned' + k; if (how === 'continue') continue; if (how === 'break') break; if (how === 'throw') throw 'thrown'; }
                            finally { let n = 0; for (const job of jobs) { JSON.stringify(job); n++; } for (let i = 0; i < 600; i++) n += i & 1; last += n; }
                          }
                          return 'end' + last;
                        };
                        ['return', 'continue', 'break', 'throw', 'none'].map((how) => { try { return run(Array.from({ length: 900 }, () => ({})), how); } catch (e) { return e; } }).join()
                        """,
                """
                        const parse = (text) => { try { return JSON.parse(text).v; } catch { return 'bad'; } };
                        const value = (x) => { let y = x; try { y = y.a.b; } catch (e) { y = e instanceof TypeError ? 'type' : e; } finally { y += '!'; } return y; };
                        const rethrow = (x) => { try { try { throw x; } catch (e) { e.seen = (e.seen || 0) + 1; throw e; } finally { x.last = 'inner'; } } catch (e) { return e.seen + e.last; } };
                        [parse('{"v":5}'), parse('{'), parse('null'), value({ a: { b: 1 } }), value({ a: null }), value(5), rethrow({}), rethrow({ seen: 4 })].join()
                        """,
                """
                        const attempt = (f) => { try { return f(); } catch (e) { return e.name + ': ' + e.message; } };
                        const read = (early) => { if (early) return x + 1; let x = 5; return x; };
                        const assign = (early) => { if (early) x = 1; let x = 5; return x; };
                        const type = (early) => { if (early) return typeof x; const x = 5; return typeof x; };
                        const choose = (k) => { switch (k) { case 0: let y = 1; return y; case 1: y = 2; return y; default: return typeof y; } };
                        const block = () => { const list = []; for (let i = 0; i < 3; i++) { try { if (i) list.push(z); } catch (e) { list.push(e.name); } let z = i; list.push(z); } return list.join('/'); };
                        [false, true, false, true].map((early) => [attempt(() => read(early)), attempt(() => assign(early)), attempt(() => type(early))].join()).join('|') + [0, 1, 2, 0].map((k) => attempt(() => choose(k))).join() + block()
                        """);
    }

    /** The code reads and stores the numbers of a view itself, and the interpreter goes on where it cannot. */
    @Test
    public void testViews() {
        for (long threshold : new long[]{0, WARM}) {
            this.threshold = threshold;
            assertStringWithJavet(
                    """
                            class Reader {
                              constructor(buffer, little) { this.view = new DataView(buffer); this.at = 0; this.little = little; }
                              byte() { return this.view.getUint8(this.at++); }
                              short() { const x = this.view.getInt16(this.at, this.little); this.at += 2; return x; }
                              float() { const x = this.view.getFloat32(this.at, true); this.at += 4; return x; }
                              double() { const x = this.view.getFloat64(this.at); this.at += 8; return x; }
                            }
                            const buffer = new ArrayBuffer(40), view = new DataView(buffer);
                            const put = (v, at, x, little) => { v.setInt16(at, x, little); v.setFloat32(at + 2, x / 4, true); v.setFloat64(at + 6, -x); v.setUint8(at + 14, x); return v; };
                            const all = (r) => { let s = 0; for (let i = 0; i < 2; i++) s += r.short() + r.float() * 2 + r.double() + r.byte() * 3; return s; };
                            let s = 0;
                            for (let i = 0; i < 700; i++) {
                              put(view, 0, i * 100, (i & 1) === 0);
                              put(view, 15, i, i % 3);
                              s += all(new Reader(buffer, i % 5 < 2));
                            }
                            const log = [s];
                            const fails = (f) => { try { return f(); } catch (e) { return e.name; } };
                            log.push(fails(() => put(view, 30, 1)), fails(() => new Reader({})), fails(() => { const r = new Reader(buffer); r.at = 40; return r.byte() + ':' + r.at; }),
                              fails(() => view.getInt8('3')), fails(() => put(view, -1, 1)), fails(() => { view.setInt8(0, { valueOf() { return 7; } }); return view.getInt8(0); }));
                            DataView.prototype.getUint8 = function (at) { return at; };
                            log.push(fails(() => new Reader(buffer).byte()), fails(() => all(new Reader(buffer))));
                            log.join()
                            """,
                    """
                            const days = (d) => d.getUTCDate() + d.getUTCDay() * 100 + d.getTime() % 1000 + d.getHours() - d.getHours();
                            let s = 0;
                            for (let i = 0; i < 700; i++) s += days(new Date(i * 86400123));
                            const fails = (f) => { try { return f(); } catch (e) { return e.name; } };
                            [s, days(new Date(NaN)), fails(() => days({})), fails(() => days({ getUTCDate: Date.prototype.getUTCDate }))].join()
                            """);
        }
    }
}
