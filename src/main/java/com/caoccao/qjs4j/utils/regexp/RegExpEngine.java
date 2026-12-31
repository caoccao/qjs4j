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

import com.caoccao.qjs4j.core.JSRuntimeOptions;

/**
 * Regular expression bytecode executor. Implements ES2020 regex semantics using a stack-based interpreter. Based on
 * QuickJS libregexp.c execution engine. A pattern that has done enough work gets JVM bytecode of its own.
 */
public final class RegExpEngine {
    /**
     * Characters scanned, backtracking steps and start positions between two interrupt polls.
     */
    static final int INTERRUPT_POLL_INTERVAL = 4096;
    /** The work of a match besides the characters that it reads. */
    private static final int MATCH_WORK = 16;
    /** The most characters that the search for a literal compares without a poll, which takes a few milliseconds. */
    private static final int MAX_LITERAL_WORK = 1 << 24;
    private final long backtrackLimit;
    private final RegExpBytecode bytecode;
    /** The work after which the program gets generated code. */
    private final long compilationThreshold;
    /** The generated code of the program, or null as long as the pattern has not done enough work. */
    private CompiledRegExpProgram compiled;
    /** The characters that the pattern stands for if it has nothing else, or null. */
    private final String literal;
    /** The decoded bytecode, or null until the first match. */
    private RegExpProgram program;
    /** The work without generated code, or a negative number once the program has asked for that. */
    private long work;

    public RegExpEngine(RegExpBytecode bytecode) {
        this(bytecode, JSRuntimeOptions.DEFAULT_REGEXP_BACKTRACK_LIMIT);
    }

    /**
     * Create an engine with an explicit backtracking budget.
     *
     * @param bytecode
     *            the compiled pattern
     * @param backtrackLimit
     *            the maximum number of backtracking steps for one match attempt; 0 or negative means unbounded
     */
    public RegExpEngine(RegExpBytecode bytecode, long backtrackLimit) {
        this(bytecode, backtrackLimit, JSRuntimeOptions.DEFAULT_LOOP_COMPILATION_THRESHOLD);
    }

    /**
     * Create an engine that decides when the pattern gets JVM bytecode of its own.
     *
     * @param bytecode
     *            the compiled pattern
     * @param backtrackLimit
     *            the maximum number of backtracking steps for one match attempt; 0 or negative means unbounded
     * @param compilationThreshold
     *            the work after which it does, about the number of characters read; negative means never
     */
    public RegExpEngine(RegExpBytecode bytecode, long backtrackLimit, long compilationThreshold) {
        this.bytecode = bytecode;
        this.backtrackLimit = Math.max(0L, backtrackLimit);
        this.compilationThreshold = compilationThreshold < 0 ? Long.MAX_VALUE : compilationThreshold;
        literal = bytecode.findLiteral();
    }

    /** Generate the code of the program. Return false when the program has to do without it. */
    private boolean compile(RegExpProgram decoded) {
        // Do not try again if the program is not suitable.
        work = Long.MIN_VALUE;
        try {
            compiled = CompiledRegExpProgram.of(decoded, compilationThreshold == 0);
        } catch (StackOverflowError | OutOfMemoryError e) {
            // The script can be near the end of its stack. A later match can have more room.
            work = 0;
        }
        return compiled != null;
    }

    /**
     * Execute the regex against the input string starting at the given index.
     *
     * @param input
     *            The string to match against
     * @param startIndex
     *            The index to start matching from
     * @return The match result, or null if no match
     */
    public MatchResult exec(String input, int startIndex) {
        return exec(input, startIndex, null);
    }

