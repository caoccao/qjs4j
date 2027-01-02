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
import com.caoccao.qjs4j.core.property.ElementStore;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Array elements are stored densely at any size, and unboxed while they are all numbers.
 * <p>
 * Dense storage stopped at 10,000 elements for every array, so every later element went into a
 * {@code HashMap<Integer, JSValue>}, and every element was a boxed {@link JSNumber}: an array of 3e7 numbers needed
 * more than 1 GB. The script cases exercise each storage transition against V8; the unit cases pin the storage the
 * engine chose.
 */
public class JSArrayStorageTest extends BaseJavetTest {
    /** Reads for one kind of storage give nothing for the other one, and never create an object. */
    @Test
    public void testAccessByStorage() {
        String[][] cases = {
                // receiver, unboxed elements 0 to 3 and 8, references 0 to 3 and 8
                {"[1, 2.5, , 4]", "1.0 2.5 - 4.0 -", "- - - - -"}, {"['a', 2, , null]", "- - - - -", "a 2 - null -"},
                {"const cut = [1, 2, 3, 4, 5, 6, 7, 8, 9]; cut.length = 2; cut", "1.0 2.0 - - -", "- - - - -"},
                {"const short = ['a', 'b', 'c', 'd']; short.length = 1; short", "- - - - -", "a - - - -"},
                {"Object.defineProperty([1, 2, 3], 1, { get() { return 5; } })", "- - - - -", "- - - - -"},
                {"[]", "- - - - -", "- - - - -"}, {"({ 0: 1 })", "- - - - -", "- - - - -"},
                {"'text'", "- - - - -", "- - - - -"}, {"new Uint8Array(4)", "- - - - -", "- - - - -"}};
        for (String[] testCase : cases) {
            JSValue receiver = context.eval("{ " + testCase[0] + " }");
            int[] indices = {0, 1, 2, 3, 8};
            assertThat(Arrays.stream(indices).mapToDouble(index -> JSArray.getUnboxed(receiver, index))
                    .mapToObj(number -> JSArray.isDenseNumber(number) ? String.valueOf(number) : "-")
                    .collect(Collectors.joining(" "))).as(testCase[0]).isEqualTo(testCase[1]);
            assertThat(Arrays.stream(indices).mapToObj(index -> JSArray.getReference(receiver, index))
                    .map(value -> value == null ? "-" : value.toString()).collect(Collectors.joining(" ")))
                    .as(testCase[0]).isEqualTo(testCase[2]);
            assertThat(JSArray.getReference(receiver, -1)).isNull();
            assertThat(JSArray.isDenseNumber(JSArray.getUnboxed(receiver, -1))).isFalse();
        }
    }

    @Test
    public void testAnArrayOfASubclassIsNoStorage() throws ReflectiveOperationException {
        for (boolean takeOwnership : new boolean[]{true, false}) {
            JSString[] strings = {new JSString("a"), new JSString("b")};
            JSArray array = context.createJSArray(strings, takeOwnership);
            assertThat(storageOf(array, "denseArray").getClass()).isEqualTo(JSValue[].class);
            array.set(0, JSNumber.of(1));
            context.getGlobalObject().set("array", array);
            assertEvalText("array[1] = null; array.push({}, 2); array.unshift(true); array.join()",
                    "true,1,,[object Object],2");
            assertThat(strings[0].value()).isEqualTo("a");
        }
        // One of the right type is used as it is when it changes hands, and copied otherwise.
        JSValue[] values = {new JSString("a")};
        assertThat(storageOf(context.createJSArray(values, true), "denseArray")).isSameAs(values);
        assertThat(storageOf(context.createJSArray(values, false), "denseArray")).isNotSameAs(values);
    }

