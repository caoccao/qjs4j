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

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What the decoder finds out about a pattern: its runs, whether they give characters back, and where a match starts.
 */
public class RegExpProgramDecoderTest extends RegExpTestBase {
    private static final String ATOMIC = "atomic";
    private static final String RETRIED = "retried";

    private void assertRuns(String pattern, String flags, String... expected) {
        RegExpProgram program = decode(pattern, flags);
        List<String> runs = new ArrayList<>();
        for (int pc = 0; pc < program.code().length; pc += RegExpProgram.length(program.code()[pc])) {
            if (program.code()[pc] == RegExpProgram.RUN) {
                runs.add(program.code()[pc + 4] == 0 ? RETRIED : ATOMIC);
            }
        }
        assertThat(runs).as("/%s/%s", pattern, flags).containsExactly(expected);
    }

    private RegExpProgram decode(String pattern, String flags) {
        return RegExpProgramDecoder
                .decode(new RegExpCompiler(context.getUnicodePropertyResolver()).compile(pattern, flags));
    }

    @Test
    public void testAnchoredPatternsStartAtTheBeginning() {
        for (String pattern : new String[]{"^a", "(^a)", "^a|^b", "(?:^a|^b)c"}) {
            assertThat(decode(pattern, "").anchored()).as(pattern).isTrue();
        }
        for (String pattern : new String[]{"a", "^a|b", "(?:^)?a", "a^", "(?=^)a"}) {
            assertThat(decode(pattern, "").anchored()).as(pattern).isFalse();
        }
        assertThat(decode("^a", "m").anchored()).isFalse();
    }

    @Test
    public void testEveryFormOfAGreedyLoopOverOneCharacterIsARun() {
        assertRuns("a+", "", ATOMIC);
        assertRuns("a*b?.*", "", ATOMIC, ATOMIC, ATOMIC);
        assertRuns("(?:a{2,5}){1}b", "", ATOMIC);
        assertRuns("[a-z]{3,}\\d", "", ATOMIC);
        // Mandatory repetitions are copied while they are few, and counted when they are many.
        assertRuns("a{3}", "");
        assertRuns("a{9999}b", "", ATOMIC);
        // A lazy loop and a loop over anything but one character stay as they are.
        assertRuns("a+?b*?c??", "");
        assertRuns("(?:ab)+(c)+(?:d|e)*", "");
        assertRuns("(?<=a+)b", "");
    }

    @Test
    public void testFirstCharactersOfAMatch() {
        RegExpCharacterSet first = decode("(?:a|[x-z]+|\\b\\d{2}|B?C)", "").first();
        for (char character = 0; character < 0x200; character++) {
            assertThat(first.contains(character)).as("U+%04X", (int) character)
                    .isEqualTo("axyz0123456789BC".indexOf(character) >= 0);
        }
        assertThat(decode("k", "iu").first().contains(0x212A)).isTrue();
        for (String pattern : new String[]{"", "a*", "a|", "\\b", "(?=a)", "(a)?\\1"}) {
            assertThat(decode(pattern, "").first()).as(pattern).isNull();
        }
        // Too long to follow, but still a valid pattern.
        assertThat(decode("(?:a|b)?".repeat(100) + "c", "").first()).isNull();
    }

    @Test
    public void testOnlyAnAtomicRunAtTheStartIsSkipped() {
        assertThat(decode("\\s+$", "").leadingRun()).isNotNull();
        assertThat(decode("a*b", "").leadingRun()).isNotNull();
        assertThat(decode("(?:a+b)+c", "").leadingRun()).isNotNull();
        for (String pattern : new String[]{"a{0,3}b", "a+a", "(a+)b", "xa+b", "a+|b", "(?:a+b)?"}) {
            assertThat(decode(pattern, "").leadingRun()).as(pattern).isNull();
        }
    }

    @Test
    public void testRunsGiveCharactersBackOnlyWhenThatCanHelp() {
        assertRuns("^[a-z]+\\d+$", "", ATOMIC, ATOMIC);
        assertRuns("(\\S+)\\s+(\\S+)x", "", ATOMIC, ATOMIC, RETRIED);
        assertRuns("[a-z]+\\d", "i", ATOMIC);
        // The loop can start another run at a character that the first one gave back.
        assertRuns("(?:\\w+\\s?)*$", "", RETRIED, ATOMIC);
        assertRuns("(?:\\w+\\s)*$", "", ATOMIC);
        assertRuns("\\d+(?:px|em|)$", "", ATOMIC);
        assertRuns("[^\"]*(?=\")", "", RETRIED);
        assertRuns("\\w+\\d", "", RETRIED);
        assertRuns("a+(?:b|a)", "", RETRIED);
        assertRuns("(?:a+)+b", "", RETRIED);
        assertRuns("(a+)\\1", "", RETRIED);
        assertRuns("\\w+\\b", "", RETRIED);
        // $ holds before a line terminator, which only the second class contains.
        assertRuns("[^,]+$", "", ATOMIC);
        assertRuns("[^,]+$", "m", RETRIED);
        assertRuns("\\w+$", "m", ATOMIC);
        // The Kelvin sign is a k, so the class and what follows can meet outside Latin-1.
        assertRuns("[\\u2000-\\u3000]+k", "iu", RETRIED);
        assertRuns("[\\u2000-\\u3000]+[\\u3001-\\u4000]", "", ATOMIC);
        assertRuns("[\\u2000-\\u3000]+[^\\u2000-\\u2fff]", "", RETRIED);
    }

    @Test
    public void testSequencePrograms() {
        for (String pattern : new String[]{"", "a+a", "^(ab){2}$", "(a*)(b+)", "(\\d{4})-(\\d{2})", "a?b*", "[^,]+,",
                "a{9999}a"}) {
            RegExpProgram program = decode(pattern, "");
            assertThat(program.sequence()).as(pattern).isTrue();
            assertThat(program.stateSize()).as(pattern).isEqualTo(program.captureCount() * 2);
        }
        for (String pattern : new String[]{"a+a+a", "a|b", "(a)?", "(a){0}(b){2}", "(?=a)a", "(a)\\1", "(?:ab)*",
                "a+?"}) {
            assertThat(decode(pattern, "").sequence()).as(pattern).isFalse();
        }
        assertThat(decode("^a+$", "m").sequence()).isFalse();
        assertThat(decode(".+", "u").sequence()).isFalse();
        assertThat(decode(".+", "v").sequence()).isFalse();
    }
}
