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
 * The {@link RegExpOpcode#getCode() codes} of the RegExp opcodes {@link RegExpMatcher} executes, as compile-time
 * constants its {@code switch} on an instruction byte can use: decoding each byte to the enum and switching on that
 * goes through an array lookup and javac's ordinal map on every instruction. Each equals the code of the
 * {@link RegExpOpcode} constant of the same name.
 */
final class RegExpOpcodeCodes {
    static final int ANY = 6;
    static final int BACK_REFERENCE = 32;
    static final int BACK_REFERENCE_I = 33;
    static final int BACKWARD_BACK_REFERENCE = 34;
    static final int BACKWARD_BACK_REFERENCE_I = 35;
    static final int CHAR = 1;
    static final int CHAR_I = 2;
    static final int CHAR32 = 3;
    static final int CHAR32_I = 4;
    static final int CHECK_ADVANCE = 43;
    static final int DOT = 5;
    static final int GOTO = 13;
    static final int LINE_END = 11;
    static final int LINE_END_M = 12;
    static final int LINE_START = 9;
    static final int LINE_START_M = 10;
    static final int LOOKAHEAD = 40;
    static final int LOOKAHEAD_MATCH = 17;
    static final int LOOKBEHIND = 47;
    static final int LOOKBEHIND_MATCH = 45;
    static final int LOOP = 22;
    static final int MATCH = 16;
    static final int NEGATIVE_LOOKAHEAD = 41;
    static final int NEGATIVE_LOOKAHEAD_MATCH = 18;
    static final int NEGATIVE_LOOKBEHIND = 48;
    static final int NEGATIVE_LOOKBEHIND_MATCH = 46;
    static final int NOT_RANGE = 64;
    static final int NOT_RANGE_I = 65;
    static final int NOT_SPACE = 8;
    static final int NOT_WORD_BOUNDARY = 30;
    static final int NOT_WORD_BOUNDARY_I = 31;
    static final int PREV = 44;
    static final int RANGE = 36;
    static final int RANGE_I = 37;
    static final int SAVE_END = 20;
    static final int SAVE_RESET = 21;
    static final int SAVE_START = 19;
    static final int SET_CHAR_POS = 42;
    static final int SET_I32 = 27;
    static final int SPACE = 7;
    static final int SPLIT_GOTO_FIRST = 14;
    static final int SPLIT_NEXT_FIRST = 15;
    static final int WORD_BOUNDARY = 28;
    static final int WORD_BOUNDARY_I = 29;

    private RegExpOpcodeCodes() {
    }
}
