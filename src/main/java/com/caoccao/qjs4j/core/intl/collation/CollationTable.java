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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The collation elements of all characters. A collation element is a primary weight in the upper 32 bits, a secondary
 * weight in 16 bits and a tertiary weight in 16 bits, whose upper two are for the case. The table of a language shares
 * what it does not change with that of the root collation.
 */
final class CollationTable {
    /** The secondary and tertiary weight of most characters. */
    static final long COMMON = (long) CollationData.COMMON_SECONDARY << 16 | CollationData.COMMON_TERTIARY;
    /** In place of a collation element of {@link #latin}: the character needs a closer look. */
    static final long COMPLEX = 0xFFFF_0000L;
    /** The bits that only an entry of the table has whose upper 32 bits are the index of a context. */
    private static final long CONTEXT = 0xFFFF_0000L;
    /** The number of characters in {@link #latin}. */
    static final int LATIN = 0x180;
    private static final int PAGE = 256;
    private static final CollationTable ROOT = new CollationTable(null, CollationData.ROOT, 0);
    /** The entry of a character that has no weights of its own. */
    private static final long UNMAPPED = -1;
    private final List<CollationContext> contexts;
    /**
     * Two collation elements for each of the first characters, the second one 0 if there is only one, or
     * {@link #COMPLEX} where they depend on other characters. They are not for a character before a mark.
     */
    final long[] latin = new long[LATIN * 2];
    private final long[][] pages;

    private CollationTable(CollationTable root, String[] parts, int part) {
        pages = root == null ? new long[0x110000 / PAGE][] : root.pages.clone();
        contexts = root == null ? new ArrayList<>() : new ArrayList<>(root.contexts);
        NumberReader reader = new NumberReader(parts, part);
        readCharacters(reader, root);
        readContexts(reader, root);
        for (int character = 0; character < LATIN; character++) {
            int[] characters = CanonicalOrder.decompose(character);
            long first = get(characters.length == 0 ? character : characters[0]);
            long second = characters.length < 2 ? 0 : get(characters[1]);
            boolean complex = characters.length > 2 || isSpecial(first) || isSpecial(second);
            latin[character * 2] = complex ? COMPLEX : first;
            latin[character * 2 + 1] = second;
        }
    }

    /**
     * What the collation elements of a character depend on.
     *
     * @param entry
     *            the entry of the character, which {@link #isSpecial} is true for
     * @return the context, or null if the character has no weights of its own
     */
    CollationContext context(long entry) {
        return entry == UNMAPPED ? null : contexts.get((int) (entry >>> 32));
    }

    /**
     * The entry of a character: its collation element, or else something for {@link #context}.
     *
     * @param codePoint
     *            the code point
     * @return the entry
     */
    long get(int codePoint) {
        long[] page = pages[codePoint / PAGE];
        return page == null ? UNMAPPED : page[codePoint % PAGE];
    }

    private void readCharacters(NumberReader reader, CollationTable root) {
        int primary = 0;
        long lower = COMMON;
        int codePoint = -1;
        for (int head = reader.next(); head != 0; head = reader.next()) {
            int count = head >> 2;
            int step = 0;
            switch (head & 3) {
                case 1 -> lower = lower & 0xFFFF_0000L | reader.next();
                case 2 -> {
                    lower = (long) reader.next() << 16;
                    lower |= reader.next();
                }
                case 3 -> {
                    step = reader.next();
                    lower = COMMON;
                }
                default -> {
                }
            }
            if (count == 0) {
                primary += step;
                continue;
            }
            codePoint += (int) reader.signed() - 1;
            for (int index = 0; index < count; index++) {
                primary += step;
                set(++codePoint, (long) primary << 32 | lower, root);
            }
        }
    }

    private void readContexts(NumberReader reader, CollationTable root) {
        int primary = 0;
        int codePoint = 0;
        CollationContext context = null;
        for (int before = reader.next(); before != 0; before = reader.next()) {
            int difference = (int) reader.signed();
            if (context == null || difference != 0) {
                codePoint += difference;
                context = new CollationContext();
                set(codePoint, (long) contexts.size() << 32 | CONTEXT, root);
                contexts.add(context);
            }
            int after = reader.next();
            long[] elements = new long[reader.next()];
            int[] text = new int[before + 1 + after];
            text[0] = before - 1;
            text[1] = after;
            for (int index = 2; index < text.length; index++) {
                text[index] = reader.next();
            }
            for (int index = 0; index < elements.length; index++) {
                primary += (int) reader.signed();
                long secondary = reader.next();
                elements[index] = (long) primary << 32 | secondary << 16 | reader.next();
            }
            context.add(text, elements);
        }
    }

    private void set(int codePoint, long entry, CollationTable root) {
        int index = codePoint / PAGE;
        long[] page = pages[index];
        if (page == null) {
            page = new long[PAGE];
            Arrays.fill(page, UNMAPPED);
            pages[index] = page;
        } else if (root != null && page == root.pages[index]) {
            page = page.clone();
            pages[index] = page;
        }
        page[codePoint % PAGE] = entry;
    }

    /**
     * The collation element of a character without weights of its own: Han characters are in an order of their own,
     * after the characters of all other scripts, and unassigned code points come last.
     *
     * @param codePoint
     *            the code point
     * @return the collation element
     */
    static long implicit(int codePoint) {
        int order = 0;
        int[] ranges = CollationData.HAN;
        for (int index = 0; index < ranges.length; index += 2) {
            if (codePoint >= ranges[index] && codePoint <= ranges[index + 1]) {
                return (long) (CollationData.HAN_PRIMARY + order + codePoint - ranges[index]) << 32 | COMMON;
            }
            order += ranges[index + 1] - ranges[index] + 1;
        }
        return (long) (CollationData.UNASSIGNED_PRIMARY + codePoint) << 32 | COMMON;
    }

    static boolean isSpecial(long entry) {
        return (entry & CONTEXT) == CONTEXT;
    }

    /**
     * The table of a language.
     *
     * @param collation
     *            the settings and the parts of the data
     * @return the table
     */
    static CollationTable of(String[] collation) {
        return collation.length == 1 ? ROOT : new CollationTable(ROOT, collation, 1);
    }
}
