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
 * The names of units in {@code Intl.DurationFormat}, and what separates hours, minutes and seconds. Compared with V8.
 */
public class DurationUnitTest extends BaseJavetTest {
    @Test
    public void testDigital() {
        // Danish and Finnish have a full stop between hours and minutes.
        assertStringWithJavet(
                """
                        ['en', 'da', 'fi', 'de', 'ar', 'ar-EG', 'fa', 'ur-IN', 'sv', 'hi', 'mr'].flatMap((locale) => [undefined, 'arabext', 'thai'].flatMap((numberingSystem) => [
                          { style: 'digital' }, { style: 'digital', fractionalDigits: 2 }, { hours: 'numeric' }, { hours: '2-digit' }
                        ].flatMap((options) => [{ hours: 12345, minutes: 2, seconds: 3 }, { hours: -1, seconds: -3, milliseconds: -45 }].map((duration) =>
                          new Intl.DurationFormat(locale, { ...options, numberingSystem }).formatToParts(duration).filter((part) => part.unit || part.value.trim().length === 1).map((part) => part.value).join(''))))).join('|');""");
    }

    @Test
    public void testSignsOfOneFormat() {
        // Only the first unit of a duration has the sign.
        assertStringWithJavet(
                """
                        const format = new Intl.DurationFormat('en', { style: 'short' });
                        [{ hours: 1, minutes: 30 }, { hours: -1, minutes: -30 }, { minutes: -30 }, { minutes: -30, seconds: -5 }, { seconds: -5 }].map((duration) => format.format(duration)).join('|');""",
                """
                        ['en', 'da', 'fi', 'fa'].map((locale) => {
                          const format = new Intl.DurationFormat(locale, { style: 'digital' });
                          return [{ hours: 1, minutes: 2, seconds: 3 }, { hours: -1, seconds: -3, milliseconds: -45 }, { hours: 12345 }].map((duration) => format.format(duration)).join();
                        }).join('|');""");
    }

    @Test
    public void testSubseconds() {
        assertStringWithJavet(
                """
                        ['en', 'es', 'ja', 'zh'].flatMap((locale) => ['long', 'short', 'narrow'].flatMap((style) => [
                          { milliseconds: 'numeric' }, { microseconds: 'numeric' }, { nanoseconds: 'numeric', fractionalDigits: 1 }, {}
                        ].map((options) => new Intl.DurationFormat(locale, { style, ...options }).format({ seconds: 1234, milliseconds: 5, microseconds: 60, nanoseconds: 700 })))).join('|');""");
    }

    @Test
    public void testTexts() {
        assertStringWithJavet(
                """
                        ['en', 'es', 'ja', 'zh'].flatMap((locale) => ['long', 'short', 'narrow', 'digital'].flatMap((style) => [
                          { years: 1, months: 1, weeks: 1, days: 1, hours: 1, minutes: 1, seconds: 1, milliseconds: 1, microseconds: 1, nanoseconds: 1 },
                          { years: 2, months: 20, weeks: 1234, days: 12345 }, { hours: -1, minutes: -30 }, { minutes: 5 }
                        ].map((duration) => new Intl.DurationFormat(locale, { style }).format(duration)))).join('|');""");
    }

    @Test
    public void testUnitsInAllLanguages() {
        assertStringWithJavet(
                """
                        const units = ['years', 'months', 'weeks', 'days', 'hours', 'minutes', 'seconds', 'milliseconds', 'microseconds', 'nanoseconds'];
                        [
                          'af', 'am', 'ar', 'bg', 'bn', 'ca', 'cs', 'da', 'de', 'el', 'en', 'es', 'et', 'fa', 'fi', 'fil', 'fr', 'gu', 'he', 'hi', 'hr', 'hu', 'id', 'it', 'ja',
                          'kn', 'ko', 'lt', 'lv', 'ml', 'mr', 'ms', 'nb', 'nl', 'no', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sr', 'sv', 'sw', 'ta', 'te', 'th', 'tr', 'uk', 'ur', 'vi', 'zh',
                          'ar-EG', 'ar-AE', 'ar-MA', 'bn-IN', 'de-AT', 'de-CH', 'en-AU', 'en-CA', 'en-GB', 'en-IN', 'en-ZA', 'en-CH', 'es-419', 'es-AR', 'es-CL', 'es-MX', 'es-US', 'fr-CA', 'fr-CH', 'it-CH',
                          'nl-BE', 'pt-AO', 'pt-PT', 'ro-MD', 'ru-UA', 'sr-Latn', 'sr-ME', 'sw-CD', 'ta-MY', 'ur-IN', 'zh-HK', 'zh-TW', 'zh-Hant'
                        ].map((locale) => ['long', 'short', 'narrow'].flatMap((style) => {
                          const format = new Intl.DurationFormat(locale, { style });
                          return units.flatMap((unit) => [1, 2, -5, 1234].map((number) => format.format({ [unit]: number })));
                        }).join('|')).join('\\n');""");
    }
}
