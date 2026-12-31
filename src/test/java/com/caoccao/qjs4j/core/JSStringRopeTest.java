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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A long {@code +} or {@code +=} result is a rope, flattened the first time its characters are needed.
 * <p>
 * Every concatenation used to copy both operands, so building a string by appending in a loop was quadratic. The script
 * cases compare every observable use of a rope — reading characters, comparing, hashing it as a key, serializing,
 * appending in both directions — against V8; the unit cases pin the representation itself.
 */
public class JSStringRopeTest extends BaseJavetTest {

    @Test
    public void testAppendingAShortStringRebuildsTheLastLeaf() {
        // 100,000 one-character appends: a node per append would make the rope as deep as it is long.
        JSString rope = new JSString("a".repeat(JSString.ROPE_MIN_LENGTH));
        JSString x = new JSString("x");
        for (int i = 0; i < 100_000; i++) {
            rope = JSString.concat(rope, x);
        }
        assertThat(rope.isRope()).isTrue();
        assertThat(rope.length()).isEqualTo(JSString.ROPE_MIN_LENGTH + 100_000);
        assertThat(rope.value()).startsWith("aaa").endsWith("xxx").hasSize(JSString.ROPE_MIN_LENGTH + 100_000);
    }

    @Test
    public void testAppendingInALoop() {
        assertStringWithJavet("var s = ''; for (var i = 0; i < 20000; i++) { s += 'x' } s.length + ':' + s.slice(-3)",
                "var s = ''; for (var i = 0; i < 20000; i++) { s = s + i } s.length + ':' + s.slice(-10)",
                "var s = ''; for (var i = 0; i < 2000; i++) { s = i + s } s.length + ':' + s.slice(0, 10)",
                "var s = ''; for (var i = 0; i < 20000; i++) { s += 'x'; if (s.length !== i + 1) throw 0 } s.length + ''",
                "var s = ''; var t = ''; for (var i = 0; i < 2000; i++) { s += 'ab'; t += s.charAt(i) } t.slice(-8)",
                "var s = 'a'; for (var i = 0; i < 12; i++) { s = s + s } s.length + ':' + s.indexOf('b')",
                "var s = ''; for (var i = 0; i < 1000; i++) { s += `${i},` } s.split(',').length + ''",
                "var s = '0123456789'.repeat(30); s += 'tail'; s.length + ':' + s.at(-1) + ':' + s[0]");
    }

    @Test
    public void testAShortConcatenationIsFlat() {
        JSString hello = JSString.concat(new JSString("hello, "), new JSString("world"));
        assertThat(hello.isRope()).isFalse();
        assertThat(hello.value()).isEqualTo("hello, world");

        JSString text = new JSString("x".repeat(JSString.ROPE_MIN_LENGTH));
        JSString empty = new JSString("");
        assertThat(JSString.concat(empty, text)).isSameAs(text);
        assertThat(JSString.concat(text, empty)).isSameAs(text);
    }

