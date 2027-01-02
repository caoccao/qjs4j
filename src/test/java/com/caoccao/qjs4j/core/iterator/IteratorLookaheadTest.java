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

package com.caoccao.qjs4j.core.iterator;

import static org.assertj.core.api.Assertions.assertThat;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSValue;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Reading the values of a built-in iterator before it gives them, and the built-ins that take them in batches. */
public class IteratorLookaheadTest extends BaseJavetTest {
    @Test
    public void testArrayFromAndTypedArrays() {
        assertStringWithJavet(
                """
                        const list = Array.from({ length: 700 }, (_, i) => i), set = new Set(list);
                        class Sub extends Array { constructor(...args) { super(...args); this.made = args.length; } }
                        const sub = Sub.from(set), mapped = Array.from(set, (v) => v * 2), kept = [];
                        const target = Array.from.call(function () { return kept; }, new Set([1, 2]));
                        [
                          Array.from(set).length, Array.from(set)[699], sub.length, sub.made, sub instanceof Sub, mapped[699], target === kept, kept.join(),
                          new Uint8Array(set)[300], new Float64Array(new Map([[1, 2.5]]).values())[0], Array.from('a\\u{1F600}b').length,
                          Array.from(new Uint8Array(3).entries()).join('|'), Array.from([, 1, , 2]).map(String).join(),
                        ].join(' ')
                        """);
    }

    @Test
    public void testPeek() {
        String[][] cases = {
                // iterator, has pairs, values, second values
                {"[1, 'a', null].values()", "false", "1,a,null", ""}, {"[4, 5].keys()", "false", "0,1", ""},
                {"['x', 'y'].entries()", "true", "0,1", "x,y"},
                {"new Map([[1, 2], [3, 4]]).entries()", "true", "1,3", "2,4"},
                {"new Map([[1, 2], [3, 4]]).keys()", "false", "1,3", ""},
                {"new Map([[1, 2], [3, 4]]).values()", "false", "2,4", ""},
                {"new Set([1, 2]).values()", "false", "1,2", ""}, {"new Set([1, 2]).entries()", "true", "1,2", "1,2"},
                {"new Uint8Array([7, 8]).values()", "false", "7,8", ""},
                {"new Int16Array([7, 8]).entries()", "true", "0,1", "7,8"},
                {"'ab'[Symbol.iterator]()", "false", "a,b", ""}, {"[].values()", "false", "", ""},
                {"new Set().entries()", "true", "", ""},
                // A hole is undefined. A getter and the end of the array stop the values.
                {"[1, 2, , 4].values()", "false", "1,2,undefined,4", ""},
                {"Object.setPrototypeOf([1, 2, , 4], [0, 0, 3]).values()", "false", "1,2", ""},
                {"Object.defineProperty([1, 2, 3], 1, { get() { return 5; } }).entries()", "true", "", ""}};
        for (String[] testCase : cases) {
            JSIterator iterator = (JSIterator) context.eval(testCase[0]);
            assertThat(iterator.canPeek()).as(testCase[0]).isTrue();
            assertThat(iterator.hasPairs()).as(testCase[0]).isEqualTo(Boolean.parseBoolean(testCase[1]));
            // Reading ahead takes nothing, however often it happens.
            for (int i = 0; i < 2; i++) {
                JSIterator.Ahead ahead = iterator.peek(10);
                assertThat(join(ahead.values(), ahead.count())).as(testCase[0]).isEqualTo(testCase[2]);
                assertThat(ahead.seconds() == null ? "" : join(ahead.seconds(), ahead.count())).as(testCase[0])
                        .isEqualTo(testCase[3]);
            }
            JSIterator.Ahead first = iterator.peek(1);
            assertThat(first.count()).as(testCase[0]).isEqualTo(testCase[2].isEmpty() ? 0 : 1);
            iterator.skip(first.count());
            JSIterator.Ahead rest = iterator.peek(10);
            assertThat(join(rest.values(), rest.count())).as(testCase[0])
                    .isEqualTo(testCase[2].contains(",") ? testCase[2].substring(testCase[2].indexOf(',') + 1) : "");
        }
        JSIterator arguments = (JSIterator) context
                .eval("(function () { return arguments[Symbol.iterator](); })(1, 2)");
        assertThat(arguments.canPeek()).isFalse();
        assertThat(((JSIterator) context.eval("const done = [1].values(); [...done]; done")).peek(5).count()).isZero();
    }

