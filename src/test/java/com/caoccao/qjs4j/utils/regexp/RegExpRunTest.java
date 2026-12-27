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
    public void testReturnedOffsetsBelongToOneMatch() {
        RegExpCompiler compiler = new RegExpCompiler(context.getUnicodePropertyResolver());
        RegExpEngine engine = new RegExpEngine(compiler.compile("(a+)|(b+)", ""));
        int[] first = engine.match("aa", 0, null);
        int[] second = engine.match("bb", 0, null);
        assertThat(first).containsExactly(0, 2, 0, 2, -1, -1);
        assertThat(second).containsExactly(0, 2, -1, -1, 0, 2);
        // A loop counter in the matcher's state must stay out of the result.
        RegExpBytecode code = compiler.compile("(ab){10000}", "");
        RegExpProgram program = RegExpProgramDecoder.decode(code);
        assertThat(program.stateSize()).isGreaterThan(program.captureCount() * 2);
        RegExpEngine counted = new RegExpEngine(code);
        assertThat(counted.match("ab".repeat(10000), 0, null)).containsExactly(0, 20000, 19998, 20000);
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

    @Test
    public void testSequenceCapturesAfterFailedAttempts() {
        assertStringWithJavet("""
                const matches = [...'a1! aa02: b9! c3:'.matchAll(/(([a-z]+)(\\d*)):()/dg)];
                JSON.stringify(matches.map(m => [m, m.indices, m.index]))""", """
                const re = /([a-z]){2}(\\d*)/dy;
                re.lastIndex = 1;
                const m = re.exec('Xab42cd');
                const first = [re.lastIndex, RegExp.$1, RegExp.$2];
                re.test('Xab42cd');
                JSON.stringify([m, m.indices, first, re.lastIndex, RegExp.$1, RegExp.$2])""",
                "JSON.stringify('13cm 42mm 8cm'.replace(/(\\d+)cm/g, '<$1>'))");
    }

    @Test
    public void testSequenceRetries() {
        assertStringWithJavet("""
                JSON.stringify([/^(a+)(a+)$/d, /(.*)(\\.)([^.]+)$/d, /^(x+)(a*)(a)(b*)$/d, /(\\w+)(\\d{2})/d]
                    .map(re => ['aaaa', 'xxaaabbb', 'xa', 'doc.txt.bak', 'q1 abc123', ''].map(s => {
                        const m = re.exec(s);
                        return m && [m, m.index, m.indices];
                    })))""");
        // The atomic prefix keeps two extra x's. Each of three retries gives back one a.
        RegExpCompiler compiler = new RegExpCompiler(context.getUnicodePropertyResolver());
        RegExpBytecode code = compiler.compile("^x+(a*)aab*$", "");
        assertThat(new RegExpEngine(code, 2).test("xxxaaa")).isTrue();
        // On failure the suffix also gives back two b's, once, for a total of seven steps.
        assertThat(new RegExpEngine(code, 7).test("xxxaaabb!")).isFalse();
        assertThatThrownBy(() -> new RegExpEngine(code, 6).test("xxxaaabb!")).isInstanceOf(JSRangeErrorException.class);
    }

    @Test
    public void testSequenceRunBudgets() {
        RegExpCompiler compiler = new RegExpCompiler(context.getUnicodePropertyResolver());
        RegExpBytecode anchored = compiler.compile("^a+b*$", "");
        // The extra two a's and three b's cost five steps only if the final assertion fails.
        RegExpEngine engine = new RegExpEngine(anchored, 4);
        assertThat(engine.test("aaabbb")).isTrue();
        assertThatThrownBy(() -> engine.test("aaabbb!")).isInstanceOf(JSRangeErrorException.class);
        assertThat(new RegExpEngine(anchored, 5).test("aaabbb!")).isFalse();
        // Attempts at consecutive positions share the same search budget.
        RegExpEngine search = new RegExpEngine(compiler.compile("(a+)b", ""), 2);
        assertThatThrownBy(() -> search.test("aaa!")).isInstanceOf(JSRangeErrorException.class);
        int[] polls = {0};
        int length = RegExpEngine.INTERRUPT_POLL_INTERVAL - 1;
        assertThat(engine.match("a".repeat(length), 0, () -> polls[0]++)).containsExactly(0, length);
        assertThat(polls[0]).isEqualTo(1);
        // The start and the scan leave one unit of work. Giving back the last a triggers the poll.
        RegExpEngine retry = new RegExpEngine(compiler.compile("^a*a$", ""), 1);
        polls[0] = 0;
        int runLength = RegExpEngine.INTERRUPT_POLL_INTERVAL - 2;
        assertThat(retry.match("a".repeat(runLength), 0, () -> polls[0]++)).containsExactly(0, runLength);
        assertThat(polls[0]).isEqualTo(1);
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
