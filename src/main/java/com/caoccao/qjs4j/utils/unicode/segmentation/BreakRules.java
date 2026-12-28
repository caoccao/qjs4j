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

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The rules for boundaries in a text as a state machine, which ICU has compiled from Unicode Standard Annex 29 and
 * CLDR. The machine reads the categories of characters, and the last accepting state tells where a segment ends.
 * {@code scripts/python/generate_segmentation_data.py} writes the tables.
 */
final class BreakRules {
    /** The columns of a state before the next states. */
    private static final int ACCEPTING = 0;
    private static final int BLOCK_BITS = 7;
    private static final int BLOCK_MASK = (1 << BLOCK_BITS) - 1;
    /** The category of the end of the text, and the one of its start. */
    private static final int CATEGORY_END = 1;
    private static final int CATEGORY_START = 2;
    private static final int COLUMNS = 3;
    private static final Map<String, BreakRules> INSTANCES = new ConcurrentHashMap<>();
    private static final int LOOK_AHEAD = 1;
    private static final int STATUS = 2;
    /** The value of {@link #ACCEPTING} for an ordinary end. Larger ones end at a position noted earlier. */
    private static final int UNCONDITIONAL = 1;
    /** The categories of the characters, in blocks of which equal ones are shared. */
    private final byte[] blockCategories;
    private final char[] blocks;
    private final int dictionaryStart;
    private final boolean needsStart;
    private final int rowLength;
    private final char[] states;
    private final char[] statuses;

    private BreakRules(DataInputStream input) throws IOException {
        int stateCount = input.readUnsignedShort();
        int categoryCount = input.readUnsignedShort();
        dictionaryStart = input.readUnsignedShort();
        needsStart = input.readUnsignedShort() != 0;
        int statusCount = input.readUnsignedShort();
        rowLength = COLUMNS + categoryCount;
        states = readChars(input, stateCount * rowLength);
        statuses = readChars(input, statusCount);
        byte[] categories = new byte[Character.MAX_CODE_POINT + 1];
        int rangeCount = input.readInt();
        int start = input.readInt();
        for (int i = 1; i <= rangeCount; i++) {
            byte category = input.readByte();
            int end = i == rangeCount ? categories.length : input.readInt();
            Arrays.fill(categories, start, end, category);
            start = end;
        }
        blocks = new char[categories.length >> BLOCK_BITS];
        Map<ByteBuffer, Integer> known = new HashMap<>();
        for (int block = 0; block < blocks.length; block++) {
            ByteBuffer content = ByteBuffer.wrap(categories, block << BLOCK_BITS, 1 << BLOCK_BITS).slice();
            Integer number = known.putIfAbsent(content, known.size());
            blocks[block] = (char) (number == null ? known.size() - 1 : number);
        }
        blockCategories = new byte[known.size() << BLOCK_BITS];
        known.forEach(
                (content, number) -> content.duplicate().get(blockCategories, number << BLOCK_BITS, 1 << BLOCK_BITS));
    }

    private int category(int codePoint) {
        return blockCategories[blocks[codePoint >> BLOCK_BITS] << BLOCK_BITS | codePoint & BLOCK_MASK];
    }

    /**
     * Find the end of the segment that begins at a position.
     *
     * @param text
     *            the text
     * @param start
     *            the position, before the end of the text
     * @param segment
     *            gets the end, the status and whether the segment has characters of a dictionary
     */
    void findEnd(String text, int start, Segment segment) {
        int length = text.length();
        int position = start;
        int row = rowLength;
        int end = start;
        int status = 0;
        int lookAheadEnd = -1;
        int lookAhead = 0;
        boolean dictionary = false;
        if (needsStart) {
            row = states[row + COLUMNS + CATEGORY_START] * rowLength;
            if (states[row + ACCEPTING] == UNCONDITIONAL) {
                status = states[row + STATUS];
            }
        }
        while (row != 0) {
            boolean atEnd = position >= length;
            int category = CATEGORY_END;
            if (!atEnd) {
                int codePoint = text.codePointAt(position);
                position += Character.charCount(codePoint);
                category = category(codePoint);
                dictionary |= category >= dictionaryStart;
            }
            row = states[row + COLUMNS + category] * rowLength;
            int accepting = states[row + ACCEPTING];
            if (accepting == UNCONDITIONAL) {
                end = position;
                status = states[row + STATUS];
            } else if (accepting > UNCONDITIONAL && accepting == lookAhead) {
                end = lookAheadEnd;
                status = states[row + STATUS];
                break;
            }
            if (states[row + LOOK_AHEAD] > UNCONDITIONAL) {
                lookAhead = states[row + LOOK_AHEAD];
                lookAheadEnd = position;
            }
            if (atEnd) {
                break;
            }
        }
        if (end == start) {
            // The rules accept at least one character.
            end = start + Character.charCount(text.codePointAt(start));
            status = 0;
        }
        segment.end = end;
        segment.status = statuses[status];
        segment.dictionary = dictionary;
    }

    /** Whether a dictionary has to find the words among characters of this kind. */
    boolean isInDictionary(int codePoint) {
        return category(codePoint) >= dictionaryStart;
    }

    /**
     * Get the rules of a kind.
     *
     * @param name
     *            the name of the resource
     * @return the rules
     */
    static BreakRules get(String name) {
        return INSTANCES.computeIfAbsent(name, BreakRules::read);
    }

    private static BreakRules read(String name) {
        try (InputStream input = BreakRules.class.getResourceAsStream(name + ".rules")) {
            return new BreakRules(new DataInputStream(new BufferedInputStream(input)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static char[] readChars(DataInputStream input, int count) throws IOException {
        char[] values = new char[count];
        for (int i = 0; i < count; i++) {
            values[i] = input.readChar();
        }
        return values;
    }

    /** What {@link #findEnd} has found. */
    static final class Segment {
        boolean dictionary;
        int end;
        int status;
    }
}
