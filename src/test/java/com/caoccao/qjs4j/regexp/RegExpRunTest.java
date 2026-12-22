/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.regexp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Greedy loops over one character: what they match, what they give back and what a failure costs. */
public class RegExpRunTest extends RegExpTestBase {
    @Test
    public void testCharactersOutsideLatin1() {
        assertStringWithJavet(
                """
                        JSON.stringify([
                            /[\\u0100-\\u017f]+/, /[^\\u0100-\\u017f]+/, /[^a]+/, /\\S+/, /\\s+/, /[\\u4e00-\\u9fff]+[^\\u4e00-\\u4eff]/,
                            /[à-þ]+/i, /[α-ω]+/i, /[^α-ω]+/i, /k+/iu, /[k-s]+/iu, /ÿ+/i, /µ+/i, /[^k]+/iu
                        ].map(re => ['aĀſŸž', 'ÀÿŸé', 'αΩςµμ', 'kK\\u212asSſ', '中文\\u3000\\u2028 x', '万三中'].map(s => re.exec(s))))
                        """);
    }

    @Test
    public void testCodePointsAndCodeUnits() {
        assertStringWithJavet(
                """
                        JSON.stringify([/^.+$/, /^.+$/u, /^.{2}$/, /^.{2}$/u, /[😀-😂]+/u, /[^😀]+/u, /😀+/, /😀+/u, /\\ud83d+/, /\\ud83d+/u]
                            .map(re => ['😀😁', '😀😀x', '\\ud83d\\ud83d', 'a😀b', '\\ude00'].map(s => {
                                const m = re.exec(s);
                                return m && [m.index, m[0].length];
                            })))""");
    }

    @Test
    public void testLastIndexInsideASurrogatePair() {
        assertStringWithJavet("""
                JSON.stringify(['gu', 'yu', 'gv', 'g', 'y'].flatMap(flags => ['.', '^.', '😀', '[^a]b?', '(?<=(.))b']
                    .map(source => {
                        const re = new RegExp(source, flags);
                        return [1, 2, 3, 4].map(i => {
                            re.lastIndex = i;
                            const m = re.exec('😀b😀');
                            return m && [m.index, m[0].length, re.lastIndex];
                        });
                    })))""");
    }

    @Test
    public void testLineBoundaries() {
        assertStringWithJavet(
                """
                        JSON.stringify([/^/gm, /$/gm, /^$/gm, /^.*$/gm, /[^]+$/m, /[^,]+$/gm, /\\s+$/gm, /^\\s*/gm]
                            .map(re => ['', '\\n', 'a\\n', '\\na', 'a\\r\\nb \\n', 'x,y\\nz'].map(s => s.replace(re, '<$&>'))))""");
    }

    @Test
    @Timeout(60)
    public void testLookaheadsInALoopKeepTheStackSmall() {
        assertBooleanWithJavet("/^(?:(?=a)(?=.)(?=\\w)a)*$/.test('a'.repeat(1200000))",
                "/^(?:(?=(\\w))(?=(\\w))(?=(\\w))(?=(\\w))a){500000}/.test('a'.repeat(1200000))");
        assertStringWithJavet(
                """
                        JSON.stringify([/^(?:(?=(a+))(?=(\\w)b?)a|b)*(c)?$/, /(?:(?=(\\w))\\1)+?b(?!\\1)/, /(x?)(?:(?=(a)|(b))\\w)*c/]
                            .map(re => ['aabab', 'aac', 'xabab', 'xabac', ''].map(s => re.exec(s))))""");
    }

    @Test
    public void testManyAssertionsInARow() {
        assertStringWithJavet("""
                JSON.stringify([/(?:\\b){20}/, /\\B\\B\\B\\B\\B\\B\\B\\B\\B\\B\\B\\B/, /a(?:\\B){20}b/]
                    .concat([new RegExp('\\\\b'.repeat(300) + 'b'), new RegExp('(?:^|$)'.repeat(100))])
                    .map(re => ['a b', 'ab', ''].map(s => re.exec(s)?.index)))""");
    }

    @Test
    public void testRunsGiveCharactersBackOneAtATime() {
        assertStringWithJavet(
                """
                        JSON.stringify([
                            /(\\w+)(\\d)/, /(\\w+)(\\d+)x?/, /(a{2,4})(a+)/, /(a{0,3})ab/, /(.*)-(.*)/, /(a*)(a*)b/, /(a?)(a?)a/,
                            /(a+)(b?)(a|b)/, /^(?:a+b*)+$/, /^(a+|b)*c/, /(?:(a+)b)+a/, /(\\w+)\\b/, /(a+)\\1/, /[^b]+(?=a)/, /(?!(a+)b)a*c/
                        ].map(re => ['aaaa1b', 'abc123x', 'aaaab', 'a-b-c', 'aabaac', 'aab ab', ''].map(s => re.exec(s))))""",
                // From ES2024 22.2.2.4: a lookahead never backtracks, but its captures stay.
                "JSON.stringify([/(?=(a+))a*b\\1/.exec('baaabac'), /(.*?)a(?!(a+)b\\2c)\\2(.*)/.exec('baaabaac')])");
    }

    /** Characters that a run keeps count as backtracking steps only once the matcher backtracks past the run. */
    @Test
    public void testRunsThatMatchedCostNoBacktrackingSteps() {
        assertStringWithJavet(
                """
                        const long = 'a'.repeat(5000);
                        JSON.stringify([
                            /(?=(\\w+))\\1:/.test(long), /(?=([a-z]+))\\1\\d/.exec(long + ' b1').index, /(?=([a-z]+)(?:1|:|$))\\1:/.test(long),
                            ('x' + ' '.repeat(5000) + 'x').search(/(?=(\\s*))\\1,/), /(?=([a-z]+)(?:1|:))/.exec(long + ':').index
                        ])""");
        RegExpEngine engine = new RegExpEngine(
                new RegExpCompiler(context.getUnicodePropertyResolver()).compile("^(?:x|[a-z]+)(?:1|2|3)$", ""), 1000);
        assertThat(engine.test("a".repeat(900) + "3")).isTrue();
        assertThat(engine.test("a".repeat(900) + "4")).isFalse();
        assertThatThrownBy(() -> engine.test("a".repeat(1100) + "4")).isInstanceOf(JSRangeErrorException.class);
    }

    /** A match has to end the run at the same place wherever in it the search starts. V8 takes quadratic time here. */
    @Test
    @Timeout(60)
    public void testTrimmingALongRunTakesLinearTime() {
        assertThat(context.eval("""
                const spaces = ' '.repeat(200000);
                JSON.stringify([
                    (spaces + 'x').replace(/\\s+$/, '').length, /\\s+$/.exec(spaces + 'x' + spaces).index,
                    /\\s*,/.test(spaces), ('a' + spaces + ',').search(/\\s*,/), (spaces + 'x').search(/ +$/)
                ])""").toString()).isEqualTo("[200001,200001,false,1,-1]");
    }

    /** Each match reads only the part of the subject it needs, although one character of it is a surrogate pair. */
    @Test
    @Timeout(60)
    public void testUnicodeModeDoesNotCopyTheSubject() {
        assertStringWithJavet("""
                const s = 'ab'.repeat(100000) + '😀';
                [s.replace(/a|b/gu, 'c').length, s.match(/[^a]/gu).length, s.split(/b/u).length].join()""");
    }
}
