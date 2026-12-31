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

package com.caoccao.qjs4j.core.regexp;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;

import java.lang.ref.WeakReference;

/**
 * What {@code split} and {@code match} have found lately, for scripts that search the same string again. V8 has
 * {@code regexp::ResultsCache} in {@code src/regexp/regexp.h} for the same reason. It only takes strings that are
 * constants of the script, which it knows by their address. Here, the string has to be the same object as well, and
 * gets a result only when it is searched for the second time, so one that is searched once costs next to nothing.
 * <p>
 * As in V8, a garbage collection drops the whole cache. It never keeps a string alive.
 */
public final class SearchResultsCache {
    /** A power of two. */
    private static final int SLOTS = 64;
    private WeakReference<Slot[]> slots = new WeakReference<>(null);

    /**
     * Find the place for the result of a search.
     *
     * @param subject
     *            the string that is searched
     * @param pattern
     *            what is searched for: a string or a compiled regular expression, which several objects can share
     * @param splits
     *            whether the result has the text between the matches, and not the matches
     * @return the place, which has the result unless its {@link Slot#parts()} are null, or null for a string that has
     *         not been searched lately
     */
    public Slot find(JSString subject, Object pattern, boolean splits) {
        Slot[] slots = this.slots.get();
        if (slots == null) {
            slots = new Slot[SLOTS];
            this.slots = new WeakReference<>(slots);
        }
        // The length and some characters tell most strings apart. A hash code would need all characters of a new one.
        String text = subject.value();
        int length = text.length();
        int hash = length == 0 ? 0 : (length * 31 + text.charAt(length >> 1)) * 31 + text.charAt(length - 1);
        hash = (hash * 31 + System.identityHashCode(pattern)) * 31 + (splits ? 1 : 0);
        int index = (hash ^ hash >>> 16) & SLOTS - 1;
        Slot slot = slots[index];
        if (slot == null) {
            slot = new Slot();
            slots[index] = slot;
        }
        if (slot.subject == subject && slot.pattern == pattern && slot.splits == splits) {
            return slot;
        }
        slot.subject = subject;
        slot.pattern = pattern;
        slot.splits = splits;
        slot.parts = null;
        slot.match = null;
        return null;
    }

    /** Drop all results. Called from {@link JSContext#close()}. */
    public void release() {
        slots.clear();
    }

    /** The place for the result of one search. The next string with the same place replaces it. */
    public static final class Slot {
        private int[] match;
        private JSValue[] parts;
        private Object pattern;
        private boolean splits;
        private JSString subject;

        private Slot() {
        }

        /** The offsets of the last match, or null if there has not been any. */
        public int[] match() {
            return match;
        }

        /** The strings that were found, which the caller must not change, or null if there is no result yet. */
        public JSValue[] parts() {
            return parts;
        }

        /** Keep a result. The caller must not change the arrays afterwards. */
        public void put(JSValue[] parts, int[] match) {
            this.parts = parts;
            this.match = match;
        }
    }
}
