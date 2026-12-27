/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.utils.regexp;

import org.junit.jupiter.api.Test;

/** Classes, literals and back references that ignore case, inside and outside ASCII and in each Unicode mode. */
public class RegExpIgnoreCaseTest extends RegExpTestBase {
    @Test
    public void testClassesAndLiterals() {
        assertStringWithJavet(
                """
                        const characters = ['a', 'A', 'b', 'B', 'k', 'K', '\\u212a', 's', 'ſ', 'S', 'ß', 'ẞ', 'é', 'É', 'ÿ', 'Ÿ', 'σ', 'ς', 'Σ',
                            '1', '_', '[', '中', 'ǅ', 'ǆ', 'Ǆ', 'İ', 'ı', 'i', 'I', 'µ', 'μ', 'Å', 'å', '\\u212b', 'ΐ', '\\u1fd3'];
                        const sources = ['[^b]', '[A-z]', '[Z-a]', '[^A-z]', '[_-a]', '[à-þ]', '[^à-þ]', '[σ]', '[^ς]', '[µ]', '[å]', '[ÿ]',
                            '[ſ]', '[^ſ]', 'k', 's', 'ẞ', 'ß', 'ς', 'ÿ', '\\\\u212a', '\\\\u212b', '[\\\\u1fd3]', 'ǅ', '[ǅ]', 'İ', 'ı', '[^i]',
                            '\\\\w', '\\\\W', '[^\\\\W]', '[^\\\\w]'];
                        JSON.stringify(sources.map(source => ['i', 'iu', 'iv'].map(flags => {
                            const re = new RegExp('^' + source + '$', flags);
                            return characters.filter(character => re.test(character)).join('');
                        })))""");
    }

    @Test
    public void testRunsAndBackReferences() {
        assertStringWithJavet(
                """
                        JSON.stringify([/[a-z]+/i, /[à-þ]+/i, /[^k]+/iu, /(σ+)\\1/i, /(k)\\1/iu, /(?<=\\1(k))x/iu, /x[^é]*É/i, /[A-z]+(?=\\[)/i]
                            .map(re => ['aBÉÞ', 'k\\u212aK', 'σςΣσ', 'K\\u212ax', 'xyzÉé', 'q_Z[['].map(s => re.exec(s))))""");
    }

    /** In v mode the operands of a set operation ignore case before they are combined. */
    @Test
    public void testSetOperations() {
        assertStringWithJavet(
                """
                        const characters = ['a', 'A', 'b', 'B', 'k', 'K', '\\u212a', 's', 'ſ', 'S', 'é', 'É', 'ß', 'ẞ', 'σ', 'ς', 'Σ', '1', '_', 'ǅ'];
                        const sources = ['\\\\P{Lu}', '\\\\p{Lu}', '[\\\\P{Lu}]', '[^\\\\p{Lu}]', '[^\\\\P{Lu}]', '[\\\\p{Lu}&&[a-z]]', '[\\\\p{L}--\\\\p{Lu}]',
                            '[[a-z]--[K]]', '[[a-zſ]&&[S]]', '[^[a-z]--[k]]', '[\\\\w--[a-c]]', '[^\\\\q{a|b}]', '[\\\\q{É|ab}--[é]]'];
                        JSON.stringify(sources.map(source => ['v', 'iv'].map(flags => {
                            const re = new RegExp('^' + source + '$', flags);
                            return characters.filter(character => re.test(character)).join('');
                        })))""");
        assertStringWithJavet(
                """
                        JSON.stringify(['[\\\\q{AB|x}&&\\\\q{ab}]', '[\\\\q{AB|x}--\\\\q{ab}]', '[\\\\q{ß|KA}&&\\\\q{\\u212aa|ẞ}]'].map(source =>
                            ['v', 'iv'].map(flags => ['ab', 'AB', 'x', 'ka', 'ß', 'ẞ'].map(s => new RegExp('^' + source + '$', flags).test(s)))))""");
    }
}
