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
package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Calls every method and accessor of the built-in prototypes on a wrong receiver, and compares the errors with V8. */
public class BuiltinErrorsTest extends BaseJavetTest {
    @Test
    public void testReceiversOfBuffersAndCollections() {
        assertStringWithJavet(
                """
                        const lines = [];
                        // V8 has no immutable buffers yet.
                        const missing = ['immutable', 'sliceToImmutable', 'transferToImmutable'];
                        for (const type of [Map, Set, WeakMap, WeakSet, WeakRef, FinalizationRegistry, ArrayBuffer, SharedArrayBuffer, DataView]) {
                          for (const key of Reflect.ownKeys(type.prototype)) {
                            const descriptor = Object.getOwnPropertyDescriptor(type.prototype, key);
                            for (const kind of ['get', 'set', 'value']) {
                              if (typeof descriptor[kind] !== 'function' || key === 'constructor' || missing.includes(key)) continue;
                              for (const receiver of [{}, 1, 'a', null, [1], new Map(), new ArrayBuffer(8)]) {
                                try { descriptor[kind].call(receiver); lines.push(`${type.name} ${String(key)} ${kind}: no error`); }
                                catch (error) { lines.push(`${type.name} ${String(key)} ${kind}: ${error}`); }
                              }
                            }
                          }
                        }
                        lines.sort().join('\\n');""");
    }

    @Test
    public void testReceiversOfDatesAndRegExps() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const type of [Date, RegExp, Promise, Symbol, BigInt, Number, Boolean]) {
                          for (const key of Reflect.ownKeys(type.prototype)) {
                            const descriptor = Object.getOwnPropertyDescriptor(type.prototype, key);
                            for (const kind of ['get', 'set', 'value']) {
                              if (typeof descriptor[kind] !== 'function' || key === 'constructor') continue;
                              for (const receiver of [{}, 1, null, undefined, true]) {
                                try { descriptor[kind].call(receiver); lines.push(`${type.name} ${String(key)} ${kind}: no error`); }
                                catch (error) { lines.push(`${type.name} ${String(key)} ${kind}: ${error}`); }
                              }
                            }
                          }
                        }
                        lines.sort().join('\\n');""");
    }

    @Test
    public void testReceiversOfIntl() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const name of ['Collator', 'DateTimeFormat', 'DisplayNames', 'DurationFormat', 'ListFormat', 'Locale', 'NumberFormat', 'PluralRules', 'RelativeTimeFormat', 'Segmenter']) {
                          const type = Intl[name];
                          for (const key of Reflect.ownKeys(type.prototype)) {
                            const descriptor = Object.getOwnPropertyDescriptor(type.prototype, key);
                            for (const kind of ['get', 'value']) {
                              if (typeof descriptor[kind] !== 'function' || key === 'constructor') continue;
                              for (const receiver of [{}, 1, 'a', null, new Intl.Collator('en')]) {
                                try { descriptor[kind].call(receiver); lines.push(`${name} ${String(key)} ${kind}: no error`); }
                                catch (error) { lines.push(`${name} ${String(key)} ${kind}: ${error}`); }
                              }
                            }
                          }
                        }
                        lines.sort().join('\\n');""");
    }

    @Test
    public void testReceiversOfIterators() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const prototypes = {
                          array: Object.getPrototypeOf([].values()), map: Object.getPrototypeOf(new Map().values()), set: Object.getPrototypeOf(new Set().values()),
                          string: Object.getPrototypeOf(''[Symbol.iterator]()), regExp: Object.getPrototypeOf('a'.matchAll(/a/g)), helper: Object.getPrototypeOf([].values().map(String)),
                          wrapper: Object.getPrototypeOf(Iterator.from({ next() {} })), generator: Object.getPrototypeOf(function* () {}).prototype,
                          disposable: DisposableStack.prototype, segments: Object.getPrototypeOf(new Intl.Segmenter('en').segment('a')),
                        };
                        for (const [name, prototype] of Object.entries(prototypes)) {
                          for (const key of Reflect.ownKeys(prototype)) {
                            const descriptor = Object.getOwnPropertyDescriptor(prototype, key);
                            for (const kind of ['get', 'value']) {
                              if (typeof descriptor[kind] !== 'function' || key === 'constructor') continue;
                              for (const receiver of [{}, 1, 'a', null, [1].values()]) {
                                try { descriptor[kind].call(receiver); lines.push(`${name} ${String(key)} ${kind}: no error`); }
                                catch (error) { lines.push(`${name} ${String(key)} ${kind}: ${error}`); }
                              }
                            }
                          }
                        }
                        lines.sort().join('\\n');""");
    }

    @Test
    public void testReceiversOfTemporal() {
        assertStringWithJavet(
                """
                        const lines = [];
                        // These accessors are not in the specification.
                        const missing = ['calendar', 'referenceISODay', 'referenceISOYear'];
                        for (const name of ['Duration', 'Instant', 'PlainDate', 'PlainDateTime', 'PlainMonthDay', 'PlainTime', 'PlainYearMonth', 'ZonedDateTime']) {
                          const type = Temporal[name];
                          for (const key of Reflect.ownKeys(type.prototype)) {
                            const descriptor = Object.getOwnPropertyDescriptor(type.prototype, key);
                            for (const kind of ['get', 'value']) {
                              if (typeof descriptor[kind] !== 'function' || key === 'constructor' || missing.includes(key)) continue;
                              for (const receiver of [{}, 1, 'a', null, new Date(0)]) {
                                try { descriptor[kind].call(receiver); lines.push(`${name} ${String(key)} ${kind}: no error`); }
                                catch (error) { lines.push(`${name} ${String(key)} ${kind}: ${error}`); }
                              }
                            }
                          }
                        }
                        lines.sort().join('\\n');""");
    }

    @Test
    public void testReceiversOfTypedArrays() {
        assertStringWithJavet("""
                const lines = [];
                const detached = new Uint8Array(4);
                detached.buffer.transfer();
                for (const key of Reflect.ownKeys(Object.getPrototypeOf(Uint8Array.prototype))) {
                  const descriptor = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(Uint8Array.prototype), key);
                  for (const kind of ['get', 'value']) {
                    if (typeof descriptor[kind] !== 'function' || key === 'constructor') continue;
                    for (const receiver of [{}, 1, 'a', null, [1], detached]) {
                      try { descriptor[kind].call(receiver); lines.push(`${String(key)} ${kind}: no error`); }
                      catch (error) { lines.push(`${String(key)} ${kind}: ${error}`); }
                    }
                  }
                }
                lines.sort().join('\\n');""");
    }
}