    @Test
    public void testAppendAtCapacityPreservesHolesAndValues() {
        assertStringWithJavet("""
                (() => {
                  const a = [NaN, -0, , 3, 4, 5, 6, 7];
                  const obj = {};
                  const n = a.push(obj);
                  a.length = 16;
                  const m = a.push('last');
                  return JSON.stringify([n, m, Number.isNaN(a[0]), Object.is(a[1], -0),
                                         2 in a, a[8] === obj, 9 in a, 15 in a, a[16], Object.keys(a)]);
                })()""", """
                (() => {
                  const a = [];
                  for (let i = 0; i < 8; ++i) a.push(i);
                  a.push(NaN);
                  a.length = 16;
                  a[16] = -0;
                  a.length = 32;
                  const b = [];
                  b.push(a);
                  return JSON.stringify([b[0] === a, Number.isNaN(a[8]), 9 in a, 15 in a,
                                         Object.is(a[16], -0), 17 in a, 31 in a, Object.keys(a)]);
                })()""");
    }

    @Test
    public void testAppendedValuesOfIterators() {
        assertStringWithJavet(
                """
                        const lists = [
                          new Set(), new Set([1, 2]), new Set(['a', 'b']), new Set([1, 'a', 2]), new Set(['a', 1, NaN, -0]), new Set([null, undefined]),
                          'text', '', 'a\\u{1F600}b\\uD83D', new Map([[1, 'x'], ['y', 2]]).keys(), new Map([[1, 'x'], ['y', 2]]).values(),
                          [3, 4].values(), ['c', , 5].values(),
                        ].map((source) => [...source]);
                        lists.flatMap((list) => {
                          const set = new Set(list), text = list.join('');
                          return [
                            [...set], [0, ...set], ['x', ...set], [, ...set], [...set, ...set, 1], [...set, 'z', ...set], [...text, ...set], [...set, ...text],
                          ];
                        }).map((a) => a.length + ':' + Object.keys(a) + ':' + a.map((v) => (typeof v)[0] + String(v))).join('|')
                        """,
                """
                        const log = [];
                        for (const values of [[1, 2], ['a', 'b'], [1, 'a'], ['a', 1], [undefined], [null, 3], []]) {
                          for (const target of [[], [0], ['x'], [, ,], Array(3), Array(20), [1.5, , 'y']]) {
                            log.push(target.push(...values), target.push(7), target.push('end', ...values, 8), Object.keys(target), target.map(String));
                          }
                        }
                        log.join()
                        """,
                """
                        const numbers = new Set(Array.from({ length: 1000 }, (_, i) => i));
                        const mixed = new Set(Array.from({ length: 1000 }, (_, i) => i < 700 ? i : 'v' + i));
                        const texts = new Set(Array.from({ length: 1000 }, (_, i) => i < 300 ? 'v' + i : i));
                        const long = 'ab\\u{1F600}'.repeat(400);
                        [[...numbers], [...mixed], [...texts], [...long], [...numbers, ...texts], [...texts, ...numbers], ['x', ...mixed, ...long]].map((a) => {
                          a.push(1.5);
                          return [a.length, a[255], a[256], a[299], a[699], a[700], a.at(-1), a.at(-2), Object.keys(a).length].join();
                        }).join('|')
                        """);
    }

    @Test
    public void testAppendHoleAtCapacityKeepsNumericStorage() throws ReflectiveOperationException {
        JSArray array = context.createJSArray();
        for (int i = 0; i < JSArray.INITIAL_CAPACITY; i++) {
            assertThat(array.setDenseElement(i, JSNumber.of(i))).isTrue();
        }
        assertThat(array.setDenseElement(JSArray.INITIAL_CAPACITY, null)).isTrue();
        assertThat(array.getLength()).isEqualTo(JSArray.INITIAL_CAPACITY + 1);
        assertThat(array.hasElement(JSArray.INITIAL_CAPACITY)).isFalse();
        assertThat(storageOf(array, "doubleArray")).isInstanceOf(double[].class);
        assertThat(storageOf(array, "denseArray")).isNull();
    }

