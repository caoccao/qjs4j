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

import com.caoccao.qjs4j.builtins.regexp.RegExpPrototypeTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.utils.jvm.JvmMembers;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Generated code finds what the matcher finds, and has the same budgets. */
public class RegExpProgramCompilerTest extends RegExpTestBase {
    private static final long LIMIT = 100_000;
    private static final String[] SUBJECTS = {"", "a", "b", "ab", "aab", "abc", "aaab", "abab", "ba", "a1", "12a",
            " a ", "a b", "x=1", "key = value", "\n", "a\nb", "a\u2028b", "K\u212Ak", "\u00E9\u00C9", "\uD83D\uDE00",
            "a\uD83D\uDE00b", "\uD83D", "\uDE00a", "\u0150", "abcabcabc", "aaaaaaaaaaaaaaaa", "111aaab", "   abc",
            "<b>x</b>", "foo.bar", "2024-05-17", "\"a\",b"};

    /** Compare the two for each subject and each start: the result, the polls, and the least limit that is enough. */
    private void assertAgree(String pattern, String flags) {
        RegExpProgram program = decode(pattern, flags);
        CompiledRegExpProgram code = CompiledRegExpProgram.of(program, true);
        assertThat(code).as(pattern).isNotNull();
        for (String subject : SUBJECTS) {
            for (int start = 0; start <= subject.length(); start++) {
                String name = "/%s/%s on <%s> from %d".formatted(pattern, flags, subject, start);
                String expected = run(program, null, subject, start, LIMIT);
                assertThat(run(program, code, subject, start, LIMIT)).as(name).isEqualTo(expected);
                long low = 1;
                for (long high = LIMIT; low < high;) {
                    long middle = (low + high) >>> 1;
                    if (run(program, null, subject, start, middle).equals(expected)) {
                        high = middle;
                    } else {
                        low = middle + 1;
                    }
                }
                assertThat(run(program, code, subject, start, low)).as(name).isEqualTo(expected);
                assertThat(run(program, code, subject, start, Math.max(1, low - 1))).as(name)
                        .isEqualTo(run(program, null, subject, start, Math.max(1, low - 1)));
            }
        }
    }

    private RegExpProgram decode(String pattern, String flags) {
        return RegExpProgramDecoder
                .decode(new RegExpCompiler(context.getUnicodePropertyResolver()).compile(pattern, flags));
    }

    private boolean isLinear(String pattern, String flags) {
        return Arrays.stream(CompiledRegExpProgram.of(decode(pattern, flags), true).getClass().getDeclaredMethods())
                .noneMatch(method -> method.getName().equals("match"));
    }

    @Test
    public void testAlternativesAndGroups() {
        for (String pattern : new String[]{"a|b", "(a)|(b)", "(?:ab|a)c?", "(a|ab)(c|bcd)?", "(?:a|b)+c", "(?:(a)|b)*",
                "(?:a*)*b", "(a+)+b", "((a)|(b)){2}", "(?:ab){2,3}", "(a){0}b", "(?:a|)", "(?:|a)b", "(a??)b",
                "(?:a*?)b", "(?:foo|bar)\\.(?:foo|bar)", "(\\w)\\1", "(?:(\\w)|-)\\1", "(?<x>a)|(?<x>b)\\k<x>",
                "(\\d{1,2}|a)*", "(?:a{12}b?)+", "(?:[^]{3}|b)+$"}) {
            for (String flags : new String[]{"", "i", "u", "y"}) {
                assertAgree(pattern, flags);
            }
        }
    }

    @Test
    public void testAssertions() {
        for (String pattern : new String[]{"^a", "a$", "^", "$", "\\ba", "a\\b", "\\Bb", "\\B", "(?=a)\\w+", "(?!a)\\w",
                "(?=(a+))\\1b", "(?<=a)b", "(?<=(\\w)(\\w))$", "(?<!a)b", "(?<!^)a", "(?:(?=a)a|b)+", "(?=(?!b)\\w)a*",
                "(?<=\\1(a))b", "(?:^|\\s)a"}) {
            for (String flags : new String[]{"", "m", "iu", "s", "y"}) {
                assertAgree(pattern, flags);
            }
        }
    }

