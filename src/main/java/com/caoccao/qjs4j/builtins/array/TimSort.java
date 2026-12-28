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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.JSContext;

import java.lang.reflect.Array;
import java.util.Arrays;
import java.util.Comparator;

/**
 * TimSort as V8 runs {@code Array.prototype.sort} ({@code third_party/v8/builtins/array-sort.tq}, a port of CPython's
 * {@code listsort}): natural runs are found and extended to a minimum length by binary insertion, then merged with
 * galloping. As in V8 15.9 (and CPython 3.13), the minimum run lengths divide the array evenly, and the pending runs
 * are merged by the powersort policy. An array shorter than {@link #MIN_TIMSORT_LENGTH} is sorted by binary insertion
 * alone.
 * <p>
 * The comparator is called with the same arguments in the same order as V8 calls it, so a comparator with side effects,
 * or one that is not a consistent ordering ({@code (a, b) => a > b}), gives V8's result. Sorted and reversed input cost
 * {@code n - 1} comparisons. Nothing here assumes the comparator is consistent: every index stays in bounds whatever it
 * answers, which {@link Arrays#sort(Object[], Comparator)} does not promise.
 *
 * @param <T>
 *            the element type
 */
final class TimSort<T> {
    /** The minimum run length is below this: the array is divided into a power of two of runs at least this long. */
    private static final int MAX_MIN_RUN_LENGTH = 64;
    /** Galloping starts after this many consecutive wins of one run. */
    private static final int MIN_GALLOP_WINS = 7;
    /**
     * V8 sorts shorter arrays by binary insertion alone, without looking for runs. V8 15.9, which the test suite
     * compares with, does so below 16 elements; V8 14.6 did so below 8.
     */
    private static final int MIN_TIMSORT_LENGTH = 16;
    private final Comparator<T> comparator;
    private final JSContext context;
    private int minGallop = MIN_GALLOP_WINS;
    /** The sum, modulo {@code 2^minRunShift}, of what the minimum run lengths handed out so far leave over. */
    private int minRunRemainder;
    /** The binary logarithm of the number of runs the array is divided into. */
    private final int minRunShift;
    private int pendingRunCount;
    private final int[] runBases = new int[85];
    private final int[] runLengths = new int[85];
    /** The powersort power of the boundary between each pending run and the next. */
    private final int[] runPowers = new int[85];
    private T[] temp;
    private final T[] work;

    private TimSort(JSContext context, T[] work, Comparator<T> comparator) {
        this.context = context;
        this.work = work;
        this.comparator = comparator;
        int shift = 0;
        while (work.length >> shift >= MAX_MIN_RUN_LENGTH) {
            shift++;
        }
        minRunShift = shift;
    }

    /**
     * Sort {@code [low, high)}, whose prefix {@code [low, start)} is already sorted, by binary insertion of the rest.
     */
    private void binaryInsertionSort(int low, int startArg, int high) {
        for (int start = low == startArg ? startArg + 1 : startArg; start < high; start++) {
            T pivot = work[start];
            int left = low;
            int right = start;
            // pivot >= all in [low, left), pivot < all in [right, start)
            while (left < right) {
                int middle = left + ((right - left) >> 1);
                if (compare(pivot, work[middle]) < 0) {
                    right = middle;
                } else {
                    left = middle + 1;
                }
            }
            System.arraycopy(work, left, work, left + 1, start - left);
            work[left] = pivot;
        }
    }

    /**
     * Compare two elements: every comparison goes through here, so the comparator call has one type profile and one
     * place to be inlined. The host interrupt is polled first, and a comparison that leaves an exception pending
     * abandons the sort.
     */
    private int compare(T left, T right) {
        context.checkExecutionInterrupt();
        int order = comparator.compare(left, right);
        if (context.hasPendingException()) {
            throw SortAbortedException.INSTANCE;
        }
        return order;
    }

    /** The end of {@link #mergeHigh}: A's remaining elements, then B's one remaining element in front of them. */
    private void copyA(int destination, int cursorA, int lengthA, T lastOfB) {
        System.arraycopy(work, cursorA - lengthA + 1, work, destination - lengthA + 1, lengthA);
        work[destination - lengthA] = lastOfB;
    }

