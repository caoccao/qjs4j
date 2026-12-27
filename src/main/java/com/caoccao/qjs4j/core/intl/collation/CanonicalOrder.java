/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl.collation;

import com.caoccao.qjs4j.core.intl.NumberReader;

import java.util.HashMap;
import java.util.Map;

/**
 * Canonical decomposition with the version of Unicode that the collation weights are for, which is newer than that of
 * most Java versions.
 */
final class CanonicalOrder {
    private static final int BLOCK = 256;
    private static final byte[][] CLASSES = new byte[0x110000 / BLOCK][];
    private static final Map<Integer, int[]> DECOMPOSITIONS = new HashMap<>();
    private static final int[] NONE = {};
    private static final int SYLLABLE_COUNT = 11172;
    private static final int SYLLABLES = 0xAC00;

    static {
        NumberReader reader = new NumberReader(CollationData.CANONICAL, 0);
        int codePoint = reader.next();
        for (int count = reader.next(); count > 0; count = reader.next()) {
            byte combining = (byte) reader.next();
            for (int end = codePoint + count; codePoint < end; codePoint++) {
                if (CLASSES[codePoint / BLOCK] == null) {
                    CLASSES[codePoint / BLOCK] = new byte[BLOCK];
                }
                CLASSES[codePoint / BLOCK][codePoint % BLOCK] = combining;
            }
            codePoint += reader.next();
        }
        codePoint = reader.next();
        for (int length = reader.next(); length > 0; length = reader.next()) {
            int[] parts = new int[length];
            for (int index = 0; index < length; index++) {
                parts[index] = codePoint + (int) reader.signed();
            }
            DECOMPOSITIONS.put(codePoint, parts);
            codePoint += reader.next();
        }
    }

    private CanonicalOrder() {
    }

    /**
     * The canonical combining class of a character.
     *
     * @param codePoint
     *            the code point
     * @return the class, which is 0 for a character that begins a sequence
     */
    static int combiningClass(int codePoint) {
        byte[] classes = CLASSES[codePoint / BLOCK];
        return classes == null ? 0 : classes[codePoint % BLOCK] & 0xFF;
    }

    /**
     * The full canonical decomposition of a character.
     *
     * @param codePoint
     *            the code point
     * @return the code points, none if the character stays as it is
     */
    static int[] decompose(int codePoint) {
        if (codePoint >= SYLLABLES && codePoint < SYLLABLES + SYLLABLE_COUNT) {
            int syllable = codePoint - SYLLABLES;
            int leading = 0x1100 + syllable / 588;
            int vowel = 0x1161 + syllable % 588 / 28;
            int trailing = syllable % 28;
            return trailing == 0 ? new int[]{leading, vowel} : new int[]{leading, vowel, 0x11A7 + trailing};
        }
        return codePoint < 0xC0 ? NONE : DECOMPOSITIONS.getOrDefault(codePoint, NONE);
    }

    /**
     * Put the marks after a character into canonical order.
     *
     * @param codePoints
     *            the code points
     * @param start
     *            the index of the first mark
     * @param end
     *            the index after the last mark
     */
    static void sortMarks(int[] codePoints, int start, int end) {
        int[] starts = null;
        for (int index = start + 1; index < end; index++) {
            if (combiningClass(codePoints[index]) < combiningClass(codePoints[index - 1])) {
                starts = new int[257];
                break;
            }
        }
        if (starts == null) {
            return;
        }
        for (int index = start; index < end; index++) {
            starts[combiningClass(codePoints[index]) + 1]++;
        }
        for (int index = 1; index < starts.length; index++) {
            starts[index] += starts[index - 1];
        }
        int[] marks = new int[end - start];
        for (int index = start; index < end; index++) {
            marks[starts[combiningClass(codePoints[index])]++] = codePoints[index];
        }
        System.arraycopy(marks, 0, codePoints, start, marks.length);
    }
}
