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

package com.caoccao.qjs4j.builtins;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * The objects that built-in functions return have own properties, whatever setters their prototypes have.
 */
public class BuiltinResultTest extends BaseJavetTest {
    @Test
    public void testDecodedCounts() {
        assertStringWithJavet(
                """
                        (() => {
                          let seen = '';
                          for (const key of ['read', 'written']) {
                            Object.defineProperty(Object.prototype, key, { set(value) { seen += key; throw 42; } });
                          }
                          const bytes = new Uint8Array(4);
                          return JSON.stringify([bytes.setFromHex('ff'), bytes.setFromBase64('AAECAwQF'), bytes.setFromHex(''), seen]) + bytes;
                        })()""");
    }

    @Test
    public void testDescriptors() {
        assertStringWithJavet(
                """
                        (() => {
                          let seen = '';
                          for (const key of ['value', 'writable', 'enumerable', 'configurable']) {
                            Object.defineProperty(Object.prototype, key, { __proto__: null, set(value) { seen += key; }, configurable: true });
                          }
                          const names = [Object.getOwnPropertyDescriptor({ x: 1 }, 'x'), Reflect.getOwnPropertyDescriptor([], 'length'),
                            Object.getOwnPropertyDescriptor(class { static get x() { return 1; } }, 'x')].map(d => Reflect.ownKeys(d).join());
                          return names.join('|') + seen;
                        })()""",
                """
                        (() => {
                          let seen = '';
                          for (const key of ['get', 'set']) {
                            Object.defineProperty(Object.prototype, key, { __proto__: null, set(value) { seen += key; }, configurable: true });
                          }
                          const descriptor = Object.getOwnPropertyDescriptor(class { static get x() { return 1; } }, 'x');
                          return Reflect.ownKeys(descriptor).join() + typeof descriptor.get + seen;
                        })()""",
                """
                        (() => {
                          const descriptors = Object.getOwnPropertyDescriptors({ ['__proto__']: 5, [Symbol('s')]: 1, 1: 2 });
                          return [Reflect.ownKeys(descriptors).map(String).join(), Object.getPrototypeOf(descriptors) === Object.prototype,
                            JSON.stringify(Object.defineProperties({}, descriptors)), descriptors.value].join(' ');
                        })()""",
                """
                        (() => {
                          Object.defineProperty(Object.prototype, 'name', { set(value) { throw value; } });
                          return Object.keys(Object.getOwnPropertyDescriptors({ name: 1 })).join();
                        })()""");
    }

    @Test
    public void testDescriptorsOfProxyTraps() {
        assertStringWithJavet(
                """
                        (() => {
                          let seen = '';
                          for (const key of ['value', 'writable', 'enumerable', 'configurable']) {
                            Object.defineProperty(Object.prototype, key, { __proto__: null, set(value) { seen += key; }, configurable: true });
                          }
                          const proxy = new Proxy({}, {
                            defineProperty(target, key, descriptor) {
                              seen += key + '(' + Reflect.ownKeys(descriptor) + ')';
                              return Object.hasOwn(descriptor, 'value') && Reflect.defineProperty(target, key, descriptor);
                            },
                          });
                          const results = [Reflect.defineProperty(proxy, 'x', { value: 1 }), Reflect.defineProperty(proxy, 'y', { writable: true }),
                            Reflect.set(proxy, 'z', 2), Reflect.set(proxy, 'z', 3)];
                          return [results, seen].join(' ');
                        })()""",
                """
                        (() => {
                          let seen = '';
                          for (const key of ['get', 'set']) {
                            Object.defineProperty(Object.prototype, key, { __proto__: null, set(value) { seen += key; }, configurable: true });
                          }
                          const proxy = new Proxy({}, {
                            defineProperty(target, key, descriptor) {
                              seen += '(' + Reflect.ownKeys(descriptor) + ')';
                              return Object.hasOwn(descriptor, 'get');
                            },
                          });
                          return [Reflect.defineProperty(proxy, 'x', { get() {} }), Reflect.defineProperty(proxy, 'x', { __proto__: null, set() {} }), seen].join(' ');
                        })()""");
    }