    @Test
    public void testArraysCreatedFromValuesFitThemAndCanGrow() throws ReflectiveOperationException {
        JSValue numbers = context.eval("[1, 2.5, 3]");
        assertThat((double[]) storageOf(numbers, "doubleArray")).containsExactly(1, 2.5, 3);
        JSValue values = context.eval("[1, 'b']");
        assertThat((JSValue[]) storageOf(values, "denseArray")).hasSize(2);
        assertThat(storageOf(values, "doubleArray")).isNull();
        JSValue rest = context.eval("((first, ...rest) => rest)('a', 1, 2)");
        assertThat((double[]) storageOf(rest, "doubleArray")).containsExactly(1, 2);
        JSValue pair = context.eval("Object.entries({ x: 1 })[0]");
        assertThat((JSValue[]) storageOf(pair, "denseArray")).hasSize(2);
        assertStringWithJavet(
                """
                        (() => {
                          // Whatever creates the array, it can grow, shrink and take named properties afterwards.
                          const map = new Map([['k', 1], [2, 'v']]);
                          const created = [
                            [1, 2, 3], ['a', 'b'], [{}], [1, 'x'], [NaN], ((...rest) => rest)(1, 2), ((x, ...rest) => rest)(0, 'r'),
                            ...map, ...map.entries(), ...new Set([5, 's']).entries(), ...Object.entries({ p: 1, q: 'r' }),
                            ...[7, 'z'].entries(), ...new Uint8Array([9]).entries(), /(a)(b)?/.exec('ab'), 'a,b'.split(',')];
                          return JSON.stringify(created.map((array, i) => {
                            const before = JSON.stringify(array);
                            array.push(i);
                            array.push('pushed', null);
                            array[array.length] = i + 0.5;
                            array.unshift('first');
                            array.tag = i;
                            array.other = { i };
                            const grown = [...array, array.length, array.tag, array.other.i];
                            array.length = 2;
                            array[4] = 'far';
                            return [before, grown, array.length, Object.keys(array), array.pop(), array.length];
                          }));
                        })()""");
    }

    @Test
    public void testArraysDoNotShareStorageWithTheValuesTheyWereCreatedFrom() {
        JSValue[] source = {JSNumber.of(0), new JSString("a"), new JSString("b"), JSNumber.of(3), null};
        JSArray strings = context.createJSArray(source, 1, 2);
        JSArray numbers = context.createJSArray(source, 3, 1);
        JSArray hole = context.createJSArray(source, 3, 2);
        JSArray empty = context.createJSArray(source, 2, 0);
        source[1] = source[2] = source[3] = JSUndefined.INSTANCE;
        assertThat(strings.toString()).isEqualTo("[\"a\", \"b\"]");
        assertThat(numbers.toString()).isEqualTo("[3]");
        assertThat(hole.getLength()).isEqualTo(2);
        assertThat(hole.hasElement(0)).isTrue();
        assertThat(hole.hasElement(1)).isFalse();
        assertThat(empty.getLength()).isZero();
        strings.push(JSNumber.of(1));
        assertThat(source[3]).isSameAs(JSUndefined.INSTANCE);
        for (JSArray array : new JSArray[]{strings, numbers, hole, empty}) {
            assertThat(array.getPrototype()).isSameAs(((JSObject) context.eval("Array")).get("prototype"));
            assertThat(array.get("length")).isEqualTo(JSNumber.of(array.getLength()));
        }
    }

    @Test
    public void testBatchesOfMixedValues() {
        assertStringWithJavet(
                """
                        const lists = [[], [1, 2, 3], [1, 'x', 2], ['x', 1], [NaN, -0, Infinity], [undefined, null, 1], [1, undefined, { a: 1 }]];
                        const out = [];
                        for (const start of lists) {
                          for (const list of lists) {
                            const pushed = [...start], spread = [...start, ...new Set(list)], from = Array.from(new Set(list));
                            out.push(pushed.push(...list), pushed, spread, from, spread.length, Object.is(from[1], -0));
                            pushed[pushed.length] = 'end';
                            from.push(4);
                            out.push(pushed, from);
                          }
                        }
                        JSON.stringify(out) + out.map((v) => String(v)).join('|')
                        """);
    }

