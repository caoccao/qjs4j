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

/** {@code Intl.ListFormat}, and the lists of {@code Intl.DurationFormat}, have the patterns of the language. */
public class ListFormatTest extends BaseJavetTest {
    @Test
    public void testDurations() {
        assertStringWithJavet(
                """
                        ['en', 'en-GB', 'de', 'fr', 'it', 'es', 'pl', 'ja', 'ar', 'he', 'fi'].flatMap(locale => ['long', 'short', 'narrow', 'digital']
                          .map(style => new Intl.DurationFormat(locale, { style }).format({ hours: 1, minutes: 2, seconds: 3 }))).join('\\n')""",
                """
                        JSON.stringify(['it', 'es', 'de'].map(locale => new Intl.DurationFormat(locale, { style: 'long' }).formatToParts({ days: 1, hours: 2 })))""");
    }

    @Test
    public void testElementsAreKeptAsTheyAre() {
        // The specification has a part for each element, also for an empty one, which V8 leaves out.
        assertEvalText("""
                [[''], ['', 'a', '', 'b']].map(list => new Intl.ListFormat('en').formatToParts(list)
                  .map(part => part.type[0] + ':' + part.value).join('|')).join(' ')""",
                "e: e:|l:, |e:a|l:, |e:|l:, and |e:b");
        assertStringWithJavet(
                """
                        JSON.stringify([[], ['a'], ['{0}', '{1}', '{0}{1}'], ['', 'b']].map(list => new Intl.ListFormat('en').format(list)))""");
    }

    @Test
    public void testLanguages() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'en-GB', 'en-IN', 'de', 'fr', 'it', 'es', 'es-MX', 'pt', 'pt-PT', 'nl', 'pl', 'ru', 'uk', 'cs', 'sv', 'da',
                          'nb', 'fi', 'hu', 'tr', 'el', 'ar', 'he', 'hi', 'bn', 'ta', 'th', 'vi', 'id', 'ja', 'ko', 'zh', 'zh-TW', 'zh-HK']) {
                          for (const type of ['conjunction', 'disjunction', 'unit']) {
                            for (const style of ['long', 'short', 'narrow']) {
                              const format = new Intl.ListFormat(locale, { type, style });
                              lines.push([locale, type, style, format.format(['a', 'b']), format.format(['a', 'b', 'c', 'd']),
                                JSON.stringify(format.formatToParts(['a', 'b', 'c']))].join(' '));
                            }
                          }
                        }
                        lines.join('\\n')""");
        // Languages that Javet's V8 has no data for, one with text after the last element. The texts are those of Node.
        assertEvalText(
                """
                        [new Intl.ListFormat('mn', { type: 'disjunction' }), new Intl.ListFormat('cy'), new Intl.ListFormat('ku')]
                          .map(format => format.format(['a', 'b', 'c']) + ' ' + format.formatToParts(['a', 'b', 'c']).length).join('|')""",
                "a, b, c зэргийн аль нэг 6|a, b, a(c) c 5|a, b û c 5");
    }

    @Test
    public void testWordsThatDependOnTheNextElement() {
        assertStringWithJavet(
                """
                        const words = ['hijo', 'HIJO', 'hi', 'hielo', 'hiato', 'iglesia', 'Isabel', 'ia', 'yate', '', 'ocho', 'Oso', 'hotel', 'huevo',
                          '8', '80', '11', '11 x', '110', '1', '\\u0130x', 'h'];
                        ['es', 'es-MX', 'es-419'].flatMap(locale => ['conjunction', 'disjunction', 'unit'].flatMap(type => {
                          const format = new Intl.ListFormat(locale, { type });
                          return words.map(word => format.format(['a', word]) + format.format(['a', 'b', word]) + format.format(['a', word, 'b']));
                        })).join('|')""",
                """
                        const format = new Intl.ListFormat('he');
                        ['\\u05D0', 'a', '1', '', '\\u{1F600}', '\\uFB1D'].map(word => format.format(['x', word]) + format.format(['x', 'y', word])).join('|')""");
    }
}
