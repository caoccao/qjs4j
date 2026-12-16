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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The property-access fast paths: {@code a[i]} and {@code a[i] = v} on plain dense array elements, and named reads on
 * primitives that start at the intrinsic prototype instead of boxing the receiver. Each case that must leave the fast
 * path is compared with V8.
 */
public class PropertyAccessFastPathTest extends BaseJavetTest {
    @Test
    public void testACompoundAssignmentWhoseGetterFails() {
        // The element read of `o[k] += 1` reports a getter's failure, a native one included, and writes nothing.
        assertStringWithJavet(
                """
                        var o = Object.defineProperty({}, 'p', { get: Symbol.prototype.valueOf, set(v) { this.written = v; }, configurable: true });
                        var k = 'p';
                        var outcome;
                        try { o[k] += 1; outcome = 'no error'; } catch (e) { outcome = e.name; }
                        [outcome, String(o.written)].join()""");
    }

    @Test
    public void testAppendsThatCannotUseTheDenseStorage() {
        assertStringWithJavet(
                """
                        var a = [1]; a[3] = 4;
                        var b = [1]; Object.preventExtensions(b); var bErr = 'none'; try { b[1] = 2; } catch (e) { bErr = e.name; }
                        var c = [1]; Object.defineProperty(c, 'length', { writable: false }); var cErr = 'none';
                        try { c[1] = 2; } catch (e) { cErr = e.name; }
                        JSON.stringify([a, b, c, bErr, cErr])""");
    }

    @Test
    public void testArrayElementFieldReads() {
        assertStringWithJavet("""
                (() => {
                  const proto = { x: 4 };
                  const a = [{ x: 1 }, { y: 0, x: 2 }, Object.create(proto), { x: undefined }];
                  const log = [];
                  function read(i) { return a[i].x; }
                  for (let i = 0; i < 12; i++) log.push(read(i & 3));
                  a[0].x = 5;
                  proto.x = 6;
                  log.push(read(-0), read(2));
                  Object.setPrototypeOf(a[2], { x: 7 });
                  delete a[1].x;
                  log.push(read(2), read(1));
                  Object.defineProperty(a[0], 'x', { get() { log.push(this === a[0]); throw 42; } });
                  try { read(0); } catch (e) { log.push(e); }
                  a[0] = new Proxy({ x: 8 }, { get(t, k) { log.push(k); return t[k]; } });
                  log.push(read(0));
                  return JSON.stringify(log);
                })()
                """, """
                (() => {
                  const log = [];
                  const point = { x: 3, m() { return this.x; } };
                  const a = [point, null, , 'abc'];
                  function read(i) { return a[i].x; }
                  function call(i) { return a[i].m(); }
                  log.push(read(0), read(0), call(0), call(0), read(3));
                  for (const i of [1, 2, 4]) {
                    try { read(i); } catch (e) { log.push(e.name); }
                  }
                  Object.defineProperty(a, 0, { get() { log.push('index'); return point; } });
                  log.push(read({ toString() { log.push('key'); return '0'; } }), read(0));
                  return JSON.stringify(log);
                })()
                """);
    }

    @Test
    public void testArrayElementPrimitiveFields() {
        assertStringWithJavet("""
                (() => {
                  const a = [1, 'text', false, { x: 4 }];
                  const log = [];
                  function read(i) { return a[i].x; }
                  try {
                    Number.prototype.x = 1;
                    String.prototype.x = 2;
                    Boolean.prototype.x = 3;
                    for (let i = 0; i < 12; i++) log.push(read(i & 3));
                    Number.prototype.x = 5;
                    delete Boolean.prototype.x;
                    Object.defineProperty(String.prototype, 'x', {
                      configurable: true, get() { 'use strict'; log.push(typeof this); return this.length; }
                    });
                    log.push(read(0), read(1), read(2));
                    return JSON.stringify(log);
                  } finally {
                    delete Number.prototype.x;
                    delete String.prototype.x;
                    delete Boolean.prototype.x;
                  }
                })()
                """);
    }

    @Test
    public void testArrayElementReads() {
        assertStringWithJavet("""
                var a = [10, , 30, 'x', { k: 1 }];
                Array.prototype[1] = 'from prototype';
                var r = [a[0], a[1], a[2], a[3], a[4].k, a[5], a[-0], a[0.5], a[-1], a[2 ** 31], a['2']];
                delete Array.prototype[1];
                var accessor = [1, 2];
                Object.defineProperty(accessor, 0, { get() { return 'getter'; }, configurable: true });
                r.push(accessor[0], accessor[1]);
                JSON.stringify(r)""");
    }