    @Test
    public void testCopiesKeepHolesAndCanGrow() {
        assertStringWithJavet(
                """
                        const describe = (a) => a.length + ':' + Object.keys(a) + ':' + a.map((v) => Object.is(v, -0) ? '-0' : String(v)).join();
                        const sources = [[1, 2, 3], [1, , 3], [, 1], [1, 2, ,], [NaN, -0, 1.5], ['a', 1], [1, 'a'], [], [,], [1, , 'a', , 2]];
                        sources.flatMap((s) => [
                          [...s], [0, ...s], [...s, ...s, 4], ['x', ...s], [...s, 'x', ...s],
                          s.slice(), s.slice(1), s.slice(0, 2), s.slice(-1), s.slice().concat(s), s.slice().splice(1, 2),
                        ]).map(describe).join('|')
                        """,
                """
                        const log = [];
                        for (const source of [[1, 2, 3], [1, , 3], [1], Array.from({ length: 1000 }, (_, i) => i / 2)]) {
                          for (const copy of [[...source], source.slice(), [...source.slice(1)]]) {
                            copy.push(7);
                            copy[copy.length + 1] = 8;
                            copy[0] = 'first';
                            source[1] = -1;
                            log.push(copy.length, Object.keys(copy).length, copy[1], copy.at(-2), copy.at(-3), source.length);
                          }
                        }
                        log.join()
                        """,
                """
                        Array.prototype[1] = 'inherited';
                        try {
                          [[...[1, , 3]].join(), Object.keys([...[1, , 3]]).join(), Object.keys([1, , 3].slice()).join()].join('|');
                        } finally {
                          delete Array.prototype[1];
                        }
                        """,
                """
                        const source = [1, , 3, 4];
                        Object.defineProperty(Array.prototype, '1', { get() { source.length = 2; return 'getter'; }, configurable: true });
                        try {
                          const copy = [...source];
                          const length = copy.length;
                          copy.length = 5;
                          [length, copy.join(), Object.keys(copy).join()].join('|');
                        } finally {
                          delete Array.prototype[1];
                        }
                        """,
                """
                        const long = Array.from({ length: 300000 }, (_, i) => i / 2), part = long.slice(3), copy = [...long];
                        [part.length, part[0], part[70000], part[150000], part.at(-1), copy.length, copy[70000], copy.at(-1)].join()
                        """,
                """
                        const filled = class extends Array {
                          static get [Symbol.species]() { return function (length) { return Array.from({ length }, () => 9); }; }
                        };
                        const source = filled.from([1, 2, 3]);
                        delete source[1];
                        [source.slice().join(), source.splice(0, 3).join()].join('|')
                        """);
    }

    @Test
    public void testDenseChunkBoundsDoNotOverflowNearTheMaximumCapacity() {
        // 32,767 chunks of 65,536 reach 2,147,418,112; adding one more interval would wrap an int negative.
        int start = 2_147_418_112;
        assertThat(JSArray.pollChunkEnd(start, Integer.MAX_VALUE - 8)).isEqualTo(Integer.MAX_VALUE - 8);
        assertThat(JSArray.pollChunkEnd(start - 65_536, Integer.MAX_VALUE - 8)).isEqualTo(start);
        assertThat(JSArray.pollChunkEnd(0, 10)).isEqualTo(10);
        assertThat(JSArray.pollChunkEnd(0, 200_000)).isEqualTo(65_536);
    }

    @Test
    public void testDenseNumberAppend() {
        JSArray numbers = context.createJSArray();
        assertThat(numbers.appendDenseNumber(-0.0)).isTrue();
        assertThat(numbers.appendDenseNumber(JSArray.HOLE)).isTrue();
        assertThat(JSArray.getUnboxed(numbers, 0)).isEqualTo(-0.0);
        assertThat(numbers.hasElement(1)).isTrue();
        assertThat(JSArray.getUnboxed(numbers, 1)).isNaN();
        assertNumberValue(numbers.get("length"), 2);

        for (long length : new long[]{1L << 31, 0xFFFF_FFFFL}) {
            JSArray sparse = context.createJSArray(length);
            assertThat(sparse.appendDenseNumber(42)).isFalse();
            assertThat(sparse.getLength()).isEqualTo(length);
            assertNumberValue(sparse.get("length"), length);
        }
    }

