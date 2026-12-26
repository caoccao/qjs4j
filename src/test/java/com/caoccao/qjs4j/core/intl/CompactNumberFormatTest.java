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

/** Compact, scientific and engineering notation of {@code Intl.NumberFormat}. Compared with V8. */
public class CompactNumberFormatTest extends BaseJavetTest {
    @Test
    public void testCompactLocales() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'fr', 'es-MX', 'ja', 'ko', 'zh', 'zh-TW', 'ru', 'pt-BR', 'cs', 'sv', 'th', 'id', 'el', 'nl'].flatMap((locale) => ['short', 'long'].map((compactDisplay) =>
                          [0, 7, 999, 1000, 1234, 12345, 123456, 1234567, 1e8, 1.5e9, 2e12, 1e16].map((value) =>
                            new Intl.NumberFormat(locale, { notation: 'compact', compactDisplay }).format(value)).join('|'))).join('\\n');""");
    }

    @Test
    public void testCompactOptions() {
        assertStringWithJavet(
                """
                        [
                          {}, { maximumFractionDigits: 0 }, { maximumFractionDigits: 2 }, { minimumFractionDigits: 2 }, { maximumSignificantDigits: 3 }, { minimumSignificantDigits: 4 },
                          { maximumFractionDigits: 1, roundingMode: 'floor' }, { roundingMode: 'ceil' }, { signDisplay: 'always' }, { signDisplay: 'never' }, { minimumIntegerDigits: 3 },
                          { useGrouping: 'auto' }, { useGrouping: 'always' }, { useGrouping: false }, { style: 'percent' }, { roundingPriority: 'morePrecision', maximumFractionDigits: 1, maximumSignificantDigits: 2 }
                        ].map((options) => [1234, -999950, 999499, 0.0123, 1.5e15, 12345678901234567890n, NaN, -Infinity].map((value) =>
                          new Intl.NumberFormat('en', { notation: 'compact', ...options }).format(value)).join('|')).join('\\n');""");
    }

    @Test
    public void testCompactParts() {
        assertStringWithJavet(
                """
                        [['en', 'short', 1234], ['en', 'long', -1234567], ['de', 'short', 1234567], ['de', 'long', 5e9], ['fr', 'long', 1000], ['ja', 'short', 123456], ['es-MX', 'short', 98765]].map(([locale, compactDisplay, value]) =>
                          new Intl.NumberFormat(locale, { notation: 'compact', compactDisplay }).formatToParts(value).map((part) => part.type + '=' + part.value).join()).join('\\n');""");
    }

    @Test
    public void testCurrency() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'fr', 'ja', 'zh', 'es-MX', 'sv', 'ru'].flatMap((locale) => ['compact', 'scientific', 'engineering'].flatMap((notation) => ['USD', 'SEK'].map((currency) =>
                          [1234, -1234567, 0, 999999.5, 0.012, NaN, Infinity].map((value) => new Intl.NumberFormat(locale, { style: 'currency', currency, notation }).format(value)).join('|')))).join('\\n');""",
                """
                        [{ currencyDisplay: 'code' }, { currencyDisplay: 'name' }, { compactDisplay: 'long' }, { compactDisplay: 'long', currencyDisplay: 'name' }, { currencySign: 'accounting' }].map((options) =>
                          [1234, -1234567].map((value) => new Intl.NumberFormat('en', { style: 'currency', currency: 'CHF', notation: 'compact', ...options }).format(value)).join('|')).join('\\n');""",
                """
                        ['compact', 'scientific', 'engineering'].flatMap((notation) => ['en', 'de'].map((locale) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency: 'SEK', notation }).formatToParts(-1234567).map((part) => part.type + '=' + part.value).join())).join('\\n');""");
    }

    @Test
    public void testNamesOfCurrencies() {
        // The name goes with the number in full: 1001 is "one" in Russian, and one thousand is not.
        assertStringWithJavet(
                """
                        ['ru', 'en', 'fr', 'pl'].map((locale) => [1, 1000, 1001, 1021, 1234561, 1e6, 0.5].map((value) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency: 'USD', currencyDisplay: 'name', notation: 'compact' }).format(value)).join('|')).join('\\n');""");
    }

    @Test
    public void testResolvedOptions() {
        assertStringWithJavet(
                """
                        [
                          {}, { maximumFractionDigits: 1 }, { minimumFractionDigits: 2 }, { maximumSignificantDigits: 3 }, { roundingPriority: 'morePrecision' }, { compactDisplay: 'long' },
                          { style: 'currency', currency: 'USD' }, { style: 'currency', currency: 'USD', minimumFractionDigits: 1 }, { style: 'percent' }
                        ].map((options) => JSON.stringify(new Intl.NumberFormat('en', { notation: 'compact', ...options }).resolvedOptions())).join('\\n');""");
    }

    @Test
    public void testScientific() {
        assertStringWithJavet(
                """
                        ['scientific', 'engineering'].flatMap((notation) => ['en', 'de', 'sv', 'fr'].flatMap((locale) => [{}, { style: 'percent' }, { maximumFractionDigits: 1 }, { minimumSignificantDigits: 3 }].map((options) =>
                          [0, 1, -1234.5678, 123456, 999999, 0.00012345, 1e21, NaN, Infinity].map((value) => new Intl.NumberFormat(locale, { notation, ...options }).format(value)).join('|')))).join('\\n');""",
                """
                        ['scientific', 'engineering'].map((notation) => new Intl.NumberFormat('en', { notation }).formatToParts(-0.00012345).map((part) => part.type + '=' + part.value).join()).join('\\n');""");
    }
}
