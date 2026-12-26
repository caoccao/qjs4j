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

/**
 * How the digits of a number are grouped in each language: in threes or, in India, also in twos, and in some languages
 * only from five digits on. Compared with V8.
 */
public class DigitGroupingTest extends BaseJavetTest {
    @Test
    public void testAllLanguages() {
        assertStringWithJavet(
                """
                        [
                          'af', 'ak', 'am', 'ar', 'bg', 'bn', 'ca', 'cs', 'da', 'de', 'el', 'en', 'es', 'et', 'fa', 'fi', 'fil', 'fr', 'gu', 'he', 'hi', 'hr', 'hu', 'id', 'it', 'ja',
                          'kn', 'ko', 'lt', 'lv', 'ml', 'mr', 'ms', 'nb', 'nl', 'no', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sr', 'sv', 'sw', 'ta', 'te', 'th', 'tr', 'uk', 'ur', 'vi', 'zh',
                          'ar-EG', 'ar-AE', 'ar-MA', 'bn-IN', 'de-AT', 'de-CH', 'en-AU', 'en-CA', 'en-GB', 'en-IN', 'en-ZA', 'en-CH', 'es-419', 'es-AR', 'es-CL', 'es-MX', 'es-US', 'fr-CA', 'fr-CH', 'it-CH',
                          'nl-BE', 'pt-AO', 'pt-PT', 'ro-MD', 'ru-UA', 'sr-Latn', 'sr-ME', 'sw-CD', 'ta-MY', 'ur-IN', 'zh-HK', 'zh-TW', 'zh-Hant'
                        ].map((locale) => {
                          const numbers = [0, 1234.5, -9999, 12345.678, 1234567.891, -98765432.1, 1e15];
                          const format = (options) => numbers.map((number) => new Intl.NumberFormat(locale, options).format(number)).join('|');
                          return [locale, format(), format({ style: 'percent' }), format({ style: 'currency', currency: 'CAD', currencyDisplay: 'code' })].join('|');
                        }).join('\\n');""");
    }

    @Test
    public void testCurrencyWithItsOwnSeparators() {
        // English for countries with the euro writes it as in Ireland, unlike other numbers.
        assertStringWithJavet(
                """
                        [['en-DE', 'EUR'], ['en-AT', 'EUR'], ['tr', 'TRY'], ['en-150', 'EUR'], ['en', 'EUR'], ['de', 'EUR']].flatMap(([locale, currency]) =>
                          ['symbol', 'code'].map((currencyDisplay) => new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay }).format(-12345.5))).join('|');""");
    }

    @Test
    public void testCurrencyWithoutItsOwnSeparators() {
        // V8 also uses the pattern of the euro for other currencies in English for these countries, and that of the
        // escudo of
        // Cape Verde there: 1234$50 US$.
        assertEvalString("""
                new Intl.NumberFormat('en-DE', { style: 'currency', currency: 'USD' }).format(1234.5);""",
                "1.234,50\u00A0US$");
        assertEvalString("""
                new Intl.NumberFormat('pt-CV', { style: 'currency', currency: 'USD' }).format(1234.5);""",
                "1234,50\u00A0US$");
    }

    @Test
    public void testGroupsAreNamedInParts() {
        assertStringWithJavet(
                """
                        ['es', 'hi', 'de-CH', 'pt-PT', 'ta'].map((locale) => [1234.5, 12345, 1234567].map((number) =>
                          new Intl.NumberFormat(locale).formatToParts(number).map((part) => part.type + '=' + part.value).join()).join('|')).join('\\n');""");
    }