    @Test
    public void testElementsBeyondTenThousandStayDense() throws ReflectiveOperationException {
        JSValue pushed = context.eval("var a = []; for (var i = 0; i < 50000; i++) a.push(i * 0.5); a");
        assertThat(storageOf(pushed, "doubleArray")).isInstanceOfSatisfying(double[].class,
                doubles -> assertThat(doubles.length).isGreaterThanOrEqualTo(50000));
        assertThat(sparseOf(pushed)).isNull();
        JSValue filled = context.eval("var b = []; for (var i = 0; i < 30000; i++) b[i] = 'v' + i; b");
        assertThat(storageOf(filled, "denseArray")).isInstanceOf(JSValue[].class);
        assertThat(storageOf(filled, "doubleArray")).isNull();
        assertThat(sparseOf(filled)).isNull();
        // An isolated write far past the end is still sparse, and moves into dense storage once it is reached.
        JSValue far = context.eval("var c = [1, 2]; c[1000000] = 3; c");
        assertThat(sparseOf(far)).isNotNull();
        JSValue reached = context
                .eval("var d = []; d[20000] = 'far'; for (var i = 0; i < 20001; i++) d[i] = d[i] || i; d");
        assertThat(sparseOf(reached)).isNull();
        assertEvalText("d[20000] + ':' + d.length + ':' + d[19999]", "far:20001:19999");
    }

    @Test
    public void testFillGrowsDenseStorageOnlyForTheSlotsItWrites() throws ReflectiveOperationException {
        // One element at the end of a long hole stays sparse rather than allocating the hole densely.
        JSValue last = context.eval("var a = new Array(50000); a.fill(7, 49999); a");
        assertThat(storageOf(last, "doubleArray")).isInstanceOfSatisfying(double[].class,
                doubles -> assertThat(doubles.length).isLessThan(50000));
        assertThat(sparseOf(last)).isInstanceOfSatisfying(ElementStore.class,
                elements -> assertThat(elements.getSize()).isEqualTo(1));
        // A fill from the start, one whose first index is next to the capacity, and one that writes most of the
        // slots it adds are dense.
        for (String script : new String[]{"new Array(50000).fill(7)", "new Array(50000).fill(7, 12000)",
                "new Array(1000000).fill(1.5, 30000)"}) {
            JSValue filled = context.eval(script);
            assertThat(sparseOf(filled)).as(script).isNull();
            assertThat(storageOf(filled, "doubleArray")).as(script).isInstanceOfSatisfying(double[].class,
                    doubles -> assertThat(doubles.length).isGreaterThanOrEqualTo((int) ((JSArray) filled).getLength()));
        }
        assertStringWithJavet("""
                var a = new Array(50000).fill(7, 49999);
                var b = new Array(50000).fill(7, 12000);
                var c = new Array(1000000).fill(1.5, 30000);
                var d = new Array(50000).fill('s', 40000, 40002);
                JSON.stringify([a.length, Object.keys(a), a[49998], a[49999], b[11999], b[12000], b[49999],
                  c[29999], c[30000], c[999999], Object.keys(d), d[40001], d[40002]])""");
    }

    @Test
    public void testIndexedDescriptorDisablesDenseAppend() {
        JSArray array = (JSArray) context.eval("Object.defineProperty([1], '0', {get() { return 7; }})");
        assertThat(array.hasFastElements()).isFalse();
        assertThat(array.tryAppendDense(context, JSNumber.of(2))).isNull();
        assertNumberValue(array.get("length"), 1);
    }

    @Test
    public void testInitialLengthShapeAndIndependentValues() {
        JSArray empty = context.createJSArray();
        JSArray numbers = context.createJSArray(JSNumber.of(11), JSNumber.of(22));
        JSArray holes = context.createJSArray(5);
        assertThat(empty.shape).isSameAs(numbers.shape).isSameAs(holes.shape);
        assertThat(empty.propertyValues).isNotSameAs(numbers.propertyValues);
        assertThat(empty.pushDenseAndGetLength(new JSValue[]{JSNumber.of(7)})).isEqualTo(JSNumber.of(1));
        assertNumberValue(numbers.get("length"), 2);
        assertNumberValue(holes.get("length"), 5);

        assertStringWithJavet("""
                const a = [], b = [1], c = new Array(4), log = [];
                const length = x => Object.getOwnPropertyDescriptor(x, 'length');
                for (const x of [a, b, c]) {
                  const d = length(x);
                  log.push(d.value, d.writable, d.enumerable, d.configurable);
                }
                Object.defineProperty(a, 'length', {writable: false});
                try { a.push(9); } catch (e) { log.push(e.name); }
                b.extra = 8;
                log.push(b.push(2), b.extra, c.push(3), 0 in c, a.length, length(b).writable);
                log.join()
                """);
    }

