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
 * How {@code Intl.NumberFormat} writes a currency next to a number: as its symbol, its code or its name, and with a
 * space between letters and digits. Compared with V8.
 */
public class CurrencyFormatTest extends BaseJavetTest {
    @Test
    public void testAccountingWithoutSigns() {
        assertStringWithJavet(
                """
                        ['nb', 'ar', 'en', 'de-CH', 'ja', 'he'].flatMap((locale) => ['never', 'always', 'auto'].map((signDisplay) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency: 'CAD', currencySign: 'accounting', signDisplay }).format(-1234.5))).join('|');""");
    }

    @Test
    public void testCodeInsteadOfTheSymbol() {
        assertStringWithJavet(
                """
                        ['en', 'ja', 'de', 'fr', 'sv'].flatMap((locale) => ['USD', 'EUR', 'JPY', 'SEK', 'XYZ', 'XXX'].flatMap((currency) =>
                          [12, -12].map((value) => new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay: 'code' }).format(value))
                        )).join('|');""");
    }

    @Test
    public void testCodeWithoutASymbol() {
        // Neither the symbol of the currency of the locale nor the sign for an unknown currency stands for such a code.
        assertStringWithJavet("""
                ['en-US', 'ja-JP', 'de-DE'].flatMap((locale) => ['XYZ', 'QQQ', 'XXX', 'xyz'].map((currency) =>
                  new Intl.NumberFormat(locale, { style: 'currency', currency }).format(1234.5))).join('|');""", """
                (1234.5).toLocaleString('en-US', { style: 'currency', currency: 'XYZ' });""", """
                1234n.toLocaleString('en-US', { style: 'currency', currency: 'XYZ' });""");
    }

    @Test
    public void testDecimals() {
        assertStringWithJavet(
                """
                        ['USD', 'HUF', 'ISK', 'JPY', 'KRW', 'CLP', 'COP', 'IDR', 'IRR', 'IQD', 'LBP', 'PKR', 'PYG', 'RSD', 'VND', 'BHD', 'KWD', 'TND', 'CLF', 'UYW', 'XYZ'].map((currency) =>
                          new Intl.NumberFormat('en', { style: 'currency', currency, currencyDisplay: 'code' }).format(2.3456)).join('|');""",
                """
                        new Intl.NumberFormat('en', { style: 'currency', currency: 'HUF', minimumFractionDigits: 2 }).format(2);""");
    }

