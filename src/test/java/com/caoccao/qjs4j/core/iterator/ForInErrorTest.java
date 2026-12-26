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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * What a proxy throws while a {@code for...in} loop or JSON lists its properties ends the listing: neither the body of
 * the loop nor a reviver runs with it. Compared with V8.
 */
public class ForInErrorTest extends BaseJavetTest {
    @Test
    public void testAnInvalidResultOfATrapEndsTheListing() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const proxy = new Proxy({ a: 1, b: 2 }, {
                    getOwnPropertyDescriptor(target, key) { log.push(key); return 1; }
                  });
                  try { for (const key in proxy) log.push('body'); } catch (e) { log.push(e.name); }
                  try { JSON.stringify(proxy); } catch (e) { log.push(e.name); }
                  return log.join();
                })()""", """
                (() => {
                  const log = [];
                  const proxy = new Proxy({ a: 1 }, {
                    ownKeys() { return 1; }, getPrototypeOf() { log.push('getPrototypeOf'); return null; }
                  });
                  try { for (const key in proxy) log.push('body'); } catch (e) { log.push(e.name); }
                  return log.join();
                })()""", """
                (() => {
                  const log = [];
                  const proxy = new Proxy({ a: 1 }, { getPrototypeOf() { return 1; } });
                  try { for (const key in proxy) log.push('body'); } catch (e) { log.push(e.name); }
                  return log.join();
                })()""",
                """
                        (() => {
                          const log = [];
                          try {
                            JSON.parse('{"a": 1, "b": 2}', function (key, value) {
                              log.push(key);
                              if (key === 'a') {
                                this.b = new Proxy({ c: 1, d: 2 }, { getOwnPropertyDescriptor(target, key) { return key === 'd' ? 1 : Reflect.getOwnPropertyDescriptor(target, key); } });
                              }
                              return value;
                            });
                          } catch (e) { log.push(e.name); }
                          return log.join();
                        })()""");
    }

    @Test
    public void testARevokedProxyHasNoProperties() {
        assertStringWithJavet("""
                (() => {
                  const { proxy, revoke } = Proxy.revocable({ a: 1 }, {});
                  revoke();
                  let steps = 0;
                  try { for (const key in proxy) steps++; } catch (e) { return e.name + steps; }
                  return 'none' + steps;
                })()""", """
                (() => {
                  const { proxy, revoke } = Proxy.revocable({ a: 1, b: 2 }, {});
                  let steps = 0;
                  try { for (const key in proxy) { steps++; revoke(); } } catch (e) { return e.name + steps; }
                  return 'none' + steps;
                })()""", """
                (() => {
                  const { proxy, revoke } = Proxy.revocable({ a: 1 }, {});
                  revoke();
                  try { return JSON.stringify({ proxy }); } catch (e) { return e.name; }
                })()""");
    }

    @Test
    public void testTheFirstErrorEndsTheListing() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const proxy = new Proxy({ a: 1, b: 2 }, {
                    getOwnPropertyDescriptor(target, key) { log.push(key); throw new RangeError(); }
                  });
                  try { for (const key in proxy) log.push('body'); } catch (e) { log.push(e.name); }
                  try { JSON.stringify(proxy); } catch (e) { log.push(e.name); }
                  return log.join();
                })()""", """
                (() => {
                  const log = [];
                  const proxy = new Proxy({ a: 1 }, { getPrototypeOf() { throw new RangeError('prototype'); } });
                  try { for (const key in proxy) log.push('body'); } catch (e) { log.push(e.message); }
                  return log.join();
                })()""", """
                (() => {
                  const log = [];
                  try {
                    JSON.parse('{"a": 1, "b": 2}', function (key, value) {
                      log.push(key);
                      if (key === 'a') {
                        this.b = new Proxy({ c: 1, d: 2 }, { getOwnPropertyDescriptor() { throw new RangeError(); } });
                      }
                      return value;
                    });
                  } catch (e) { log.push(e.name); }
                  return log.join();
                })()""");
    }
}
