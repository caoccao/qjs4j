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

import java.util.Arrays;

/**
 * The collation elements of a text, which are read as far as a comparison needs them and kept for the weaker levels.
 */
final class CollationElements {
    private static final int[] DIGITS = digits();
    /** The end of the elements, whose weights are lower than all others. */
    static final long END = 1L << 32 | 1L << 16 | 1;
    /** The first character that may be a mark. */
    static final int FIRST_MARK = 0x300;
    /** Texts up to this length leave their arrays for the next text. */
    private static final int KEPT = 1024;
    /**
     * The number of marks after a character that can be a part of the same text. No writing has more than 30, and a
     * longer look at each of many marks in a row would take too long.
     */
    private static final int MAXIMUM_MARKS = 64;
    private static final int[] NONE = {};
    /** The number of digits that count as one number. */
    private static final int NUMBER_LENGTH = 254;
    private int[] codePoints = NONE;
    private int count;
    private boolean decomposed;
    private long[] elements = new long[32];
    private boolean finished;
    private int index;
    private int length;
    private final boolean numeric;
    private int position;
    private final CollationTable table;
    private String text;

    /**
     * Create the reader for the texts of a comparison.
     *
     * @param table
     *            the collation elements of the characters
     * @param numeric
     *            whether digits in a row count as a number
     */
    CollationElements(CollationTable table, boolean numeric) {
        this.table = table;
        this.numeric = numeric;
    }

    private void append(long element) {
        if (count == elements.length) {
            elements = Arrays.copyOf(elements, count * 2);
        }
        elements[count++] = element;
    }

    private void append(long[] added) {
        for (long element : added) {
            append(element);
        }
    }

    private void appendNumber(int value) {
        append((long) (CollationData.NUMERIC_PRIMARY + value + 1) << 32 | CollationTable.COMMON);
    }

    /**
     * Append the number in a range of the code points. One with up to four digits is one collation element. A longer
     * one begins with the number of its digits. Zeros before the first other digit do not count.
     */
    private void appendNumber(int start, int limit) {
        while (start < limit) {
            while (start < limit - 1 && digit(codePoints[start]) == 0) {
                start++;
            }
            int end = Math.min(limit, start + NUMBER_LENGTH);
            if (end - start > 4) {
                appendNumber(10000 + end - start);
            }
            while (start < end) {
                int value = 0;
                for (int group = start + (end - start - 1) % 4 + 1; start < group; start++) {
                    value = value * 10 + digit(codePoints[start]);
                }
                appendNumber(value);
            }
        }
    }

    /**
     * Take the weights from a collation element that was read before.
     *
     * @param number
     *            the number of the element
     */
    void clear(int number) {
        elements[number] = 0;
    }

    /**
     * Get a collation element.
     *
     * @param number
     *            the number of the element, at most one more than that of any element read before
     * @return the element, or {@link #END}
     */
    long get(int number) {
        while (number >= count) {
            if (finished) {
                return END;
            }
            read();
        }
        return elements[number];
    }

    /** Whether there is a code point at an index. All marks that belong to it follow it in canonical order then. */
    private boolean isAvailable(int wanted) {
        while (wanted >= length) {
            if (index == text.length()) {
                return false;
            }
            int start = length;
            int[] parts;
            do {
                int codePoint = text.codePointAt(index);
                index += Character.charCount(codePoint);
                parts = CanonicalOrder.decompose(codePoint);
                int size = Math.max(parts.length, 1);
                if (length + size > codePoints.length) {
                    codePoints = Arrays.copyOf(codePoints, Math.max(32, codePoints.length * 2));
                }
                if (parts.length == 0) {
                    codePoints[length] = codePoint;
                } else {
                    System.arraycopy(parts, 0, codePoints, length, parts.length);
                }
                length += size;
            } while (index < text.length() && isMark(text.codePointAt(index)));
            while (start < length) {
                int end = start + 1;
                while (end < length && CanonicalOrder.combiningClass(codePoints[end]) != 0) {
                    end++;
                }
                if (end > start + 1) {
                    boolean mark = CanonicalOrder.combiningClass(codePoints[start]) != 0;
                    CanonicalOrder.sortMarks(codePoints, mark ? start : start + 1, end);
                }
                start = end;
            }
        }
        return true;
    }

