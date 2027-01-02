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
package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Properties of plain objects, arguments objects and arrays with an array index as their key, compared with V8. */
public class JSObjectElementsTest extends BaseJavetTest {
    /** Elements keep their order, attributes and values through every way to copy or list them. */
    @Test
    public void testCopiesAndLists() {
        assertStringWithJavet(
                """
                        const o = { b: 1, 7: 'seven', a: 2, 1: 'one', [Symbol('s')]: 3, 3000000000: 'big', 10: 'ten' };
                        [Object.keys(o).join(), Object.values(o).join(), Object.entries(o).join(';'), JSON.stringify(o),
                          JSON.stringify({ ...o }), JSON.stringify(Object.assign({ 7: 0, z: 1 }, o)), Reflect.ownKeys(o).length].join('|')
                        """,
                """
                        const o = { 5: { x: 1 }, 2: [1, , 3], 9: undefined, 4: () => 1, n: null, 1: 'q"' };
                        const { 2: list, n, ...rest } = o;
                        [JSON.stringify(o), JSON.stringify(o, null, 1), JSON.stringify(o, ['5', 'x', 1]), JSON.stringify(o, (k, v) => k === '2' ? 0 : v),
                          list.length, n, JSON.stringify(rest), Object.keys(rest).join()].join('|')
                        """,
                """
                        const o = { 1: 1, 2: 2, 3: 3, x: 4 }, log = [];
                        for (const k in o) { log.push(k); delete o[2]; o[9] = 9; if (k === '1') Object.defineProperty(o, 3, { writable: false }); }
                        const child = Object.create(o, { 0: { value: 0, enumerable: true }, 3: { value: 3, enumerable: true } });
                        for (const k in child) log.push(k);
                        log.join()
                        """,
                """
                        const copies = [], source = { 0: 'a', x: 1 };
                        for (let i = 0; i < 40; i++) { source[i] = i; const c = { ...source, y: i }; c[0] = 'changed'; copies.push(c); }
                        [source[0], Object.keys(copies[3]).join(), Object.keys(copies[39]).length, copies[5][5], copies[5][6], copies[39][0]].join('|')
                        """,
                """
                        const o = Object.fromEntries(Array.from({ length: 300 }, (_, i) => [(i * 7919) % 3001, i]));
                        for (let i = 0; i < 300; i += 2) delete o[(i * 7919) % 3001];
                        let s = 0;
                        for (const k in o) s = (s * 31 + o[k] + +k) | 0;
                        [s, Object.keys(o).length, Object.keys(o).every((k, i, l) => i === 0 || +l[i - 1] < +k)].join()
                        """);
    }

    /** A freeze or a seal leaves the elements where they are, with other attributes. */
    @Test
    public void testIntegrityLevels() {
        assertStringWithJavet(
                """
                        const attempt = (f) => { try { return JSON.stringify(f()); } catch (e) { return e.constructor.name + ': ' + e.message; } };
                        const make = { array: () => [1, 2, 3], holes: () => [1, , 3], object: () => ({ 0: 1, 2: 3, x: 4 }), far: () => { const a = [1]; a[200000] = 5; return a; } };
                        const lock = { none: (x) => x, freeze: Object.freeze, seal: Object.seal, prevent: Object.preventExtensions };
                        const use = {
                          describe: (o) => [Object.getOwnPropertyDescriptor(o, 0), Object.isFrozen(o), Object.isSealed(o)],
                          store: (o) => { o[0] = 9; return o[0]; }, add: (o) => { o[1] = 9; return Object.keys(o); }, append: (o) => { o[7] = 9; return Object.keys(o); },
                          remove: (o) => [delete o[0], Object.keys(o)], removeNone: (o) => [delete o[1], Object.keys(o)],
                          same: (o) => Object.defineProperty(o, 0, { value: o[0] })[0], other: (o) => Object.defineProperty(o, 0, { value: 7 })[0],
                          lock: (o) => Object.getOwnPropertyDescriptor(Object.defineProperty(o, 0, { writable: false }), 0),
                          getter: (o) => Object.defineProperty(o, 0, { get() { return 42; } })[0],
                          reflect: (o) => [Reflect.set(o, 0, 5), Reflect.deleteProperty(o, 0), Reflect.defineProperty(o, 0, { value: 3 }), Reflect.has(o, 0)],
                          shorten: (o) => { o.length = 0; return [o.length, Object.keys(o)]; }, shortenTo: (o) => [Reflect.set(o, 'length', 1), o.length],
                          push: (o) => [o.push(4), o.length], pop: (o) => [o.pop(), o.length], sort: (o) => o.sort((a, b) => b - a)[0], fill: (o) => o.fill(0)[0],
                          copy: (o) => { const c = { ...o }; c[0] = 5; c.z = 1; return [c[0], Object.isFrozen(c)]; },
                          inherit: (o) => { const c = Object.create(o); c[0] = 5; return [c[0], Object.keys(c)]; },
                          again: (o) => { Object.freeze(o); return [Object.isFrozen(o), Object.getOwnPropertyDescriptor(o, 0)]; },
                        };
                        const log = [];
                        for (const m in make) for (const l in lock) for (const u in use) log.push([m, l, u, attempt(() => use[u](lock[l](make[m]())))].join(' '));
                        log.join('\n')
                        """);
    }

