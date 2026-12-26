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

/** Ranges of {@code Intl.NumberFormat}, which write what both numbers have in common only once. Compared with V8. */
public class NumberRangeFormatTest extends BaseJavetTest {
    @Test
    public void testApproximateNumbers() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'fr', 'ja', 'es-MX', 'sv'].map((locale) => [[3, 3], [2.999, 3.0001], [-3, -3], [0, -0], [-0.0001, 0.0001], [Infinity, Infinity]].map(([start, end]) =>
                          new Intl.NumberFormat(locale, { maximumFractionDigits: 1 }).formatRange(start, end)).join('|')).join('\\n');""",
                """
                        [{ style: 'currency', currency: 'EUR' }, { style: 'currency', currency: 'EUR', signDisplay: 'always' }, { style: 'percent' }, { notation: 'compact' }].flatMap((options) => ['en', 'de'].map((locale) =>
                          [[5, 5], [-5, -5]].map(([start, end]) => new Intl.NumberFormat(locale, options).formatRange(start, end)).join('|'))).join('\\n');""");
    }

    @Test
    public void testCurrencies() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'ja', 'nl', 'sv', 'fr', 'ko', 'zh'].flatMap((locale) => ['USD', 'SEK', 'CAD'].flatMap((currency) => ['symbol', 'code', 'narrowSymbol', 'name'].map((currencyDisplay) =>
                          [[3, 5], [-5, -3], [-3, 5], [2.9, 3.1], [3, Infinity], [1, 1], [0.5, 1]].map(([start, end]) =>
                            new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay }).formatRange(start, end)).join('|')))).join('\\n');""");
    }

    @Test
    public void testLocalesWithSpacesAroundTheDash() {
        assertStringWithJavet(
                """
                        ['sk', 'pt-BR', 'es-MX'].flatMap((locale) => [{}, { style: 'currency', currency: 'EUR' }, { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 }, { notation: 'scientific' }].map((options) =>
                          [[3, 5], [-3, 5], [0.5, 2]].map(([start, end]) => new Intl.NumberFormat(locale, options).formatRange(start, end)).join('|'))).join('\\n');""");
    }

    @Test
    public void testNamesOfCurrencies() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'ru', 'fr', 'cs'].flatMap((locale) => ['standard', 'compact', 'scientific'].map((notation) => [[1, 5], [0, 1], [2, 5], [5, 21], [1, 1]].map(([start, end]) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency: 'USD', currencyDisplay: 'name', maximumFractionDigits: 0, notation }).formatRange(start, end)).join('|'))).join('\\n');""");
    }

    @Test
    public void testNotationsAndSigns() {
        assertStringWithJavet(
                """
                        [
                          {}, { signDisplay: 'always' }, { signDisplay: 'never' }, { style: 'percent' }, { notation: 'compact' }, { notation: 'compact', compactDisplay: 'long' }, { notation: 'scientific' },
                          { style: 'currency', currency: 'USD', currencySign: 'accounting' }, { style: 'currency', currency: 'USD', notation: 'compact' }, { style: 'currency', currency: 'USD', signDisplay: 'always' },
                          { style: 'unit', unit: 'kilometer-per-hour' }
                        ].map((options) => [[1, 2], [-2, -1], [-1, 1], [1000, 5000], [900, 1100], [1000, 2e6], [0, 0.5]].map(([start, end]) =>
                          new Intl.NumberFormat('en', options).formatRange(start, end)).join('|')).join('\\n');""");
    }

    @Test
    public void testNumbersThatOnlyDifferInAHiddenSign() {
        assertStringWithJavet(
                """
                        ['never', 'exceptZero', 'negative', 'auto'].map((signDisplay) => [[-0, 0], [-1, 1], [-0.0001, 0.0001], [-Infinity, Infinity], [0, -0]].map(([start, end]) =>
                          new Intl.NumberFormat('en', { signDisplay }).formatRange(start, end)).join('|')).join('\\n');""");
    }

    @Test
    public void testParts() {
        assertStringWithJavet(
                """
                        const parts = (locale, options, start, end) => new Intl.NumberFormat(locale, options).formatRangeToParts(start, end).map((part) => part.source + ':' + part.type + '=' + part.value).join();
                        [
                          parts('en', {}, 3, 5), parts('en', {}, 3, 3), parts('en', { style: 'currency', currency: 'USD' }, 3, 5), parts('en', { style: 'currency', currency: 'CAD' }, 3, 5),
                          parts('de', { style: 'currency', currency: 'EUR' }, 3, 5), parts('de', { style: 'currency', currency: 'EUR' }, -3, 5), parts('en', { style: 'percent' }, 0.1, 0.2),
                          parts('en', { notation: 'scientific' }, 1, 20)
                        ].join('\\n');""");
    }

    @Test
    public void testPartsWithASpaceAfterTheCurrency() {
        // V8 counts the space to the wrong side, so that it takes the dash for a part of the second number.
        assertEvalString("""
                new Intl.NumberFormat('en', { style: 'currency', currency: 'SEK' }).formatRangeToParts(3, 5)
                  .map((part) => part.source + ':' + part.type + '=' + part.value).join();""",
                "shared:currency=SEK,shared:literal=\u00A0,startRange:integer=3,startRange:decimal=.,startRange:fraction=00,"
                        + "shared:literal=\u2013,endRange:integer=5,endRange:decimal=.,endRange:fraction=00");
    }

    @Test
    public void testSameTextWithDifferentPlurals() {
        // Both numbers are "1 M", but the name of the unit goes with the complete number.
        assertStringWithJavet(
                """
                        ['fr', 'es', 'pt', 'it', 'en'].flatMap((locale) => [[1000000, 1234567], [1100000, 1000000]].map(([start, end]) =>
                          new Intl.NumberFormat(locale, { style: 'unit', unit: 'meter', unitDisplay: 'long', notation: 'compact', maximumFractionDigits: 0 }).formatRange(start, end))).join('|');""");
    }

    @Test
    public void testSourcesOfTextDirectionMarks() {
        assertStringWithJavet(
                """
                        ['he', 'ar', 'fa', 'ar-EG'].flatMap((locale) => ['decimal', 'percent'].flatMap((style) => [[1, -2], [-1, 2], [-2, -1]].map(([start, end]) =>
                          new Intl.NumberFormat(locale, { style }).formatRangeToParts(start, end).map((part) => `${part.type}=${part.value}/${part.source}`).join()))).join('|');""");
    }

    @Test
    public void testStringsBigIntsAndObjects() {
        assertStringWithJavet(
                """
                        const format = new Intl.NumberFormat('en');
                        [
                          format.formatRange('987654321987654321', '987654321987654322'), format.formatRange(1n, 12345678901234567890n), format.formatRange({ valueOf() { return 5n; } }, '0x10'),
                          format.formatRange(-1, '1e400'), format.formatRange('', '1')
                        ].join('|');""");
    }
}