    @Test
    public void testLanguagesThatV8LeavesOut() {
        // The V8 of the other tests has no data of these languages. The results are those of Node.js, which has.
        assertEvalString(
                """
                        ['az', 'be', 'eu', 'hy', 'is', 'ka', 'kk', 'ku', 'mk', 'sq', 'tg', 'uz'].map((locale) => new Intl.NumberFormat(locale).format(1234.5)).join('|');""",
                "1.234,5|1234,5|1.234,5|1234,5|1.234,5|1234,5|1\u00A0234,5|1.234,5|1.234,5|1234,5|1\u00A0234,5|1\u00A0234,5");
        assertEvalString(
                """
                        ['az', 'be', 'eu', 'hy', 'is', 'ka', 'kk', 'ku', 'mk', 'sq', 'tg', 'uz'].map((locale) => new Intl.NumberFormat(locale).format(1234567.8)).join('|');""",
                "1.234.567,8|1\u00A0234\u00A0567,8|1.234.567,8|1\u00A0234\u00A0567,8|1.234.567,8|1\u00A0234\u00A0567,8|1\u00A0234\u00A0567,8|1.234.567,8|1.234.567,8|1\u00A0234\u00A0567,8|1\u00A0234\u00A0567,8|1\u00A0234\u00A0567,8");
    }

    @Test
    public void testLeastDigitsOfOtherLanguages() {
        // Ewe has groups only from six digits on, and Sindhi in Devanagari none in percentages. The results are those
        // of
        // Node.js.
        assertEvalString(
                """
                        ['auto', 'min2'].map((useGrouping) => [1234, 12345, 123456].map((number) => new Intl.NumberFormat('ee', { useGrouping }).format(number)).join(' ')).join('|');""",
                "1234 12345 123,456|1234 12345 123,456");
        assertEvalString(
                """
                        ['auto', 'always'].map((useGrouping) => new Intl.NumberFormat('sd-Deva-IN', { style: 'percent', numberingSystem: 'deva', useGrouping }).format(12345)).join('|');""",
                "१२३४५००%|१,२३४,५००%");
    }

    @Test
    public void testMethodsOfNumbers() {
        assertStringWithJavet(
                """
                        ['es', 'it', 'pl', 'pt-PT', 'hi', 'de-CH', 'bn'].flatMap((locale) => [
                          (1234.5).toLocaleString(locale), (12345.5).toLocaleString(locale), 1234n.toLocaleString(locale), 12345678n.toLocaleString(locale),
                          [1234.5, 12345.5].toLocaleString(locale), new Float64Array([1234.5, 12345.5]).toLocaleString(locale)
                        ]).join('|');""");
    }

    @Test
    public void testOldCurrencies() {
        // The escudo has a $ between escudos and centavos. The V8 of the other tests has no data of old currencies; the
        // results are those of Node.js.
        assertEvalString(
                """
                        [['pt-PT', 'PTE'], ['pt-CV', 'CVE'], ['ca', 'ESP'], ['el', 'GRD'], ['it', 'ITL']].map(([locale, currency]) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency, minimumFractionDigits: 2 }).format(12345.5)).join('|');""",
                "12,345$50\u00A0\u200B|12\u00A0345$50\u00A0\u200B|₧\u00A012.345,50|12.345,50\u00A0Δρχ|ITL\u00A012.345,50");
    }

    @Test
    public void testRanges() {
        assertStringWithJavet(
                """
                        ['es', 'it', 'pl', 'pt-PT', 'hi', 'de-CH', 'en-IN'].flatMap((locale) => [[1000, 2000], [9999, 10000], [123456, 1234567]].map(([start, end]) =>
                          new Intl.NumberFormat(locale).formatRange(start, end))).join('|');""");
    }

    @Test
    public void testUseGrouping() {
        assertStringWithJavet(
                """
                        ['en', 'es', 'pl', 'hi', 'pt-PT', 'lv', 'de-CH', 'bg'].map((locale) => ['auto', 'always', 'min2', true, false].flatMap((useGrouping) =>
                          ['standard', 'compact', 'scientific'].flatMap((notation) => [1234, 12345, 1234567, 1e20].map((number) =>
                            new Intl.NumberFormat(locale, { useGrouping, notation }).format(number)))).join('|')).join('\\n');""");
    }
}