    /** A number, its digits as a string and a string that only looks like a number. */
    @Test
    public void testKeys() {
        assertStringWithJavet(
                """
                        const o = {}, keys = [0, -0, 1, '1', '01', 1.5, '1.5', -1, '-0', 2147483647, 2147483648, 4294967294, 4294967295, 1e21, '', ' 1', true, null];
                        keys.forEach((k, i) => { o[k] = i; });
                        const log = [Object.keys(o).join()];
                        for (const k of keys) log.push(o[k], k in o, o.hasOwnProperty(k), Object.hasOwn(o, k));
                        for (const k of keys) log.push(delete o[k], k in o);
                        log.push(Object.keys(o).length);
                        log.join()
                        """,
                """
                        const o = { 1: 'a', 'b-c': 2, 0x10: 3, 1e3: 4, 1.5: 5, '7': 6, .5: 7, 1n: 8, '': 9, 3: () => 1, 'q': function () {}, 0: class {}, 'x y'() {} };
                        [Object.keys(o).join(), o[1], o[16], o[1000], o['1.5'], o[3].name, o.q.name, o[0].name, o['x y'].name].join('|')
                        """);
    }

    /** A property with other attributes is not an element, and can become one again or the other way round. */
    @Test
    public void testOtherAttributes() {
        assertStringWithJavet(
                """
                        const first = { get 1() { return 'getter'; }, 1: 7, x: 1 }, second = { 1: 7, get 1() { return 'getter'; } };
                        const third = { get 1() { return 'getter'; }, ...{ 1: 8, 2: 9 } }, fourth = { 2: 0, get 2() { return 5; }, 2: 6 };
                        const show = (o) => JSON.stringify([o[1], Object.getOwnPropertyDescriptors(o)]);
                        [first, second, third, fourth].map(show).join('\\n')
                        """,
                """
                        const o = { 1: 1, 2: 2, 3: 3, 4: 4 }, log = [];
                        Object.defineProperty(o, 2, { get() { log.push('get'); return 20; }, set(v) { log.push('set' + v); } });
                        Object.defineProperty(o, 3, { writable: false });
                        Object.defineProperty(o, 4, { enumerable: false });
                        Object.defineProperty(o, 5, { value: 5 });
                        o[2] = 7; o[3] = 7; o[4] = 7; o[5] = 7; o[1]++;
                        log.push(o[1], o[2], o[3], o[4], o[5], Object.keys(o), JSON.stringify(o), Object.values({ ...o }));
                        Object.defineProperty(o, 2, { value: 'again', writable: true });
                        Object.defineProperty(o, 4, { enumerable: true });
                        log.push(delete o[5], delete o[1], Object.keys(o), o[2], 1 in o, 5 in o);
                        log.join('|')
                        """);
    }

    /** A typed array has its elements in a buffer. */
    @Test
    public void testOwnElements() {
        assertStringWithJavet(
                """
                        const view = new Uint8Array(3), list = [1, , 3], args = (function () { return arguments; })(1, 2);
                        const keys = [0, '1', 2, 3, '01', -0, '-0', -1, 1.5, 'length', 'x'];
                        view.x = list.x = args.x = 1;
                        [view, list, args, new String('ab'), { 0: 1, 1.5: 2 }].map((o) => keys.map((k) => +Object.hasOwn(o, k) + 2 * o.hasOwnProperty(k) + 4 * (k in o))).join('|')
                        """);
    }

