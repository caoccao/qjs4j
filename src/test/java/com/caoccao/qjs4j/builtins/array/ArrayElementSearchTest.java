package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * {@code indexOf}, {@code lastIndexOf} and {@code includes} of Array and TypedArray, compared with V8 for every way the
 * elements are stored and for every condition that sends a search to the generic algorithm.
 */
public class ArrayElementSearchTest extends BaseJavetTest {
    @Test
    public void testAccessorsPrototypesAndArrayLikesUseTheGenericAlgorithm() {
        assertStringWithJavet("""
                const log = [];
                const a = [1, 2, 3, 4];
                Object.defineProperty(a, 1, { get() { log.push('get'); return 9; }, configurable: true });
                JSON.stringify([a.indexOf(9), a.lastIndexOf(9), a.includes(9), a.indexOf(1), a.indexOf(2), log])
                """, """
                const a = [1, , 3];
                Object.setPrototypeOf(a, Object.assign([], [7, 8, 9]));
                const f = Array.prototype;
                JSON.stringify([f.indexOf.call(a, 8), f.lastIndexOf.call(a, 8), f.includes.call(a, 8),
                  f.includes.call(a, undefined), f.indexOf.call(a, 7)])
                """, """
                const log = [];
                const a = Object.setPrototypeOf([1, , 3], new Proxy({}, {
                  has(target, key) { log.push('has ' + String(key)); return key === '1'; },
                  get(target, key) { log.push('get ' + String(key)); return 5; }
                }));
                const r = [Array.prototype.indexOf.call(a, 5), Array.prototype.includes.call(a, 5)];
                JSON.stringify([r, log])
                """, """
                const o = { length: 3, 0: 'a', 2: 'b' };
                const f = Array.prototype;
                JSON.stringify([f.indexOf.call(o, 'b'), f.lastIndexOf.call(o, 'a'), f.includes.call(o, undefined),
                  f.indexOf.call(o, undefined), f.indexOf.call('hello', 'l'), f.lastIndexOf.call('hello', 'l'),
                  f.includes.call({ length: 2 ** 53 + 2, 0: 1 }, 1)])
                """, """
                const a = Object.freeze([1, 'x', , NaN]);
                JSON.stringify([a.indexOf('x'), a.includes(NaN), a.includes(undefined), a.indexOf(undefined)])
                """,
                """
                        const a = [1, 2];
                        a[50000] = 3;
                        JSON.stringify([a.indexOf(3), a.lastIndexOf(2), a.includes(undefined), a.indexOf(undefined), a.includes(3)])
                        """);
    }

    @Test
    public void testBigIntsAndTypedArrays() {
        assertStringWithJavet(
                """
                        const m = 2n ** 63n;
                        const s = new BigInt64Array([1n, -1n, m - 1n, -m, 5n]);
                        const u = new BigUint64Array([1n, 2n * m - 1n, m, 5n]);
                        JSON.stringify([s.indexOf(-1n), s.indexOf(m), s.indexOf(-m), s.indexOf(m - 1n), s.indexOf(2n * m - 1n),
                          s.indexOf(5), s.lastIndexOf(1n), u.indexOf(-1n), u.indexOf(2n * m - 1n), u.indexOf(m), u.indexOf(2n * m),
                          u.includes(5n), u.includes(5), u.lastIndexOf(5n)])
                        """,
                """
                        const r = [];
                        for (const C of [Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array,
                            Float32Array, Float64Array]) {
                          const a = new C([0, 1, 127, 128, 255, 256, -1, -128, 32768, 65535, 65536, 2147483648, 4294967295, 0.5, -0]);
                          for (const x of [0, -0, 1, 127, 128, 255, 256, -1, -128, 32768, 65535, 65536, 2147483648, 4294967295,
                              4294967296, 0.5, NaN, Infinity, 1n, '1', undefined, null]) {
                            r.push(a.indexOf(x), a.lastIndexOf(x), a.includes(x));
                          }
                        }
                        r.join()
                        """,
                """
                        const bytes = new Uint8Array([0, 0, 0xc0, 0x7f, 1, 0, 0x80, 0xff, 0, 0, 0x80, 0x7f]);
                        const f = new Float32Array(bytes.buffer);
                        JSON.stringify([f.includes(NaN), f.indexOf(NaN), f.lastIndexOf(NaN), f.includes(NaN, 2), f.indexOf(Infinity)])
                        """,
                """
                        const buffer = new ArrayBuffer(64);
                        const all = new Uint8Array(buffer).fill(7);
                        const view = new Uint8Array(buffer, 3, 21);
                        all[2] = 9; all[24] = 9; all[13] = 9;
                        const words = new Int16Array(buffer, 6, 5);
                        words[4] = -300;
                        JSON.stringify([view.indexOf(9), view.lastIndexOf(9), view.indexOf(9, 11), view.lastIndexOf(9, 9),
                          view.includes(9, -11), words.indexOf(-300), words.lastIndexOf(-300, -2), words.indexOf(1799)])
                        """);
    }

