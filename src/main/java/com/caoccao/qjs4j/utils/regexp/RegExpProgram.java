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

/**
 * A pattern decoded for {@link RegExpMatcher}. {@link RegExpProgramDecoder} makes it from the bytecode when the pattern
 * first runs, so a pattern that never runs costs nothing more.
 * <p>
 * An instruction is its operation followed by its operands, one int each. A jump operand is an index into {@code code},
 * a set operand an index into {@code sets}. The state that a match can undo is one array of slots: the start and the
 * end of every capture, then the registers.
 *
 * @param code
 *            the instructions
 * @param sets
 *            the characters that {@link #SET} and {@link #RUN} accept
 * @param captureCount
 *            the number of captures, counting the whole match
 * @param stateSize
 *            the number of slots
 * @param groupNames
 *            the name of each capture, or null when the pattern names none
 * @param unicode
 *            whether the pattern matches code points
 * @param sticky
 *            whether a match has to start where the search does
 * @param anchored
 *            whether a match has to start at the beginning of the subject
 * @param sequence
 *            whether a sequence of character matches and saves writes every offset and has at most one retry point
 * @param first
 *            the characters a match can start with, unless it starts at the end of the subject; null when unknown
 * @param leadingRun
 *            the characters of the run that starts the pattern, when a failure to match at one position of such a run
 *            means a failure at the rest of it; otherwise null
 */
record RegExpProgram(int[] code, RegExpCharacterSet[] sets, int captureCount, int stateSize, String[] groupNames,
        boolean unicode, boolean sticky, boolean anchored, boolean sequence, RegExpCharacterSet first,
        RegExpCharacterSet leadingRun) {
    /** Match the text of a capture again. Operands: group, ignore case, backward. */
    static final int BACK_REFERENCE = 0;
    /** Match one given character. Operand: the character. */
    static final int CHAR = 1;
    /** Fail unless the position differs from the one in a slot. Operand: slot. */
    static final int CHECK_ADVANCE = 2;
    /** Forget captures. Operands: first slot, slot after the last. */
    static final int CLEAR = 3;
    /** Match either of two characters. Operands: the characters. */
    static final int EITHER = 4;
    static final int FAIL = 5;
    /** Operand: target. */
    static final int GOTO = 6;
    static final int LINE_END = 7;
    static final int LINE_END_MULTILINE = 8;
    static final int LINE_START = 9;
    static final int LINE_START_MULTILINE = 10;
    /** Match the body that follows without consuming it. Operands: negative, the instruction after the body. */
    static final int LOOKAROUND = 11;
    /** Count a slot down and jump unless it reaches zero. Operands: slot, target. */
    static final int LOOP = 12;
    /** The end of the pattern or of a lookaround's body. */
    static final int MATCH = 13;
    /** Match a supplementary character in a subject of UTF-16 code units. Operands: high surrogate, low surrogate. */
    static final int PAIR = 14;
    static final int PREVIOUS = 15;
    /**
     * Match as many characters of a set as possible, then give them back one at a time. Operands: set, minimum,
     * maximum, and whether giving any back is futile.
     */
    static final int RUN = 16;
    /** Store the position. Operand: slot. */
    static final int SAVE = 17;
    /** Match one character of a set. Operand: set. */
    static final int SET = 18;
    /** Try one path, then the other. Operands: both targets. */
    static final int SPLIT = 19;
    /** Store a number. Operands: slot, number. */
    static final int STORE = 20;
    /** Operands: negated, ignore case. */
    static final int WORD_BOUNDARY = 21;

    private static final int[] LENGTHS = {4, 2, 2, 3, 3, 1, 2, 1, 1, 1, 1, 3, 3, 1, 3, 1, 5, 2, 2, 3, 3, 3};

    /** The number of ints an instruction takes, with its operation. */
    static int length(int operation) {
        return LENGTHS[operation];
    }
}
