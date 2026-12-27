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

/**
 * Compares texts with the Unicode Collation Algorithm: by their primary weights, then by the secondary ones for
 * accents, and then by the tertiary ones for the case and for variants of a character.
 */
public final class CollationComparator {
    private static final int CASE = 0xC000;
    private static final long END = CollationElements.END;
    private static final int END_WEIGHT = 1;
    /** The number of collation elements between two checks for an interrupt. */
    private static final int INTERRUPT_INTERVAL = 4096;
    /** The primary weight of U+FFFE, which separates texts that are compared one by one. */
    private static final long SEPARATOR = 0x10000;
    private final boolean caseLevel;
    private final Collation collation;
    private final Runnable interruptCheck;
    private final CollationElements left;
    private final boolean numeric;
    private final CollationElements right;
    private final Strength strength;
    private final CollationTable table;
    private final int tertiaryMask;
    private final boolean upperFirst;
    /** The first primary weight that is not ignored, or 0. */
    private final long variableLimit;

    /**
     * Create a comparator.
     *
     * @param collation
     *            the collation
     * @param strength
     *            the weakest difference that counts
     * @param caseLevel
     *            whether the case counts even if accents do not
     * @param caseFirst
     *            the case that comes first, and then counts more than the variants of a character
     * @param numeric
     *            whether digits in a row count as a number
     * @param punctuationIgnored
     *            whether spaces and punctuation do not count
     * @param interruptCheck
     *            called again and again while long texts are compared
     */
    public CollationComparator(Collation collation, Strength strength, boolean caseLevel, CaseFirst caseFirst,
            boolean numeric, boolean punctuationIgnored, Runnable interruptCheck) {
        this.collation = collation;
        this.strength = strength;
        this.caseLevel = caseLevel;
        this.numeric = numeric;
        this.interruptCheck = interruptCheck;
        table = collation.table;
        upperFirst = caseFirst == CaseFirst.UPPER;
        tertiaryMask = caseFirst == CaseFirst.NONE ? 0xFFFF & ~CASE : 0xFFFF;
        variableLimit = punctuationIgnored ? (CollationData.VARIABLE_TOP & 0xFFFF_FFFFL) + 1 : 0;
        left = new CollationElements(table, numeric);
        right = new CollationElements(table, numeric);
    }

    /** The number of characters at the beginning of both texts that make no difference. */
    private int commonPrefix(String leftText, String rightText) {
        int limit = Math.min(leftText.length(), rightText.length());
        int end = 0;
        while (end < limit) {
            char character = leftText.charAt(end);
            if (character != rightText.charAt(end) || !isIndependent(character)) {
                break;
            }
            end++;
        }
        if (end > 0 && (!isFollowedByIndependent(leftText, end) || !isFollowedByIndependent(rightText, end))) {
            end--;
        }
        // What comes after ignored punctuation may be ignored with it.
        while (end > 0 && table.latin[leftText.charAt(end - 1) * 2] >>> 32 < variableLimit) {
            end--;
        }
        return end;
    }

    /**
     * Compare two texts.
     *
     * @param leftText
     *            a text
     * @param rightText
     *            the other one
     * @return -1 if the first text is before the other, 1 if it is after it, or else 0
     */
    public int compare(String leftText, String rightText) {
        if (leftText.equals(rightText)) {
            return 0;
        }
        int start = commonPrefix(leftText, rightText);
        left.reset(leftText, start);
        right.reset(rightText, start);
        int comparison = comparePrimary();
        if (comparison == 0 && strength != Strength.PRIMARY) {
            comparison = collation.backwardSecondary ? compareSecondaryBackward() : compareSecondary();
        }
        if (comparison == 0 && caseLevel) {
            comparison = compareCase();
        }
        if (comparison == 0 && strength == Strength.TERTIARY) {
            comparison = compareTertiary();
        }
        return comparison;
    }

    /** Compare the case of the elements with a primary weight. */
    private int compareCase() {
        for (int leftIndex = 0, rightIndex = 0;;) {
            long leftElement;
            do {
                leftElement = left.get(leftIndex++);
            } while (leftElement >>> 32 == 0 || (int) leftElement == 0);
            long rightElement;
            do {
                rightElement = right.get(rightIndex++);
            } while (rightElement >>> 32 == 0 || (int) rightElement == 0);
            int comparison = Integer.compare((int) leftElement & CASE, (int) rightElement & CASE);
            if (comparison != 0) {
                return upperFirst ? -comparison : comparison;
            }
            if (leftElement == END) {
                return 0;
            }
        }
    }

