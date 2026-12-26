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

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Numbers with units: the names, symbols and plural forms of all units in all languages. Compared with V8.
 */
public class UnitFormatTest extends BaseJavetTest {
    @Test
    public void testAllUnitsInAllLanguages() {
        assertStringWithJavet(
                """
                        const units = [
                          'acre', 'bit', 'byte', 'celsius', 'centimeter', 'day', 'degree', 'fahrenheit', 'fluid-ounce', 'foot', 'gallon', 'gigabit', 'gigabyte', 'gram', 'hectare', 'hour', 'inch',
                          'kilobit', 'kilobyte', 'kilogram', 'kilometer', 'liter', 'megabit', 'megabyte', 'meter', 'microsecond', 'mile', 'mile-scandinavian', 'milliliter', 'millimeter', 'millisecond',
                          'minute', 'month', 'nanosecond', 'ounce', 'percent', 'petabyte', 'pound', 'second', 'stone', 'terabit', 'terabyte', 'week', 'yard', 'year',
                          'kilometer-per-hour', 'meter-per-second', 'mile-per-hour', 'liter-per-kilometer', 'mile-per-gallon'
                        ];
                        [
                          'af', 'am', 'ar', 'bg', 'bn', 'ca', 'cs', 'da', 'de', 'el', 'en', 'es', 'et', 'fa', 'fi', 'fil', 'fr', 'gu', 'he', 'hi', 'hr', 'hu', 'id', 'it', 'ja',
                          'kn', 'ko', 'lt', 'lv', 'ml', 'mr', 'ms', 'nb', 'nl', 'no', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sr', 'sv', 'sw', 'ta', 'te', 'th', 'tr', 'uk', 'ur', 'vi', 'zh',
                          'ar-EG', 'ar-AE', 'ar-MA', 'bn-IN', 'de-AT', 'de-CH', 'en-AU', 'en-CA', 'en-GB', 'en-IN', 'en-ZA', 'en-CH', 'es-419', 'es-AR', 'es-CL', 'es-MX', 'es-US', 'fr-CA', 'fr-CH', 'it-CH',
                          'nl-BE', 'pt-AO', 'pt-PT', 'ro-MD', 'ru-UA', 'sr-Latn', 'sr-ME', 'sw-CD', 'ta-MY', 'ur-IN', 'zh-HK', 'zh-TW', 'zh-Hant'
                        ].map((locale) => units.flatMap((unit) => ['long', 'short', 'narrow'].flatMap((unitDisplay) => {
                          const format = new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay });
                          return [0, 1, 2, 3, 5, 11, 1.5].map((number) => format.format(number));
                        })).join('|')).join('\\n');""");
    }

    @Test
    public void testCompactPercentages() {
        // Compact notation has a text of its own in the place of the pattern, so the sign is that of the unit.
        assertStringWithJavet(
                """
                        ['en', 'ar', 'ca', 'da', 'de', 'es', 'fa', 'fr', 'he', 'sv', 'sw', 'tr'].flatMap((locale) => [0.5, 123, -45678].map((number) =>
                          new Intl.NumberFormat(locale, { style: 'percent', notation: 'compact' }).format(number))).join('|');""");
    }