    /** The end of {@link #mergeLow}: B's remaining elements, then A's one remaining element after them. */
    private void copyB(int destination, int cursorB, int lengthB, T lastOfA) {
        System.arraycopy(work, cursorB, work, destination, lengthB);
        work[destination + lengthB] = lastOfA;
    }

    /**
     * The length of the run that starts at {@code low}: the longest non-descending prefix, or strictly descending
     * prefix, which is reversed in place.
     */
    private int countAndMakeRun(int lowArg, int high) {
        int low = lowArg + 1;
        if (low == high) {
            return 1;
        }
        int runLength = 2;
        T previous = work[low];
        boolean descending = compare(previous, work[low - 1]) < 0;
        for (int index = low + 1; index < high; index++) {
            T current = work[index];
            int order = compare(current, previous);
            if (descending ? order >= 0 : order < 0) {
                break;
            }
            previous = current;
            runLength++;
        }
        if (descending) {
            reverse(lowArg, lowArg + runLength);
        }
        return runLength;
    }

    /**
     * Before a run of {@code length} is pushed after the topmost pending run: merge the pending runs whose boundary
     * with the next lies deeper in the merge tree than the topmost run's boundary with the new one (powersort).
     */
    private void foundNewRun(int length) {
        if (pendingRunCount == 0) {
            return;
        }
        int top = pendingRunCount - 1;
        int boundaryPower = power(runBases[top], runLengths[top], length, work.length);
        while (pendingRunCount > 1 && runPowers[pendingRunCount - 2] > boundaryPower) {
            mergeAt(pendingRunCount - 2);
        }
        runPowers[pendingRunCount - 1] = boundaryPower;
    }

    /**
     * Where {@code key} belongs in the sorted {@code array[base, base + length)}, starting the search at {@code hint}:
     * the leftmost position, before any element equal to it.
     */
    private int gallopLeft(T[] array, T key, int base, int length, int hint) {
        int lastOffset = 0;
        int offset = 1;
        if (compare(array[base + hint], key) < 0) {
            // array[hint] < key: gallop right, until array[hint + lastOffset] < key <= array[hint + offset].
            int maxOffset = length - hint;
            while (offset < maxOffset) {
                if (compare(array[base + hint + offset], key) >= 0) {
                    break;
                }
                lastOffset = offset;
                // 1, 3, 7, ... reaches 2^31 - 1, which no maxOffset exceeds, before it could overflow.
                offset = (offset << 1) + 1;
            }
            offset = Math.min(offset, maxOffset);
            lastOffset += hint;
            offset += hint;
        } else {
            // key <= array[hint]: gallop left, until array[hint - offset] < key <= array[hint - lastOffset].
            int maxOffset = hint + 1;
            while (offset < maxOffset) {
                if (compare(array[base + hint - offset], key) < 0) {
                    break;
                }
                lastOffset = offset;
                // 1, 3, 7, ... reaches 2^31 - 1, which no maxOffset exceeds, before it could overflow.
                offset = (offset << 1) + 1;
            }
            offset = Math.min(offset, maxOffset);
            int previousLastOffset = lastOffset;
            lastOffset = hint - offset;
            offset = hint - previousLastOffset;
        }
        // array[lastOffset] < key <= array[offset]: a binary search between them.
        lastOffset++;
        while (lastOffset < offset) {
            int middle = lastOffset + ((offset - lastOffset) >> 1);
            if (compare(array[base + middle], key) < 0) {
                lastOffset = middle + 1;
            } else {
                offset = middle;
            }
        }
        return offset;
    }

