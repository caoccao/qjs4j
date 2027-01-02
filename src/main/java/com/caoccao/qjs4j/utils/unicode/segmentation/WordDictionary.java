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

package com.caoccao.qjs4j.utils.unicode.segmentation;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The words of a language that has no spaces between them, in the order of their code units. All words that a text
 * begins with are found by narrowing a range of the list with each unit of the text.
 */
final class WordDictionary {
    private static final Map<String, WordDictionary> INSTANCES = new ConcurrentHashMap<>();
    private final byte[] costs;
    private final int[] offsets;
    private final char[] units;

    private WordDictionary(byte[] data) {
        int count = ByteBuffer.wrap(data).getInt();
        int shared = Integer.BYTES;
        int added = shared + count;
        int high = added + count;
        offsets = new int[count + 1];
        int length = 0;
        int addedUnits = 0;
        for (int i = 0; i < count; i++) {
            length += (data[shared + i] & 0xFF) + (data[added + i] & 0xFF);
            addedUnits += data[added + i] & 0xFF;
            offsets[i + 1] = length;
        }
        units = new char[length];
        int low = high + addedUnits;
        for (int i = 0; i < count; i++) {
            int offset = offsets[i];
            int same = data[shared + i] & 0xFF;
            if (same > 0) {
                System.arraycopy(units, offsets[i - 1], units, offset, same);
            }
            for (int unit = offset + same; unit < offsets[i + 1]; unit++) {
                units[unit] = (char) ((data[high++] & 0xFF) << 8 | data[low++] & 0xFF);
            }
        }
        costs = low == data.length ? null : Arrays.copyOfRange(data, low, data.length);
    }

    /**
     * Find the words that a text has at a position.
     *
     * @param text
     *            the text
     * @param start
     *            the position
     * @param end
     *            where the words have to end at the latest
     * @param matches
     *            gets the lengths and costs of the words, the shortest first
     */
    void match(CharSequence text, int start, int end, Matches matches) {
        matches.count = 0;
        matches.prefix = 0;
        int low = 0;
        int high = offsets.length - 1;
        int codePoints = 0;
        for (int depth = 0; start + depth < end && low < high; depth++) {
            char unit = text.charAt(start + depth);
            if (!Character.isLowSurrogate(unit) || depth == 0) {
                codePoints++;
            }
            low = narrow(low, high, depth, unit);
            high = narrow(low, high, depth, unit + 1);
            matches.prefix = codePoints;
            if (low < high && offsets[low + 1] - offsets[low] == depth + 1) {
                if (matches.count < matches.lengths.length) {
                    matches.lengths[matches.count] = depth + 1;
                    matches.codePoints[matches.count] = codePoints;
                    matches.costs[matches.count] = costs == null ? 0 : costs[low] & 0xFF;
                    matches.count++;
                }
                if (low + 1 == high) {
                    // No word goes on from here.
                    return;
                }
            }
        }
    }

    /** The first of the words with a common beginning whose next unit is at least the given one. */
    private int narrow(int low, int high, int depth, int unit) {
        while (low < high) {
            int middle = low + high >>> 1;
            int offset = offsets[middle] + depth;
            if (offset < offsets[middle + 1] && units[offset] >= unit) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        return low;
    }

    /**
     * Get the words of a language.
     *
     * @param name
     *            the name of the resource
     * @return the words
     */
    static WordDictionary get(String name) {
        return INSTANCES.computeIfAbsent(name, WordDictionary::read);
    }

    private static WordDictionary read(String name) {
        try (InputStream input = WordDictionary.class.getResourceAsStream(name + ".dict")) {
            if (input == null) {
                throw new IOException("Missing word dictionary: " + name + ".dict");
            }
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) {
                data.write(buffer, 0, count);
            }
            return new WordDictionary(data.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The words that {@link #match} has found. */
    static final class Matches {
        /** The most words that begin with each other in a dictionary. */
        private static final int CAPACITY = 20;
        final int[] codePoints = new int[CAPACITY];
        final int[] costs = new int[CAPACITY];
        int count;
        final int[] lengths = new int[CAPACITY];
        /** How many characters the search has read, including the one that no word goes on with. */
        int prefix;
    }
}