    @Test
    public void testConcatRepeated() {
        for (String part : new String[]{"", "x", "abc", "🙂", "π".repeat(127), "y".repeat(256), "z".repeat(257)}) {
            JSString piece = new JSString(part);
            for (int count : new int[]{0, 1, 2, 3, 85, 127, 128, 255, 256, 257, 1023}) {
                JSString base = new JSString("base");
                String repeated = part.repeat(count);
                assertThat(base.concatRepeated(piece, count, false).value()).isEqualTo("base" + repeated);
                assertThat(base.concatRepeated(piece, count, true).value()).isEqualTo(repeated + "base");
                assertThat(JSString.EMPTY.concatRepeated(piece, count, true).value()).isEqualTo(repeated);
            }
        }
        JSString piece = new JSString("x");
        JSString full = JSString.EMPTY.concatRepeated(piece, JSString.MAX_LENGTH, false);
        assertThat(full.length()).isEqualTo(JSString.MAX_LENGTH);
        assertThat(full.isRope()).isTrue();
        assertThatThrownBy(() -> full.concatRepeated(piece, 1, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> piece.concatRepeated(piece, -1, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void testDeepRopeFlattensWithoutRecursion() {
        // Long leaves defeat leaf merging, so this rope really is 100,000 nodes deep.
        JSString leaf = new JSString("y".repeat(JSString.ROPE_MIN_LENGTH));
        JSString rope = leaf;
        for (int i = 0; i < 100_000; i++) {
            rope = JSString.concat(rope, leaf);
        }
        assertThat(rope.isRope()).isTrue();
        assertThat(rope.toString()).hasSize(JSString.ROPE_MIN_LENGTH * 100_001);
        assertThat(rope.isRope()).isFalse();
    }

    @Test
    public void testEqualityAndHashingFollowTheCharacters() {
        JSString half = new JSString("z".repeat(JSString.ROPE_MIN_LENGTH));
        JSString rope = JSString.concat(half, half);
        JSString flat = new JSString("z".repeat(JSString.ROPE_MIN_LENGTH * 2));
        assertThat(rope.isRope()).isTrue();
        assertThat(rope).isEqualTo(flat).hasSameHashCodeAs(flat);
        assertThat(rope.toJavaObject()).isEqualTo(flat.value());
        assertThat(rope.type()).isEqualTo(JSValueType.STRING);
        assertThat(rope).isNotEqualTo(half).isNotEqualTo(flat.value()).isEqualTo(rope);
        assertThat(new JSString("a")).isEqualTo(new JSString("a")).hasSameHashCodeAs(new JSString("a"));
    }

    @Test
    public void testEqualityOfDifferentLengthsFlattensNothing() {
        JSString half = new JSString("z".repeat(JSString.ROPE_MIN_LENGTH));
        JSString rope = JSString.concat(half, half);
        JSString longer = JSString.concat(rope, half);
        assertThat(rope).isNotEqualTo(longer);
        assertThat(JSTypeConversions.strictEquals(rope, longer)).isFalse();
        assertThat(JSTypeConversions.strictEquals(half, rope)).isFalse();
        assertThat(JSObject.sameValue(longer, rope)).isFalse();
        assertThat(rope.isRope()).isTrue();
        assertThat(longer.isRope()).isTrue();

        JSString other = JSString.concat(half, new JSString("y".repeat(JSString.ROPE_MIN_LENGTH)));
        assertThat(JSTypeConversions.strictEquals(rope, other)).isFalse();
        assertThat(JSTypeConversions.strictEquals(rope, JSString.concat(half, new JSString(half.value())))).isTrue();
    }

    @Test
    public void testEqualityOfStringsWithOtherValues() {
        assertStringWithJavet(
                """
                        const values = ['', 'a', 'ab', 'ba', 'é', 'é\\u0100', '1', '\\ud83d\\ude00', 'x'.repeat(300), 'x'.repeat(299) + 'y',
                            1, 0, NaN, -0, true, false, null, undefined, 1n, {}, [], ['a'], Symbol.iterator, new String('a')];
                        const copies = values.map((value) => typeof value === 'string' ? value.slice(0, 1) + value.slice(1) : value);
                        let result = '';
                        for (let round = 0; round < 300; round++) {
                            result = '';
                            for (const left of values) {
                                for (const right of copies) {
                                    result += (left === right ? 1 : 0) + (left == right ? 2 : 0) + (Object.is(left, right) ? 4 : 0);
                                }
                            }
                        }
                        result;""",
                """
                        const words = ['red', 'green', 'blue', 'cyan', 'magenta', '', 'gree', 'greens', 'r' + 'ed', 5, null];
                        const count = (n) => {
                            let sum = 0;
                            for (let i = 0; i < n; i++) {
                                switch (words[i % words.length]) {
                                    case 'red':
                                        sum += 1;
                                        break;
                                    case 'green':
                                        sum += 10;
                                        break;
                                    case '':
                                        sum += 100;
                                        break;
                                    default:
                                        sum += 1000;
                                }
                            }
                            return sum;
                        };
                        let total = 0;
                        for (let i = 0; i < 20; i++) {
                            total += count(10000);
                        }
                        String(total);""");
    }

    @Test
    public void testIndexedCharactersPreserveUtf16CodeUnits() {
        for (char unit : new char[]{0, 127, 128, 'é', Character.MIN_HIGH_SURROGATE, Character.MAX_LOW_SURROGATE}) {
            JSString character = JSString.of(unit);
            assertThat(character.value()).isEqualTo(String.valueOf(unit));
        }
        assertThat(JSString.of('a')).isSameAs(JSString.of('a'));
    }

    @Test
    public void testIndexedIdentityDoesNotFlattenRope() {
        JSString result = (JSString) context.eval("""
                (function(n) {
                  const value = 'a'.repeat(256) + 'b'.repeat(256);
                  const items = [value];
                  let hits = 0;
                  for (let i = 0; i < n; ++i) if (items[0] === value) ++hits;
                  if (hits !== n) throw Error('mismatched value');
                  return value;
                })(160000)
                """);
        assertThat(result.isRope()).isTrue();
    }

    @Test
    public void testLoopExitDoesNotFlattenTheNextReceiver() {
        // The last index conversion replaces the receiver just before the poll at the back edge.
        JSString result = (JSString) context.eval("""
                (function(n) {
                  let text = 'a', sum = 0, calls = 0;
                  let index = {valueOf() {
                    if (++calls === n) {
                      text = 'a'.repeat(256) + 'b'.repeat(256);
                      index = 0;
                    }
                    return 0;
                  }};
                  for (let i = 0; i < n; i++) sum = sum + text.charCodeAt(index);
                  return text;
                })(512)
                """);
        assertThat(result.isRope()).isTrue();
        assertThat(result.length()).isEqualTo(512);
    }

    @Test
    public void testOnlyAShortLastLeafIsRebuilt() {
        String big = "b".repeat(JSString.ROPE_MIN_LENGTH);
        JSString x = new JSString("x");
        // The last leaf is long: a node is added instead.
        JSString longLeaf = JSString.concat(JSString.concat(new JSString(big), new JSString(big)), x);
        // The last child is itself a rope.
        JSString ropeChild = JSString
                .concat(JSString.concat(new JSString(big), JSString.concat(new JSString(big), new JSString(big))), x);
        // The appended string is long.
        JSString longRight = JSString.concat(JSString.concat(new JSString(big), x), new JSString(big));
        for (JSString rope : new JSString[]{longLeaf, ropeChild, longRight}) {
            assertThat(rope.isRope()).isTrue();
        }
        assertThat(longLeaf.value()).isEqualTo(big + big + "x");
        assertThat(ropeChild.value()).isEqualTo(big + big + big + "x");
        assertThat(longRight.value()).isEqualTo(big + "x" + big);
    }

    @Test
    public void testPrimitivesNextToAString() {
        JSValue[] primitives = {JSNumber.of(0), JSNumber.of(-0.0), JSNumber.of(1023), JSNumber.of(1024),
                JSNumber.of(Integer.MIN_VALUE), JSNumber.of(1L << 40), JSNumber.of(0.1), JSNumber.of(1e21),
                JSNumber.of(Double.NaN), JSBoolean.TRUE, JSNull.INSTANCE, JSUndefined.INSTANCE, JSString.EMPTY};
        String[] texts = {"0", "0", "1023", "1024", "-2147483648", "1099511627776", "0.1", "1e+21", "NaN", "true",
                "null", "undefined", ""};
        // A short result is flat and a long one is a rope, on both sides of the limit.
        for (int length : new int[]{0, 1, 200, 243, 244, 245, 246, 254, 255, 256, 1000}) {
            JSString string = new JSString("s".repeat(length));
            for (int i = 0; i < primitives.length; i++) {
                assertThat(JSString.tryConcat(string, primitives[i])).hasToString(string + texts[i]);
                assertThat(JSString.tryConcat(primitives[i], string)).hasToString(texts[i] + string);
            }
        }
        JSString string = new JSString("s");
        assertThat(JSString.tryConcat(string, context.createJSObject())).isNull();
        assertThat(JSString.tryConcat(new JSSymbol("s"), string)).isNull();
        assertThat(JSString.tryConcat(new JSBigInt(1), string)).isNull();
        assertThat(JSString.tryConcat(JSNumber.of(1), JSNumber.of(2))).isNull();
    }

    @Test
    public void testReadingTheLengthDoesNotFlatten() {
        assertThat(context.eval("var s = ''; for (var i = 0; i < 1000; i++) { s += 'x'; s.length } s"))
                .isInstanceOfSatisfying(JSString.class, string -> {
                    assertThat(string.isRope()).isTrue();
                    assertThat(string.length()).isEqualTo(1000);
                });
        assertIntegerWithJavet("'abc'.length", "var s = 'abc'; s.length",
                "var s = '0123456789'.repeat(30) + 'x'; s.length", "var s = ''; s.length", "String.prototype.length");
        assertErrorWithJavet("var s = 'abc'; s.length()");
        assertStringWithJavet("var s = 'abc'; typeof s.length",
                "'use strict'; var s = 'abc'; try { s.length = 1; 'no' } catch (e) { e.constructor.name }");
    }

    @Test
    public void testResultThatIsTooLong() {
        JSString half = JSString.concat(new JSString("a".repeat(JSString.ROPE_MIN_LENGTH)), JSString.EMPTY);
        while (half.length() <= JSString.MAX_LENGTH / 2) {
            half = JSString.concat(half, half);
        }
        assertThat(JSString.tryConcat(half, half)).isNull();
        assertThat(JSString.tryConcat(half, JSNumber.of(1)).length()).isEqualTo(half.length() + 1);
    }

    @Test
    public void testRopesAreUsableEverywhereAStringIs() {
        assertBooleanWithJavet(
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); r === '0123456789'.repeat(60)",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); r == '0123456789'.repeat(60)",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); r < r + 'a'",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); Object.is(r, '0123456789'.repeat(60))",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); new Set([r]).has('0123456789'.repeat(60))",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); var o = {}; o[r] = 1; o['0123456789'.repeat(60)] === 1",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); new Map([[r, 1]]).get('0123456789'.repeat(60)) === 1",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); /9012$/.test(r)",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); r.startsWith('0123') && r.endsWith('6789')");
        assertStringWithJavet(
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); JSON.stringify(r).length + ''",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); r.toUpperCase().slice(0, 3)",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); typeof r",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); [...r].length + ''",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); r.replace('0', '_').slice(0, 2)",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); new String(r).length + ''",
                "var r = '0123456789'.repeat(30) + '0123456789'.repeat(30); String(r.length)");
    }
}