    /**
     * Where {@code key} belongs in the sorted {@code array[base, base + length)}, starting the search at {@code hint}:
     * the rightmost position, after any element equal to it.
     */
    private int gallopRight(T[] array, T key, int base, int length, int hint) {
        int lastOffset = 0;
        int offset = 1;
        if (compare(key, array[base + hint]) < 0) {
            // key < array[hint]: gallop left, until array[hint - offset] <= key < array[hint - lastOffset].
            int maxOffset = hint + 1;
            while (offset < maxOffset) {
                if (compare(key, array[base + hint - offset]) >= 0) {
                    break;
                }
                lastOffset = offset;
                // 1, 3, 7, ... reaches 2^31 - 1, which no maxOffset exceeds, before it could overflow.
                offset = (offset << 1) + 1;
            }
            offset = Math.min(offset, maxOffset);
            int previousLastOffset = lastOffset;
            lastOffset = hint - offset;
            offset = hint - previousLastOffset;
        } else {
            // array[hint] <= key: gallop right, until array[hint + lastOffset] <= key < array[hint + offset].
            int maxOffset = length - hint;
            while (offset < maxOffset) {
                if (compare(key, array[base + hint + offset]) < 0) {
                    break;
                }
                lastOffset = offset;
                // 1, 3, 7, ... reaches 2^31 - 1, which no maxOffset exceeds, before it could overflow.
                offset = (offset << 1) + 1;
            }
            offset = Math.min(offset, maxOffset);
            lastOffset += hint;
            offset += hint;
        }
        // array[lastOffset] <= key < array[offset]: a binary search between them.
        lastOffset++;
        while (lastOffset < offset) {
            int middle = lastOffset + ((offset - lastOffset) >> 1);
            if (compare(key, array[base + middle]) < 0) {
                offset = middle;
            } else {
                lastOffset = middle + 1;
            }
        }
        return offset;
    }

    /** Merge the pending runs {@code index} and {@code index + 1}. */
    private void mergeAt(int index) {
        int baseA = runBases[index];
        int lengthA = runLengths[index];
        int baseB = runBases[index + 1];
        int lengthB = runLengths[index + 1];
        runLengths[index] = lengthA + lengthB;
        if (index == pendingRunCount - 3) {
            runBases[index + 1] = runBases[index + 2];
            runLengths[index + 1] = runLengths[index + 2];
            runPowers[index + 1] = runPowers[index + 2];
        }
        pendingRunCount--;
        // Elements of A before where B's first belongs are already in place.
        int k = gallopRight(work, work[baseB], baseA, lengthA, 0);
        baseA += k;
        lengthA -= k;
        if (lengthA == 0) {
            return;
        }
        // Elements of B after where A's last belongs are already in place.
        lengthB = gallopLeft(work, work[baseA + lengthA - 1], baseB, lengthB, lengthB - 1);
        if (lengthB == 0) {
            return;
        }
        if (lengthA <= lengthB) {
            mergeLow(baseA, lengthA, baseB, lengthB);
        } else {
            mergeHigh(baseA, lengthA, baseB, lengthB);
        }
    }

    /** Merge every pending run into one. */
    private void mergeForceCollapse() {
        while (pendingRunCount > 1) {
            int index = pendingRunCount - 2;
            if (index > 0 && runLengths[index - 1] < runLengths[index + 1]) {
                index--;
            }
            mergeAt(index);
        }
    }

    /**
     * Merge the adjacent runs A and B in place, A the shorter: A is copied aside and the merge runs from the left.
     */
    private void mergeHigh(int baseA, int initialLengthA, int baseB, int initialLengthB) {
        int lengthA = initialLengthA;
        int lengthB = initialLengthB;
        T[] tempArray = temp(lengthB);
        System.arraycopy(work, baseB, tempArray, 0, lengthB);
        int destination = baseB + lengthB - 1;
        int cursorTemp = lengthB - 1;
        int cursorA = baseA + lengthA - 1;
        work[destination--] = work[cursorA--];
        // A is the longer run here, so it still has an element.
        lengthA--;
        merge : {
            if (lengthB == 1) {
                copyA(destination, cursorA, lengthA, tempArray[cursorTemp]);
                return;
            }
            while (true) {
                int winsA = 0;
                int winsB = 0;
                while (true) {
                    if (compare(tempArray[cursorTemp], work[cursorA]) < 0) {
                        work[destination--] = work[cursorA--];
                        winsA++;
                        winsB = 0;
                        if (--lengthA == 0) {
                            break merge;
                        }
                        if (winsA >= minGallop) {
                            break;
                        }
                    } else {
                        work[destination--] = tempArray[cursorTemp--];
                        winsB++;
                        winsA = 0;
                        if (--lengthB == 1) {
                            copyA(destination, cursorA, lengthA, tempArray[cursorTemp]);
                            return;
                        }
                        if (winsB >= minGallop) {
                            break;
                        }
                    }
                }
                minGallop++;
                boolean firstIteration = true;
                while (winsA >= MIN_GALLOP_WINS || winsB >= MIN_GALLOP_WINS || firstIteration) {
                    firstIteration = false;
                    minGallop = Math.max(1, minGallop - 1);
                    winsA = lengthA - gallopRight(work, tempArray[cursorTemp], baseA, lengthA, lengthA - 1);
                    if (winsA > 0) {
                        destination -= winsA;
                        cursorA -= winsA;
                        System.arraycopy(work, cursorA + 1, work, destination + 1, winsA);
                        lengthA -= winsA;
                        if (lengthA == 0) {
                            break merge;
                        }
                    }
                    work[destination--] = tempArray[cursorTemp--];
                    if (--lengthB == 1) {
                        copyA(destination, cursorA, lengthA, tempArray[cursorTemp]);
                        return;
                    }
                    winsB = lengthB - gallopLeft(tempArray, work[cursorA], 0, lengthB, lengthB - 1);
                    if (winsB > 0) {
                        destination -= winsB;
                        cursorTemp -= winsB;
                        System.arraycopy(tempArray, cursorTemp + 1, work, destination + 1, winsB);
                        lengthB -= winsB;
                        if (lengthB == 1) {
                            copyA(destination, cursorA, lengthA, tempArray[cursorTemp]);
                            return;
                        }
                        // Impossible for a consistent comparator, which a script's need not be.
                        if (lengthB == 0) {
                            break merge;
                        }
                    }
                    work[destination--] = work[cursorA--];
                    if (--lengthA == 0) {
                        break merge;
                    }
                }
                // A penalty for leaving galloping mode.
                minGallop++;
            }
        }
        if (lengthB > 0) {
            System.arraycopy(tempArray, 0, work, destination - (lengthB - 1), lengthB);
        }
    }

