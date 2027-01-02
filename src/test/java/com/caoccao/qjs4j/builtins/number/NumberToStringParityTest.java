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

package com.caoccao.qjs4j.builtins.number;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.utils.DtoaConverter;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Number-to-string conversions print what V8 prints.
 * <p>
 * The shortest-digits search tested only the nearest decimal at each length, so {@code String(2 ** -24)} had 17 digits
 * where 16 round-trip; {@code toString(radix)} used QuickJS's algorithm, which prints more digits than the input's
 * precision supports; and {@code toLocaleString()} without arguments skipped {@code Intl.NumberFormat}.
 */
public class NumberToStringParityTest extends BaseJavetTest {

    @Test
    public void testAppendDecimal() {
        for (double d : new double[]{0, Double.MIN_VALUE, 1e-7, 1e-6, 0.000101, 0.1, 0.125, 1.005, 2.675, 3.000001,
                19.00001, 123456789.123456, 0x1p30 - 0.5, 0x1p30, 0x1p30 + 0.5, 0x1p53, 1000000000000000128d, 1e21,
                Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NaN}) {
            for (double number : new double[]{d, -d}) {
                for (double value : new double[]{Math.nextDown(number), number, Math.nextUp(number)}) {
                    StringBuilder text = new StringBuilder("value=");
                    DtoaConverter.append(text, value);
                    assertThat(text.toString()).isEqualTo("value=" + DtoaConverter.convert(value));
                }
            }
        }
    }

    @Test
    public void testAutomaticExponentialUsesShortestDigitsAtPowersOfTwo() {
        assertStringWithJavet("(2 ** -24).toExponential()", "(-(2 ** -24)).toExponential()");
    }

    @Test
    public void testDecimalIntegerBoundaries() {
        assertStringWithJavet("""
                (() => {
                  const values = [0, 1, 1200, 2147483647, 2147483648, 4294967296,
                                  2 ** 52 - 0.5, 2 ** 52, Number.MAX_SAFE_INTEGER,
                                  2 ** 53, 2 ** 53 + 2, 1000000000000000128, 2 ** 63,
                                  1e20, 1e21, Infinity, NaN];
                  const out = [];
                  for (const x of values) {
                    for (const n of [x, -x]) {
                      out.push(String(n), n.toString(), n.toPrecision(), n.toExponential());
                    }
                  }
                  return out.join();
                })()""");
        assertThat(DtoaConverter.convert(1000000000000000128d, true)).isEqualTo("1000000000000000100");
    }

    @Test
    public void testFixedDecimalBoundaries() {
        assertStringWithJavet("""
                (() => {
                  const values = [0, Number.MIN_VALUE, 0.05, 0.15, 0.125, 0.375, 0.5, 1.005, 2.675,
                                  9.999, 99.5, 1e-22, 2 ** 52 - 0.5, 2 ** 52, 2 ** 53, 1e20, 1e21,
                                  Number.MAX_VALUE, Infinity, NaN];
                  const out = [];
                  for (const x of values) {
                    for (const f of [0, 1, 2, 6, 15, 21, 22, 23, 100]) {
                      out.push(x.toFixed(f), (-x).toFixed(f));
                    }
                  }
                  return out.join();
                })()""");
    }

    @Test
    public void testFixedRoundingNearMidpoints() {
        // Check adjacent doubles around decimal ties and the limit for exact half-integers.
        for (int digits = 0; digits <= 23; digits++) {
            double scale = Math.pow(10, digits);
            for (double scaled : new double[]{0.5, 1.5, 9.5, 12.5, 99.5, 267.5, 0x1.0p31 - 0.5, 0x1.0p52 - 0.5,
                    0x1.0p52, 0x1.0p53}) {
                double middle = scaled / scale;
                for (double value : new double[]{Math.nextDown(middle), middle, Math.nextUp(middle)}) {
                    String expected = new BigDecimal(value).setScale(digits, RoundingMode.HALF_UP).toPlainString();
                    assertThat(DtoaConverter.convertFixed(value, digits)).as("%s.toFixed(%d)", value, digits)
                            .isEqualTo(expected);
                    assertThat(DtoaConverter.convertFixed(-value, digits)).as("(-%s).toFixed(%d)", value, digits)
                            .isEqualTo("-" + expected);
                }
            }
        }
    }

    @Test
    public void testLayoutOfTheShortestDecimal() {
        // Each magnitude has its own place for the decimal point, up to where exponential notation starts.
        assertStringWithJavet("""
                (() => {
                  const out = [];
                  for (const digits of ['1', '9', '12', '105', '123456789', '12345678901234567', '9007199254740993']) {
                    for (let e = -40; e <= 40; e++) {
                      const x = Number(digits + 'e' + e);
                      out.push(String(x), String(-x), x.toExponential(), x.toString(16));
                    }
                  }
                  return out.join();
                })()""",
                """
                        (() => {
                          const view = new DataView(new ArrayBuffer(8));
                          const out = [];
                          for (let e = 0; e < 2047; e++) {
                            for (const [high, low] of [[0, 0], [0, 1], [0, 2], [0xfffff, 0xffffffff], [0xfffff, 0xfffffffe], [0x80000, 0]]) {
                              view.setUint32(0, e * 0x100000 + high);
                              view.setUint32(4, low);
                              out.push(String(view.getFloat64(0)));
                            }
                          }
                          return out.join();
                        })()""");
        assertThat(DtoaConverter.convert(-1.2345678901234567e-6)).hasSize(DtoaConverter.MAX_SHORTEST_LENGTH);
    }

