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
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

import com.caoccao.qjs4j.exceptions.JSTerminationException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The array methods that a caller can run ahead of the script: {@link ArrayChange} takes a change back exactly or
 * declines to make it, and {@link DenseCopies} leaves alone what could run script.
 */
public class ArrayChangeTest extends BaseJavetTest {
    private static final JSValue[][] ARGUMENTS = {{}, {JSNumber.of(1)}, {JSNumber.of(-2), JSNumber.of(1)},
            {JSNumber.of(0), JSNumber.of(9)}, {JSUndefined.INSTANCE}, {JSNumber.of(2.5), JSUndefined.INSTANCE}};
    /** Arrays with elements that are all their own, in both kinds of storage. */
    private static final String[] ARRAYS = {"[]", "[7]", "[1, 2, 3, 4]", "[1.5, -0, NaN]", "['a', 'b', 'c', 'd', 'e']",
            "[1, 'x', undefined, null]", "[1, , 3, ,]", "[, 'a', 'b']", "[1, 2, ,]", "new Array(20)",
            "Array.from({ length: 40 }, (_, i) => i)"};
    /** Arrays that need the ordinary methods. */
    private static final String[] OTHERS = {"Object.freeze([])", "Object.freeze([1, 2])", "Object.seal([1, 2])",
            "Object.defineProperty([1, 2, 3], 0, { get() { return 5; }, configurable: true })",
            "Object.defineProperty([1, 2, 3], 'length', { writable: false })",
            "Object.setPrototypeOf([1, , 3], { 1: 'inherited' })", "({ length: 1, 0: 5 })", "'text'", "null"};

    private JSArray array(String source) {
        return (JSArray) context.eval(source);
    }

    /** What a script can tell about an array. */
    private String describe(JSValue value) {
        context.getGlobalObject().set("value", value);
        return context
                .eval("""
                        Object.is(value, null) || typeof value !== 'object' ? String(value) : [value.length, Object.keys(value), Array.from({ length: value.length }, (_, i) =>
                          i in value ? typeof value[i] + (Object.is(value[i], -0) ? '-0' : value[i]) : 'hole'), Object.getOwnPropertyDescriptor(value, 'length')?.value].join('|')
                        """)
                .toString();
    }

    @Test
    public void testChangesAndTheirUndo() {
        for (ArrayChange change : ArrayChange.values()) {
            for (String source : ARRAYS) {
                for (JSValue[] arguments : ARGUMENTS) {
                    JSValue first = JSValue.argumentOrUndefined(arguments, 0);
                    JSValue second = JSValue.argumentOrUndefined(arguments, 1);
                    JSArray array = array(source);
                    String before = describe(array);
                    int length = (int) array.getLength();
                    if (change == ArrayChange.EXCHANGE) {
                        first = array("Array.from({ length: " + length + " }, (_, i) => 'n' + i)");
                    }
                    String name = change + " " + source + " " + arguments.length + " " + first + " " + second;
                    JSValue saved = change.save(context, array, first, second);
                    JSValue result = saved == null
                            ? null
                            : change.evaluate(context, array, arguments.length, first, second);
                    if (result == null) {
                        assertThat(describe(array)).as(name).isEqualTo(before);
                        continue;
                    }
                    if (change != ArrayChange.EXCHANGE) {
                        // The ordinary method does the same.
                        JSArray other = array(source);
                        JSValue ordinary = change.call(context, other, arguments);
                        assertThat(describe(array)).as(name).isEqualTo(describe(other));
                        assertThat(describe(result)).as(name).isEqualTo(describe(ordinary));
                        assertThat(result == array).as(name).isEqualTo(ordinary == other);
                    }
                    assertThat(change.returnsReceiver()).as(name).isEqualTo(result == array);
                    change.undo(array, length, saved, result);
                    assertThat(describe(array)).as(name).isEqualTo(before);
                    // The storage still takes everything.
                    array.push(JSNumber.of(5));
                    assertThat(array.getLength()).as(name).isEqualTo(length + 1L);
                    assertThat(array.get(length)).as(name).hasToString("5");
                }
            }
            for (String source : OTHERS) {
                JSValue receiver = context.eval(source);
                String before = describe(receiver);
                JSValue argument = change == ArrayChange.EXCHANGE ? array("[1, 2]") : JSNumber.of(1);
                assertThat(change.evaluate(context, receiver, 1, argument, JSUndefined.INSTANCE)).as(change + source)
                        .isNull();
                assertThat(describe(receiver)).as(change + source).isEqualTo(before);
            }
        }
    }