    @Test
    public void testPopRemovesAnElementPastTheIntRange() {
        JSArray array = context.createJSArray();
        array.set(4_294_967_294L, new JSString("last"));
        assertThat(array.pop().toString()).isEqualTo("last");
        assertThat(array.getLength()).isEqualTo(4_294_967_294L);
        assertThat(array.has(JSPropertyKey.fromString("4294967294"))).isFalse();
    }

    @Test
    public void testPushOnArraysThatAreNotPlain() throws ReflectiveOperationException {
        JSArray readOnly = (JSArray) context.eval("Object.defineProperty([1, 2], 'length', { writable: false })");
        readOnly.push(JSNumber.of(3));
        assertThat(context.hasPendingException()).isTrue();
        context.clearPendingException();
        assertThat(readOnly.getLength()).isEqualTo(2);
        assertThat(readOnly.hasElement(2)).isFalse();

        JSArray sparse = (JSArray) context.eval("var sparse = [1]; sparse[1000000] = 2; sparse");
        assertThat(sparseOf(sparse)).isNotNull();
        sparse.push(new JSString("last"));
        assertThat(sparse.getLength()).isEqualTo(1_000_002);
        assertEvalText("[sparse[0], sparse[1000000], sparse[1000001], Object.keys(sparse).length].join()",
                "1,2,last,3");

        JSArray holes = context.createJSArray();
        holes.push(null);
        holes.push(JSNumber.of(1));
        assertThat(holes.getLength()).isEqualTo(2);
        assertThat(holes.hasElement(0)).isFalse();
        assertNumberValue(holes.get(1), 1);

        JSArray named = (JSArray) context.eval("var named = [1]; named.tag = 't'; named");
        named.push(JSNumber.of(2));
        assertEvalText("JSON.stringify([named, named.length, named.tag])", "[[1,2],2,\"t\"]");
    }

    @Test
    public void testPushReportsANonExtensibleArray() {
        JSArray array = context.createJSArray();
        array.push(JSNumber.of(1));
        array.preventExtensions();
        array.push(JSNumber.of(2));
        assertThat(context.hasPendingException()).isTrue();
        assertThat(context.getPendingException().toString())
                .contains("Cannot add property 1, object is not extensible");
        context.clearPendingException();
        assertThat(array.getLength()).isEqualTo(1);
    }

    @Test
    public void testShiftAndPopFromJava() {
        JSArray doubles = (JSArray) context.eval("[1.5, 2.5, 3.5]");
        assertThat(doubles.shift().toJavaObject()).isEqualTo(1.5);
        assertThat(doubles.pop().toJavaObject()).isEqualTo(3.5);
        assertThat(doubles.getLength()).isEqualTo(1);
        JSArray boxed = (JSArray) context.eval("['a', 'b', 'c']");
        assertThat(boxed.shift().toJavaObject()).isEqualTo("a");
        assertThat(boxed.hasElement(1)).isTrue();
        assertThat(boxed.hasElement(5)).isFalse();
        // A sparse element is popped from sparse storage, and shifted down with its index.
        JSArray popped = (JSArray) context.eval("var s = [1, 2]; s[1000000] = 'far'; s");
        assertThat(popped.pop().toJavaObject()).isEqualTo("far");
        context.eval("var t = [1, 2]; t[1000000] = 'far'; var u = []; u[1000000] = 'only'");
        ((JSArray) context.getGlobalObject().get(JSPropertyKey.fromString("t"))).shift();
        ((JSArray) context.getGlobalObject().get(JSPropertyKey.fromString("u"))).shift();
        assertEvalText("[t[999999], t.length, u[999999], u.length].join()", "far,1000000,only,1000000");
        JSArray single = (JSArray) context.eval("['only']");
        assertThat(single.shift().toJavaObject()).isEqualTo("only");
        assertThat(single.getLength()).isZero();
        JSArray empty = context.createJSArray();
        assertThat(empty.shift().isUndefined()).isTrue();
        assertThat(empty.pop().isUndefined()).isTrue();
    }

