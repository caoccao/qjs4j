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

package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.builtins.object.ObjectConstructor;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code Map.groupBy} and {@code Object.groupBy} decode a numeric callback after 256 calls. Every case has more
 * elements than that, and groups them as V8 does.
 */
public class GroupByCallbackTest extends BaseJavetTest {
    @Test
    public void testCallbacksThatStopBeingNumeric() {
        assertStringWithJavet("""
                (() => {
                  // The elements change type, a hole reads as undefined, and a numeric string is converted.
                  const items = Array.from({ length: 700 }, (_, i) => i);
                  items[300] = 'text';
                  items[301] = '12';
                  items[302] = null;
                  items[303] = 1.5;
                  items[304] = { valueOf: () => 7 };
                  delete items[305];
                  items[306] = 2 ** 40;
                  const map = Map.groupBy(items, (v) => v & 7);
                  const object = Object.groupBy(items, (v) => v & 7);
                  return JSON.stringify([[...map], object]);
                })()""",
                """
                        (() => {
                          // A captured variable, the arguments object and this are what they are in any call.
                          const items = Array.from({ length: 600 }, (_, i) => i);
                          let factor = 2;
                          const captured = Map.groupBy(items, (v) => { if (v === 400) factor = 3; return v * factor % 5; });
                          const counted = Map.groupBy(items, function (v, i) { return arguments.length + (this === undefined) + v % 2; });
                          const both = Object.groupBy(items, (v, i) => v - i);
                          const swapped = Object.groupBy(items.slice().reverse(), (v, i) => (v - i) % 3);
                          return JSON.stringify([[...captured], [...counted].map(([k, v]) => v.length), both, swapped]);
                        })()""",
                """
                        (() => {
                          // An error stops the grouping at its element and closes the iterator.
                          const log = [];
                          function* source() {
                            try { for (let i = 0; i < 1000; i++) yield i; } finally { log.push('closed'); }
                          }
                          for (const groupBy of [Map.groupBy, Object.groupBy]) {
                            try {
                              groupBy(source(), (v) => { if (v === 500) throw new Error('at ' + v); return v & 1; });
                            } catch (error) {
                              log.push(error.message);
                            }
                            log.push(groupBy.length);
                          }
                          return log.join();
                        })()""");
    }

    @Test
    public void testLongGroupingsObserveTheDeadline() {
        resetContext();
        JSArray items = context.createJSArray(0);
        for (int i = 0; i < 200_000; i++) {
            items.push(JSNumber.of(i));
        }
        JSValue callback = context.eval("(v) => v & 1");
        for (JSNativeCallback groupBy : new JSNativeCallback[]{MapConstructor::groupBy, ObjectConstructor::groupBy}) {
            context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() - 1);
            try {
                assertThatThrownBy(() -> groupBy.call(context, JSUndefined.INSTANCE, new JSValue[]{items, callback}))
                        .isInstanceOf(JSTerminationException.class);
            } finally {
                context.getVirtualMachine().setExecutionDeadline(0);
            }
        }
    }

    @Test
    public void testNumericCallbacks() {
        assertStringWithJavet(
                """
                        (() => {
                          const items = Array.from({ length: 1000 }, (_, i) => i);
                          const callbacks = [(v) => v & 7, (v) => v % 3 - 1, (v) => v / 4 | 0, (v, i) => i & 3, (v, i) => (v + i) % 5,
                                             (v) => v > 500, (v) => v === 999, () => 1, (v) => v, (v) => -v * 0];
                          return callbacks.map((callback) => {
                            const map = Map.groupBy(items, callback);
                            const object = Object.groupBy(items, callback);
                            const sum = (values) => values.reduce((a, b) => (a * 31 + b) % 1000003, values.length);
                            return [map.size, [...map.keys()].slice(0, 9).map((k) => typeof k + String(k) + Object.is(k, -0)),
                                    [...map.values()].map(sum).join().slice(0, 200), Object.keys(object).length,
                                    Object.values(object).map(sum).join().slice(0, 200)].join(';');
                          }).join('|');
                        })()""",
                """
                        (() => {
                          // The same keys, and a failure, from callbacks that are evaluated without a call after 256 elements.
                          const items = Array.from({ length: 900 }, (_, i) => i % 3 === 0 ? Infinity : i % 3 === 1 ? -i : i);
                          const show = (values) => values.length + ':' + values.slice(-2);
                          const log = [];
                          for (const callback of [(v) => v - v, (v) => v * 0, (v, i) => i & 1, (v) => v < 0, (v, i) => i * 0.5 | 0]) {
                            const map = Map.groupBy(items, callback);
                            const object = Object.groupBy(items, callback);
                            log.push(map.size, [...map.keys()].slice(0, 4).map((k) => typeof k + String(k) + Object.is(k, -0)),
                              [...map.values()].slice(0, 4).map(show), Object.keys(object).length,
                              Object.keys(object).slice(0, 4), Object.values(object).slice(0, 4).map(show));
                          }
                          function* source(last) {
                            try { for (let i = 0; i < 500; i++) yield i; yield last; yield 1; } finally { log.push('closed'); }
                          }
                          for (const last of [1n, Symbol('s'), { valueOf() { throw new Error('valueOf'); } }, '3']) {
                            for (const groupBy of [Map.groupBy, Object.groupBy]) {
                              try {
                                const groups = groupBy(source(last), (v) => v & 1);
                                log.push(groups instanceof Map ? groups.size : Object.keys(groups).length);
                              } catch (error) {
                                log.push(error.name);
                              }
                            }
                          }
                          let factor = 1;
                          const changing = {
                            *[Symbol.iterator]() {
                              for (let i = 0; i < 600; i++) { if (i === 400) factor = 2; yield i & 1; }
                            },
                          };
                          log.push([...Map.groupBy(changing, (v) => v * factor)].map(([k, v]) => [k, v.length]));
                          return JSON.stringify(log);
                        })()""",
                """
                        (() => {
                          // NaN is one key, and both zeros are the same one.
                          const items = Array.from({ length: 800 }, (_, i) => i % 2 ? i : -i);
                          const map = Map.groupBy(items, (v) => v % 1 * v);
                          const nan = Map.groupBy(items, (v) => v * NaN);
                          const typed = Map.groupBy(new Int8Array(600).fill(5), (v, i) => i % 4);
                          const set = Map.groupBy(new Set(items), (v) => v > 0);
                          return JSON.stringify([map.size, Object.is([...map.keys()][0], 0), nan.size, nan.get(NaN).length,
                            [...typed].map(([k, v]) => [k, v.length, v[0]]), [...set].map(([k, v]) => [k, v.length])]);
                        })()""");
    }
}