    /** A caller that only wants numbers gets them unboxed, and a mark in place of anything else. */
    @Test
    public void testPeekNumbers() {
        String[][] cases = {{"[1, 2.5, -0].values()", "1.0,2.5,-0.0"}, {"[1, 'a', null].values()", "1.0,-,-"},
                {"[1, , 3].values()", "1.0,-,3.0"}, {"['a', , 3].values()", "-,-,3.0"}, {"[4, 5].keys()", "0.0,1.0"},
                {"new Set([1, 'x', 3]).values()", "1.0,-,3.0"}, {"new Uint8Array([7, 8]).values()", "7.0,8.0"},
                {"new Float64Array(new BigUint64Array([0x7FFC0DEADBEEF001n]).buffer).values()", "NaN"},
                {"'12'[Symbol.iterator]()", "-,-"}, {"[].values()", ""},
                {"Object.defineProperty([1, 2, 3], 1, { get() { return 5; } }).values()", ""}};
        for (String[] testCase : cases) {
            JSIterator iterator = (JSIterator) context.eval(testCase[0]);
            for (int i = 0; i < 2; i++) {
                assertThat(Arrays.stream(iterator.peekNumbers(10))
                        .mapToObj(number -> JSArray.isDenseNumber(number) ? String.valueOf(number) : "-")
                        .collect(Collectors.joining(","))).as(testCase[0]).isEqualTo(testCase[1]);
            }
            assertThat(iterator.peekNumbers(1)).as(testCase[0]).hasSize(testCase[1].isEmpty() ? 0 : 1);
        }
        JSIterator iterator = (JSIterator) context.eval("[1, 2, 3].values()");
        iterator.skip(2);
        assertThat(iterator.peekNumbers(10)).containsExactly(3);
        iterator.skip(1);
        assertThat(iterator.peekNumbers(10)).isEmpty();
    }

    @Test
    public void testSets() {
        assertStringWithJavet(
                """
                        const list = Array.from({ length: 700 }, (_, i) => i % 600);
                        const objects = Array.from({ length: 300 }, () => ({}));
                        let added = 0;
                        class Counting extends Set { add(value) { added++; return super.add(value); } }
                        class Plain extends Set { }
                        [
                          new Set(list).size, new Set(list.values()).size, new Set('hello').size, [...new Set([0, -0, NaN, NaN, 1n, 1n, '1', 1])].map(String).join(),
                          new Counting(list).size, added, new Plain(new Set(list)).size, new WeakSet(objects).has(objects[299]), Object.is([...new Set([-0])][0], 0),
                          new Set([, 1, , 2]).size, new Set(new Map([[1, 2], [3, 4]])).size, new Set(new Uint8Array(600)).size, new Set([1n, ...list, 2n]).size,
                        ].join(' ')
                        """,
                """
                        const list = Array.from({ length: 600 }, (_, i) => i);
                        Object.defineProperty(list, 300, { get() { list.length = 310; return 'getter'; } });
                        let error = '';
                        try { new WeakSet([{}, 1]); } catch (e) { error = e.name; }
                        const set = new Set(list);
                        [set.size, set.has('getter'), set.has(309), set.has(310), error].join()
                        """);
    }

    @Test
    public void testSpread() {
        assertStringWithJavet(
                """
                        const list = Array.from({ length: 1000 }, (_, i) => i);
                        const used = list.values();
                        for (let i = 0; i < 300; i++) used.next();
                        [
                          [...list].length, [0, ...list, 5, ...'ab'].length, [...used].length, [...used].length, used.next().done, [...new Set(list)][999],
                          [...new Map([[1, 2], [3, 4]])].join('|'), [...list.keys()].length, [...new Uint8Array(600)].length, [, , ...[1, 2]].length,
                          [...[1, 2.5, 'x', null, undefined, 3n]].map(String).join(), Math.max(...list), [...'\\u{1F600}\\uD800x'].length,
                        ].join(' ')
                        """,
                """
                        // A hole and a getter are ordinary reads, and what runs then can change the rest.
                        const list = Array.from({ length: 600 }, (_, i) => i);
                        delete list[299];
                        Array.prototype[299] = 'inherited';
                        Object.defineProperty(list, 400, { get() { list.length = 500; list[450] = 'changed'; return 'getter'; } });
                        const copy = [...list];
                        delete Array.prototype[299];
                        [copy.length, copy[299], copy[400], copy[450], copy[499]].join()
                        """,
                """
                        const list = [1, 2, 3];
                        const iterator = list.values();
                        iterator.next = function () { return { done: list.length > 5, value: list.push(0) }; };
                        const next = Object.getPrototypeOf([][Symbol.iterator]()).next;
                        const borrowed = { next, [Symbol.iterator]() { return this; } };
                        let error = '';
                        try { [...borrowed]; } catch (e) { error = e.name; }
                        [[...{ [Symbol.iterator]: () => iterator }].join(), list.length, error].join(' ')
                        """);
    }

    private static String join(JSValue[] values, int count) {
        return Arrays.stream(values, 0, count).map(JSValue::toString).collect(Collectors.joining(","));
    }
}
