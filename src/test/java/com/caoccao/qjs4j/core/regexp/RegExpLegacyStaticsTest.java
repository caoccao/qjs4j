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

package com.caoccao.qjs4j.core.regexp;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code RegExp.input}, {@code RegExp.lastMatch}, {@code RegExp.lastParen}, {@code RegExp.leftContext},
 * {@code RegExp.rightContext} and {@code RegExp.$1}–{@code $9}: the legacy statics a successful match leaves behind on
 * the constructor.
 * <p>
 * Every one of them was uncovered — the accessors existed, the state holder behind them existed, and nothing in the
 * suite had ever asked what any of them answered. The observable half is checked against V8, because these are
 * web-reality semantics rather than anything the specification pins down, and V8 is the reality. What a script cannot
 * reach, such as a capture index outside one to nine, goes through the holder directly.
 */
public class RegExpLegacyStaticsTest extends BaseJavetTest {
    @Test
    public void testAFailedMatchLeavesThePreviousOneStanding() {
        // The statics record the last *successful* match, so a search that finds nothing must not
        // clear them.
        assertStringWithJavet("""
                /b/.exec('abc');
                /zzz/.exec('abc');
                [RegExp.lastMatch, RegExp.leftContext, RegExp.rightContext].join('|')""");
    }

    @Test
    public void testAMatchWithNoGroupsLeavesLastParenEmpty() {
        assertStringWithJavet("""
                /b/.exec('abc');
                [RegExp.lastMatch, RegExp.lastParen, RegExp.leftContext, RegExp.rightContext].join('|')""");
    }

    @Test
    public void testAnEmptyMatchStillDividesTheSubject() {
        assertStringWithJavet("""
                /(?:)/.exec('abc');
                ['[' + RegExp.lastMatch + ']', RegExp.leftContext, RegExp.rightContext].join('|')""");
    }

    @Test
    public void testAnOutOfRangeCaptureIndexAnswersEmptyRatherThanThrowing() {
        // The accessor is reached from property lookup on the constructor, where the index has
        // already been parsed out of a name — so it answers rather than throws.
        RegExpLegacyStatics statics = new RegExpLegacyStatics();
        statics.update("abc", new int[]{0, 3, 0, 1});
        assertThat(statics.getCapture(1)).isEqualTo("a");
        assertThat(statics.getCapture(0)).isEmpty();
        assertThat(statics.getCapture(-1)).isEmpty();
        assertThat(statics.getCapture(10)).isEmpty();
        assertThat(statics.getCapture(Integer.MAX_VALUE)).isEmpty();
    }

    @Test
    public void testCapturesBeyondTheNinthAreNotAddressableButStillCount() {
        // Only $1 to $9 exist, so a tenth group is unreachable by name — but it is still the last
        // parenthesized match, and that is what `lastParen` answers.
        assertStringWithJavet("""
                /(a)(b)(c)(d)(e)(f)(g)(h)(i)(j)/.exec('abcdefghij');
                [RegExp.$9, RegExp.lastParen].join('|')""");
    }

    @Test
    public void testEveryCaptureIsAddressableAndUnmatchedOnesAreEmpty() {
        assertStringWithJavet("""
                /(a)(b)(c)/.exec('abc');
                [RegExp.$1, RegExp.$2, RegExp.$3, RegExp.$4].join('|')""",
                // An alternative that did not participate leaves its capture empty rather than undefined.
                """
                        /(a)|(z)/.exec('a');
                        [RegExp.$1, RegExp.$2, RegExp.lastParen].join('|')""");
    }