    /** An array index out of range, a loop without an end or a wrong budget would show here first. */
    @Test
    public void testBudgets() {
        // The first run gives nothing back, but failing costs as much as if it had.
        for (String pattern : new String[]{"\\s+\\w*x", "\\d+a*ab$", "\\d+a*?b$", "a+ab", "\\w+a", "\\w+\\w+x",
                "\\w*\\w*\\w*x", "\\s*\\w+\\s*=", "(\\w+)=(\\d+)", "a{2,}b", "\\w{1,3}b", "\\w{2,3}\\w{1,2}c", "a+$",
                "[^b]*b", ".*c", "\\w?\\w?\\w?\\w?\\w?\\w?\\w?\\w?\\w?x", "\\w?\\w?\\w?\\w?\\w?\\w?\\w?\\w?x"}) {
            assertAgree(pattern, "");
            assertAgree(pattern, "m");
            assertAgree(pattern, "u");
        }
        RegExpProgram program = decode("(a+)+$", "");
        CompiledRegExpProgram code = CompiledRegExpProgram.of(program, true);
        String subject = "a".repeat(22) + "b";
        assertThatThrownBy(() -> code.find(subject, 0, LIMIT, null)).isInstanceOf(JSRangeErrorException.class);
        assertThat(run(program, code, subject, 0, 1L << 40)).isEqualTo(run(program, null, subject, 0, 1L << 40));
        assertThatThrownBy(() -> code.find(subject, 0, 0, () -> {
            throw new JSTerminationException("stop");
        })).isInstanceOf(JSTerminationException.class);
    }

    @Test
    public void testCharacters() {
        for (String pattern : new String[]{"a", "[ab]", "[^a]", ".", "[^]", "[]", "[^]b", "\\d", "\\D", "\\w", "\\W",
                "\\s", "\\S", "[a-c0-9_]", "[^a-c0-9_]", "\\u0150", "[\\u0100-\\u0200]", "[^\\u0100-\\u0200]",
                "[\\u00E0-\\u0200a]", "k", "[k]", "\\u00E9", "\uD83D\uDE00", "[\uD83D\uDE00]", "\\uD83D", "\\uDE00",
                "[^\\uD83D]", "a\uD83D\uDE00", "abcabc", "[a\\u007F]", "[\\u0000-\\u007F]", "[\\u0080-\\uFFFF]"}) {
            for (String suffix : new String[]{"", "+", "*b", "{2}", "*?b", "{3,}"}) {
                for (String flags : new String[]{"", "i", "u", "iu", "s"}) {
                    if (!pattern.equals("[]") || !suffix.startsWith("+")) {
                        assertAgree("(?:" + pattern + ")" + suffix, flags);
                    }
                }
            }
        }
    }

    /** Near the end of the stack there is no room for generating code. A later match has it. */
    @Test
    public void testEndOfTheStack() throws Exception {
        RegExpEngine engine = new RegExpEngine(
                new RegExpCompiler(context.getUnicodePropertyResolver()).compile("a+b", ""), LIMIT, 100);
        for (int i = 0; i < 4; i++) {
            assertThat(compiledCode(engine)).isNull();
            assertThat(engine.match("xaab", 0, null)).containsExactly(1, 4);
        }
        for (int i = 0; i < 3; i++) {
            assertThat(matchAtTheEnd(engine)).containsExactly(1, 4);
        }
        assertThat(compiledCode(engine)).isNull();
        for (int i = 0; i < 100; i++) {
            assertThat(engine.match("xaab", 0, null)).containsExactly(1, 4);
        }
        assertThat(compiledCode(engine)).isNotNull();
    }

