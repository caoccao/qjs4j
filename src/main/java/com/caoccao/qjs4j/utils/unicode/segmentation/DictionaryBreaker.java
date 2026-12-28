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

import com.caoccao.qjs4j.utils.unicode.UnicodeNormalization;

import java.util.Arrays;

/**
 * Finds the words in a part of a text whose language has no spaces between them, as the engines of ICU do.
 */
abstract class DictionaryBreaker {
    /** How many characters to handle between two calls of the poll. */
    private static final int POLL_INTERVAL = 1024;

    /**
     * Add the ends of the words in a range, except for the end of the range.
     *
     * @param text
     *            the text
     * @param start
     *            the start of the range
     * @param end
     *            the end of the range, which has only characters that this handles
     * @param breaks
     *            gets the positions in ascending order
     * @param poll
     *            called again and again in a long range, for the caller to stop by throwing
     */
    abstract void findBreaks(String text, int start, int end, Breaks breaks, Runnable poll);

    abstract boolean handles(int codePoint);

    private static boolean contains(int[] ranges, int codePoint) {
        for (int i = 0; i < ranges.length; i += 2) {
            if (codePoint >= ranges[i] && codePoint <= ranges[i + 1]) {
                return true;
            }
        }
        return false;
    }

    /**
     * The breaker for a character.
     *
     * @param codePoint
     *            the character
     * @return the breaker, or null when there is no dictionary for its script
     */
    static DictionaryBreaker of(int codePoint) {
        for (DictionaryBreaker breaker : Breakers.ALL) {
            if (breaker.handles(codePoint)) {
                return breaker;
            }
        }
        return null;
    }

    /** Loaded with the first character that needs a dictionary. */
    private static final class Breakers {
        static final DictionaryBreaker[] ALL = {new ChineseJapanese(),
                new SoutheastAsian("thai", new int[]{0x0E01, 0x0E3A, 0x0E40, 0x0E4E},
                        new int[]{0x0E31, 0x0E31, 0x0E34, 0x0E3A, 0x0E47, 0x0E4E},
                        new int[]{0x0E01, 0x0E2E, 0x0E40, 0x0E44}, new int[]{0x0E31, 0x0E31, 0x0E40, 0x0E44}, 3, 3),
                new SoutheastAsian("lao",
                        new int[]{0x0E81, 0x0E82, 0x0E84, 0x0E84, 0x0E86, 0x0E8A, 0x0E8C, 0x0EA3, 0x0EA5, 0x0EA5,
                                0x0EA7, 0x0EBD, 0x0EC0, 0x0EC4, 0x0EC6, 0x0EC6, 0x0EC8, 0x0ECE, 0x0EDC, 0x0EDF},
                        new int[]{0x0EB1, 0x0EB1, 0x0EB4, 0x0EBC, 0x0EC8, 0x0ECE},
                        new int[]{0x0E81, 0x0EAE, 0x0EC0, 0x0EC4, 0x0EDC, 0x0EDD}, new int[]{0x0EC0, 0x0EC4}, 3, 3),
                new SoutheastAsian("burmese",
                        new int[]{0x1000, 0x103F, 0x1050, 0x108F, 0x109A, 0x109F, 0xA9E0, 0xA9EF, 0xA9FA, 0xA9FE,
                                0xAA60, 0xAA7F},
                        new int[]{0x102B, 0x103E, 0x1056, 0x1059, 0x105E, 0x1060, 0x1062, 0x1064, 0x1067, 0x106D,
                                0x1071, 0x1074, 0x1082, 0x108D, 0x108F, 0x108F, 0x109A, 0x109D, 0xA9E5, 0xA9E5, 0xAA7B,
                                0xAA7D},
                        new int[]{0x1000, 0x102A}, new int[]{}, 3, 3),
                new SoutheastAsian("khmer", new int[]{0x1780, 0x17D3, 0x17D7, 0x17D7, 0x17DC, 0x17DD},
                        new int[]{0x17B4, 0x17D3, 0x17DD, 0x17DD}, new int[]{0x1780, 0x17B3}, new int[]{0x17D2, 0x17D2},
                        10, 5)};
    }

    /** Positions in a text. */
    static final class Breaks {
        private int count;
        private int[] positions = new int[16];

        void add(int position) {
            if (count == positions.length) {
                positions = Arrays.copyOf(positions, 2 * count);
            }
            positions[count++] = position;
        }