    @Test
    public void testArrayElementWrites() {
        assertStringWithJavet("""
                var a = [1, 2, 3];
                a[0] = 'a'; a[3] = 'appended'; a[5] = 'gap'; a[1.5] = 'fraction'; a[-1] = 'negative';
                var holes = [1, , 3];
                holes[1] = 'filled';
                var protoSetter = [];
                var setterCalls = [];
                Object.defineProperty(Array.prototype, 0, { set(v) { setterCalls.push(v); }, configurable: true });
                protoSetter[0] = 'through setter';
                delete Array.prototype[0];
                var short = [1];
                Object.defineProperty(short, 'length', { writable: false });
                short[1] = 'ignored';
                var closed = Object.preventExtensions([1]);
                closed[0] = 'kept'; closed[1] = 'ignored';
                JSON.stringify([a, a.length, a[1.5], a[-1], holes, protoSetter.length, setterCalls, short, closed])""");
        assertErrorWithJavet("""
                'use strict';
                var frozen = Object.freeze([1, 2]);
                frozen[0] = 3;""", """
                'use strict';
                var sealed = Object.seal([1]);
                sealed[1] = 2;""", """
                'use strict';
                var fixed = [1];
                Object.defineProperty(fixed, 'length', { writable: false });
                fixed[1] = 2;""");
    }

    @Test
    public void testDenseIndexFallbacks() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  function read(a, i) { return a[i & 3]; }
                  const a = [11, 12, 13];
                  log.push(read(a, 5));
                  delete a[1];
                  Object.setPrototypeOf(a, { get 1() { log.push(this === a); return 27; } });
                  log.push(read(a, 5), a[1], read(a, 3));
                  Object.defineProperty(a, 1, { get() { throw 'getter'; } });
                  try { read(a, 5); } catch (e) { log.push(e); }
                  const b = [7, 8, 9];
                  const key = { valueOf() { log.push('key'); b[1] = 17; return 5; } };
                  log.push(read(b, key), read('abc', 6), read(new Uint8Array([5, 6]), 5));
                  const proxy = new Proxy(b, { get(t, k) { log.push(typeof k, k); return t[k]; } });
                  log.push(read(proxy, 5), proxy[1]);
                  for (const x of [1n, Symbol()]) {
                    try { read(b, x); } catch (e) { log.push(e.name); }
                  }
                  try { read(null, 5); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testDenseIntegerIndices() {
        assertStringWithJavet("""
                (() => {
                  const a = [-0, 7, NaN, 11];
                  a[-1] = 'negative';
                  const log = [Object.is(a[0], -0), Number.isNaN(a[2])];
                  for (const i of [0, -0, 1, -1, 2.75, 2 ** 32 + 3, -(2 ** 32) + 1,
                                   -2147483648, 2147483647, Infinity, NaN]) {
                    log.push(10 + a[i & 3], a[i | 0]);
                  }
                  const obj = { value: 42, read() { return this.value; } };
                  a[1] = obj;
                  const index = 5;
                  log.push(a[index & 3] === obj, a[index & 3].read());
                  a[3] = 4;
                  log.push(a[index | 0], ++a[index & 2], a[0], a[3] += 5);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testIndexKeysBuildTheirStringOnlyWhenAsked() {
        JSPropertyKey key = JSPropertyKey.fromIndex(123456);
        assertThat(key.asIndex()).isEqualTo(123456);
        assertThat(key.toPropertyString()).isEqualTo("123456");
        assertThat(key.toPropertyString()).isSameAs(key.toPropertyString());
    }

    @Test
    public void testMaskedIndexFollowedByFieldRead() {
        assertStringWithJavet("""
                (() => {
                  const rows = [{x: 1}, {a: 0, x: 2}, {b: 0, x: 3}, {c: 0, x: 4}];
                  function read(i) { return rows[i & 3].x; }
                  let total = 0;
                  for (let i = 0; i < 64; ++i) total += read(i);
                  rows[1].x = 17;
                  const log = [total, read(5)];
                  Object.defineProperty(rows[1], 'x', {
                    get() { log.push(this === rows[1]); return 29; }
                  });
                  log.push(read(9));
                  rows[1] = null;
                  try { read(13); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testPrimitiveReadsStartAtTheIntrinsicPrototype() {
        assertStringWithJavet(
                """
                        var r = [];
                        Object.defineProperty(Number.prototype, 'boom', { get() { throw new RangeError('number getter'); }, configurable: true });
                        try { (1).boom; } catch (e) { r.push(e.name); }
                        delete Number.prototype.boom;
                        const { 0: first, '1': second, 2: third, length } = 'abc';
                        r.push(first, second, third, length, (5).length, 'abc'.missing, (5n).toString(), true.toString());
                        r.join()""");
    }

    @Test
    public void testPrimitiveReceiversReadFromTheIntrinsicPrototype() {
        assertStringWithJavet(
                """
                        Object.defineProperty(String.prototype, 'strictThis', { get() { 'use strict'; return typeof this; }, configurable: true });
                        Object.defineProperty(Number.prototype, 'sloppyThis', { get() { return typeof this; }, configurable: true });
                        Object.defineProperty(Object.prototype, 'inherited', { get() { 'use strict'; return typeof this; }, configurable: true });
                        Boolean.prototype.flag = 'boolean';
                        var r = ['abc'.strictThis, (5).sloppyThis, true.inherited, Symbol('s').inherited, (5n).inherited,
                          'abc'.length, 'abc'[1], 'abc'['length'], 'abc'.missing, true.flag, Symbol('d').description,
                          (255).toString(16), (10n).toString(2), typeof 'abc'[Symbol.iterator], 'x'.toUpperCase()];
                        delete Object.prototype.inherited;
                        JSON.stringify(r)""");
        assertErrorWithJavet("null.x", "undefined.x", "var u; u.y");
    }
}