    @Test
    public void testCompoundUnits() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'ar', 'am', 'fr', 'ja', 'he', 'hi', 'cs', 'zh-TW', 'sw', 'lv', 'ko', 'ru'].map((locale) => [
                          'meter-per-minute', 'gram-per-liter', 'liter-per-gram', 'byte-per-second', 'mile-per-day', 'celsius-per-hour', 'foot-per-second', 'pound-per-inch', 'day-per-week',
                          'kilobyte-per-microsecond', 'stone-per-fluid-ounce', 'meter-per-meter', 'year-per-year', 'liter-per-mile-scandinavian', 'degree-per-gigabit'
                        ].flatMap((unit) => ['long', 'short', 'narrow'].flatMap((unitDisplay) => [1, 2, 5.5].map((number) =>
                          new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay }).format(number)))).join('|')).join('\\n');""");
    }

    @Test
    public void testCompoundUnitsWithPercent() {
        // V8 leaves out the second unit after a percent sign.
        assertEvalString(
                """
                        ['long', 'short', 'narrow'].map((unitDisplay) => new Intl.NumberFormat('en', { style: 'unit', unit: 'percent-per-hour', unitDisplay }).format(5)).join('|');""",
                "5 percent per hour|5%/h|5%/h");
    }

    @Test
    public void testJavaFormatWithAnotherUnit() {
        // A script gets a RangeError for these units.
        for (String unit : List.of("parsec", "parsec-per-second", "meter-per-fortnight")) {
            assertThat(new JSIntlNumberFormat(context, Locale.GERMANY, "unit", null, "auto", 1, 0, 3, false, 0, unit,
                    "long", "auto", "halfExpand", "latn").format(1234.5)).isEqualTo("1.234,5 " + unit);
        }
    }

    @Test
    public void testLanguagesThatV8LeavesOut() {
        // The V8 of the other tests has no data of these languages. The results are those of Node.js, which has.
        assertEvalString(
                """
                        ['cy', 'eu', 'ga', 'hy', 'is', 'ka', 'kk', 'mk', 'mt', 'my', 'sq', 'uz'].map((locale) => new Intl.NumberFormat(locale, { style: 'unit', unit: 'hour', unitDisplay: 'long' }).format(2)).join('|');""",
                "2 awr|2 ordu|2 u|2 ժամ|2 klukkustundir|2 საათი|2 сағат|2 часа|2 h|၂ နာရီ|2 orë|2 soat");
        assertEvalString(
                """
                        ['be', 'cy', 'eu', 'gl', 'is', 'mn', 'sq'].map((locale) => new Intl.NumberFormat(locale, { style: 'unit', unit: 'kilometer-per-hour' }).format(1234)).join('|');""",
                "1234 км/гадз|1,234 km/h|1.234 km/h|1.234 km/h|1.234 km/klst.|1,234 км/ц|1234 km/orë");
    }

    @Test
    public void testOtherOptions() {
        assertStringWithJavet(
                """
                        ['en', 'ar', 'de', 'es', 'fr', 'he', 'ja', 'ko', 'pl', 'ru', 'zh-TW'].map((locale) => [
                          { notation: 'compact' }, { notation: 'compact', compactDisplay: 'long' }, { notation: 'scientific' }, { signDisplay: 'always' }, { signDisplay: 'never' }, { minimumFractionDigits: 1 },
                          { maximumSignificantDigits: 1 }, { useGrouping: false }, { minimumIntegerDigits: 2 }, { numberingSystem: 'thai' }
                        ].flatMap((options) => ['kilometer', 'percent', 'kilometer-per-hour'].flatMap((unit) => ['long', 'narrow'].flatMap((unitDisplay) => [1, -2, 1999.96, 1e6, NaN].map((number) =>
                          new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay, ...options }).format(number))))).join('|')).join('\\n');""");
    }

    @Test
    public void testParts() {
        assertStringWithJavet(
                """
                        ['en', 'ar', 'de', 'fr', 'he', 'ja', 'ko', 'zh-TW', 'sw'].map((locale) => ['kilometer-per-hour', 'day', 'percent'].flatMap((unit) => ['long', 'short', 'narrow'].flatMap((unitDisplay) =>
                          [1, 2, -1234.5].map((number) => new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay }).formatToParts(number).map((part) => part.type + '=' + part.value).join())
                        )).join('|')).join('\\n');""");
    }

    @Test
    public void testPluralForms() {
        // Arabic has forms for one and two without a number.
        assertStringWithJavet(
                """
                        ['ar', 'cs', 'fr', 'he', 'hr', 'lt', 'lv', 'pl', 'pt', 'ro', 'ru', 'sl', 'sr', 'uk'].map((locale) => ['day', 'week', 'liter', 'mile'].flatMap((unit) =>
                          [0, 1, 1.5, 2, 3, 4, 5, 10, 11, 12, 21, 22, 25, 99, 100, 101, 102, 103, 1000000, -1, -2].map((number) =>
                            new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay: 'long' }).format(number))).join('|')).join('\\n');""");
    }

    @Test
    public void testRanges() {
        assertStringWithJavet(
                """
                        ['en', 'ar', 'de', 'fr', 'he', 'ja', 'ko', 'lt', 'pl', 'ru', 'sw', 'zh-TW'].map((locale) => ['day', 'kilometer-per-hour'].flatMap((unit) => ['long', 'short', 'narrow'].flatMap((unitDisplay) =>
                          [[0, 1], [1, 2], [2, 5], [3, 21], [1, 1], [1.001, 1.0011], [-3, 4], [1000, 20000]].map(([start, end]) =>
                            new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay, maximumFractionDigits: 2 }).formatRange(start, end)))).join('|')).join('\\n');""");
    }
}
