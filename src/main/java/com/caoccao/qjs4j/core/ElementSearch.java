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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.utils.ByteArrayAccess;

/**
 * The searches for one value among the elements of an Array or a TypedArray.
 * <p>
 * Reading a plain element runs no script, so a search over plain elements is a loop over a Java array. What the
 * algorithm decides for each element (how it is stored, whether it is a hole, which types compare) is the same for all
 * of them once the wanted value is known. As V8's {@code ElementsAccessor::IndexOfValue} does, a search therefore looks
 * at the storage and at the wanted value once, picks the loop for that pair, and compares raw elements without boxing
 * them. Storage that cannot hold the wanted value is not read at all.
 * <p>
 * Each loop is a method of its own, so HotSpot compiles it with the types of that loop alone.
 */
public enum ElementSearch {
    /** Whether an element is the wanted value by SameValueZero; a hole counts as undefined. */
    INCLUDES("includes"),
    /** The first index of an element strictly equal to the wanted value; a hole equals nothing. */
    INDEX_OF("indexOf"),
    /** The last index of an element strictly equal to the wanted value; a hole equals nothing. */
    LAST_INDEX_OF("lastIndexOf");

    /** No element matches. */
    public static final int NOT_FOUND = -1;
    /** Reading an element may run script or consult a prototype, so the caller must run the generic algorithm. */
    public static final int UNSUPPORTED = -2;
    public final String methodName;
    public final String typedArrayMethodName;

    ElementSearch(String methodName) {
        this.methodName = methodName;
        this.typedArrayMethodName = "%TypedArray%.prototype." + methodName;
    }

    /**
     * Search packed elements of one, two, four or eight bytes, eight bytes at a time.
     * <p>
     * XOR with a repeated pattern turns every matching element of a word into zero, and a zero element is found with a
     * few word operations, whichever its width. V8 compares a vector of elements at a time in the same way.
     *
     * @param bytes
     *            the elements, little-endian
     * @param from
     *            the offset of the first element
     * @param to
     *            the offset after the last element
     * @param size
     *            the bytes in an element
     * @param bits
     *            the bits of the wanted element, zero-extended
     * @param mask
     *            the bits that are compared, zero-extended
     * @return the offset of the element found, or {@link #NOT_FOUND}
     */
    int find(byte[] bytes, int from, int to, int size, long bits, long mask) {
        if (size == Long.BYTES && this != LAST_INDEX_OF) {
            return indexOfWord(bytes, from, to, bits, mask);
        }
        // One in every element: multiplying by it repeats an element across the word.
        long ones = switch (size) {
            case Byte.BYTES -> 0x0101_0101_0101_0101L;
            case Short.BYTES -> 0x0001_0001_0001_0001L;
            case Integer.BYTES -> 0x0000_0001_0000_0001L;
            default -> 1;
        };
        long signs = ones << (size * Byte.SIZE - 1);
        int offset = this == LAST_INDEX_OF
                ? lastIndexOfElement(bytes, from, to, bits * ones, mask * ones, signs)
                : indexOfElement(bytes, from, to, bits * ones, mask * ones, ones, signs);
        // The loops return the offset of an element's last byte, which holds its sign.
        return offset < 0 ? NOT_FOUND : offset - (size - 1);
    }

    /**
     * Search unboxed numbers.
     *
     * @param elements
     *            the elements; {@link JSArray#HOLE_BITS} marks a hole and every other NaN is canonical
     * @param from
     *            the first index searched
     * @param to
     *            the index after the last one searched
     * @param wanted
     *            the value searched for
     * @return the index of the element found, or {@link #NOT_FOUND}
     */
    int find(double[] elements, int from, int to, JSValue wanted) {
        if (wanted instanceof JSNumber number) {
            double value = number.value();
            if (!Double.isNaN(value)) {
                return this == LAST_INDEX_OF
                        ? lastIndexOfNumber(elements, from, to, value)
                        : indexOfNumber(elements, from, to, value);
            }
            return this == INCLUDES
                    ? indexOfBits(elements, from, to, Double.doubleToRawLongBits(Double.NaN))
                    : NOT_FOUND;
        }
        return this == INCLUDES && wanted instanceof JSUndefined
                ? indexOfBits(elements, from, to, JSArray.HOLE_BITS)
                : NOT_FOUND;
    }

    /**
     * Search references.
     *
     * @param elements
     *            the elements; null marks a hole
     * @param from
     *            the first index searched
     * @param to
     *            the index after the last one searched
     * @param wanted
     *            the value searched for
     * @return the index of the element found, or {@link #NOT_FOUND}
     */
    int find(JSValue[] elements, int from, int to, JSValue wanted) {
        if (this == LAST_INDEX_OF) {
            return lastIndexOfEqual(elements, from, to, wanted);
        }
        if (wanted instanceof JSString string) {
            return indexOfString(elements, from, to, string);
        }
        if (wanted instanceof JSNumber number && !Double.isNaN(number.value())) {
            return indexOfNumber(elements, from, to, number.value());
        }
        if (wanted instanceof JSNumber && this == INDEX_OF) {
            return NOT_FOUND;
        }
        if (wanted instanceof JSNumber || wanted instanceof JSBigInt) {
            return indexOfEqual(elements, from, to, wanted);
        }
        // Every other value equals only itself.
        return this == INCLUDES && wanted instanceof JSUndefined
                ? indexOfUndefined(elements, from, to)
                : indexOfIdentical(elements, from, to, wanted);
    }

