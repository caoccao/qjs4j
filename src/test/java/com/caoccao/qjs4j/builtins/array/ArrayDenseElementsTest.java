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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSString;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The dense fast paths of the array mutation builtins ({@code push}, {@code pop}, {@code shift}, {@code unshift},
 * {@code splice}, {@code reverse}, {@code fill}, {@code copyWithin}) and of the element copy behind {@code slice}.
 * <p>
 * Each fast path runs only while {@link JSArray#hasFastElements()} holds and must give exactly the result of the
 * generic per-element algorithm. The scripts cover both storage kinds (unboxed numbers and references), holes, and
 * every condition that sends a call back to the generic algorithm, each compared with V8.
 */
public class ArrayDenseElementsTest extends BaseJavetTest {
    @Test
    public void testAccessorsAndNonDefaultAttributesUseTheGenericAlgorithm() {
        assertStringWithJavet(
                """
                        var a = [1, 2, 3];
                        var reads = 0;
                        Object.defineProperty(a, 1, { get() { reads++; return 20; }, set(v) { this.seen = v; }, configurable: true });
                        var shifted = a.shift();
                        JSON.stringify([shifted, reads, a.length, Object.getOwnPropertyDescriptor(a, 0), a.seen])""",
                """
                        var a = [1, 2, 3];
                        Object.defineProperty(a, 0, { value: 1, writable: false, configurable: true });
                        var error;
                        try { a.reverse(); } catch (e) { error = e instanceof TypeError; }
                        JSON.stringify([error, a])""", """
                        var a = ['a', 'b', 'c'];
                        Object.defineProperty(a, 2, { get() { return 'got'; }, configurable: true });
                        JSON.stringify([a.slice(1), a.pop(), a.length])""");
    }

    @Test
    public void testAnUnwritableLengthUsesTheGenericAlgorithm() {
        assertStringWithJavet(
                """
                        var a = [1, 2, 3];
                        Object.defineProperty(a, 'length', { writable: false });
                        var results = [];
                        for (var op of [() => a.push(4), () => a.pop(), () => a.shift(), () => a.unshift(0), () => a.splice(0, 1)]) {
                          try { op(); results.push('ok'); } catch (e) { results.push(e.constructor.name); }
                        }
                        JSON.stringify([results, a.fill(7), a.reverse(), a.copyWithin(0, 1), a.length])""");
    }

    @Test
    public void testArrayLikeReceiversUseTheGenericAlgorithm() {
        assertStringWithJavet("""
                var o = { length: 3, 0: 'a', 1: 'b', 2: 'c' };
                var r = [Array.prototype.push.call(o, 'd'), Array.prototype.pop.call(o), Array.prototype.shift.call(o)];
                r.push(Array.prototype.unshift.call(o, 'z'), Array.prototype.reverse.call(o) === o);
                r.push(Array.prototype.splice.call(o, 1, 1, 'y', 'x'), Array.prototype.slice.call(o, 1));
                r.push(Array.prototype.pop.call({}), Array.prototype.shift.call({ length: 0 }), o);
                JSON.stringify(r)""", """
                var results = [];
                var throwing = { length: 1, get 0() { throw new RangeError('boom'); } };
                for (var op of [() => Array.prototype.pop.call(throwing), () => Array.prototype.shift.call(throwing),
                    () => Array.prototype.pop.call(Object.freeze({ length: 0 })),
                    () => Array.prototype.shift.call(Object.freeze(new String('')))]) {
                  try { op(); results.push('ok'); } catch (e) { results.push(e.constructor.name + ': ' + e.message); }
                }
                JSON.stringify(results)""");
        assertErrorWithJavet("Array.prototype.push.call({ length: 2 ** 53 - 2 }, 1, 2)",
                "Array.prototype.unshift.call({ length: 2 ** 53 - 1 }, 1)",
                "Array.prototype.splice.call({ length: 2 ** 53 - 1 }, 0, 0, 1)",
                "Array.prototype.push.call(Object.freeze({ length: 0 }), 1)",
                "var a = Object.freeze([1]); a.unshift(0)");
    }

    @Test
    public void testArraysThatAreNotDenseUseTheGenericAlgorithm() {
        assertStringWithJavet("""
                var a = [1, 2];
                a[1000000] = 'far';
                var shifted = a.shift();
                JSON.stringify([shifted, a.length, a[999999], a[0], a.pop(), a.length])""",
                """
                        var a = new Array(100000);
                        a[0] = 'first';
                        a[99999] = 'last';
                        var shifted = a.shift();
                        JSON.stringify([shifted, a.length, a[99998], a.push('x'), a[99999], a.unshift('y'), a[0], a.slice(1, 3)])""",
                """
                        var a = [];
                        a.length = 4294967295;
                        var noPush = a.push();
                        var error;
                        try { a.push(1); } catch (e) { error = e.constructor.name; }
                        JSON.stringify([noPush, error, a.length, a[4294967295]])""", """
                        var a = [];
                        a.length = 4294967294;
                        var error;
                        try { a.unshift(); a.splice(4294967293, 0, 1, 2); } catch (e) { error = e.constructor.name; }
                        JSON.stringify([error, a.length, a[4294967293], a[4294967294]])""");
    }

    /** A script often fills an array whose length it knows. The elements can go into dense storage as they come. */
    @Test
    public void testAssignmentsBelowTheLength() {
        assertStringWithJavet(
                """
                        const fill = (n, step, value) => {
                          const list = new Array(n);
                          for (let i = 0; i < n; i++) list[(i * step) % n] = value(i);
                          return [list.length, Object.keys(list).length, list[0], list[n >> 1], list[n - 1], list.indexOf(undefined)].join('/');
                        };
                        [fill(1500, 1, (i) => i * 2), fill(1500, 1499, (i) => i / 4), fill(1500, 7, (i) => 's' + i), fill(1500, 1, (i) => i > 900 ? { i } : i), fill(1500, 2, (i) => i), fill(1500, 1, (i) => i % 100 ? i : undefined)].join()
                        """,
                """
                        const list = new Array(1400);
                        for (let i = 0; i < 1400; i += 3) list[i] = i;
                        let seen = 0;
                        for (let i = 0; i < 1400; i++) if (i in list) seen += list[i]; else if (list[i] !== undefined) seen = NaN;
                        [seen, list.filter(() => true).length, list.length].join()
                        """,
                """
                        const log = [];
                        const fill = (list, n) => { let errors = 0; for (let i = 0; i < n; i++) { try { list[i] = i; } catch (e) { errors++; } } log.push([errors, list.length, Object.keys(list).length].join('/')); };
                        const locked = (n) => { const list = new Array(n); list[3] = 1; return list; };
                        for (const n of [10, 900]) {
                          fill(Object.freeze(locked(n)), n); fill(Object.seal(locked(n)), n); fill(Object.preventExtensions(locked(n)), n);
                          fill(Object.defineProperty(locked(n), 'length', { writable: false }), n + 2);
                          let stored = 0;
                          fill(Object.defineProperty(locked(n), 5, { set(v) { stored += v; }, configurable: true }), n);
                          log.push(stored);
                        }
                        log.join()
                        """,
                """
                        let log = '';
                        const fill = (list) => { for (let i = 0; i < list.length; i++) list[i] = i; return list; };
                        class Sub extends Array { }
                        Object.defineProperty(Sub.prototype, 7, { set(v) { log += ' sub' + v; } });
                        log += Object.keys(fill(new Sub(900))).length + '/' + Object.keys(fill(new Array(900))).length;
                        Object.defineProperty(Array.prototype, 5, { set(v) { log += ' array' + v; }, get() { return 'inherited'; }, configurable: true });
                        try { const list = fill(new Array(900)); log += Object.keys(list).length + '/' + list[5] + '/' + list[6]; } finally { delete Array.prototype[5]; }
                        log + Object.keys(fill(new Array(900))).length
                        """,
                """
                        const far = new Array(100000), huge = new Array(4000000000);
                        for (let i = 99000; i < 100000; i++) far[i] = i;
                        for (let i = 0; i < 1000; i++) huge[i] = i;
                        huge[3999999999] = 'last';
                        [far.length, Object.keys(far).length, far[99999], far.findIndex((x) => x > 0), Object.keys(huge).length, huge[999], huge[3999999999]].join()
                        """);
        JSArray filled = (JSArray) context
                .eval("(() => { const a = new Array(3000); for (let i = 0; i < 3000; i++) a[i] = i; return a; })()");
        assertThat(filled.hasUnboxedElements()).isTrue();
        assertThat(filled.getLength()).isEqualTo(3000);
    }

    @Test
    public void testDenseNumberStorageMatchesTheGenericAlgorithm() {
        assertStringWithJavet("""
                var a = [1, 2, 3, 4, 5];
                var r = [a.shift(), a.pop(), a.push(6, 7), a.push(), a.unshift(0, 0.5), a.unshift(), a.join()];
                r.push(a.reverse().join(), a.fill(9, 1, 3).join(), a.fill(8, 5, 2).join(), a.copyWithin(0, 3).join());
                r.push(a.copyWithin(2, 2).join(), a.splice(1, 2, 10, 11, 12).join(), a.join(), a.splice(0, 3).join());
                r.push(a.join(), a.length, a.splice(1, 0, 100).join(), a.join(), a.fill('s', 0, 1).join(), a.join());
                JSON.stringify(r)""", """
                var a = [0.5, -0, NaN, Infinity];
                var r = [Object.is(a.reverse()[3], 0.5), Object.is(a[2], -0), a.fill(-0, 0, 1), Object.is(a[0], -0)];
                r.push(a.unshift('boxed'), a.join(), a.shift(), a.join());
                JSON.stringify(r)""", """
                var a = new Array(20000).fill(7);
                var b = new Array(30000).fill(1.5, 100, 25000);
                var c = new Array(15000).fill('s', 14000);
                var d = [];
                d.length = 4294967295;
                d.fill('far', 4294967292);
                JSON.stringify([a.length, a[0], a[19999], b[99], b[100], b[24999], b[25000], c[13999], c[14000],
                  c[14999], Object.keys(c).length, d[4294967291], d[4294967292], d[4294967294], d.length])""", """
                var a = [1, 2, 3, 4, 5, 6, 7, 8];
                var r = [a.splice(1, 1, 'a', 'b', 'c', 'd', 'e').join(), a.length, a.join()];
                var b = ['x', 'y', 'z', 'w', 'v', 'u', 't', 's'];
                r.push(b.splice(7, 0, 1, 2, 3).length, b.join(), b.unshift(...a).toString(), b.join());
                JSON.stringify(r)""");
    }

    @Test
    public void testDenseReferenceStorageMatchesTheGenericAlgorithm() {
        assertStringWithJavet(
                """
                        var o = { k: 1 };
                        var a = ['a', o, 'c', true, null, undefined];
                        var r = [a.shift(), a.pop(), a.push('x', 'y'), a.unshift(o), a.indexOf(o), a.lastIndexOf(o)];
                        r.push(a.reverse().length, a.fill('z', 2, 4).length, a.copyWithin(1, 4, 6).length, a.splice(0, 1, 1, 2));
                        r.push(a.slice(), a.length);
                        JSON.stringify(r)""");
    }

    @Test
    public void testHolesMoveLikeTheGenericAlgorithmMovesThem() {
        assertStringWithJavet(
                """
                        var a = [, 1, , 3, , 5, ,];
                        var keys = () => Object.keys(a).join('|') + '/' + a.length;
                        var r = [a.shift(), keys(), a.pop(), keys(), a.unshift('u'), keys(), a.reverse() === a, keys()];
                        r.push(a.copyWithin(0, 2).length, keys(), a.splice(1, 2, 'p').length, keys(), a.push(undefined, 'q'), keys());
                        r.push(a.fill('f', 4).length, keys(), JSON.stringify(a.slice(1)), a.slice(1).hasOwnProperty(0));
                        JSON.stringify(r)""",
                """
                        var a = [1, , 3];
                        JSON.stringify([a.slice(), Object.keys(a.slice()), a.pop(), a.pop(), a.pop(), a.pop(), a.length])""");
    }

    @Test
    public void testIndicesOutsideTheArrayIndexRangeAreProperties() {
        JSArray array = (JSArray) context.eval("[1, 2]");
        array.set(-1, new JSString("minus"));
        array.set(4_294_967_295L, new JSString("max"));
        assertThat(array.getLength()).isEqualTo(2);
        assertThat(array.get("-1").toString()).isEqualTo("minus");
        assertThat(array.get("4294967295").toString()).isEqualTo("max");
    }

    @Test
    public void testLengthChangesDuringArgumentConversionUseTheGenericAlgorithm() {
        assertStringWithJavet("""
                var a = [1, 2, 3, 4];
                a.fill(0, { valueOf() { a.length = 2; return 0; } });
                var b = [1, 2, 3, 4, 5];
                b.copyWithin(0, { valueOf() { b.length = 3; return 2; } });
                var c = [1, 2, 3, 4, 5];
                c.constructor = { [Symbol.species]: function (n) { c.length = 3; return new Array(n); } };
                var deleted = c.splice(1, 1, 'x');
                JSON.stringify([a, a.length, b, b.length, deleted, c, c.length])""");
    }

    @Test
    public void testNonExtensibleSealedAndFrozenArraysUseTheGenericAlgorithm() {
        assertStringWithJavet("""
                var a = Object.preventExtensions([1, 2, 3]);
                var shifted = a.shift();
                var error;
                try { a.push(4); } catch (e) { error = e.constructor.name; }
                JSON.stringify([shifted, a, error, a.reverse(), a.fill(5), a.copyWithin(0, 1)])""",
                """
                        var results = [];
                        for (var make of [() => Object.seal([1, 2, 3]), () => Object.freeze([1, 2, 3])]) {
                          for (var op of ['push', 'pop', 'shift', 'unshift', 'reverse', 'fill', 'splice']) {
                            var a = make();
                            try { a[op](0, 1); results.push(op + ':ok:' + a.join()); } catch (e) { results.push(op + ':' + e.constructor.name); }
                          }
                        }
                        JSON.stringify(results)""");
    }

    @Test
    public void testOperationsOnArraysWithoutDenseStorage() {
        // Each array disqualifies the dense fast paths in a different way; the generic algorithm must give V8's result.
        assertStringWithJavet(
                """
                        var log = [];
                        var frozenShape = [1, 2, 3]; Object.preventExtensions(frozenShape); frozenShape.fill(0, 1);
                        var sparse = [1, 2]; sparse[50000] = 3; sparse.shift();
                        var accessor = [1, 2, 3];
                        Object.defineProperty(accessor, 1, { get() { log.push('get'); return 'g'; }, set(v) { log.push('set ' + v); }, configurable: true });
                        accessor.reverse();
                        var fixedLength = [1, 2, 3]; Object.defineProperty(fixedLength, 'length', { writable: false }); fixedLength.fill(9);
                        var inherited = [1, , 3];
                        Object.setPrototypeOf(inherited, Object.assign(Object.create(Array.prototype), { 1: 'p' }));
                        inherited.copyWithin(0, 1);
                        var shortSparse = [1, 2, 3]; shortSparse[50000] = 4; shortSparse.length = 3; shortSparse.fill(0, 1);
                        var huge = []; huge.length = 2147483639; huge[2147483639] = 'end';
                        JSON.stringify([frozenShape, sparse.length, sparse[49999], accessor[0], fixedLength, inherited, log,
                          shortSparse, huge.length, huge[2147483639]])""");
    }

    @Test
    public void testPrototypesWithIndexedPropertiesUseTheGenericAlgorithm() {
        assertStringWithJavet("""
                var proto = Object.create(Array.prototype);
                proto[1] = 'inherited';
                var a = [0, , 2];
                Object.setPrototypeOf(a, proto);
                var shifted = a.shift();
                JSON.stringify([shifted, a.hasOwnProperty(0), a[0], a.length, Array.prototype.slice.call(a)])""", """
                var a = [0, , 2];
                Object.setPrototypeOf(a, [7, 8, 9]);
                JSON.stringify([a.pop(), a.pop(), a.hasOwnProperty(1), a.length])""",
                """
                        var log = [];
                        var a = [0, , 2];
                        Object.setPrototypeOf(a, new Proxy(Array.prototype, { has(t, k) { log.push(String(k)); return k in t; } }));
                        a.reverse();
                        JSON.stringify([log.includes('1'), Object.keys(a)])""",
                """
                        var a = [1, , 3];
                        Object.setPrototypeOf(a, null);
                        JSON.stringify([Array.prototype.shift.call(a), Object.keys(a), a.length])""", """
                        var p = Array.prototype;
                        for (var i = 0; i < 1001; i++) p = Object.create(p);
                        var a = [3, 1, 2];
                        Object.setPrototypeOf(a, p);
                        JSON.stringify([a.push(4), a.shift(), a.reverse().join()])""", """
                        var a = [0, , 2];
                        Object.prototype[1] = 'from Object.prototype';
                        var popped = [a.pop(), a.pop()];
                        delete Object.prototype[1];
                        JSON.stringify([popped, a.length])""");
    }

    @Test
    public void testSliceCopiesIntoSpeciesResultsLikeTheGenericAlgorithm() {
        assertStringWithJavet("""
                var target = [9, 9, 9, 9];
                var a = [1, , 3];
                a.constructor = { [Symbol.species]: function () { return target; } };
                var r = a.slice();
                JSON.stringify([r === target, target, target.length])""", """
                var shorter = [];
                var a = [1, , 3];
                a.constructor = { [Symbol.species]: function () { return shorter; } };
                var r = a.slice();
                JSON.stringify([r === shorter, shorter, shorter.length, Object.keys(shorter)])""", """
                var plain = {};
                var a = [1, , 3];
                a.constructor = { [Symbol.species]: function () { return plain; } };
                JSON.stringify([a.slice() === plain, plain])""", """
                var a = [1, 2, 3];
                a.constructor = { [Symbol.species]: function () { return a; } };
                JSON.stringify([a.slice(1), a.length])""",
                """
                        var results = [];
                        var makers = [
                          () => Object.preventExtensions([]),
                          () => { var t = []; t[1000000] = 1; return t; },
                          () => Object.defineProperty([], 0, { get() { return 'g'; }, set(v) {}, configurable: true }),
                          () => Object.defineProperty([], 'length', { writable: false }),
                        ];
                        for (var make of makers) {
                          var a = [1, 2];
                          var made = make();
                          a.constructor = { [Symbol.species]: function () { return made; } };
                          try { var r = a.slice(); results.push(JSON.stringify([r[0], r[1], r.length])); } catch (e) { results.push(e.constructor.name); }
                        }
                        JSON.stringify(results)""",
                """
                        var a = [1, 2, 3, 4];
                        a.constructor = { [Symbol.species]: function (n) { a.length = 1; return new Array(n); } };
                        var r = a.slice();
                        JSON.stringify([r, r.length, Object.keys(r)])""", """
                        var a = Object.freeze([1, , 3]);
                        JSON.stringify([a.slice(), a.slice(1).length])""");
    }

    @Test
    public void testTheFastElementsGuard() {
        JSArray dense = (JSArray) context.eval("[1, 2, 3]");
        assertThat(dense.hasFastElements()).isTrue();
        JSArray holey = (JSArray) context.eval("[1, , 3]");
        assertThat(holey.hasFastElements()).isTrue();
        assertThat(((JSArray) context.eval("Object.preventExtensions([1])")).hasFastElements()).isFalse();
        assertThat(((JSArray) context.eval("var s = [1]; s[1000000] = 2; s")).hasFastElements()).isFalse();
        assertThat(((JSArray) context.eval("new Array(100000)")).hasFastElements()).isFalse();
        assertThat(((JSArray) context.eval("Object.defineProperty([1], 0, { get() {} })")).hasFastElements()).isFalse();
        assertThat(
                ((JSArray) context.eval("Object.defineProperty([1], 'length', { writable: false })")).hasFastElements())
                .isFalse();
        assertThat(((JSArray) context.eval("Object.setPrototypeOf([1], [2])")).hasFastElements()).isFalse();
        assertThat(((JSArray) context.eval("Object.setPrototypeOf([1], null)")).hasFastElements()).isTrue();
        assertThat(((JSArray) context
                .eval("var o = Object.create(Array.prototype); o[0] = 1; Object.setPrototypeOf([1], o)"))
                .hasFastElements()).isFalse();
        assertThat(((JSArray) context
                .eval("var o = Object.create(Array.prototype); o[0] = 1; delete o[0]; Object.setPrototypeOf([1], o)"))
                .hasFastElements()).isTrue();
        // A shape built in bulk counts its index keys too: an Iterator.zipKeyed row keyed by "1".
        assertStringWithJavet("""
                var row = Iterator.zipKeyed({ 1: ['from row'].values(), b: [6].values() }).next().value;
                var a = Object.setPrototypeOf([0, , 2], row);
                [Array.prototype.pop.call(a), Array.prototype.pop.call(a), a.length].join()""");
        assertThat(((JSArray) context
                .eval("""
                        Object.setPrototypeOf([1, , 3], Iterator.zipKeyed({ 1: ['from row'].values(), b: [6].values() }).next().value)"""))
                .hasFastElements()).isFalse();
    }
}
