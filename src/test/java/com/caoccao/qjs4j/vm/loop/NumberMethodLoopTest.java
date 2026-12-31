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
package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

/**
 * Loops that read numbers from a receiver with a built-in method, or store them there, such as those of a
 * {@code DataView} or a {@code Date}. The plan has the numbers unboxed and makes no call. Compared with V8.
 */
public class NumberMethodLoopTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    /** An iteration that is taken back leaves all bytes as they were, whatever number the array reads them as. */
    @Test
    public void testBitsOfNumbers() {
        assertStringWithJavet(
                """
                        const buffer = new ArrayBuffer(8), bits = new Uint32Array(buffer), halves = new Uint16Array(buffer);
                        const arrays = [new Float32Array(buffer), new Float16Array(buffer), new Float64Array(buffer)];
                        const run = (n, floats, pattern) => {
                          let bad = 0, before = 0;
                          bits.fill(pattern);
                          const swap = (k) => {
                            for (let j = 0; j < k; j++) {
                              if (bits[0] !== pattern || halves[2] !== before) bad++;
                              floats[0] = 1;
                              floats[floats.length - 1] = 2;
                              if (bits[0] === pattern && bits[1] === pattern) bad++;
                              bits[0] = pattern;
                              bits[1] = pattern;
                            }
                          };
                          before = halves[2];
                          for (let i = 0; i < n; i++) {
                            swap(3);
                            if (i % 97 === 5) [3, 1, 2].sort()[0];
                          }
                          return bad;
                        };
                        const log = [];
                        for (const floats of arrays) for (const pattern of [0x7F800001, 0x7E017E01, 0xFFF00001, 0x7FC00000, 5]) log.push(run(300, floats, pattern), run(3000, floats, pattern));
                        log.join()
                        """);
    }

    /** Views and typed arrays can have bytes in common, and an iteration finds what it has stored itself. */
    @Test
    public void testCommonBytes() {
        assertStringWithJavet("""
                const run = (n) => {
                  const buffer = new ArrayBuffer(32), view = new DataView(buffer, 4), bytes = new Uint8Array(buffer);
                  const words = new Int32Array(buffer), other = new DataView(buffer);
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    view.setInt16(i & 7, i * 7);
                    s = (s + bytes[4 + (i & 7)] + other.getUint8(5 + (i & 7))) | 0;
                    bytes[i & 15] = i;
                    s = (s * 3 + view.getInt32(0) + words[2]) | 0;
                    words[1] = s;
                    s ^= view.getUint16(1, true);
                  }
                  return s + ':' + bytes.join();
                };
                [run(300), run(3000), run(9000)].join('|')
                """, """
                const run = (n) => {
                  const view = new DataView(new ArrayBuffer(16));
                  for (let i = 0; i < n; i++) {
                    view.setUint8(3, view.getUint8(3) + 1);
                    view.setFloat64(8, view.getFloat64(8, true) + 0.5, true);
                    if ((i & 255) === 200) view.setInt8(0, [i, 3].sort()[0]);
                  }
                  return view.getUint32(0) + ':' + view.getFloat64(8, true);
                };
                [run(300), run(3000), run(9000)].join('|')
                """);
    }

    /** A date can have no time, and a setter or another date changes what the getters read. */
    @Test
    public void testDates() {
        assertStringWithJavet(
                """
                        const dates = [new Date(Date.UTC(2026, 0, 31, 13, 45, 6, 789)), new Date(-1), new Date(8.64e15), new Date(951827696000)];
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const d = dates[i & 3];
                            s += d.getUTCFullYear() + d.getUTCMonth() * 3 + d.getUTCDate() * 5 + d.getUTCDay() * 7 + d.getUTCHours()
                              + d.getUTCMinutes() + d.getUTCSeconds() + d.getUTCMilliseconds() + d.getTime() % 1000 + d.valueOf() % 7;
                          }
                          return s;
                        };
                        [run(300), run(3000), run(9000)].join('|')
                        """,
                """
                        const run = (n) => {
                          const d = new Date(1e12), log = [];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            s = (s + d.getHours() * 3600 + d.getMinutes() * 60 + d.getSeconds() + d.getDate() + d.getMonth() + d.getDay()
                              + d.getFullYear() + d.getTimezoneOffset() + d.getMilliseconds()) | 0;
                            if (i % 97 === 5) d.setTime(1e12 + i * 86400000);
                            if (i === n - 50) d.setTime(NaN);
                            if (i === n - 40) log.push(d.getHours(), d.getTime(), d.getTimezoneOffset());
                            if (i === n - 30) d.setTime(-1e13);
                          }
                          return s + ':' + log.join();
                        };
                        [run(300), run(3000), run(9000)].join('|')
                        """,
                """
                        const run = (n) => {
                          const list = [new Date(5), { getTime() { return 7; } }, new Date(9)];
                          let s = 0, errors = 0;
                          for (let i = 0; i < n; i++) {
                            s += list[i & 1].getTime();
                            if (i % 500 === 3) try { Date.prototype.getTime.call({}); } catch (e) { errors++; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }

    /** Each type in both byte orders, with values that do not fit. */
    @Test
    public void testElements() {
        assertStringWithJavet(
                """
                        const run = (n) => {
                          const view = new DataView(new ArrayBuffer(16)), values = [0, 1.9, -1, 255, 65535.5, 2147483648, -1e10, 0.1, NaN, Infinity];
                          let s = 0, m = 0;
                          for (let i = 0; i < n; i++) {
                            const x = values[i % 10], p = i & 7;
                            view.setInt8(p, x); s += view.getInt8(p) + view.getUint8(p + 1);
                            view.setUint8(p, x); s += view.getUint8(p);
                            view.setInt16(p, x); s += view.getInt16(p) + view.getInt16(p, true);
                            view.setInt16(p, x, true); s += view.getInt16(p) + view.getInt16(p, true);
                            view.setUint16(p, x, true); s += view.getUint16(p) + view.getUint16(p, true);
                            view.setInt32(p, x); s += view.getInt32(p) % 1e6 + view.getInt32(p, true) % 1e6;
                            view.setUint32(p, x, true); s += view.getUint32(p) % 1e6 + view.getUint32(p, true) % 1e6;
                            view.setFloat32(p, x, true); m = view.getFloat32(p, true); s += m === m && m < 1e20 ? m : 1;
                            view.setFloat64(p, x); m = view.getFloat64(p); s += m === m && m < 1e20 ? m : 2;
                            s = Math.round(s * 8) / 8 % 1e9;
                          }
                          return s;
                        };
                        [run(300), run(3000), run(9000)].join('|')
                        """,
                """
                        const run = (n) => {
                          const view = new DataView(new ArrayBuffer(16));
                          let s = 0n;
                          for (let i = 0; i < n; i++) {
                            view.setBigInt64(i & 7, BigInt(i) * -12345678901n, (i & 1) === 0);
                            s = (s + view.getBigUint64(i & 3) % 1000n + view.getBigInt64(1, true) % 1000n) % 1000003n;
                          }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }

    /** An access that the view does not allow throws in the iteration that makes it. */
    @Test
    public void testFailures() {
        assertStringWithJavet("""
                const run = (n, k) => {
                  let view = new DataView(new ArrayBuffer(16), 2, 9);
                  const log = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try {
                      s += view.getInt16(i % 997 === 5 ? 8 : i & 7);
                      view.setInt32(i % 499 === 9 ? -1 : i & 3, i);
                      s += view.getUint8(i % 701 === 3 ? NaN : i % 701 === 4 ? 1.7 : 1);
                    } catch (e) {
                      if (log.length < 9) log.push(e.name + i);
                    }
                  }
                  return s + ':' + log.join();
                };
                [run(300), run(3000)].join('|')
                """,
                """
                        const run = (n, k) => {
                          const buffer = new ArrayBuffer(16, { maxByteLength: 32 }), view = new DataView(buffer), part = new DataView(buffer, 8, 8);
                          const log = [];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === n - 90) buffer.resize(12);
                            if (i === n - 60) buffer.resize(32);
                            if (i === n - 30) buffer.transfer();
                            try { s += view.getUint8(i & 15) + 1; } catch (e) { log.push(e.name + (n - i)); }
                            try { part.setInt8(i & 7, i); s += part.getInt8(0); } catch (e) { log.push(e.constructor.name); }
                          }
                          return s + ':' + log.join();
                        };
                        [run(300), run(3000)].join('|')
                        """,
                """
                        const run = (n) => {
                          const view = new DataView(new ArrayBuffer(8)), original = DataView.prototype.getUint8;
                          let s = 0, calls = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === n - 100) DataView.prototype.getUint8 = function (p) { calls++; return original.call(this, p) + 1; };
                            view.setUint8(i & 7, i);
                            s += view.getUint8(i & 3);
                          }
                          DataView.prototype.getUint8 = original;
                          return s + ':' + calls;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }

    /** The byte order can be a variable, or anything that is truthy or not. */
    @Test
    public void testOptions() {
        assertStringWithJavet(
                """
                        const options = [true, false, undefined, 'x', '', 1, 0, null, {}];
                        const run = (n, k) => {
                          const view = new DataView(new ArrayBuffer(8));
                          let s = 0, little = k > 0;
                          for (let i = 0; i < n; i++) {
                            if (k > 0 && i % 400 === 17) little = !little;
                            view.setUint16(i & 3, i & 65535, little);
                            s += view.getUint16(i & 3, !little) + view.getUint16(0, options[k]);
                            if (k > 1) s += view.getUint16(1, options[i % 9]);
                          }
                          return s;
                        };
                        [run(300, 0), run(3000, 1), run(3000, 2), run(3000, 3), run(3000, 4), run(3000, 5), run(3000, 6), run(3000, 8)].join('|')
                        """);
    }
}
