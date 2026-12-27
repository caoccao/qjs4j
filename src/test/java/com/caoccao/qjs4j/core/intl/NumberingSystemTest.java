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
    public void testLocaleInfo() {
        assertStringWithJavet(
                """
                        ['ar', 'ar-EG', 'ar-AE', 'ar-MA', 'ar-SA', 'bn', 'bn-IN', 'bn-US', 'fa', 'fa-AF', 'fa-US', 'mr', 'mr-IN', 'en', 'en-IN', 'hi', 'ur', 'ur-IN', 'uz', 'uz-AF', 'uz-Arab', 'pa', 'pa-PK', 'pa-Arab', 'az-IR', 'th', 'ta', 'he', 'zh', 'ja', 'qqq', 'und', 'und-IR', 'en-001']
                          .map((tag) => `${tag} ${new Intl.Locale(tag).getNumberingSystems()}`).join('\\n');""",
                """
                        ['fa-u-nu-latn', 'fa-u-nu-native', 'en-u-nu-arab', 'bn-u-nu-foo', 'ta-u-nu-taml', 'fa-u-ca-buddhist', 'en-u-rg-irzzzz', 'fa-IR-u-rg-uszzzz', 'mr-x-foo'].map((tag) => new Intl.Locale(tag))
                          .map((locale) => [locale, locale.maximize(), locale.minimize(), new Intl.Locale(locale, { numberingSystem: 'deva' })].map((value) => `${value} ${value.getNumberingSystems()}`).join()).join('\\n');""",
                """
                        const systems = new Intl.Locale('fa').getNumberingSystems();
                        systems.push('latn');
                        `${Array.isArray(systems)} ${new Intl.Locale('fa').getNumberingSystems().length}`;""");
        // Only the ICU of V8 in Node.js has the data of these languages.
        assertThat(resetContext()
                .eval("""
                        ['ars', 'as', 'bgc', 'bho', 'ccp', 'ckb', 'dz', 'ff-Adlm', 'ks', 'ks-Deva', 'lrc', 'mni', 'my', 'mzn', 'ne', 'nqo', 'ps', 'raj', 'sa', 'sat', 'sd', 'sd-Deva']
                          .map((tag) => `${tag} ${new Intl.Locale(tag).getNumberingSystems()}`).join();""")
                .toString()).isEqualTo(
                        "ars arab,as beng,bgc deva,bho deva,ccp cakm,ckb arab,dz tibt,ff-Adlm adlm,ks arabext,ks-Deva latn,lrc arabext,mni beng,my mymr,mzn arabext,ne deva,nqo nkoo,ps arabext,raj deva,sa deva,sat olck,sd arab,sd-Deva latn");
        // The specification has the numbering system of Intl.NumberFormat, where V8 says latn if the script is unusual.
        assertThat(resetContext()
                .eval("""
                        ['ar', 'as', 'bn', 'ckb', 'en', 'fa', 'ff', 'ks', 'mr', 'my', 'ne', 'pa', 'sd', 'ur', 'uz', 'zh'].flatMap((language) => ['', '-Arab', '-Latn', '-Deva', '-Adlm'].flatMap((script) => ['', '-IN', '-PK', '-AF', '-EG'].map((region) => language + script + region)))
                          .filter((tag) => new Intl.Locale(tag).getNumberingSystems()[0] !== new Intl.NumberFormat(tag).resolvedOptions().numberingSystem).join() + new Intl.Locale('fa-Latn').getNumberingSystems();""")
                .toString()).isEqualTo("arabext");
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