    @Test
    public void testMinusZeroFormatting() {
        assertThat(DtoaConverter.convert(-0.0)).isEqualTo("0");
        assertThat(DtoaConverter.convert(-0.0, false)).isEqualTo("0");
        assertThat(DtoaConverter.convert(-0.0, true)).isEqualTo("-0");
        assertThat(DtoaConverter.convert(0.0, true)).isEqualTo("0");
        assertThat(DtoaConverter.convertExponentialWithoutFractionDigits(-0.0)).isEqualTo("0e+0");
    }

    @Test
    public void testPowersOfTwoUseTheShortestDigits() {
        assertStringWithJavet("String(2 ** -24)", "String(new Float16Array([2 ** -24])[0])", """
                var out = [];
                for (var e = -1074; e <= 1023; e++) {
                  out.push(String(2 ** e), String(-(2 ** e)), String(2 ** e * (1 + 2 ** -52)));
                }
                out.join()""");
        assertThat(DtoaConverter.convert(Math.pow(2, -24))).isEqualTo("5.960464477539063e-8");
    }

    @Test
    public void testRadix() {
        assertStringWithJavet("(1e21).toString(36)", "(1/3).toString(36)", "(0.1).toString(36)", "(0.5).toString(2)",
                "(-255.5).toString(16)", "(2 ** 53 + 2).toString(7)", "(1.7976931348623157e308).toString(36)",
                "(5e-324).toString(2).length + ''", "(-0).toString(2)", "NaN.toString(16)", "(-Infinity).toString(3)",
                "(0.9999999999999999).toString(3)", "(35.99999999999999).toString(36)", """
                        var seed = 12345;
                        function rnd() { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; }
                        var view = new DataView(new ArrayBuffer(8));
                        var values = [];
                        for (var i = 0; i < 500; i++) {
                          view.setUint32(0, Math.floor(rnd() * 4294967296));
                          view.setUint32(4, Math.floor(rnd() * 4294967296));
                          var bits = view.getFloat64(0);
                          if (Number.isFinite(bits)) values.push(bits);
                          values.push(rnd() * 1000, Math.floor(rnd() * 1e6) / 1000, rnd() * 1e-10, rnd() * 1e25);
                        }
                        var out = [];
                        for (var v of values) {
                          for (var r of [2, 3, 7, 8, 16, 32, 36]) out.push(v.toString(r));
                        }
                        out.join()""");
    }

    @Test
    public void testRadixOfNonFiniteValues() {
        assertStringWithJavet("[NaN.toString(2), Infinity.toString(16), (-Infinity).toString(36)].join()");
        // Number.prototype.toString answers these itself; the converter answers them for a Java caller.
        assertThat(DtoaConverter.convertToRadix(Double.NaN, 2)).isEqualTo("NaN");
        assertThat(DtoaConverter.convertToRadix(Double.POSITIVE_INFINITY, 16)).isEqualTo("Infinity");
        assertThat(DtoaConverter.convertToRadix(Double.NEGATIVE_INFINITY, 36)).isEqualTo("-Infinity");
    }

    @Test
    public void testShortestDecimal() {
        assertStringWithJavet("""
                var seed = 12345;
                function rnd() { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; }
                var view = new DataView(new ArrayBuffer(8));
                var values = [];
                for (var i = 0; i < 500; i++) {
                  view.setUint32(0, Math.floor(rnd() * 4294967296));
                  view.setUint32(4, Math.floor(rnd() * 4294967296));
                  var bits = view.getFloat64(0);
                  if (Number.isFinite(bits)) values.push(bits);
                  values.push(rnd() * 1000, Math.floor(rnd() * 1e6) / 1000, rnd() * 1e-10, rnd() * 1e25);
                }
                values.map(String).join()""",
                "[0.1, 0.2 + 0.1, 1e21, 1e-7, 123e-20, 5e-324, 1.7976931348623157e308, 2 ** 53 + 2].map(String).join()");
    }

    @Test
    public void testToLocaleStringUsesIntl() {
        assertStringWithJavet("(1234567.891).toLocaleString()", "(0).toLocaleString()", "(-1e21).toLocaleString()",
                "NaN.toLocaleString()", "(1.5).toLocaleString()", "(1234.5).toLocaleString('de-DE')",
                "(0.000001234).toLocaleString()", "Infinity.toLocaleString()");
    }
}
