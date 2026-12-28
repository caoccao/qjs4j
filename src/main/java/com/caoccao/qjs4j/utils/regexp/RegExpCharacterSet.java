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

import com.caoccao.qjs4j.utils.unicode.CharacterProperties;
import com.caoccao.qjs4j.utils.unicode.UnicodeRangeBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The characters that one instruction of a {@link RegExpProgram} accepts. A character is a code point in Unicode mode
 * and a UTF-16 code unit otherwise.
 * <p>
 * Membership below U+0100 is a bit test, whatever the class. Above it, a binary search finds the range. A class that
 * ignores case then also looks for the other characters that are equal to the given one when case is ignored.
 */
final class RegExpCharacterSet {
    static final RegExpCharacterSet ANY;
    static final int ASCII_SIZE = 128;
    static final RegExpCharacterSet DOT;
    private static final int LATIN1_SIZE = 256;
    static final RegExpCharacterSet LINE_TERMINATORS;
    /** The bits of the ASCII letters in the second word of {@link #latin1}. */
    private static final long LOWER_CASE = 0x07FF_FFFE_0000_0000L;
    /** The most ranges that {@link #intersects} compares before it assumes that two sets overlap. */
    private static final int MAX_COMPARED_RANGES = 128;
    static final RegExpCharacterSet NOT_SPACE;
    static final RegExpCharacterSet SPACE;
    private static final long UPPER_CASE = LOWER_CASE >>> 32;

    static {
        ANY = sorted(new int[]{0, RegExpCompiler.MAX_UNICODE_CODE_POINT}, false);
        int[] lineTerminators = {'\n', '\n', '\r', '\r', 0x2028, 0x2029};
        DOT = sorted(lineTerminators, true);
        LINE_TERMINATORS = sorted(lineTerminators, false);
        NOT_SPACE = sorted(RegExpCharacterClass.JS_WHITESPACE_RANGES, true);
        SPACE = sorted(RegExpCharacterClass.JS_WHITESPACE_RANGES, false);
    }

    private final boolean ignoreCase;
    private final long[] latin1;
    private final boolean negated;
    /** Sorted and disjoint inclusive pairs, before negation and without the case variants of their characters. */
    private final int[] ranges;
    private final boolean unicode;
    /** Whether the set can have a character from U+0100 on, before negation. */
    private final boolean wide;

    private RegExpCharacterSet(int[] ranges, boolean negated, boolean ignoreCase, boolean unicode) {
        this.ranges = ranges;
        this.negated = negated;
        this.ignoreCase = ignoreCase;
        this.unicode = unicode;
        this.latin1 = new long[LATIN1_SIZE / Long.SIZE];
        for (int i = 0; i < ranges.length && ranges[i] < LATIN1_SIZE; i += 2) {
            addLatin1(ranges[i], Math.min(ranges[i + 1], LATIN1_SIZE - 1));
        }
        int maximum = ranges.length == 0 ? -1 : ranges[ranges.length - 1];
        if (ignoreCase) {
            // The two cases of an ASCII letter are 32 bits apart in the same word.
            latin1[1] |= (latin1[1] & UPPER_CASE) << 32 | (latin1[1] & LOWER_CASE) >>> 32;
            if (maximum >= ASCII_SIZE) {
                addLatin1Variants();
            }
        }
        // Only in Unicode mode does a character outside ASCII equal one inside it.
        this.wide = maximum >= (ignoreCase ? unicode ? 0 : ASCII_SIZE : LATIN1_SIZE);
        if (negated) {
            for (int i = 0; i < latin1.length; i++) {
                latin1[i] = ~latin1[i];
            }
        }
    }

    private void addLatin1(int start, int end) {
        for (int word = start >>> 6; word <= end >>> 6; word++) {
            // A shift distance counts modulo 64.
            long from = word == start >>> 6 ? -1L << start : -1L;
            long to = word == end >>> 6 ? -1L >>> 63 - end : -1L;
            latin1[word] |= from & to;
        }
    }