    /** An inherited element, setter or lock decides about a store, and about what a missing element reads as. */
    @Test
    public void testPrototypes() {
        assertStringWithJavet(
                """
                        'use strict';
                        const attempt = (f) => { try { return String(f()); } catch (e) { return e.constructor.name + ': ' + e.message; } };
                        const log = [];
                        const parent = { 1: 'p1', get 2() { return 'g2'; }, set 2(v) { log.push('set ' + v); } };
                        const top = Object.create(parent), child = Object.create(top);
                        top[3] = 't3';
                        log.push(child[1], child[2], child[3], child[4], 1 in child, 4 in child, Object.keys(child));
                        child[1] = 'c1'; child[2] = 'c2'; child[4] = 'c4';
                        log.push(child[1], child[2], child[4], parent[1], Object.keys(child));
                        Object.freeze(top);
                        log.push(attempt(() => { child[3] = 1; return child[3]; }), Object.keys(child));
                        const array = [1, , 3];
                        Object.setPrototypeOf(array, parent);
                        log.push(array[1], array.length, Array.prototype.map.call(array, (x) => x).join(), [].concat(array).length);
                        Object.prototype[6] = 'six';
                        try { log.push(({})[6], [][6], 6 in {}, [1, , 2].includes('six'), Object.keys({ 5: 1 })); } finally { delete Object.prototype[6]; }
                        log.push(({})[6], [][6], 6 in {});
                        log.join('|')
                        """);
    }

    /** Indices that are close to one another are in an array, others in a hash table, and a queue moves on. */
    @Test
    public void testSparseAndDense() {
        assertStringWithJavet(
                """
                        const queue = {}, log = [];
                        let head = 0, tail = 0, s = 0;
                        for (let i = 0; i < 2000; i++) { queue[tail++] = i; if (tail - head > 5) { s = (s * 3 + queue[head]) | 0; delete queue[head++]; } }
                        const far = {};
                        for (let i = 0; i < 200; i++) far[i * 100003] = i;
                        for (let i = 199; i >= 0; i -= 3) delete far[i * 100003];
                        const filled = {};
                        for (let i = 999; i >= 0; i--) filled[i] = i & 1 ? i : 'x' + i;
                        const list = [];
                        list[50000] = 'end'; list[3] = 3;
                        for (let i = 0; i < 20000; i++) list[i] = i;
                        [s, Object.keys(queue).join(), Object.keys(far).length, far[100003 * 4], far[100003 * 5], Object.values(far).reduce((a, b) => a + b),
                          Object.keys(filled).length, filled[998], filled[999], list.length, list[19999], list[20000], list[50000], Object.keys(list).length].join('|')
                        """);
    }

    @Test
    public void testStorage() {
        JSObject object = (JSObject) context.eval("({ 0: 1, 5: 2, x: 3 })");
        assertThat(object.hasUnboxedElements()).isTrue();
        assertThat(object.getElementIndices()).containsExactly(0, 5);
        assertThat(object.getPlainShape()).isNull();
        assertThat(object.getNamedShape().getPropertyCount()).isOne();
        assertThat(object.findElement(5)).hasToString("2");
        assertThat(object.findElement(4)).isSameAs(JSUndefined.INSTANCE);
        assertThat(object.testElement(4)).isSameAs(JSBoolean.FALSE);
        assertThat(object.acceptsElement(4)).isTrue();
        object.delete("0");
        object.delete("5");
        // Without elements, the shape has all properties again.
        assertThat(object.getPlainShape()).isSameAs(object.getNamedShape());
        JSArray frozen = (JSArray) context.eval("Object.freeze([1, 2])");
        assertThat(frozen.getDenseElement(1)).hasToString("2");
        assertThat(frozen.acceptsDenseElement(1)).isFalse();
        // Something else can have the element here, or runs script.
        for (String script : new String[]{"Object.create({ 3: 1 })", "Object.create(new Proxy({}, {}))",
                "new Proxy({}, {})", "new String('ab')", "Object.defineProperty({}, 1, { value: 1 })"}) {
            assertThat(((JSObject) context.eval(script)).findElement(4)).as(script).isNull();
        }
    }
}
