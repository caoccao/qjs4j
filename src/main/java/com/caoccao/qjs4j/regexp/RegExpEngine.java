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

package com.caoccao.qjs4j.regexp;

import com.caoccao.qjs4j.core.JSRuntimeOptions;

/**
 * Regular expression bytecode executor. Implements ES2020 regex semantics using a stack-based interpreter. Based on
 * QuickJS libregexp.c execution engine.
 */
public final class RegExpEngine {
    /**
     * Characters scanned, backtracking steps and start positions between two interrupt polls.
     */
    static final int INTERRUPT_POLL_INTERVAL = 4096;
    private final long backtrackLimit;
    private final RegExpBytecode bytecode;
    /** The decoded bytecode, or null until the first match. */
    private RegExpProgram program;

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
        this.bytecode = bytecode;
        this.backtrackLimit = Math.max(0L, backtrackLimit);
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
        RegExpProgram decoded = program;
        if (decoded == null) {
            decoded = RegExpProgramDecoder.decode(bytecode);
            program = decoded;
        }
        return RegExpMatcher.find(decoded, input, startIndex, backtrackLimit, interruptProbe);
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