    @Test
    public void testFloat16ElementsAreFoundWhateverTheirSign() {
        // V8 15.8 does not find a negative number in a Float16Array, so the results are the specification's.
        assertEvalString(
                """
                        const a = new Float16Array([1.5, -1.5, -0, 65504, -Infinity, 5.960464477539063e-8, NaN, -1.5]);
                        JSON.stringify([a.indexOf(-1.5), a.lastIndexOf(-1.5), a.indexOf(0), a.lastIndexOf(-0), a.indexOf(65504),
                          a.indexOf(65520), a.includes(-Infinity), a.indexOf(5.960464477539063e-8), a.indexOf(0.1), a.includes(NaN),
                          a.indexOf(NaN)])
                        """,
                "[1,7,2,2,3,-1,true,5,-1,true,-1]");
    }

    @Test
    public void testLongArraysAreSearchedPastEveryChunk() {
        assertStringWithJavet("""
                const n = 200000;
                const ints = Array.from({ length: n }, (_, i) => i);
                const strings = Array.from({ length: n }, (_, i) => 's' + i);
                const r = [];
                for (const k of [0, 1, 65535, 65536, 65537, 131071, 131072, n - 65537, n - 65536, n - 1]) {
                  r.push(ints.indexOf(k), ints.lastIndexOf(k), ints.indexOf(k, k + 1), ints.lastIndexOf(k, k - 1),
                    ints.includes(k, k), strings.indexOf('s' + k), strings.lastIndexOf('s' + k));
                }
                r.push(ints.indexOf(n), ints.lastIndexOf(-1), strings.includes('x'));
                r.join()
                """, """
                const page = 1 << 20;
                const bytes = new Uint8Array(3 * page + 16);
                const r = [bytes.indexOf(1), bytes.indexOf(0, page + 5), bytes.lastIndexOf(0, -9)];
                bytes[page - 1] = 1; bytes[2 * page] = 2; bytes[3 * page + 15] = 3;
                r.push(bytes.indexOf(1), bytes.lastIndexOf(1), bytes.indexOf(2), bytes.lastIndexOf(2), bytes.indexOf(3),
                  bytes.lastIndexOf(3), bytes.indexOf(4), bytes.lastIndexOf(4), bytes.indexOf(1, page));
                const doubles = new Float64Array(bytes.buffer, 8, 300000);
                doubles.fill(1);
                doubles[131070] = 5; doubles[131071] = -0; doubles[262143] = 6;
                r.push(doubles.indexOf(5), doubles.lastIndexOf(5), doubles.indexOf(0), doubles.lastIndexOf(0),
                  doubles.indexOf(6), doubles.lastIndexOf(6), doubles.lastIndexOf(6, 262142), doubles.includes(7));
                r.join()
                """);
    }