        void clear() {
            count = 0;
        }

        int get(int index) {
            return positions[index];
        }

        int size() {
            return count;
        }
    }

    /**
     * Chinese and Japanese. The words of the dictionary have costs, which are low for frequent ones, and the best way
     * to divide a text is the one with the lowest sum.
     */
    private static final class ChineseJapanese extends DictionaryBreaker {
        /** The costs of runs of Katakana by their length, as long names are rarely in the dictionary. */
        private static final int[] KATAKANA_COSTS = {8192, 984, 408, 240, 204, 252, 300, 372, 480};
        private static final int MAX_COST = 255;
        private static final int MAX_KATAKANA_RUN = 20;
        private static final int MAX_WORD_LENGTH = 20;
        private static final int UNREACHED = -1;
        private WordDictionary dictionary;

        @Override
        void findBreaks(String text, int start, int end, Breaks breaks, Runnable poll) {
            if (dictionary == null) {
                dictionary = WordDictionary.get("chinese-japanese");
            }
            CompatibleText input = new CompatibleText(text, start, end);
            int length = input.length();
            // The sum of the costs of the best way to each position, compared without a sign, and where its last word
            // begins.
            int[] costs = new int[length + 1];
            Arrays.fill(costs, UNREACHED);
            costs[0] = 0;
            int[] previous = new int[length + 1];
            WordDictionary.Matches matches = new WordDictionary.Matches();
            boolean afterKatakana = false;
            int nextPoll = POLL_INTERVAL;
            for (int i = 0; i < length; i += Character.charCount(input.codePointAt(i))) {
                if (i >= nextPoll) {
                    poll.run();
                    nextPoll = i + POLL_INTERVAL;
                }
                if (costs[i] == UNREACHED) {
                    continue;
                }
                int codePoint = input.codePointAt(i);
                dictionary.match(input, i, Math.min(length, i + MAX_WORD_LENGTH), matches);
                boolean single = matches.count > 0 && matches.codePoints[0] == 1;
                for (int j = 0; j < matches.count; j++) {
                    relax(costs, previous, i, i + matches.lengths[j], matches.costs[j]);
                }
                if (!single) {
                    // A character that is no word is the most unlikely one.
                    relax(costs, previous, i, i + Character.charCount(codePoint), MAX_COST);
                }
                boolean katakana = isKatakana(codePoint);
                if (katakana && !afterKatakana) {
                    int run = i + 1;
                    while (run < length && run - i < MAX_KATAKANA_RUN && isKatakana(input.charAt(run))) {
                        run++;
                    }
                    int runLength = run - i;
                    if (runLength < MAX_KATAKANA_RUN) {
                        relax(costs, previous, i, run,
                                KATAKANA_COSTS[runLength < KATAKANA_COSTS.length ? runLength : 0]);
                    }
                }
                afterKatakana = katakana;
            }
            int first = breaks.size();
            for (int i = previous[length]; i > 0; i = previous[i]) {
                breaks.add(input.originalIndex(i));
            }
            // They came from the end of the range. A character that stands for several can have two at the same place.
            Arrays.sort(breaks.positions, first, breaks.count);
            int count = first;
            for (int i = first; i < breaks.count; i++) {
                int position = breaks.positions[i];
                if (position > start && position < end && (count == first || position != breaks.positions[count - 1])) {
                    breaks.positions[count++] = position;
                }
            }
            breaks.count = count;
        }

        @Override
        boolean handles(int codePoint) {
            if (codePoint == 0x30FC || codePoint == 0xFF70 || codePoint == 0xFF9E || codePoint == 0xFF9F) {
                return true;
            }
            Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
            return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                    || script == Character.UnicodeScript.KATAKANA;
        }

        private static boolean isKatakana(int codePoint) {
            return codePoint >= 0x30A1 && codePoint <= 0x30FE && codePoint != 0x30FB
                    || codePoint >= 0xFF66 && codePoint <= 0xFF9F;
        }

        private static void relax(int[] costs, int[] previous, int from, int to, int cost) {
            int sum = costs[from] + cost;
            if (Integer.compareUnsigned(sum, costs[to]) < 0) {
                costs[to] = sum;
                previous[to] = from;
            }
        }
    }