    /** Add the characters below U+0100 that equal a character in the ranges when case is ignored. */
    private void addLatin1Variants() {
        long size = 0;
        for (int i = 0; i < ranges.length; i += 2) {
            size += ranges[i + 1] - ranges[i] + 1;
        }
        if (size > LATIN1_SIZE) {
            for (int character = 0; character < LATIN1_SIZE; character++) {
                if (containsVariant(character)) {
                    addLatin1(character, character);
                }
            }
            return;
        }
        // Most classes and all literals are small. Their own characters are then fewer to look up.
        for (int i = 0; i < ranges.length; i += 2) {
            for (int character = ranges[i]; character <= ranges[i + 1]; character++) {
                for (int variant : CaseVariants.of(character, unicode)) {
                    if (variant < LATIN1_SIZE) {
                        addLatin1(variant, variant);
                    }
                }
            }
        }
    }

    /** The members among the ASCII characters, a bit for each one: in the first word up to U+003F, then the others. */
    long ascii(int word) {
        return latin1[word];
    }

    boolean contains(int character) {
        return character < LATIN1_SIZE ? (latin1[character >>> 6] >>> character & 1) != 0 : containsWide(character);
    }

    /** Whether the characters from U+0080 on are either all in the set or all outside it. */
    boolean containsNonAsciiAlike() {
        long rest = negated ? -1 : 0;
        return this == ANY || !wide && latin1[2] == rest && latin1[3] == rest;
    }