    @Test
    public void testPartsOfFormattedTexts() {
        assertStringWithJavet(
                """
                        (() => {
                          let seen = '';
                          for (const key of ['type', 'value', 'source', 'unit']) {
                            Object.defineProperty(Object.prototype, key, { __proto__: null, set(value) { seen += key; throw 42; }, configurable: true });
                          }
                          const parts = [
                            new Intl.NumberFormat('en').formatToParts(-1234.5),
                            new Intl.NumberFormat('en').formatRangeToParts(1, 2),
                            new Intl.DateTimeFormat('en', { timeZone: 'UTC' }).formatToParts(0),
                            new Intl.DateTimeFormat('en', { timeZone: 'UTC' }).formatRangeToParts(0, 1e11),
                            new Intl.ListFormat('en').formatToParts(['a', 'b', 'c']),
                            new Intl.RelativeTimeFormat('en').formatToParts(3, 'day'),
                            new Intl.DurationFormat('en', { style: 'digital' }).formatToParts({ hours: 1, minutes: 2 }),
                          ];
                          return JSON.stringify(parts.map(list => list.map(part => Object.entries(part)))) + seen;
                        })()""");
    }

    @Test
    public void testPromises() {
        assertStringWithJavet("""
                (() => {
                  let seen = '';
                  for (const key of ['promise', 'resolve', 'reject']) {
                    Object.defineProperty(Object.prototype, key, { set(value) { seen += key; throw 42; } });
                  }
                  const { promise, resolve, reject } = Promise.withResolvers();
                  resolve('resolved');
                  return promise.then(value => [value, typeof reject, seen].join());
                })()""",
                """
                        (() => {
                          let seen = '';
                          for (const key of ['status', 'value', 'reason']) {
                            Object.defineProperty(Object.prototype, key, { __proto__: null, set(value) { seen += key; throw 42; }, configurable: true });
                          }
                          return Promise.allSettled([1, Promise.reject(2), Promise.resolve(3)]).then(results => JSON.stringify(results) + seen);
                        })()""");
    }

    @Test
    public void testPromisesByName() {
        // V8 has neither method. The result has no prototype, and the order of the argument, whichever settles first.
        context.eval(
                """
                        (() => {
                          Object.defineProperty(Object.prototype, 'a', { set(value) { throw 42; } });
                          const { promise, resolve } = Promise.withResolvers();
                          const promises = { b: promise, a: 1, ['__proto__']: 2, [Symbol('s')]: 3, 0: Promise.resolve(4) };
                          Object.defineProperty(promises, 'hidden', { get() { throw 'read'; }, enumerable: false });
                          Promise.allKeyed(promises).then(value => {
                            const keys = Reflect.ownKeys(value);
                            globalThis.named = [keys.map(String), keys.map(key => value[key]), Object.getPrototypeOf(value)].join('|');
                          });
                          Promise.resolve().then(() => resolve('last'));
                        })()""");
        assertEvalText("named", "0,b,a,__proto__,Symbol(s)|4,last,1,2,3|");
        context.eval(
                """
                        globalThis.results = [];
                        Promise.allSettledKeyed({ x: Promise.reject(1), y: 2 }).then(value => results.push(JSON.stringify(value)));
                        Promise.allKeyed({ x: Promise.reject('first'), y: Promise.reject('second') }).catch(reason => results.push(reason));
                        Promise.allKeyed({}).then(value => results.push(Reflect.ownKeys(value).length));""");
        assertEvalText("results.sort().join()",
                "0,first,{\"x\":{\"status\":\"rejected\",\"reason\":1},\"y\":{\"status\":\"fulfilled\",\"value\":2}}");
    }

    @Test
    public void testRevocableProxy() {
        assertStringWithJavet("""
                (() => {
                  let seen = '';
                  for (const key of ['proxy', 'revoke']) {
                    Object.defineProperty(Object.prototype, key, { set(value) { seen += key; throw 42; } });
                  }
                  const result = Proxy.revocable({ x: 1 }, {});
                  const { proxy, revoke } = result;
                  const before = proxy.x;
                  revoke();
                  try {
                    proxy.x;
                  } catch (e) {
                    return [Object.keys(result), before, e.message, seen].join();
                  }
                })()""");
    }
}