    @Test
    public void testNames() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'fr', 'ja', 'zh', 'ru', 'pl', 'cs', 'ar', 'lt', 'he', 'ro', 'es-MX', 'pt-PT', 'en-AU', 'sw', 'fr-CA'].flatMap((locale) => ['USD', 'EUR', 'SEK', 'XYZ'].map((currency) =>
                          [0, 1, 2, 5, 21, 1.5, -1, 123456].map((value) => new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay: 'name' }).formatToParts(value).find((part) => part.type === 'currency').value).join('|'))).join('\\n');""",
                """
                        ['en', 'de', 'fr', 'ja', 'zh', 'ro', 'es-MX', 'sw', 'fr-CA'].flatMap((locale) => [1, 2, 20.5].map((value) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency: 'USD', currencyDisplay: 'name' }).format(value))).join('|');""",
                """
                        [1, 2, -1.5, NaN].map((value) => new Intl.NumberFormat('en', { style: 'currency', currency: 'USD', currencyDisplay: 'name' }).formatToParts(value).map((part) => part.type + '=' + part.value).join()).join('|');""",
                """
                        [1e-7, 0.045, 1, 1e6].map((value) => new Intl.NumberFormat('fr', { style: 'currency', currency: 'EUR', currencyDisplay: 'name', notation: 'scientific' }).format(value)).join('|');""");
    }

    @Test
    public void testNamesWhereV8HasNone() {
        // The V8 of the tests leaves out the names of Icelandic and of former currencies. These are those of Node.js.
        assertEvalString(
                """
                        ['ISK', 'XYZ'].map((currency) => new Intl.NumberFormat('is', { style: 'currency', currency, currencyDisplay: 'name' }).format(2)).join('|');""",
                "2 \u00EDslenskar kr\u00F3nur|2,00 XYZ");
        assertEvalString(
                """
                        ['en', 'de', 'pl'].map((locale) => [1, 2, 5].map((value) => new Intl.NumberFormat(locale, { style: 'currency', currency: 'DEM', currencyDisplay: 'name', maximumFractionDigits: 0 }).format(value)).join()).join('|');""",
                "1 German mark,2 German marks,5 German marks|1 Deutsche Mark,2 Deutsche Mark,5 Deutsche Mark|1 marka niemiecka,2 marki niemieckie,5 marek niemieckich");
    }

    @Test
    public void testNarrowSymbols() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'ja', 'fr', 'sv', 'en-AU', 'es-MX', 'zh', 'fi'].flatMap((locale) => ['USD', 'CAD', 'SEK', 'CNY', 'JPY', 'GBP', 'BYN', 'PLN', 'CHF', 'XAF', 'XYZ', 'TWD'].map((currency) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay: 'narrowSymbol' }).format(12))).join('|');""");
    }

    @Test
    public void testOptions() {
        assertStringWithJavet(
                """
                        [
                          { currencySign: 'accounting' }, { signDisplay: 'always' }, { signDisplay: 'never' }, { signDisplay: 'exceptZero' }, { signDisplay: 'negative' },
                          { currencySign: 'accounting', signDisplay: 'always' }, { minimumFractionDigits: 3 }, { maximumFractionDigits: 0 }, { maximumSignificantDigits: 2 },
                          { minimumIntegerDigits: 7 }, { useGrouping: false }, { numberingSystem: 'thai' }
                        ].flatMap((options) => [1234.5, -1234.5, 0, -0, 0.5].map((value) =>
                          new Intl.NumberFormat('en', { style: 'currency', currency: 'SEK', ...options }).format(value))).join('|');""");
    }

    @Test
    public void testParts() {
        assertStringWithJavet(
                """
                        const parts = (locale, options, value) => new Intl.NumberFormat(locale, { style: 'currency', ...options }).formatToParts(value)
                          .map((part) => part.type + '=' + part.value).join();
                        [
                          parts('en', { currency: 'SEK' }, 1234.5), parts('en', { currency: 'SEK' }, -1234.5), parts('en', { currency: 'SEK', currencySign: 'accounting' }, -3),
                          parts('en', { currency: 'USD', currencyDisplay: 'code' }, 1234.5), parts('en', { currency: 'CAD' }, 3), parts('en', { currency: 'XYZ' }, 3),
                          parts('en', { currency: 'JPY', currencyDisplay: 'code', signDisplay: 'always' }, 3), parts('en', { currency: 'SEK' }, 0)
                        ].join('|');""");
    }

    @Test
    public void testPartsOfSpecialValues() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'fr'].flatMap((locale) => [{ currency: 'USD' }, { currency: 'SEK' }, { currency: 'USD', currencySign: 'accounting' }, { currency: 'USD', signDisplay: 'always' }].map((options) =>
                          [NaN, Infinity, -Infinity].map((value) => new Intl.NumberFormat(locale, { style: 'currency', ...options }).formatToParts(value).map((part) => part.type + '=' + part.value).join()).join('|'))).join('\\n');""");
    }

    @Test
    public void testPartsWhereAmountsHaveOtherSeparatorsThanNumbers() {
        assertStringWithJavet(
                """
                        ['de-AT', 'fr-CH'].flatMap((locale) => ['EUR', 'CHF'].flatMap((currency) => [12345.5, -0.5].map((value) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency }).formatToParts(value).map((part) => part.type + '=' + part.value).join()))).join('\\n');""");
    }

    @Test
    public void testPartsWhereASpaceGroupsTheDigits() {
        assertStringWithJavet(
                """
                        ['sv', 'fi', 'cs', 'af', 'en-ZA'].flatMap((locale) => ['USD', 'CHF'].flatMap((currency) => [2, 12345.5].map((value) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay: 'code' }).formatToParts(value)
                            .map((part) => part.type + '=' + part.value).join()))).join('|');""");
    }

    @Test
    public void testSpaceBetweenLettersAndDigits() {
        assertStringWithJavet(
                """
                        ['en', 'en-US', 'en-GB', 'ja', 'ko', 'zh'].flatMap((locale) => ['SEK', 'CHF', 'NOK', 'PLN', 'USD', 'EUR', 'GBP', 'CAD', 'BRL', 'INR'].flatMap((currency) =>
                          [1234.5, -1234.5].map((value) => new Intl.NumberFormat(locale, { style: 'currency', currency }).format(value)))).join('|');""",
                """
                        [(3).toLocaleString('en', { style: 'currency', currency: 'CHF' }), 3n.toLocaleString('en', { style: 'currency', currency: 'CHF' }),
                          new Intl.NumberFormat('en', { style: 'currency', currency: 'CHF' }).format('3.25')].join('|');""");
    }

    @Test
    public void testSpaceOnlyBeforeDigits() {
        assertStringWithJavet("""
                ['SEK', 'USD'].flatMap((currency) => [Infinity, -Infinity].map((value) =>
                  new Intl.NumberFormat('en', { style: 'currency', currency }).format(value))).join('|');""",
                """
                        new Intl.NumberFormat('en', { style: 'currency', currency: 'SEK', numberingSystem: 'hanidec' }).format(-1234.5);""",
                """
                              ['SEK', 'USD'].map((currency) => ['auto', 'always'].map((signDisplay) =>
                        [12, -12, 0].map((value) => new Intl.NumberFormat('de-CH', { style: 'currency', currency, currencyDisplay: 'narrowSymbol', signDisplay }).format(value)).join('|')).join('|')).join('|');""");
    }

    @Test
    public void testSpaceWhereTheCurrencyFollowsTheNumber() {
        assertStringWithJavet(
                """
                        ['de', 'fr', 'sv', 'ru'].flatMap((locale) => ['CHF', 'EUR'].flatMap((currency) => [2.5, -2.5].map((value) =>
                          new Intl.NumberFormat(locale, { style: 'currency', currency }).format(value)))).join('|');""");
        // V8 comes without the data of the Khmer locale, which has nothing between the number and the currency.
        assertEvalString(
                """
                        ['CHF', 'USD', 'XYZ'].flatMap((currency) => [2, -2].map((value) =>
                          new Intl.NumberFormat('km', { style: 'currency', currency, maximumFractionDigits: 0 }).format(value))).join('|');""",
                "2\u00A0CHF|-2\u00A0CHF|2$|-2$|2\u00A0XYZ|-2\u00A0XYZ");
    }

    @Test
    public void testSupportedCurrencies() {
        // These are all currencies that have a name. V8 has the names of those in use only.
        assertEvalString(
                """
                        const names = new Intl.DisplayNames('en', { type: 'currency', fallback: 'none' });
                        const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                        const named = letters.flatMap((first) => letters.flatMap((second) => letters.map((third) => first + second + third))).filter((currency) => names.of(currency));
                        const supported = Intl.supportedValuesOf('currency');
                        [supported.join() === named.join(), supported.length > 300, ['USD', 'XCG', 'DEM', 'AYM'].map((currency) => supported.includes(currency))].join();""",
                "true,true,true,true,true,false");
    }
}