    /**
     * A part of a text with the ordinary forms of its characters (NFKC), as the dictionary has them, and the positions
     * that they come from.
     */
    private static final class CompatibleText implements CharSequence {
        private final int[] indices;
        private final int start;
        private final CharSequence text;

        private CompatibleText(String original, int start, int end) {
            this.start = start;
            StringBuilder builder = null;
            int[] positions = null;
            for (int i = start; i < end;) {
                int codePoint = original.codePointAt(i);
                int next = i + Character.charCount(codePoint);
                // The halfwidth voiced sound marks belong to the character before them.
                boolean marked = false;
                while (next < end && (original.charAt(next) == 0xFF9E || original.charAt(next) == 0xFF9F)) {
                    next++;
                    marked = true;
                }
                String normalized = null;
                if (marked || !isOrdinary(codePoint)) {
                    String part = original.substring(i, next);
                    normalized = UnicodeNormalization.normalize(part, UnicodeNormalization.Form.NFKC);
                    if (builder == null && !normalized.equals(part)) {
                        builder = new StringBuilder(original.substring(start, i));
                        positions = new int[2 * (end - start) + 16];
                        for (int j = 0; j < i - start; j++) {
                            positions[j] = start + j;
                        }
                    }
                }
                if (builder != null) {
                    String part = normalized == null ? original.substring(i, next) : normalized;
                    if (positions.length < builder.length() + part.length() + 1) {
                        positions = Arrays.copyOf(positions, 2 * positions.length + part.length());
                    }
                    for (int j = 0; j < part.length(); j++) {
                        positions[builder.length() + j] = normalized == null ? i + j : i;
                    }
                    builder.append(part);
                }
                i = next;
            }
            text = builder == null ? original.substring(start, end) : builder.toString();
            indices = positions;
        }

        @Override
        public char charAt(int index) {
            return text.charAt(index);
        }

        int codePointAt(int index) {
            return Character.codePointAt(text, index);
        }

        @Override
        public int length() {
            return text.length();
        }

        int originalIndex(int index) {
            return indices == null ? start + index : indices[index];
        }

        @Override
        public CharSequence subSequence(int from, int to) {
            return text.subSequence(from, to);
        }

        @Override
        public String toString() {
            return text.toString();
        }

        /** Whether normalization leaves a character as it is, for the frequent ones. */
        private static boolean isOrdinary(int codePoint) {
            return codePoint >= 0x4E00 && codePoint <= 0x9FFF || codePoint >= 0x3041 && codePoint <= 0x3096
                    || codePoint >= 0x30A1 && codePoint <= 0x30FE || codePoint >= 0x3400 && codePoint <= 0x4DBF;
        }
    }

    /**
     * Thai, Lao, Khmer and Burmese. From several words that a text can go on with, this takes one that two more words
     * can follow. What is no word goes to a short word before it.
     */
    private static final class SoutheastAsian extends DictionaryBreaker {
        private static final int LOOK_AHEAD = 3;
        private static final int MIN_RANGE = 4;
        private static final char THAI_ABBREVIATION = 0x0E2F;
        private static final char THAI_REPETITION = 0x0E46;
        private final int[] firstLetters;
        private final int[] letters;
        private final int[] marks;
        /** A word of at least this length does not get what comes after it and is no word. */
        private final int maxRootLength;
        /** What shares at least this many characters with a word stands on its own. */
        private final int minPrefixLength;
        private final String name;
        private final int[] notLast;
        private final boolean thai;

        private SoutheastAsian(String name, int[] letters, int[] marks, int[] firstLetters, int[] notLast,
                int maxRootLength, int minPrefixLength) {
            this.name = name;
            this.letters = letters;
            this.marks = marks;
            this.firstLetters = firstLetters;
            this.notLast = notLast;
            this.maxRootLength = maxRootLength;
            this.minPrefixLength = minPrefixLength;
            thai = "thai".equals(name);
        }

        @Override
        void findBreaks(String text, int start, int end, Breaks breaks, Runnable poll) {
            // ICU leaves short parts alone, and Thai ones up to one character longer than the others.
            if (end - start < (thai ? MIN_RANGE + 1 : MIN_RANGE)) {
                return;
            }
            new Search(text, end).run(start, breaks, poll);
        }

        @Override
        boolean handles(int codePoint) {
            return contains(letters, codePoint);
        }

