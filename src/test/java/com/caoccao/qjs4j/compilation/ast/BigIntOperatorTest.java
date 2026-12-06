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

package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBigInt;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class BigIntOperatorTest extends BaseJavetTest {
    private void assertBigInt(String source, String expected) {
        assertThat(context.eval(source)).as(source).isInstanceOfSatisfying(JSBigInt.class,
                result -> assertThat(result.value()).isEqualTo(new BigInteger(expected)));
    }

    @Test
    public void testBigIntAdditionAtInt32Limits() {
        assertBigInt("2147483647n + 0n", "2147483647");
        assertBigInt("2147483647n + 1n", "2147483648");
        assertBigInt("-2147483648n + 0n", "-2147483648");
        assertBigInt("-2147483648n + -1n", "-2147483649");
        assertBigInt("(2147483647n + 1n) + -1n", "2147483647");
    }

    @Test
    public void testBigIntArithmeticAndBitwiseOperators() {
        assertBooleanWithJavet("""
                (() => {
                const a = 5n;
                const b = 2n;
                return a + b === 7n
                  && a - b === 3n
                  && a * b === 10n
                  && a / b === 2n
                  && a % b === 1n
                  && a ** b === 25n
                  && ~a === -6n
                  && (a & b) === 0n
                  && (a | b) === 7n
                  && (a ^ b) === 7n
                  && (a << 1n) === 10n
                  && (a >> 1n) === 2n;
                })()""");
    }

    @Test
    public void testBigIntArithmeticCoercionOrder() {
        assertBooleanWithJavet("""
                (() => {
                  const calls = [];
                  const a = { [Symbol.toPrimitive](hint) { calls.push('a ' + hint); return 17n; } };
                  const b = { [Symbol.toPrimitive](hint) { calls.push('b ' + hint); return 5n; } };
                  const expectedCalls = ['a default', 'b default', 'a number', 'b number',
                    'a number', 'b number', 'a number', 'b number', 'a number', 'b number'];
                  return a + b === 22n && a - b === 12n && a * b === 85n && a / b === 3n && a % b === 2n
                    && calls.length === expectedCalls.length && calls.every((call, i) => call === expectedCalls[i]);
                })()
                """);
    }

    @Test
    public void testBigIntBitwiseAndShiftBoundaries() {
        assertBigInt("~(-2147483648n)", "2147483647");
        assertBigInt("(-2147483648n | 1n) ^ 2147483647n", "-2");
        assertBigInt("(-1n & (1n << 80n)) >> 80n", "1");
        assertBigInt("-2147483648n << 32n", "-9223372036854775808");
        assertBigInt("2147483647n << 33n", "18446744065119617024");
        assertBigInt("-2147483648n >> 32n", "-1");
        assertBigInt("2147483647n << -33n", "0");
        assertBigInt("1n >> -32n", "4294967296");
    }

    @Test
    public void testBigIntComparisonAndEqualityOperators() {
        assertBooleanWithJavet("""
                (() => {
                return (1n < 2)
                  && (2n > 1)
                  && (1n <= 1)
                  && (1n >= 1)
                  && (1n == 1)
                  && !(1n == 1.5)
                  && (1n < '2')
                  && !('x' < 1n)
                  && !(1n < NaN);
                })()""");
    }

    @Test
    public void testBigIntDivisionAtInt32Limits() {
        assertBigInt("-2147483648n / -1n", "2147483648");
        assertBigInt("(-2147483648n / -1n) / 2n", "1073741824");
        assertBigInt("-2147483648n / 3n", "-715827882");
        assertBigInt("2147483647n / -3n", "-715827882");
        assertBigInt("-7n / -3n", "2");
        assertBigInt("1n / (1n << 100n)", "0");
    }

    @Test
    public void testBigIntIncDecAndCompoundAdd() {
        assertBooleanWithJavet("""
                (() => {
                let x = 1n;
                const y = x++;
                const z = ++x;
                const a = x--;
                const b = --x;
                let v = 1n;
                v += 2n;
                ++v;
                --v;
                return y === 1n
                  && z === 3n
                  && a === 3n
                  && b === 1n
                  && x === 1n
                  && v === 3n;
                })()""");
    }

    @Test
    public void testBigIntMultiplicationAtInt32Limits() {
        assertBigInt("2147483647n * 1n", "2147483647");
        assertBigInt("1073741824n * 2n", "2147483648");
        assertBigInt("-1073741824n * 2n", "-2147483648");
        assertBigInt("-715827883n * 3n", "-2147483649");
        assertBigInt("46340n * 46340n", "2147395600");
        assertBigInt("46341n * 46341n", "2147488281");
        assertBigInt("-46341n * 46341n", "-2147488281");
        assertBigInt("-2147483648n * -1n", "2147483648");
        assertBigInt("2147483647n * 2147483647n", "4611686014132420609");
        assertBigInt("-2147483648n * 2147483647n", "-4611686016279904256");
        assertBigInt("(-2147483648n * -2147483648n) * 2n", "9223372036854775808");
    }

    @Test
    public void testBigIntNegationAndIncrementAtInt32Limits() {
        assertBigInt("-(-2147483648n)", "2147483648");
        assertBooleanWithJavet("""
                (() => {
                  let n = 2147483647n;
                  const previous = n++;
                  return previous === 2147483647n && n === 2147483648n && --n === 2147483647n;
                })()
                """, """
                (() => {
                  let n = -2147483648n;
                  const previous = n--;
                  return previous === -2147483648n && n === -2147483649n && ++n === -2147483648n;
                })()
                """);
    }

    @Test
    public void testBigIntOperatorErrors() {
        assertBooleanWithJavet("""
                (() => {
                try { 1n + 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n - 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n * 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n / 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n % 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n ** 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n & 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n | 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n ^ 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n << 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n >> 1; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { 1n >>> 1n; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                try { +1n; return false; } catch (e) { if (!(e instanceof TypeError)) return false; }
                return true;
                })()""");
    }

    @Test
    public void testBigIntPowerPromotion() {
        assertBigInt("0n ** 0n", "1");
        assertBigInt("(-3n) ** 5n", "-243");
        assertBigInt("46341n ** 2n", "2147488281");
        assertBigInt("(-2n) ** 63n", "-9223372036854775808");
        assertBigInt("2n ** 100n", "1267650600228229401496703205376");
    }

    @Test
    public void testBigIntRangeErrors() {
        assertBooleanWithJavet("""
                (() => {
                try { 1n / 0n; return false; } catch (e) { if (!(e instanceof RangeError)) return false; }
                try { 1n % 0n; return false; } catch (e) { if (!(e instanceof RangeError)) return false; }
                try { 2n ** (-1n); return false; } catch (e) { if (!(e instanceof RangeError)) return false; }
                return true;
                })()""");
    }

    @Test
    public void testBigIntRemainderAfterInt32Overflow() {
        assertBigInt("-2147483648n % -1n", "0");
        assertBigInt("(2147483647n + 1n) % 3n", "2");
        assertBigInt("(-2147483648n + -1n) % 2n", "-1");
        assertBigInt("(46341n * 46341n) % -2147483648n", "4633");
        assertBigInt("((1n << 90n) + 2147483647n) % (1n << 90n)", "2147483647");
    }

    @Test
    public void testBigIntSubtractionAtInt32Limits() {
        assertBigInt("2147483647n - -1n", "2147483648");
        assertBigInt("-2147483648n - 1n", "-2147483649");
        assertBigInt("2147483647n - -2147483648n", "4294967295");
        assertBigInt("-2147483648n - 2147483647n", "-4294967295");
        assertBigInt("(2147483647n - -1n) - 1n", "2147483647");
    }

    @Test
    public void testShiftCountsBeyondThirtyOneBits() {
        assertStringWithJavet("""
                var r = [5n >> (2n ** 40n), -5n >> (2n ** 40n), 5n << -(2n ** 40n), -5n << -(2n ** 40n)];
                try { 5n << (2n ** 40n); } catch (e) { r.push(e.name); }
                r.join()""");
    }
}
