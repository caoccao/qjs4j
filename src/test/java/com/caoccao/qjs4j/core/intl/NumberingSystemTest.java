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
import com.caoccao.qjs4j.core.JSIntlNumberFormat;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The digits and symbols of numbering systems, and which one a locale uses. Compared with V8.
 */
public class NumberingSystemTest extends BaseJavetTest {
    @Test
    public void testDefaults() {
        assertStringWithJavet(
                """
                        [
                          'af', 'ak', 'am', 'ar', 'bg', 'bn', 'ca', 'cs', 'da', 'de', 'el', 'en', 'es', 'et', 'fa', 'fi', 'fil', 'fr', 'gu', 'he', 'hi', 'hr', 'hu', 'id', 'it', 'ja',
                          'kn', 'ko', 'lt', 'lv', 'ml', 'mr', 'ms', 'nb', 'nl', 'no', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sr', 'sv', 'sw', 'ta', 'te', 'th', 'tr', 'uk', 'ur', 'vi', 'zh',
                          'ar-EG', 'ar-AE', 'ar-MA', 'bn-IN', 'de-AT', 'de-CH', 'en-AU', 'en-CA', 'en-GB', 'en-IN', 'en-ZA', 'en-CH', 'es-419', 'es-AR', 'es-CL', 'es-MX', 'es-US', 'fr-CA', 'fr-CH', 'it-CH',
                          'nl-BE', 'pt-AO', 'pt-PT', 'ro-MD', 'ru-UA', 'sr-Latn', 'sr-ME', 'sw-CD', 'ta-MY', 'ur-IN', 'zh-HK', 'zh-TW', 'zh-Hant'
                        ].map((locale) => ['NumberFormat', 'DurationFormat', 'RelativeTimeFormat'].map((type) => new Intl[type](locale).resolvedOptions().numberingSystem).join() + ':' +
                          new Intl.NumberFormat(locale).format(-1234567.891)).join('|');""");
    }

    @Test
    public void testExtensions() {
        assertStringWithJavet(
                """
                        ['ar-EG-u-nu-latn', 'ar-EG-u-nu-arab', 'fa-u-nu-latn', 'en-u-nu-arab', 'en-u-nu-xyz', 'fa-u-nu-xyz', 'hi-u-nu-deva', 'mr-u-nu-latn'].flatMap((locale) =>
                          [undefined, 'latn', 'thai', 'arabext'].map((numberingSystem) => {
                            const format = new Intl.NumberFormat(locale, { numberingSystem });
                            const { locale: resolved, numberingSystem: system } = format.resolvedOptions();
                            return [resolved, system, format.format(-1234.5)].join();
                          })).join('|');""");
    }

    @Test
    public void testJavaFormats() {
        // Without a numbering system, a format has that of its locale.
        assertThat(new JSIntlNumberFormat(context, Locale.forLanguageTag("ar-EG"), "decimal", null).format(1234))
                .isEqualTo("\u0661\u066C\u0662\u0663\u0664");
        assertThat(
                new JSIntlNumberFormat(context, Locale.forLanguageTag("ar-EG-u-nu-latn"), "decimal", null).format(1234))
                .isEqualTo("1,234");
        assertThat(new JSIntlNumberFormat(context, Locale.forLanguageTag("en-US"), "decimal", null).format(1234))
                .isEqualTo("1,234");
    }

    @Test
    public void testNewestDigitsNextToACode() {
        // Java does not know the digits of the newest Unicode versions, which need a space after a code as well.
        assertStringWithJavet(
                """
                        ['tols', 'sunu', 'gara', 'onao', 'krai', 'kawi', 'nagm', 'hanidec'].map((numberingSystem) =>
                          new Intl.NumberFormat('en', { style: 'currency', currency: 'SEK', numberingSystem }).format(12)).join('|');""");
    }

    @Test
    public void testSymbols() {
        assertStringWithJavet(
                """
                        ['ar', 'ar-EG', 'fa', 'ur', 'he', 'en', 'de', 'hi', 'sv', 'bn', 'mr'].map((locale) => [undefined, 'arab', 'arabext', 'beng', 'deva', 'fullwide', 'hanidec'].flatMap((numberingSystem) => [
                          { numberingSystem }, { numberingSystem, style: 'percent' }, { numberingSystem, style: 'currency', currency: 'EUR' }, { numberingSystem, notation: 'scientific' },
                          { numberingSystem, style: 'currency', currency: 'EUR', currencySign: 'accounting' }, { numberingSystem, notation: 'compact' }, { numberingSystem, signDisplay: 'always' }
                        ].flatMap((options) => [-1234.5, 0.00012, NaN, Infinity].map((number) => new Intl.NumberFormat(locale, options).format(number)))).join('|')).join('\\n');""");
    }
}
