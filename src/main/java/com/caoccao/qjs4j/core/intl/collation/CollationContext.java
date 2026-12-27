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
 * The collation elements of the texts that begin with a character, as a tree with a branch for each next character. The
 * characters of the texts before it have a tree of their own.
 */
final class CollationContext {
    private static final int[] NONE = {};
    private CollationContext[] branches = {};
    private int[] characters = NONE;
    /** The collation elements of the text that leads here, or null if only longer ones have some. */
    long[] elements;
    /** What follows the text before the character that leads here, or null if only longer ones count. */
    private CollationContext following;
    /** The tree of the texts before the character, from the last character to the first, or null. */
    private CollationContext preceding;

    /**
     * Add a text.
     *
     * @param text
     *            the length of the text before the character, the length of the text after it, and both texts
     * @param elements
     *            the collation elements
     */
    void add(int[] text, long[] elements) {
        int before = text[0];
        CollationContext context = this;
        if (before > 0) {
            if (preceding == null) {
                preceding = new CollationContext();
            }
            context = preceding;
            for (int index = before; index > 0; index--) {
                context = context.branch(text[1 + index]);
            }
            if (context.following == null) {
                context.following = new CollationContext();
            }
            context = context.following;
        }
        for (int index = before + 2; index < text.length; index++) {
            context = context.branch(text[index]);
        }
        context.elements = elements;
    }

    /**
     * The tree of the texts after the character that apply after a text.
     *
     * @param text
     *            the text
     * @param end
     *            the index of the character
     * @return the tree
     */
    CollationContext after(int[] text, int end) {
        CollationContext found = this;
        CollationContext context = preceding;
        for (int index = end - 1; context != null && index >= 0; index--) {
            context = context.next(text[index]);
            if (context != null && context.following != null && context.following.elements != null) {
                found = context.following;
            }
        }
        return found;
    }

    private CollationContext branch(int character) {
        int index = Arrays.binarySearch(characters, character);
        if (index < 0) {
            index = -index - 1;
            int length = characters.length;
            characters = Arrays.copyOf(characters, length + 1);
            branches = Arrays.copyOf(branches, length + 1);
            System.arraycopy(characters, index, characters, index + 1, length - index);
            System.arraycopy(branches, index, branches, index + 1, length - index);
            characters[index] = character;
            branches[index] = new CollationContext();
        }
        return branches[index];
    }

    /**
     * Follow the tree.
     *
     * @param character
     *            the next character
     * @return the branch for it, or null
     */
    CollationContext next(int character) {
        if (characters.length == 0) {
            return null;
        }
        int index = Arrays.binarySearch(characters, character);
        return index < 0 ? null : branches[index];
    }
}