    @Test
    public void testNumbersAndHoles() {
        assertStringWithJavet("""
                const a = [3, , -0, NaN, 0.1, 3, , Infinity];
                const b = a.concat('x');
                const r = [];
                for (const o of [a, b]) {
                  for (const x of [3, 0, -0, NaN, 0.1, Infinity, -Infinity, undefined, null, '3', 3n, true]) {
                    r.push(o.indexOf(x), o.lastIndexOf(x), o.includes(x));
                  }
                }
                r.join()
                """, """
                const a = new Array(20000);
                const r = [a.includes(undefined), a.includes(undefined, 19999), a.includes(undefined, 20000),
                  a.indexOf(undefined), a.lastIndexOf(undefined)];
                a[2] = 1;
                r.push(a.includes(undefined, 2), a.indexOf(1), a.lastIndexOf(1), a.lastIndexOf(1, 1));
                r.join()
                """,
                """
                        const a = [1, 2, 3, 2, 1];
                        const r = [];
                        for (const from of [0, 1, 4, 5, 9, -1, -4, -5, -9, NaN, undefined, null, '2', 1.9, -1.9, Infinity, -Infinity]) {
                          r.push(a.indexOf(2, from), a.lastIndexOf(2, from), a.includes(2, from), a.lastIndexOf(1, from));
                        }
                        r.push(a.indexOf(), a.lastIndexOf(), a.includes(), [undefined].includes(), [].includes());
                        r.join()
                        """);
    }

    @Test
    public void testReferences() {
        assertStringWithJavet("""
                const o = {}, s = Symbol('s');
                const values = ['a', 'ab', '', o, s, null, undefined, true, false, 5n, 2n ** 70n, 1.5, 0, NaN, () => 1];
                const r = [];
                for (const x of values.concat({}, Symbol('s'), 2n ** 70n, 5n, -0, 'a' + 'b', 'c', 5, 1n)) {
                  r.push(values.indexOf(x), values.lastIndexOf(x), values.includes(x));
                }
                r.join()
                """, """
                let rope = '';
                for (let i = 0; i < 400; i++) rope += String.fromCharCode(97 + i % 26);
                let same = '';
                for (let i = 0; i < 400; i++) same += String.fromCharCode(97 + i % 26);
                const a = ['x', rope + '!', rope, same];
                JSON.stringify([a.indexOf(same), a.lastIndexOf(rope), a.includes(rope.slice(1)), a.indexOf(rope + '!')])
                """);
    }

    @Test
    public void testStartIndexConversionCanChangeTheArray() {
        assertStringWithJavet(
                """
                        const r = [];
                        for (const x of [undefined, 1, 4, 'new']) {
                          for (const f of ['indexOf', 'lastIndexOf', 'includes']) {
                            const a = [1, 2, 3, 4], b = [1, 2, 3, 4], c = [1, 2, 3, 4], d = [1, 2, 3, 4], from = f === 'lastIndexOf' ? 3 : 0;
                            r.push(a[f](x, { valueOf() { a.length = 1; return from; } }));
                            r.push(b[f](x, { valueOf() { b[1] = 'new'; b.push(x); return from; } }));
                            r.push(c[f](x, { valueOf() { Object.defineProperty(c, 0, { get: () => 4 }); return from; } }));
                            r.push(d[f](x, { valueOf() { d.length = 0; return from; } }));
                          }
                        }
                        r.join()
                        """,
                """
                        const r = [];
                        for (const x of [undefined, 0, 1]) {
                          for (const f of ['indexOf', 'lastIndexOf', 'includes']) {
                            const from = f === 'lastIndexOf' ? 3 : 0;
                            const tracking = new ArrayBuffer(4, { maxByteLength: 8 }), a = new Uint8Array(tracking);
                            r.push(a[f](x, { valueOf() { tracking.resize(2); return from; } }));
                            const fixed = new ArrayBuffer(4, { maxByteLength: 8 }), b = new Uint8Array(fixed, 0, 4);
                            r.push(b[f](x, { valueOf() { fixed.resize(2); return from; } }));
                            const detached = new ArrayBuffer(4), c = new Uint8Array(detached);
                            r.push(c[f](x, { valueOf() { detached.transfer(); return from; } }));
                            const growing = new ArrayBuffer(4, { maxByteLength: 8 }), d = new Uint8Array(growing);
                            r.push(d[f](x, { valueOf() { growing.resize(8); d[7] = 1; return from; } }));
                          }
                        }
                        r.join()
                        """);
        assertErrorWithJavet("[1].indexOf(1, { valueOf() { throw new RangeError('from'); } })",
                "new Uint8Array(1).includes(1, 1n)");
    }
}