        private static boolean isThaiSuffix(char character) {
            return character == THAI_ABBREVIATION || character == THAI_REPETITION;
        }

        /** The words that a text can have at one position, the longest first. */
        private final class Candidates {
            private int current;
            private int marked;
            private final WordDictionary.Matches matches = new WordDictionary.Matches();
            private int start = -1;

            int length() {
                return matches.lengths[marked];
            }
        }

        private final class Search {
            private final Candidates[] candidates = {new Candidates(), new Candidates(), new Candidates()};
            private final WordDictionary dictionary = WordDictionary.get(name);
            private final int end;
            private int position;
            private final String text;
            private int wordCount;

            private Search(String text, int end) {
                this.text = text;
                this.end = end;
            }

            /** Go to the next shorter word at the same place. */
            private boolean backUp(Candidates words) {
                if (words.current > 0) {
                    position = words.start + words.matches.lengths[--words.current];
                    return true;
                }
                return false;
            }

            /** Mark the word that most others can follow. */
            private void chooseWord(Candidates words) {
                if (position >= end) {
                    return;
                }
                do {
                    Candidates second = words(1);
                    if (find(second) > 0) {
                        words.marked = words.current;
                        if (position >= end) {
                            return;
                        }
                        do {
                            if (find(words(2)) > 0) {
                                words.marked = words.current;
                                return;
                            }
                        } while (backUp(second));
                    }
                } while (backUp(words));
            }

            /** Find the words at the position and go to the end of the longest one. */
            private int find(Candidates words) {
                if (words.start != position) {
                    words.start = position;
                    dictionary.match(text, position, end, words.matches);
                }
                int count = words.matches.count;
                if (count > 0) {
                    position = words.start + words.matches.lengths[count - 1];
                }
                words.current = count - 1;
                words.marked = words.current;
                return count;
            }

            private void run(int start, Breaks breaks, Runnable poll) {
                position = start;
                int nextPoll = start + POLL_INTERVAL;
                while (position < end) {
                    if (position >= nextPoll) {
                        poll.run();
                        nextPoll = position + POLL_INTERVAL;
                    }
                    int wordStart = position;
                    int length = 0;
                    Candidates words = words(0);
                    int count = find(words);
                    if (count > 0) {
                        if (count > 1) {
                            chooseWord(words);
                        }
                        length = words.length();
                        position = wordStart + length;
                        wordCount++;
                    }
                    if (position < end && length < maxRootLength) {
                        Candidates next = words(0);
                        if (find(next) <= 0 && (length == 0 || next.matches.prefix < minPrefixLength)) {
                            int skipped = skipToWord(wordStart + length);
                            if (length == 0) {
                                wordCount++;
                            }
                            length += skipped;
                        } else {
                            position = wordStart + length;
                        }
                    }
                    // Never stop before a mark, nor before a space.
                    while (position < end && contains(marks, text.charAt(position))) {
                        position++;
                        length++;
                    }
                    if (thai && position < end && length > 0) {
                        length += thaiSuffixLength(wordStart + length);
                    }
                    position = wordStart + length;
                    if (position < end) {
                        breaks.add(position);
                    }
                }
            }

            /** Skip what is no word, up to a place where one can begin. */
            private int skipToWord(int start) {
                for (int i = start;; i++) {
                    if (i + 1 >= end) {
                        position = end;
                        return end - start;
                    }
                    char last = text.charAt(i);
                    if (!contains(notLast, last) && contains(firstLetters, text.charAt(i + 1))) {
                        position = i + 1;
                        int count = find(words(1));
                        position = i + 1;
                        if (count > 0) {
                            return i + 1 - start;
                        }
                    }
                }
            }

            /** The Thai signs for an abbreviation and a repetition belong to the word before them. */
            private int thaiSuffixLength(int wordEnd) {
                position = wordEnd;
                if (find(words(0)) > 0) {
                    return 0;
                }
                int index = wordEnd;
                if (text.charAt(index) == THAI_ABBREVIATION && !isThaiSuffix(text.charAt(index - 1))) {
                    index++;
                }
                if (index < text.length() && text.charAt(index) == THAI_REPETITION
                        && text.charAt(index - 1) != THAI_REPETITION) {
                    index++;
                }
                return index - wordEnd;
            }

            private Candidates words(int offset) {
                return candidates[(wordCount + offset) % LOOK_AHEAD];
            }
        }
    }
}