    /**
     * Execute the regex as {@link #match} does and copy the matched strings.
     *
     * @param input
     *            The string to match against
     * @param startIndex
     *            The index to start matching from
     * @param interruptProbe
     *            see {@link #match}
     * @return The match result, or null if no match
     */
    public MatchResult exec(String input, int startIndex, Runnable interruptProbe) {
        int[] offsets = match(input, startIndex, interruptProbe);
        if (offsets == null) {
            return null;
        }
        String[] captures = new String[offsets.length / 2];
        int[][] indices = new int[captures.length][];
        for (int i = 0; i < captures.length; i++) {
            int start = offsets[i * 2];
            int end = offsets[i * 2 + 1];
            indices[i] = new int[]{start, end};
            captures[i] = start < 0 ? null : input.substring(start, end);
        }
        boolean unicode = bytecode.isUnicode() || bytecode.hasUnicodeSets();
        return new MatchResult(true, unicode ? input.codePointCount(0, offsets[0]) : offsets[0],
                unicode ? input.codePointCount(0, offsets[1]) : offsets[1], captures, indices);
    }

    /**
     * Find the first match without copying any part of the input.
     *
     * @param input
     *            The string to match against
     * @param startIndex
     *            The index to start matching from
     * @param interruptProbe
     *            called after about every {@value #INTERRUPT_POLL_INTERVAL} characters and backtracking steps; it
     *            throws to stop the match, or null not to poll
     * @return the start and the end of the match and then of each capture group, as UTF-16 offsets, with -1 twice for a
     *         group that took no part; null if there is no match
     */
    public int[] match(String input, int startIndex, Runnable interruptProbe) {
        if (input == null || startIndex < 0 || startIndex > input.length()) {
            return null;
        }
        // Nothing can interrupt the search of the JVM, which compares the whole literal at each position at worst.
        if (literal != null && (long) (input.length() - startIndex) * literal.length() <= MAX_LITERAL_WORK) {
            return matchLiteral(input, startIndex, interruptProbe);
        }
        CompiledRegExpProgram code = compiled;
        if (code != null && code.isReady(input.length() - startIndex)) {
            return code.find(input, startIndex, backtrackLimit, interruptProbe);
        }
        RegExpProgram decoded = program;
        if (decoded == null) {
            decoded = RegExpProgramDecoder.decode(bytecode);
            program = decoded;
        }
        if (work >= compilationThreshold && compile(decoded)) {
            return compiled.find(input, startIndex, backtrackLimit, interruptProbe);
        }
        int[] offsets = RegExpMatcher.find(decoded, input, startIndex, backtrackLimit, interruptProbe);
        work += MATCH_WORK + (offsets != null
                ? offsets[1] - startIndex
                : decoded.sticky() || decoded.anchored() ? 0 : input.length() - startIndex);
        return offsets;
    }

    /** Find a pattern without any operators, as V8 does. The JVM searches many characters at a time. */
    private int[] matchLiteral(String input, int startIndex, Runnable interruptProbe) {
        int start = input.indexOf(literal, startIndex);
        if (interruptProbe != null && (start < 0 ? input.length() : start) - startIndex >= INTERRUPT_POLL_INTERVAL) {
            interruptProbe.run();
        }
        return start < 0 ? null : new int[]{start, start + literal.length()};
    }

    /**
     * Test if the regex matches the input.
     */
    public boolean test(String input) {
        return match(input, 0, null) != null;
    }

    /**
     * Result of a regex match operation.
     *
     * @param matched
     *            Whether the pattern matched
     * @param startIndex
     *            Starting position of the match (in code points)
     * @param endIndex
     *            Ending position of the match (in code points)
     * @param captures
     *            Array of captured groups (including group 0 - the full match)
     * @param indices
     *            Array of [start, end] indices for each capture group
     */
    public record MatchResult(boolean matched, int startIndex, int endIndex, String[] captures, int[][] indices) {
        /**
         * Get a specific capture group.
         */
        public String getCapture(int index) {
            return matched && captures != null && index >= 0 && index < captures.length ? captures[index] : null;
        }

        /**
         * Get the full matched string.
         */
        public String getMatch() {
            return matched && captures != null && captures.length > 0 ? captures[0] : null;
        }
    }
}
