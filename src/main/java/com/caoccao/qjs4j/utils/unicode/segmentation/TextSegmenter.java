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

import java.text.BreakIterator;

/**
 * Divides a text into graphemes, words or sentences as ICU does, with the rules of Unicode Standard Annex 29 and CLDR,
 * and dictionaries for the languages that have no spaces between words. The result does not depend on the version of
 * Java, as that of {@link BreakIterator} does.
 */
public final class TextSegmenter {
    /** From this status on, a segment is a word rather than spaces or punctuation. */
    private static final int WORD_STATUS = 100;
    private final DictionaryBreaker.Breaks breaks = new DictionaryBreaker.Breaks();
    private int nextBreak;
    private final Runnable poll;
    private int position;
    private final BreakRules rules;
    private final BreakRules.Segment segment = new BreakRules.Segment();
    private final String text;

    /**
     * Start at the beginning of a text.
     *
     * @param kind
     *            what to divide the text into
     * @param language
     *            the language, whose sentences can end differently
     * @param text
     *            the text
     * @param poll
     *            called again and again while this looks for words in a long text, to stop it by throwing
     */
    public TextSegmenter(Kind kind, String language, String text, Runnable poll) {
        this.text = text;
        this.poll = poll;
        rules = BreakRules.get(kind == Kind.SENTENCE && "el".equals(language) ? "sentence-el" : kind.resource);
    }

    /** Look for words between the position and the end of a segment that has characters of a dictionary. */
    private void findWords() {
        breaks.clear();
        nextBreak = 0;
        int end = segment.end;
        if (end - position <= 1) {
            return;
        }
        for (int i = position; i < end;) {
            int codePoint = text.codePointAt(i);
            DictionaryBreaker breaker = rules.isInDictionary(codePoint) ? DictionaryBreaker.of(codePoint) : null;
            int next = i + Character.charCount(codePoint);
            if (breaker != null) {
                while (next < end && breaker.handles(text.codePointAt(next))) {
                    next += Character.charCount(text.codePointAt(next));
                }
                breaker.findBreaks(text, i, next, breaks, poll);
            }
            i = next;
        }
    }

    /**
     * Whether the last segment is a word rather than spaces or punctuation.
     *
     * @return true for letters, numbers and ideographs
     */
    public boolean isWordLike() {
        return segment.status >= WORD_STATUS;
    }

    /**
     * Go to the end of the next segment.
     *
     * @return the position after it, or -1 when the text has ended
     */
    public int next() {
        if (nextBreak < breaks.size()) {
            position = breaks.get(nextBreak++);
            return position;
        }
        if (position < segment.end) {
            // The rest of a segment after the last word that a dictionary has found.
            position = segment.end;
            return position;
        }
        if (position >= text.length()) {
            return -1;
        }
        rules.findEnd(text, position, segment);
        if (segment.dictionary) {
            findWords();
            return next();
        }
        position = segment.end;
        return position;
    }

    /** What a text can be divided into. */
    public enum Kind {
        /** What people see as one character. */
        GRAPHEME("grapheme"),
        /** A sentence with the spaces after it. */
        SENTENCE("sentence"),
        /** A word, or what stands between words. */
        WORD("word");

        private final String resource;

        Kind(String resource) {
            this.resource = resource;
        }
    }
}
