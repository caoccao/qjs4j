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

/** {@code Intl.RelativeTimeFormat} has the patterns and names of the language. */
public class RelativeTimeFormatTest extends BaseJavetTest {
    @Test
    public void testLanguages() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'en-GB', 'de', 'fr', 'it', 'es', 'es-MX', 'pt', 'pt-PT', 'nl', 'pl', 'ru', 'uk', 'cs', 'sv', 'da', 'nb', 'fi',
                          'hu', 'tr', 'el', 'ar', 'ar-EG', 'he', 'hi', 'bn', 'fa', 'ta', 'th', 'vi', 'id', 'ja', 'ko', 'zh', 'zh-TW', 'sr-Latn', 'lt', 'sl']) {
                          for (const style of ['long', 'short', 'narrow']) {
                            for (const numeric of ['always', 'auto']) {
                              const format = new Intl.RelativeTimeFormat(locale, { style, numeric });
                              const texts = ['second', 'minute', 'hour', 'day', 'week', 'month', 'quarter', 'year'].flatMap(unit =>
                                [-2, -1, -0, 0, 1, 2, 3, -5, 1.5, 11, 21, 1234.5].map(value => format.format(value, unit)));
                              lines.push([locale, style, numeric, ...texts, JSON.stringify(format.formatToParts(-1, 'day')),
                                JSON.stringify(format.formatToParts(2.5, 'months'))].join(' '));
                            }
                          }
                        }
                        lines.join('\\n')""");
        // Languages that Javet's V8 has no data for, and one with a text for a width that it inherits. The texts are
        // those
        // of Node.
        assertEvalText("""
                ['cy', 'ku', 'hi-Latn'].map(locale => {
                  const format = new Intl.RelativeTimeFormat(locale, { numeric: 'auto', style: 'short' });
                  return [format.format(-1, 'day'), format.format(3, 'day'), format.format(0, 'second')].join();
                }).join('|')""", "ddoe,ymhen 3 diwrnod,nawr|duh,piştî 3 rojan,niha|kal,3 din mein,now");
    }

    @Test
    public void testNamesAreForExactNumbers() {
        // The specification looks for the name of the number itself. V8 takes numbers within one percent of it as well.
        assertEvalText("""
                const format = new Intl.RelativeTimeFormat('en', { numeric: 'auto' });
                [-1.001, 0.001, 1.004, -1, 0, -0, 1].map(value => format.format(value, 'day')).join()""",
                "1.001 days ago,in 0.001 days,in 1.004 days,yesterday,today,today,tomorrow");
    }

    @Test
    public void testPluralFormsAreForTheNumberAsWritten() {
        assertStringWithJavet(
                """
                        ['en', 'pl', 'ar', 'fr', 'lt'].flatMap(locale => {
                          const format = new Intl.RelativeTimeFormat(locale);
                          return [1.00001, 0.9996, 0.9994, 1.0004, 1.9999, 2.0001, 1e-9, 4.9999].flatMap(value =>
                            [format.format(value, 'day'), format.format(-value, 'hour'), JSON.stringify(format.formatToParts(-value, 'day'))]);
                        }).join('\\n')""");
        // Numbers are rounded as Intl.NumberFormat does, as the specification has it, where V8 rounds a half to even.
        assertEvalText("new Intl.RelativeTimeFormat('en').format(1.0005, 'day')", "in 1.001 days");
    }
}
