/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** How many digits {@code Intl.NumberFormat} shows and how it rounds. Compared with V8. */
public class NumberFormatDigitsTest extends BaseJavetTest {
    @Test
    public void testBothKindsOfDigits() {
        assertStringWithJavet(
                """
                        ['morePrecision', 'lessPrecision'].flatMap((roundingPriority) => [
                          {}, { maximumFractionDigits: 2, maximumSignificantDigits: 3 }, { minimumFractionDigits: 2, minimumSignificantDigits: 2 },
                          { maximumFractionDigits: 0, maximumSignificantDigits: 2 }, { minimumFractionDigits: 3, maximumSignificantDigits: 4 }
                        ].map((options) => [0, 1, 1.23456, 12.3456, 9.996, 99.96, 1234.5678, 0.0012345].map((value) =>
                          new Intl.NumberFormat('en', { roundingPriority, ...options }).format(value)).join('|'))).join('\\n');""");
    }

    @Test
    public void testDigitsAfterRoundingToAnotherMagnitude() {
        assertStringWithJavet(
                """
                        [
                          { minimumSignificantDigits: 2, maximumSignificantDigits: 2 }, { minimumFractionDigits: 1, maximumFractionDigits: 1, maximumSignificantDigits: 2, roundingPriority: 'lessPrecision' },
                          { minimumFractionDigits: 1, maximumFractionDigits: 1, maximumSignificantDigits: 2, roundingPriority: 'morePrecision' }, { notation: 'scientific', maximumFractionDigits: 1 },
                          { notation: 'engineering', maximumFractionDigits: 0 }, { notation: 'engineering', roundingIncrement: 500, maximumFractionDigits: 0 }
                        ].map((options) => [9.96, 0.996, 99.6, 999.6, 9.94, 1000, 100].map((value) => new Intl.NumberFormat('en', options).format(value)).join('|')).join('\\n');""");
    }

    @Test
    public void testGroups() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'en-IN', 'fr'].flatMap((locale) => ['auto', 'always', 'min2', false].map((useGrouping) => [12, 12345, 123456, 1234567, 12345678901, 0.123456].map((value) =>
                          new Intl.NumberFormat(locale, { useGrouping }).format(value)).join('|'))).join('\\n');""",
                """
                        new Intl.NumberFormat('bg', { style: 'currency', currency: 'USD', currencyDisplay: 'code', useGrouping: 'always' }).format(1234567.5);""",
                """
                        [1, 2, 4, 5, 7].map((minimumIntegerDigits) => new Intl.NumberFormat('en', { minimumIntegerDigits }).format(12)).join('|');""");
    }

    @Test
    public void testHugeAndTinyNumbers() {
        assertStringWithJavet(
                """
                        const format = new Intl.NumberFormat('en');
                        [
                          format.format('1e400'), format.format('-1e999999999'), format.format('1e-999999999'), format.format('-1e-400'), format.format(10n ** 40n),
                          format.format('123456789012345678901234567890.12345678901234567890'), new Intl.NumberFormat('en', { notation: 'scientific' }).format('1e-999999999'),
                          new Intl.NumberFormat('en', { roundingIncrement: 5, minimumFractionDigits: 2, maximumFractionDigits: 2, roundingMode: 'expand' }).format('1e-999999999'),
                          new Intl.NumberFormat('en', { maximumSignificantDigits: 3 }).format('1e-20'), format.format(5e-324), format.format(Number.MAX_VALUE).length
                        ].join('|');""");
    }

    @Test
    public void testNoDecimalsForIntegers() {
        assertStringWithJavet(
                """
                        [{ style: 'currency', currency: 'USD' }, { minimumFractionDigits: 2 }, { minimumSignificantDigits: 4 }, { notation: 'compact', minimumFractionDigits: 1 }].map((options) =>
                          [1, 1.5, 0, 1000, 0.999, 1234.5].map((value) => new Intl.NumberFormat('en', { trailingZeroDisplay: 'stripIfInteger', ...options }).format(value)).join('|')).join('\\n');""");
    }

    @Test
    public void testNumbersBesideTheLimitsOfIntegers() {
        assertStringWithJavet(
                """
                        const format = new Intl.NumberFormat('en');
                        [2 ** 63, -(2 ** 63), 2 ** 62, -(2 ** 62), 2 ** 53, -(2 ** 53), 2 ** 53 - 1, 1 - 2 ** 53, 1e21, -1e21, 5e-324, 2e-3, 2 ** -44, 1.7976931348623157e308, -(2n ** 63n)].map((value) => format.format(value)).join('\\n') + new Intl.DurationFormat('en').format({ nanoseconds: -(2 ** 63) });""");
    }

    @Test
    public void testResolvedOptions() {
        assertStringWithJavet(
                """
                        [
                          {}, { maximumFractionDigits: 1 }, { maximumSignificantDigits: 3 }, { maximumSignificantDigits: 3, maximumFractionDigits: 1 }, { roundingPriority: 'morePrecision' },
                          { roundingPriority: 'lessPrecision', maximumSignificantDigits: 3, maximumFractionDigits: 2 }, { style: 'percent', notation: 'scientific' }, { style: 'currency', currency: 'HUF' },
                          { style: 'currency', currency: 'KWD' }, { style: 'currency', currency: 'USD', maximumFractionDigits: 0 }, { style: 'currency', currency: 'JPY', notation: 'engineering' }
                        ].map((options) => JSON.stringify(new Intl.NumberFormat('en', options).resolvedOptions())).join('\\n');""");
    }

    @Test
    public void testRoundingIncrements() {
        assertStringWithJavet(
                """
                        [[5, 2], [10, 2], [25, 2], [50, 1], [1000, 0]].flatMap(([roundingIncrement, digits]) => ['halfExpand', 'ceil', 'trunc', 'halfEven'].map((roundingMode) =>
                          [1.234, -1.234, 1.025, 1.075, 499, 500, 1500, 0].map((value) =>
                            new Intl.NumberFormat('en', { roundingIncrement, roundingMode, minimumFractionDigits: digits, maximumFractionDigits: digits }).format(value)).join('|'))).join('\\n');""");
    }

    @Test
    public void testRoundingModes() {
        assertStringWithJavet(
                """
                        ['ceil', 'floor', 'expand', 'trunc', 'halfCeil', 'halfFloor', 'halfExpand', 'halfTrunc', 'halfEven'].flatMap((roundingMode) => [{ maximumFractionDigits: 0 }, { maximumSignificantDigits: 2 }].map((options) =>
                          [1.5, -1.5, 2.5, -2.5, 1.4, -1.4, 1.6, 125, 135, -125, 0.00125, 99.5].map((value) => new Intl.NumberFormat('en', { roundingMode, ...options }).format(value)).join('|'))).join('\\n');""");
    }

    @Test
    public void testSigns() {
        assertStringWithJavet(
                """
                        ['auto', 'always', 'never', 'exceptZero', 'negative'].flatMap((signDisplay) => ['en', 'sv', 'de'].map((locale) => [1, -1, 0, -0, 0.0001, -0.0001, NaN, Infinity, -Infinity, '-0', '+1', '-1e-30'].map((value) =>
                          new Intl.NumberFormat(locale, { signDisplay }).format(value)).join('|'))).join('\\n');""",
                """
                        ['he', 'fa', 'sv'].flatMap((locale) => ['auto', 'always'].map((signDisplay) => [-5, 5].map((value) =>
                          new Intl.NumberFormat(locale, { signDisplay }).formatToParts(value).map((part) => part.type + '=' + part.value).join()).join('|'))).join('\\n');""");
    }
}
