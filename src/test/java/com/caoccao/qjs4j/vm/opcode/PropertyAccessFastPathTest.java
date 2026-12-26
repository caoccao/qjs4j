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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The property-access fast paths: {@code a[i]} and {@code a[i] = v} on dense and typed arrays, and named reads on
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
    public void testCapturedArrayFieldInSum() {
        assertStringWithJavet("""
                (() => {
                  const rows = [{x: 2.5}, {x: 0xffffffff}];
                  function add(i, left) { return (left + rows[i & 1].x) | 0; }
                  function mask(i) { return (5 + rows[i & 1].x) & 7; }
                  const log = [add(0, 3), add(1, 1), mask(0), mask(1), add(0, '6')];
                  rows[0].x = {valueOf() { log.push('right'); return 8; }};
                  log.push(add(0, {valueOf() { log.push('left'); return 4; }}));
                  rows[0].x = 1n;
                  try { add(0, 1); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testCapturedArrayIndexAndFieldFallbacks() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  let rows = [{x: 2}, {x: 7}];
                  function read(i) { return rows[i & 3].x; }
                  for (const i of [0, 5, NaN, 1.9, 2 ** 32 + 1, -3]) log.push(read(i));
                  const key = { valueOf() {
                    log.push('key');
                    rows = [{x: 11}];
                    return 1;
                  } };
                  log.push(read(key), read(0));
                  Object.setPrototypeOf(rows, {
                    get 1() { log.push(this === rows); return {x: 13}; }
                  });
                  log.push(read(5));
                  rows[0] = new Proxy({x: 17}, {
                    get(o, k) { log.push(k); return o[k]; }
                  });
                  log.push(read(0));
                  rows[0] = { get x() { throw 19; } };
                  try { read(0); } catch (e) { log.push(e); }
                  for (const i of [2, 1n, Symbol()]) {
                    try { read(i); } catch (e) { log.push(e.name); }
                  }
                  return log.join();
                })()
                """, """
                (() => {
                  const rows = [{x: 2}];
                  function read(i) { return rows[i & 0x80000001].x; }
                  rows[-2147483647] = {x: 3};
                  return [read(0), read(-1)].join();
                })()
                """, """
                (() => {
                  const rows = [{x: 2, m() { return this.x; }}];
                  function update(i) {
                    const m = rows[i & 3].m;
                    const previous = rows[i & 3].m();
                    rows[i & 3] = {x: previous + 1, m};
                    return rows[i & 3].m();
                  }
                  return [update(4), update(0), rows[0].x].join();
                })()
                """);
    }

    @Test
    public void testComputedStringReads() {
        assertStringWithJavet("""
                (() => {
                  const proto = { x: 8 };
                  const o = { __proto__: proto, x: 3, y: 7, hidden: undefined };
                  const log = [];
                  function read(obj, key) { return obj[key]; }
                  function add(obj, key, n) { return (n + obj[key]) | 0; }
                  for (const key of ['x', 'y', 'hidden', 'missing']) log.push(read(o, key));
                  log.push(add(o, 'x', 2147483647), add(o, 'y', '1'));
                  o.x = 5;
                  log.push(read(o, 'x'));
                  delete o.x;
                  log.push(read(o, 'x'));
                  Object.defineProperty(o, 'x', { configurable: true, get() { log.push(this === o); return this.y; } });
                  log.push(add(o, 'x', 1));
                  Object.defineProperty(o, 'x', { value: 42 });
                  log.push(read(o, 'x'));
                  Object.defineProperty(o, 'y', { get() { throw 'getter'; } });
                  try { add(o, 'y', 1); } catch (e) { log.push(e); }
                  return JSON.stringify(log);
                })()
                """, """
                (() => {
                  const log = [];
                  const o = { x: 4, m() { return this.x; }, 0: 12, '01': 13, '': 14 };
                  function read(obj, key) { return obj[key]; }
                  function call(obj, key) { return obj[key](); }
                  const p = new Proxy(o, { get(t, k, r) { log.push(k); return Reflect.get(t, k, r); } });
                  log.push(call(o, 'm'), call(p, 'm'), read(o, '0'), read(o, '01'), read(o, ''));
                  log.push(read([7], '0'), read(new Uint8Array([9]), '0'), read(Object('ab'), '1'));
                  const empty = Object.create(null);
                  log.push(read(empty, 'missing'.repeat(1024)) === undefined);
                  empty.x = 5;
                  log.push(read(empty, 'x'));
                  const k = { toString() { log.push('convert'); return 'x'; } };
                  try { read(null, k); } catch (e) { log.push(e.name); }
                  log.push(read(o, k), read(p, 'x'));
                  return JSON.stringify(log);
                })()
                """);
    }

    @Test
    public void testComputedSymbolReads() {
        assertStringWithJavet("""
                (() => {
                  const first = Symbol('key'), second = Symbol('key');
                  const proto = { get [first]() { return this.value; } };
                  const o = { __proto__: proto, [first]: 5, [second]: 8, value: 13 };
                  const log = [];
                  function read(obj, key) { return obj[key]; }
                  log.push(read(o, first), read(o, second), read(o, Symbol('key')));
                  delete o[first];
                  log.push(read(o, first));
                  Object.defineProperty(o, second, { get() { return this.value + 1; } });
                  const key = { [Symbol.toPrimitive](hint) { log.push(hint); return second; } };
                  log.push(read(o, key));
                  const p = new Proxy(o, { get(t, k, r) { log.push(k === second); return Reflect.get(t, k, r); } });
                  log.push(read(p, second));
                  try { read(o, { [Symbol.toPrimitive]() { throw 'conversion'; } }); }
                  catch (e) { log.push(e); }
                  return JSON.stringify(log);
                })()
                """);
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
    public void testInOperatorWithComputedKeys() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const proto = Object.create(null);
                  Object.defineProperty(proto, 'p', {get() { throw 42; }});
                  let o = Object.create(proto);
                  function check(key) { log.push(key in o); }
                  for (const key of ['p', 'own', '', '0', '01', '1000000']) check(key);
                  o.own = undefined;
                  o[''] = o[0] = o['01'] = o[1000000] = 1;
                  for (const key of ['p', 'own', '', '0', '01', '1000000']) check(key);
                  check('0abc');
                  o['0abc'] = 1;
                  delete o[0];
                  check('0abc');
                  check('0');
                  delete o['0abc'];
                  check('0abc');
                  delete o.own;
                  check('own');
                  o = Object.create(Object.create(proto));
                  const token = Symbol('key');
                  proto[token] = undefined;
                  check(token);
                  check(Symbol('key'));
                  o['0abc'] = 1;
                  check('0abc');
                  check('0');
                  check('p');
                  let deep = proto;
                  for (let i = 0; i < 12; i++) deep = Object.create(deep);
                  Object.setPrototypeOf(o, deep);
                  check('p');
                  check('absent');
                  check(token);
                  Object.setPrototypeOf(o, {0: 'indexed'});
                  check('0');
                  check('1');
                  Object.setPrototypeOf(o, new Proxy({}, {has(_, k) {
                    log.push(k);
                    if (k === 'throw') throw 7;
                    return true;
                  }}));
                  check('p');
                  check({[Symbol.toPrimitive]() { log.push('key'); return 'x'; }});
                  try { check({toString() { throw 9; }}); } catch (e) { log.push(e); }
                  try { check('throw'); } catch (e) { log.push(e); }
                  return log.join();
                })()
                """);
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
    public void testMaskedOffsetIndex() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  function read(a, i) { return a[(i + 1) & 7]; }
                  function prev(a, i) { return a[(i - 1) & 7]; }
                  const dense = [11, 12, 13, 14, 15, 16, 17, 18];
                  const bytes = new Uint8Array(dense);
                  const big = new BigInt64Array([3n, 4n]);
                  for (const i of [-1.75, 0.75, 2 ** 31 - 1, 2 ** 32, 2 ** 53, Infinity, NaN, '3']) {
                    log.push(read(bytes, i), prev(dense, i), read(dense, i), prev(bytes, i));
                  }
                  log.push(String(read(big, 0)), read(big, 2), read('abc', 0));
                  const key = { valueOf() { log.push('key'); bytes[1] = 77; return 0; } };
                  log.push(read(bytes, key));
                  for (const x of [1n, Symbol()]) {
                    try { read(dense, x); } catch (e) { log.push(e.name); }
                  }
                  delete dense[1];
                  Object.setPrototypeOf(dense, {get 1() {log.push(this === dense); return 42;}});
                  const proxy = new Proxy(dense, {get(t, k) {log.push(typeof k, k); return 99;}});
                  log.push(read(dense, 0), read(proxy, 0), read({1: 27}, 0));
                  const throwing = new Proxy(dense, {get() { throw 'trap'; }});
                  try { read(throwing, 0); } catch (e) { log.push(e); }
                  try { read(null, 0); } catch (e) { log.push(e.name); }
                  const nested = {get 1() {return read(bytes, 0);}};
                  log.push(5 + read(nested, 0));
                  const o = {1() {return this === o;}};
                  function call(a, i) { return a[(i + 1) & 7](); }
                  log.push(call(o, 0));
                  function update(a, i) { return a[0] = (a[(i + 1) & 7] + i) & 511; }
                  log.push(update(bytes, 256), bytes[0]);
                  return JSON.stringify(log);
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

    @Test
    public void testTypedArrayIndices() {
        assertStringWithJavet("""
                const a = new Uint8Array(2);
                const log = [a[-0] = 257, a[0], a[0] += 256, a[-0]];
                a['-0'] = 7;
                a[1.5] = 8;
                a['01'] = 9;
                Object.setPrototypeOf(a, { 2: 10, '-1': 11 });
                log.push(a[0], a['-0'], a[1.5], a['01'], a[2], a[-1], a[2 ** 32]);
                const b = new BigInt64Array(1);
                b[0] = -3n;
                log.push(b[0]++, b[0]);
                try { b[0] = { valueOf() { throw 42; } }; } catch (e) { log.push(e, b[0]); }
                try { b[2] = 1; } catch (e) { log.push(e.name); }
                try { a[0] = 1n; } catch (e) { log.push(e.name); }
                log.join()
                """, """
                const buffer = new ArrayBuffer(16, {maxByteLength: 32});
                const a = new Float64Array(buffer, 8);
                const log = [];
                a[0] = { valueOf() { log.push('shrink'); buffer.resize(8); return 1; } };
                log.push(a[0]);
                a[1] = { valueOf() { log.push('grow'); buffer.resize(24); return -0; } };
                log.push(a[0], Object.is(a[1], -0));
                a[-1] = { valueOf() { log.push('negative'); return 3; } };
                a[0] = { valueOf() { log.push('detach'); buffer.transfer(); return 4; } };
                log.push(a[0], a[1] = 5, a[1]);
                log.join()
                """);
    }

    @Test
    public void testTypedArrayStoreExpressions() {
        assertStringWithJavet("""
                function copy(dst, src, x) { return dst[0] = src[1] * 0.5 + x; }
                const src = new Float64Array([2, 6]), dst = new Uint8Array(1);
                const log = [copy(dst, src, 256), dst[0], copy(src, src, 1.5), src[0]];
                log.push(copy(dst, src, { valueOf() { log.push('convert'); return 7; } }), dst[0]);
                log.push(copy(dst, src, '2'), dst[0], dst[0] = src[1] / 2, dst[0]);
                const big = new BigUint64Array([0n, 6n]);
                try { copy(big, src, 2); } catch (e) { log.push(e.name, big[0]); }
                try { copy(dst, big, 2); } catch (e) { log.push(e.name, dst[0]); }
                log.push(dst[2] = src[1], dst[2], dst[0] = src[5], dst[0]);
                log.join()
                """, """
                const a = new Float64Array([-0, 0, Infinity, 2 ** 53]);
                const negativeZero = a[1] = a[0] * 2;
                const nan = a[2] = a[2] * 0;
                const rounded = a[3] = a[3] + 1 - 9007199254740992;
                [Object.is(negativeZero, -0), Object.is(a[1], -0), Number.isNaN(nan),
                 Number.isNaN(a[2]), rounded, a[3]].join()
                """);
    }
}