    /** The two forms of the code, and the programs that get none. */
    @Test
    public void testForms() {
        for (String pattern : new String[]{"^[a-z]+\\d+$", "(\\d{4})-(\\d{2})", "\\bfoo\\b", "\\w+\\w+\\w+",
                "\uD83D\uDE00+?", "a.*b.*c"}) {
            assertThat(isLinear(pattern.replace("+?", ""), "")).as(pattern).isTrue();
        }
        assertThat(isLinear("foo$", "im")).isTrue();
        for (String pattern : new String[]{"a|b", "(a)?", "(a)\\1", "(?=a)a", "a+?", "(?:ab)*"}) {
            assertThat(isLinear(pattern, "")).as(pattern).isFalse();
        }
        assertThat(isLinear("a+", "u")).isFalse();
        assertThat(CompiledRegExpProgram.of(decode("ab".repeat(100), ""), true)).isNotNull();
        for (String pattern : new String[]{"[ab]".repeat(900), "(?:a|b)".repeat(400), "[^]".repeat(50_000)}) {
            assertThat(CompiledRegExpProgram.of(decode(pattern, ""), true)).as(pattern).isNull();
        }
    }

    /** An advance over many characters that need no comparison is more than one instruction can add. */
    @Test
    public void testLongAdvance() {
        for (int count : new int[]{127, 128, 129, 1500}) {
            RegExpProgram program = decode("[^]".repeat(count) + "\\bx+", "");
            CompiledRegExpProgram code = CompiledRegExpProgram.of(program, true);
            assertThat(code).isNotNull();
            for (String subject : new String[]{"-".repeat(count) + "x", "-".repeat(count - 1) + "x",
                    "x".repeat(count + 1), "-".repeat(count + 7) + "xx"}) {
                assertThat(run(program, code, subject, 0, LIMIT)).isEqualTo(run(program, null, subject, 0, LIMIT));
            }
        }
    }

    @Test
    public void testMembers() throws Exception {
        assertThat(JvmMembers.assertMembers(RegExpProgramCompiler.class)).contains("BACKTRACK", "CHAR_AT", "POSITION")
                .hasSizeGreaterThan(20);
    }

    /** A pattern gets its code after enough work, and never if the host does not want any. */
    @Test
    public void testThreshold() throws Exception {
        RegExpBytecode bytecode = new RegExpCompiler(context.getUnicodePropertyResolver()).compile("a+b", "");
        RegExpEngine engine = new RegExpEngine(bytecode, LIMIT, 5000);
        RegExpEngine never = new RegExpEngine(bytecode, LIMIT, -1);
        assertThat(engine.match("xaab", 0, null)).containsExactly(1, 4);
        assertThat(compiledCode(engine)).isNull();
        for (int i = 0; i < 3000; i++) {
            assertThat(engine.match("xaab", 0, null)).containsExactly(1, 4);
            assertThat(engine.match("xa", 0, null)).isNull();
            assertThat(never.match("xaab", 1, null)).containsExactly(1, 4);
        }
        assertThat(compiledCode(engine)).isNotNull();
        assertThat(compiledCode(never)).isNull();
    }

    private static Object compiledCode(RegExpEngine engine) throws ReflectiveOperationException {
        Field compiled = RegExpEngine.class.getDeclaredField("compiled");
        compiled.setAccessible(true);
        return compiled.get(engine);
    }

    /** Match where the stack has just enough room for that. */
    private static int[] matchAtTheEnd(RegExpEngine engine) {
        try {
            return matchAtTheEnd(engine);
        } catch (StackOverflowError e) {
            return engine.match("xaab", 0, null);
        }
    }

    private static String run(RegExpProgram program, CompiledRegExpProgram code, String subject, int start,
            long limit) {
        int[] polls = new int[1];
        String result;
        try {
            int[] offsets = code == null
                    ? RegExpMatcher.find(program, subject, start, limit, () -> polls[0]++)
                    : code.find(subject, start, limit, () -> polls[0]++);
            result = Arrays.toString(offsets);
        } catch (JSRangeErrorException e) {
            result = e.getMessage();
        }
        return result + " after " + polls[0] + " polls";
    }

    static final class Prototype extends RegExpPrototypeTest {
        @Override
        protected JSRuntime createRuntime() {
            return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
        }
    }

    static final class Runs extends RegExpRunTest {
        @Override
        protected JSRuntime createRuntime() {
            return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
        }
    }
}