    private boolean containsSorted(int character) {
        int low = 0;
        int high = ranges.length / 2 - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (character < ranges[middle * 2]) {
                high = middle - 1;
            } else if (character > ranges[middle * 2 + 1]) {
                low = middle + 1;
            } else {
                return true;
            }
        }
        return false;
    }

    private boolean containsVariant(int character) {
        for (int variant : CaseVariants.of(character, unicode)) {
            if (containsSorted(variant)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsWide(int character) {
        return (wide && (containsSorted(character) || ignoreCase && containsVariant(character))) != negated;
    }

    /** Whether some character is in both sets. True is also the answer when finding out would take too long. */
    boolean intersects(RegExpCharacterSet other) {
        for (int i = 0; i < latin1.length; i++) {
            if ((latin1[i] & other.latin1[i]) != 0) {
                return true;
            }
        }
        if (!(wide || negated) || !(other.wide || other.negated)) {
            return false;
        }
        if (ignoreCase || other.ignoreCase || (ranges.length + other.ranges.length) / 2 > MAX_COMPARED_RANGES) {
            return true;
        }
        // If the sets overlap, the first character of an overlap starts a range of one of them.
        return contains(LATIN1_SIZE) && other.contains(LATIN1_SIZE) || meetsAtBoundary(other)
                || other.meetsAtBoundary(this);
    }

    /** Whether every character is in the set. */
    boolean isAny() {
        return this == ANY || negated && ranges.length == 0;
    }

    private boolean meetsAtBoundary(RegExpCharacterSet other) {
        for (int i = 0; i < ranges.length; i += 2) {
            int first = negated ? ranges[i + 1] + 1 : ranges[i];
            if (first > LATIN1_SIZE && contains(first) && other.contains(first)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The canonical character for a comparison that ignores case (ES2024 22.2.2.7.3): simple case folding in Unicode
     * mode. Otherwise it is the upper case, unless that would turn a character outside ASCII into one inside it.
     */
    static int canonicalize(int character, boolean unicode) {
        if (unicode) {
            return CharacterProperties.caseFold(character);
        }
        int upper = Character.toUpperCase(character);
        return character >= ASCII_SIZE && upper < ASCII_SIZE ? character : upper;
    }

    /** The other characters that equal a character when case is ignored. The caller must not change the array. */
    static int[] caseVariants(int character, boolean unicode) {
        return CaseVariants.of(character, unicode);
    }

    /**
     * The characters equal to one inside the ranges, or with {@code negated} to none, when case is ignored.
     *
     * @param pairs
     *            inclusive ranges in any order
     * @param negated
     *            whether the class is negated
     * @param unicode
     *            whether the pattern has the {@code u} or {@code v} flag
     */
    static RegExpCharacterSet folded(int[] pairs, boolean negated, boolean unicode) {
        return new RegExpCharacterSet(UnicodeRangeBuilder.normalize(pairs), negated, true, unicode);
    }

    /** Whether an ASCII character is in a set with these bits, which has no other characters. */
    static boolean isAscii(int character, long low, long high) {
        return character < ASCII_SIZE && ((character < Long.SIZE ? low : high) >>> character & 1) != 0;
    }

    /** The given characters, which must be in ascending order. */
    static RegExpCharacterSet of(int... characters) {
        int[] pairs = new int[characters.length * 2];
        for (int i = 0; i < characters.length; i++) {
            pairs[i * 2] = characters[i];
            pairs[i * 2 + 1] = characters[i];
        }
        return sorted(pairs, false);
    }

    /** The characters inside, or with {@code negated} outside, sorted and disjoint inclusive ranges. */
    static RegExpCharacterSet sorted(int[] ranges, boolean negated) {
        return new RegExpCharacterSet(ranges, negated, false, false);
    }

    /** A set with every character of the given sets. It may have others from U+0100 on. */
    static RegExpCharacterSet union(Iterable<RegExpCharacterSet> sets) {
        boolean wide = false;
        for (RegExpCharacterSet set : sets) {
            wide |= set.wide || set.negated;
        }
        int[] ranges = wide ? new int[]{LATIN1_SIZE, RegExpCompiler.MAX_UNICODE_CODE_POINT} : new int[0];
        RegExpCharacterSet union = sorted(ranges, false);
        for (RegExpCharacterSet set : sets) {
            for (int i = 0; i < union.latin1.length; i++) {
                union.latin1[i] |= set.latin1[i];
            }
        }
        return union;
    }

    /**
     * The code points in the ranges and all their case variants. In the {@code v} mode a class that ignores case has to
     * add these to a set before it takes the complement or combines it with another.
     */
    static int[] withCaseVariants(int[] ranges) {
        RegExpCharacterSet set = folded(ranges, false, true);
        UnicodeRangeBuilder result = new UnicodeRangeBuilder();
        result.addAll(ranges);
        for (int character : CaseVariants.CodePoints.VARIANTS.keySet()) {
            if (set.contains(character)) {
                result.add(character, character);
            }
        }
        return UnicodeRangeBuilder.normalize(result.toArray());
    }

    /**
     * For each character, the others with the same canonical character. Making the tables takes a few milliseconds, so
     * it waits until a pattern ignores the case of a character outside ASCII.
     */
    private static final class CaseVariants {
        /** No character after this one has case variants. */
        private static final int LAST_CASED_PLANE_END = 0x1FFFF;
        private static final int[] NONE = {};

        private static Map<Integer, int[]> collect(boolean unicode) {
            Map<Integer, List<Integer>> classes = new HashMap<>();
            int last = unicode ? LAST_CASED_PLANE_END : Character.MAX_VALUE;
            for (int character = 0; character <= last; character++) {
                int canonical = canonicalize(character, unicode);
                if (canonical != character) {
                    classes.computeIfAbsent(canonical, key -> new ArrayList<>(List.of(key))).add(character);
                }
            }
            Map<Integer, int[]> variants = new HashMap<>();
            for (List<Integer> members : classes.values()) {
                for (int member : members) {
                    variants.put(member, members.stream().mapToInt(character -> character)
                            .filter(character -> character != member).toArray());
                }
            }
            return variants;
        }

        static int[] of(int character, boolean unicode) {
            // Only the Kelvin sign and the long s equal an ASCII character, and only in Unicode mode.
            if (character < ASCII_SIZE && !(unicode && "KkSs".indexOf(character) >= 0)) {
                return Character.isLetter(character) ? new int[]{character ^ 0x20} : NONE;
            }
            return (unicode ? CodePoints.VARIANTS : CodeUnits.VARIANTS).getOrDefault(character, NONE);
        }

        private static final class CodePoints {
            static final Map<Integer, int[]> VARIANTS = collect(true);
        }

        private static final class CodeUnits {
            static final Map<Integer, int[]> VARIANTS = collect(false);
        }
    }
}