    @Test
    public void testShortArraysKeepDenseStorageUpToTheirLength() {
        for (String script : new String[]{"[1, , ,]", "[, ,]", "['a', , ...[]]",
                "(() => { const a = [1]; a.length = 8; return a; })()",
                "(() => { const a = []; a.length = 3; return a; })()", "new Array(5)"}) {
            JSArray array = (JSArray) context.eval(script);
            assertThat(array.hasFastElements()).as(script).isTrue();
        }
        assertStringWithJavet("""
                (() => {
                  const arrays = [[1, , ,], [, ,], ['a', , 'b', ,], [, 'x'], new Array(3), new Array(8)];
                  const short = [1];
                  short.length = 4;
                  arrays.push(short);
                  return JSON.stringify(arrays.map((a) => {
                    const steps = [a.length, Object.keys(a), a.pop(), a.length, a.shift(), a.length];
                    a.reverse();
                    a.push('end');
                    return [steps, a, Object.keys(a), a.slice(1), a.splice(0, 1, 'i', 'j'), a];
                  }));
                })()""");
    }

    @Test
    public void testStorageTransitionsMatchV8() {
        assertStringWithJavet("""
                var a = [1, 2.5, -0, NaN, Infinity];
                a.push('s');
                a.push({ k: 1 });
                JSON.stringify([a.length, Object.is(a[2], -0), Number.isNaN(a[3]), a[4], a[5], a[6]])""", """
                var a = [];
                for (var i = 0; i < 20000; i++) a.push(i);
                a[15000] = 'mixed';
                [a.length, a[14999], a[15000], a[19999], a.indexOf('mixed'), a.includes(19999)].join()""", """
                var a = new Array(25000);
                a[0] = 1; a[24999] = 2;
                [a.length, 1 in a, 5 in a, 24999 in a, Object.keys(a).join('|'), a.filter(() => true).length].join()""",
                """
                        var a = [];
                        for (var i = 0; i < 12000; i++) a.push(i);
                        delete a[11000];
                        a.length = 11500;
                        a.shift();
                        a.unshift(-1, -2);
                        [a.length, a[0], a[1], a[2], 10999 in a, a[10999], a[11000], a[a.length - 1]].join()""", """
                        var a = [];
                        for (var i = 0; i < 15000; i++) a.push(15000 - i);
                        a.sort((x, y) => x - y);
                        a.reverse();
                        a.splice(100, 5, 'x', 'y');
                        [a.length, a[0], a[99], a[100], a[101], a[102], a.at(-1)].join()""", """
                        var a = [0.1, 0.2];
                        a[5] = 0.3;
                        var holes = [];
                        for (var i = 0; i < a.length; i++) holes.push(i in a);
                        a.fill(7, 2);
                        JSON.stringify([holes, a, Array.from({ length: 3 }, (_, i) => i * 1.5)])""", """
                        var far = [];
                        Object.defineProperty(far, 1e6, { value: 1, writable: false });
                        var near = [1, 2];
                        Object.defineProperty(near, 0, { value: 9, writable: false });
                        [far.length, far[1e6], Object.getOwnPropertyDescriptor(far, 1e6).writable, near[0],
                          Object.getOwnPropertyDescriptor(near, 0).writable].join()""", """
                        var a = [NaN, 0 / 0, -(0 / 0)];
                        JSON.stringify([a.map(Number.isNaN), a.indexOf(NaN), a.includes(NaN), a.length])""");
    }

    private static Object sparseOf(JSValue array) throws ReflectiveOperationException {
        Field field = JSObject.class.getDeclaredField("storedElements");
        field.setAccessible(true);
        return field.get(array);
    }

    private static Object storageOf(JSValue array, String fieldName) throws ReflectiveOperationException {
        Field field = JSArray.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(array);
    }
}