    /**
     * Merge the adjacent runs A and B in place, A no longer than B: A is copied aside and the merge runs from the left.
     */
    private void mergeLow(int baseA, int initialLengthA, int baseB, int initialLengthB) {
        int lengthA = initialLengthA;
        int lengthB = initialLengthB;
        T[] tempArray = temp(lengthA);
        System.arraycopy(work, baseA, tempArray, 0, lengthA);
        int destination = baseA;
        int cursorTemp = 0;
        int cursorB = baseB;
        work[destination++] = work[cursorB++];
        merge : {
            if (--lengthB == 0) {
                break merge;
            }
            if (lengthA == 1) {
                copyB(destination, cursorB, lengthB, tempArray[cursorTemp]);
                return;
            }
            while (true) {
                int winsA = 0;
                int winsB = 0;
                while (true) {
                    if (compare(work[cursorB], tempArray[cursorTemp]) < 0) {
                        work[destination++] = work[cursorB++];
                        winsB++;
                        winsA = 0;
                        if (--lengthB == 0) {
                            break merge;
                        }
                        if (winsB >= minGallop) {
                            break;
                        }
                    } else {
                        work[destination++] = tempArray[cursorTemp++];
                        winsA++;
                        winsB = 0;
                        if (--lengthA == 1) {
                            copyB(destination, cursorB, lengthB, tempArray[cursorTemp]);
                            return;
                        }
                        if (winsA >= minGallop) {
                            break;
                        }
                    }
                }
                minGallop++;
                boolean firstIteration = true;
                while (winsA >= MIN_GALLOP_WINS || winsB >= MIN_GALLOP_WINS || firstIteration) {
                    firstIteration = false;
                    minGallop = Math.max(1, minGallop - 1);
                    winsA = gallopRight(tempArray, work[cursorB], cursorTemp, lengthA, 0);
                    if (winsA > 0) {
                        System.arraycopy(tempArray, cursorTemp, work, destination, winsA);
                        destination += winsA;
                        cursorTemp += winsA;
                        lengthA -= winsA;
                        if (lengthA == 1) {
                            copyB(destination, cursorB, lengthB, tempArray[cursorTemp]);
                            return;
                        }
                        // Impossible for a consistent comparator, which a script's need not be.
                        if (lengthA == 0) {
                            break merge;
                        }
                    }
                    work[destination++] = work[cursorB++];
                    if (--lengthB == 0) {
                        break merge;
                    }
                    winsB = gallopLeft(work, tempArray[cursorTemp], cursorB, lengthB, 0);
                    if (winsB > 0) {
                        System.arraycopy(work, cursorB, work, destination, winsB);
                        destination += winsB;
                        cursorB += winsB;
                        lengthB -= winsB;
                        if (lengthB == 0) {
                            break merge;
                        }
                    }
                    work[destination++] = tempArray[cursorTemp++];
                    if (--lengthA == 1) {
                        copyB(destination, cursorB, lengthB, tempArray[cursorTemp]);
                        return;
                    }
                }
                // A penalty for leaving galloping mode.
                minGallop++;
            }
        }
        if (lengthA > 0) {
            System.arraycopy(tempArray, cursorTemp, work, destination, lengthA);
        }
    }