    /** Read at least one more character, or find that there is none. */
    private void read() {
        if (!decomposed && !readLatin()) {
            // A character may depend on the one before it.
            decomposed = true;
            length = 0;
            if (index > 0) {
                index--;
                isAvailable(0);
            }
            position = length;
        }
        if (decomposed) {
            if (isAvailable(position)) {
                readDecomposed();
            } else {
                finished = true;
            }
        }
    }

    private void readDecomposed() {
        int codePoint = codePoints[position++];
        if (numeric && digit(codePoint) >= 0) {
            int start = position - 1;
            while (isAvailable(position) && digit(codePoints[position]) >= 0) {
                position++;
            }
            appendNumber(start, position);
            return;
        }
        long entry = table.get(codePoint);
        if (!CollationTable.isSpecial(entry)) {
            append(entry);
            return;
        }
        CollationContext context = table.context(entry);
        if (context == null) {
            append(CollationTable.implicit(codePoint));
            return;
        }
        // The longest text that has weights of its own, with the longest text before it that matters.
        CollationContext found = context.after(codePoints, position - 1);
        context = found;
        for (int end = position; isAvailable(end) && (context = context.next(codePoints[end])) != null;) {
            end++;
            if (context.elements != null) {
                found = context;
                position = end;
            }
        }
        // Marks can be part of that text even if others are between them, unless one of the same class blocks them.
        int blocked = 0;
        for (int end = position; end < position + MAXIMUM_MARKS && isAvailable(end); end++) {
            int combiningClass = CanonicalOrder.combiningClass(codePoints[end]);
            if (combiningClass == 0) {
                break;
            }
            context = blocked != 0 && blocked < combiningClass ? found.next(codePoints[end]) : null;
            if (context == null || context.elements == null) {
                blocked = combiningClass;
            } else {
                found = context;
                length--;
                System.arraycopy(codePoints, end + 1, codePoints, end, length - end);
                end--;
            }
        }
        append(found.elements);
    }

    /**
     * Read a character that does not need a closer look. Most texts have no others.
     *
     * @return false if there is such a character
     */
    private boolean readLatin() {
        int end = text.length();
        if (index == end) {
            finished = true;
            return true;
        }
        char character = text.charAt(index);
        int next = index + 1 == end ? 0 : text.charAt(index + 1);
        if (character >= CollationTable.LATIN || next >= FIRST_MARK) {
            return false;
        }
        if (numeric && digit(character) >= 0) {
            int start = index;
            while (index < end && text.charAt(index) < 0x80 && digit(text.charAt(index)) >= 0) {
                index++;
            }
            if (index < end && text.charAt(index) >= FIRST_MARK) {
                index = start;
                return false;
            }
            int digits = index - start;
            if (digits > codePoints.length) {
                codePoints = new int[Math.max(32, digits)];
            }
            for (int offset = 0; offset < digits; offset++) {
                codePoints[offset] = text.charAt(start + offset);
            }
            appendNumber(0, digits);
            return true;
        }
        long first = table.latin[character * 2];
        if (first == CollationTable.COMPLEX) {
            return false;
        }
        index++;
        append(first);
        long second = table.latin[character * 2 + 1];
        if (second != 0) {
            append(second);
        }
        return true;
    }

    /**
     * Begin with a text.
     *
     * @param text
     *            the text
     * @param start
     *            the index of the first character to read
     */
    void reset(String text, int start) {
        this.text = text;
        index = start;
        count = 0;
        finished = false;
        decomposed = false;
        if (elements.length > KEPT) {
            elements = new long[32];
        }
        if (codePoints.length > KEPT) {
            codePoints = NONE;
        }
    }

    private static int digit(int codePoint) {
        if (codePoint < 0x80) {
            return codePoint >= '0' && codePoint <= '9' ? codePoint - '0' : -1;
        }
        int found = Arrays.binarySearch(DIGITS, codePoint);
        int zero = found >= 0 ? codePoint : DIGITS[Math.max(-found - 2, 0)];
        return codePoint >= zero && codePoint < zero + 10 ? codePoint - zero : -1;
    }

    private static int[] digits() {
        int[] digits = CollationData.NUMBERS.clone();
        Arrays.sort(digits);
        return digits;
    }

    private static boolean isMark(int codePoint) {
        if (codePoint < FIRST_MARK) {
            return false;
        }
        int[] parts = CanonicalOrder.decompose(codePoint);
        return CanonicalOrder.combiningClass(parts.length == 0 ? codePoint : parts[0]) != 0;
    }
}