    @Test
    public void testCopies() {
        assertStringWithJavet(
                """
                        const show = (a) => Array.isArray(a) ? '[' + Array.from({ length: a.length }, (_, i) => i in a ? show(a[i]) : '_') + ']' : Object.is(a, -0) ? '-0' : String(a);
                        const lists = [[], [1, 2, 3], [1.5, -0, NaN], ['a', , 'c'], [, 1], [[1, [2, [3]]], 4, [], [[]], [, 5]]], out = [];
                        for (const list of lists) {
                          for (const [start, end] of [[], [1], [-2], [0, 2], [-2, -1], [2, 1], [1.7, 2.9], [NaN, Infinity], [-Infinity], [undefined, 1], ['1', '2'], [null]]) out.push(show(list.slice(start, end)));
                          for (const depth of [undefined, 0, 1, 2, -1, 1.9, NaN, Infinity, '2']) out.push(show(list.flat(depth)));
                          out.push(show(list.toReversed()));
                          for (const index of [0, -1, 1.5, 5, -9, NaN, '1']) { try { out.push(show(list.with(index, 'w'))); } catch (e) { out.push(e.name + e.message); } }
                          out.push(show(list));
                        }
                        out.join('\\n')""",
                """
                        const log = [];
                        class List extends Array {}
                        const list = List.from([3, 1, 2]), frozen = Object.freeze([3, 1, 2]);
                        log.push(list.slice() instanceof List, list.flat() instanceof List, list.toReversed() instanceof List, list.with(0, 1) instanceof List, list.splice(0, 1) instanceof List);
                        log.push(frozen.slice(1), frozen.toReversed(), frozen.with(0, 9), frozen.flat());
                        Array.prototype[1] = 'inherited';
                        try { log.push([1, , 3].slice(), [1, , 3].flat(), [1, , 3].toReversed(), Object.hasOwn([1, , 3].slice(), 1), [1, , 3].fill(0, 2), [5, ,].pop()); } finally { delete Array.prototype[1]; }
                        const nested = [1, new Proxy([2, 3], { get(target, key) { log.push(String(key)); return Reflect.get(target, key); } })];
                        log.push(nested.flat());
                        log.join()""");
    }

    /** An array that contains itself makes flattening endless, or at least long. The host can interrupt the method. */
    @Test
    public void testFlatWithinItself() {
        JSArray list = array("const list = [1]; list.push(list, list); list");
        assertThat(DenseCopies.flat(context, list, 1, JSNumber.of(40), JSUndefined.INSTANCE)).isNull();
        assertThat(DenseCopies.flat(context, list, 1, JSNumber.of(2), JSUndefined.INSTANCE)).isNotNull();
        assertThat(context.eval("list.flat(3).length")).hasToString("31");
    }

    /** The host can interrupt a script before a change of a long array, which stays as it is then. */
    @Test
    public void testInterrupts() {
        JSArray array = array("Array.from({ length: 5000 }, (_, i) => i)");
        String before = describe(array);
        context.getRuntime().requestInterrupt();
        try {
            for (ArrayChange change : ArrayChange.values()) {
                assertThatThrownBy(() -> change.evaluate(context, array, 1, JSNumber.of(1), JSUndefined.INSTANCE))
                        .as(change.name()).isInstanceOf(JSTerminationException.class);
            }
        } finally {
            context.getRuntime().clearInterrupt();
        }
        assertThat(describe(array)).isEqualTo(before);
    }
}