    /**
     * The minimum length of the next run: the array's length divided among {@code 2^minRunShift} runs, with what the
     * division leaves over spread across them, so that the runs differ in length by at most one.
     */
    private int nextMinRunLength() {
        long total = (long) minRunRemainder + work.length;
        minRunRemainder = (int) (total & ((1L << minRunShift) - 1));
        return (int) (total >> minRunShift);
    }

    private void pushRun(int base, int length) {
        runBases[pendingRunCount] = base;
        runLengths[pendingRunCount] = length;
        pendingRunCount++;
    }

    private void reverse(int from, int to) {
        for (int low = from, high = to - 1; low < high; low++, high--) {
            T value = work[low];
            work[low] = work[high];
            work[high] = value;
        }
    }

    @SuppressWarnings("unchecked")
    private T[] temp(int length) {
        if (temp == null || temp.length < length) {
            // An empty array of the work array's type: the merge copies into it what it needs.
            int size = Math.min(work.length, Math.max(length, temp == null ? 0 : temp.length * 2));
            temp = (T[]) Array.newInstance(work.getClass().getComponentType(), size);
        }
        return temp;
    }

    /**
     * The depth in a binary merge tree of the boundary between the adjacent runs at
     * {@code [start, start + firstLength)} and {@code [start + firstLength, start + firstLength + secondLength)} of an
     * array of length {@code length}: the position of the first bit in which the binary expansions of their midpoints'
     * fractions of {@code length} differ (powersort).
     */
    private static int power(int start, int firstLength, int secondLength, int length) {
        int result = 0;
        // Twice the midpoints, which can lie between two elements
        long firstMidpoint = 2L * start + firstLength;
        long secondMidpoint = firstMidpoint + firstLength + secondLength;
        while (true) {
            result++;
            if (firstMidpoint >= length) {
                firstMidpoint -= length;
                secondMidpoint -= length;
            } else if (secondMidpoint >= length) {
                return result;
            }
            firstMidpoint <<= 1;
            secondMidpoint <<= 1;
        }
    }

    /**
     * Sort an array in place.
     *
     * @param values
     *            the array
     * @param comparator
     *            the comparison; it may throw to abandon the sort, leaving the array in an unspecified order of its
     *            elements
     * @param <T>
     *            the element type
     */
    static <T> boolean sort(JSContext context, T[] values, Comparator<T> comparator) {
        int length = values.length;
        if (length < 2) {
            return true;
        }
        TimSort<T> sort = new TimSort<>(context, values, comparator);
        try {
            if (length < MIN_TIMSORT_LENGTH) {
                sort.binaryInsertionSort(0, 0, length);
                return true;
            }
            int remaining = length;
            int low = 0;
            int minRunLength = sort.nextMinRunLength();
            while (remaining != 0) {
                int runLength = sort.countAndMakeRun(low, low + remaining);
                if (runLength < minRunLength) {
                    int forcedRunLength = Math.min(minRunLength, remaining);
                    sort.binaryInsertionSort(low, low + runLength, low + forcedRunLength);
                    runLength = forcedRunLength;
                }
                sort.foundNewRun(runLength);
                sort.pushRun(low, runLength);
                low += runLength;
                remaining -= runLength;
                minRunLength = sort.nextMinRunLength();
            }
            sort.mergeForceCollapse();
            return true;
        } catch (SortAbortedException aborted) {
            return false;
        }
    }

    /** Unwinds a sort whose comparison left an exception pending; it carries nothing and has no stack trace. */
    private static final class SortAbortedException extends RuntimeException {
        private static final SortAbortedException INSTANCE = new SortAbortedException();
        private static final long serialVersionUID = 1L;

        private SortAbortedException() {
            super(null, null, false, false);
        }
    }
}