    private int comparePrimary() {
        for (int leftIndex = 0, rightIndex = 0, step = 1;; step++) {
            leftIndex = skipIgnored(left, leftIndex);
            rightIndex = skipIgnored(right, rightIndex);
            long leftPrimary = left.get(leftIndex++) >>> 32;
            long rightPrimary = right.get(rightIndex++) >>> 32;
            if (leftPrimary != rightPrimary) {
                return collation.order(leftPrimary, rightPrimary) < 0 ? -1 : 1;
            }
            if (leftPrimary == END >>> 32) {
                return 0;
            }
            if (step % INTERRUPT_INTERVAL == 0) {
                interruptCheck.run();
            }
        }
    }

    private int compareSecondary() {
        for (int leftIndex = 0, rightIndex = 0;;) {
            int leftWeight;
            do {
                leftWeight = secondary(left.get(leftIndex++));
            } while (leftWeight == 0);
            int rightWeight;
            do {
                rightWeight = secondary(right.get(rightIndex++));
            } while (rightWeight == 0);
            if (leftWeight != rightWeight) {
                return leftWeight < rightWeight ? -1 : 1;
            }
            if (leftWeight == END_WEIGHT) {
                return 0;
            }
        }
    }

    /** Compare the last accents first, but only up to the next separator of texts. */
    private int compareSecondaryBackward() {
        for (int leftStart = 0, rightStart = 0;;) {
            int leftEnd = separator(left, leftStart);
            int rightEnd = separator(right, rightStart);
            for (int leftIndex = leftEnd, rightIndex = rightEnd;;) {
                int leftWeight = 0;
                while (leftWeight == 0 && leftIndex > leftStart) {
                    leftWeight = secondary(left.get(--leftIndex));
                }
                int rightWeight = 0;
                while (rightWeight == 0 && rightIndex > rightStart) {
                    rightWeight = secondary(right.get(--rightIndex));
                }
                if (leftWeight != rightWeight) {
                    return leftWeight < rightWeight ? -1 : 1;
                }
                if (leftWeight == 0) {
                    break;
                }
            }
            if (left.get(leftEnd) == END) {
                return 0;
            }
            leftStart = leftEnd + 1;
            rightStart = rightEnd + 1;
        }
    }

    private int compareTertiary() {
        for (int leftIndex = 0, rightIndex = 0;;) {
            int leftWeight;
            do {
                leftWeight = tertiary(left.get(leftIndex++));
            } while (leftWeight == 0);
            int rightWeight;
            do {
                rightWeight = tertiary(right.get(rightIndex++));
            } while (rightWeight == 0);
            if (leftWeight != rightWeight) {
                return leftWeight < rightWeight ? -1 : 1;
            }
            if (leftWeight == END_WEIGHT) {
                return 0;
            }
        }
    }

    private boolean isFollowedByIndependent(String text, int index) {
        return index == text.length() || text.charAt(index) < CollationElements.FIRST_MARK;
    }

    private boolean isIndependent(char character) {
        return character < CollationTable.LATIN && table.latin[character * 2] != CollationTable.COMPLEX
                && !(numeric && character >= '0' && character <= '9');
    }

    /** Find the next element with a primary weight, and clear the weights of ignored punctuation before it. */
    private int skipIgnored(CollationElements elements, int start) {
        boolean ignored = false;
        for (int index = start;; index++) {
            long primary = elements.get(index) >>> 32;
            if (primary == 0) {
                if (ignored) {
                    elements.clear(index);
                }
            } else if (primary > SEPARATOR && primary < variableLimit) {
                ignored = true;
                elements.clear(index);
            } else {
                return index;
            }
        }
    }

    private int tertiary(long element) {
        int weight = (int) element & tertiaryMask;
        if (upperFirst && weight > END_WEIGHT) {
            // An element with a tertiary weight only stays after the ones with stronger weights.
            return (int) element >>> 16 == 0 ? weight + 0x4000 : weight ^ CASE;
        }
        return weight;
    }

    private static int secondary(long element) {
        return (int) element >>> 16;
    }

    private static int separator(CollationElements elements, int start) {
        int index = start;
        while (true) {
            long primary = elements.get(index) >>> 32;
            if (primary != 0 && primary <= SEPARATOR) {
                return index;
            }
            index++;
        }
    }

    /** The case that comes first. */
    public enum CaseFirst {
        /** Lower case comes first. */
        LOWER,
        /** The case counts less than the variants of a character. */
        NONE,
        /** Upper case comes first. */
        UPPER
    }

    /** The weakest difference that counts. */
    public enum Strength {
        /** Only different letters count. */
        PRIMARY,
        /** Accents count as well. */
        SECONDARY,
        /** The case and variants of a character count as well. */
        TERTIARY
    }
}