    /**
     * A word whose lowest bit set is the sign bit of the first element that is zero, or zero when no element is.
     * Subtracting one borrows from the next element only if an element is zero, so nothing below the first one is
     * wrong. Bits above it can be.
     */
    private static long firstZeroElement(long word, long ones, long signs) {
        return (word - ones) & ~word & signs;
    }

    private static int indexOfBits(double[] elements, int from, int to, long bits) {
        for (int i = from; i < to; i++) {
            if (Double.doubleToRawLongBits(elements[i]) == bits) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    private static int indexOfElement(byte[] bytes, int from, int to, long pattern, long mask, long ones, long signs) {
        int offset = from;
        for (int last = to - Long.BYTES; offset <= last; offset += Long.BYTES) {
            long found = firstZeroElement((ByteArrayAccess.read64(bytes, offset) & mask) ^ pattern, ones, signs);
            if (found != 0) {
                return offset + (Long.numberOfTrailingZeros(found) >>> 3);
            }
        }
        long found = firstZeroElement((readPartialWord(bytes, offset, to) & mask) ^ pattern, ones, signs)
                & partialWordMask(to - offset);
        return found == 0 ? NOT_FOUND : offset + (Long.numberOfTrailingZeros(found) >>> 3);
    }

    /** The values that need more than an identity check and are too rare for a loop of their own: BigInt and NaN. */
    private static int indexOfEqual(JSValue[] elements, int from, int to, JSValue wanted) {
        for (int i = from; i < to; i++) {
            JSValue element = elements[i];
            if (element != null && JSTypeConversions.sameValueZero(element, wanted)) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    private static int indexOfIdentical(JSValue[] elements, int from, int to, JSValue wanted) {
        for (int i = from; i < to; i++) {
            if (elements[i] == wanted) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    /** IEEE 754 equality treats the two zeros as equal, and neither a hole nor a NaN equals anything. */
    private static int indexOfNumber(double[] elements, int from, int to, double wanted) {
        for (int i = from; i < to; i++) {
            if (elements[i] == wanted) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    private static int indexOfNumber(JSValue[] elements, int from, int to, double wanted) {
        for (int i = from; i < to; i++) {
            if (elements[i] instanceof JSNumber number && number.value() == wanted) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    /** The length is known without flattening a rope, and rules out most strings. */
    private static int indexOfString(JSValue[] elements, int from, int to, JSString wanted) {
        int length = wanted.length();
        for (int i = from; i < to; i++) {
            if (elements[i] instanceof JSString string && string.length() == length
                    && (string == wanted || string.value().equals(wanted.value()))) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    private static int indexOfUndefined(JSValue[] elements, int from, int to) {
        for (int i = from; i < to; i++) {
            JSValue element = elements[i];
            if (element == null || element == JSUndefined.INSTANCE) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    private static int indexOfWord(byte[] bytes, int from, int to, long wanted, long mask) {
        for (int offset = from; offset < to; offset += Long.BYTES) {
            if ((ByteArrayAccess.read64(bytes, offset) & mask) == wanted) {
                return offset;
            }
        }
        return NOT_FOUND;
    }

    private static int lastIndexOfElement(byte[] bytes, int from, int to, long pattern, long mask, long signs) {
        int offset = to - Long.BYTES;
        for (; offset >= from; offset -= Long.BYTES) {
            long found = zeroElements((ByteArrayAccess.read64(bytes, offset) & mask) ^ pattern, signs);
            if (found != 0) {
                return offset + ((63 - Long.numberOfLeadingZeros(found)) >>> 3);
            }
        }
        int end = offset + Long.BYTES;
        long found = zeroElements((readPartialWord(bytes, from, end) & mask) ^ pattern, signs)
                & partialWordMask(end - from);
        return found == 0 ? NOT_FOUND : from + ((63 - Long.numberOfLeadingZeros(found)) >>> 3);
    }

    private static int lastIndexOfEqual(JSValue[] elements, int from, int to, JSValue wanted) {
        for (int i = to - 1; i >= from; i--) {
            JSValue element = elements[i];
            if (element != null && JSTypeConversions.strictEquals(element, wanted)) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    private static int lastIndexOfNumber(double[] elements, int from, int to, double wanted) {
        for (int i = to - 1; i >= from; i--) {
            if (elements[i] == wanted) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    /** The bits of a word that {@code count} bytes fill, for a count below eight. */
    private static long partialWordMask(int count) {
        return (1L << (count * Byte.SIZE)) - 1;
    }

    /** Fewer than eight bytes as the low bytes of a word. */
    private static long readPartialWord(byte[] bytes, int from, int to) {
        long word = 0;
        for (int i = to - 1; i >= from; i--) {
            word = (word << Byte.SIZE) | (bytes[i] & 0xFFL);
        }
        return word;
    }

    /**
     * The sign bit of every element of the word that is zero. Adding all ones below the sign to an element without its
     * sign carries into the sign unless the element is zero, and never into the next element, so the result is exact
     * for every element.
     */
    private static long zeroElements(long word, long signs) {
        long magnitudes = ~signs;
        return ~(((word & magnitudes) + magnitudes) | word) & signs;
    }
}