    @Test
    public void testLastParenIsTheLastGroupByPositionAndNotTheLastOneThatMatched() {
        // `/(a)|(z)/.exec('a')` answered "a", because the search walked backwards for the last
        // capture that was not null. The last group is the second one, and it matched nothing.
        assertStringWithJavet("""
                /(a)|(z)/.exec('a');
                '[' + RegExp.lastParen + ']'""", """
                /(a)(b)?/.exec('a');
                '[' + RegExp.lastParen + ']'""", """
                /(a)(b)/.exec('ab');
                RegExp.lastParen""");

        RegExpLegacyStatics statics = new RegExpLegacyStatics();
        statics.update("ab", new int[]{0, 2, 0, 1, 1, 2, -1, -1});
        assertThat(statics.getLastParen()).isEmpty();
        statics.update("ab", new int[]{0, 2, 0, 1, 1, 2});
        assertThat(statics.getLastParen()).isEqualTo("b");
        // No groups at all leaves it empty.
        statics.update("ab", new int[]{0, 2});
        assertThat(statics.getLastParen()).isEmpty();
    }

    @Test
    public void testReleaseDropsTheSubjectAndEveryCapture() {
        // The subject can be arbitrarily large and a closed context must own nothing.
        RegExpLegacyStatics statics = new RegExpLegacyStatics();
        statics.update("abc", new int[]{0, 3, 0, 1});
        statics.release();
        assertThat(statics.getInput()).isNull();
        assertThat(statics.getLastMatch()).isNull();
        assertThat(statics.getLastParen()).isNull();
        assertThat(statics.getLeftContext()).isNull();
        assertThat(statics.getRightContext()).isNull();
        assertThat(statics.getCapture(1)).as("captures are emptied, not nulled").isEmpty();
    }

    @Test
    public void testTheContextsAreBuiltOnReadAndFollowTheLatestMatch() {
        // The contexts are computed on first read from the last match's subject and offsets. A
        // later match replaces them; reading them twice answers the same strings.
        assertStringWithJavet("""
                'xaxbxc'.replace(/x/g, '-');
                [RegExp.lastMatch, RegExp.leftContext, RegExp.rightContext, RegExp.leftContext, RegExp.rightContext]
                    .join('|')""", """
                /b/.exec('abc');
                const first = RegExp.leftContext + RegExp.rightContext;
                /y/.exec('xyz');
                [first, RegExp.leftContext, RegExp.rightContext].join('|')""", """
                const parts = 'a1b2c3'.split(/\\d/);
                [parts.join(','), RegExp.lastMatch, RegExp.leftContext, RegExp.rightContext].join('|')""");

        RegExpLegacyStatics statics = new RegExpLegacyStatics();
        statics.update("abc", new int[]{1, 2});
        assertThat(statics.getLeftContext()).isEqualTo("a");
        assertThat(statics.getRightContext()).isEqualTo("c");
        statics.update("wxyz", new int[]{1, 2});
        assertThat(statics.getRightContext()).isEqualTo("yz");
        assertThat(statics.getLeftContext()).isEqualTo("w");
        assertThat(statics.getLeftContext()).isSameAs(statics.getLeftContext());
    }

    @Test
    public void testTheContextsDoNotFollowAnAssignedInput() {
        // RegExp.input is its own value: assigning it leaves the contexts of the last match alone.
        assertStringWithJavet("""
                /b/.exec('abc');
                RegExp.input = 'zzzzzz';
                [RegExp.input, RegExp.leftContext, RegExp.rightContext, RegExp.lastMatch].join('|')""");
    }

    @Test
    public void testTheSubjectIsRecordedAndCanBeSetOnItsOwn() {
        assertStringWithJavet("""
                /b/.exec('abc');
                RegExp.input""");
        // Assigning it directly is the legacy setter, and a null-ish assignment is a string.
        RegExpLegacyStatics statics = new RegExpLegacyStatics();
        assertThat(statics.getInput()).as("a fresh realm has an empty subject, not a null one").isEmpty();
        statics.setInput("abc");
        assertThat(statics.getInput()).isEqualTo("abc");
        statics.setInput(null);
        assertThat(statics.getInput()).isEmpty();
    }
}
