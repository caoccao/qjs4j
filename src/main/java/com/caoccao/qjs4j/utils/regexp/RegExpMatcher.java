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

package com.caoccao.qjs4j.utils.regexp;

import static com.caoccao.qjs4j.utils.regexp.RegExpEngine.INTERRUPT_POLL_INTERVAL;

import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.utils.unicode.UnicodeData;
import java.util.Arrays;

/**
 * The state, backtracking stack and budgets of one search with a {@link RegExpProgram}.
 * <p>
 * A position is always an offset in UTF-16 code units, as in V8 and QuickJS. In Unicode mode the character at a
 * position is a code point, so one step over a surrogate pair is two units long. Copying the subject into an array of
 * code points would cost time and memory in proportion to its whole length for every match of a global search.
 */
final class RegExpMatcher {
    /**
     * Ints in a choice on the stack: the last position to resume at, the next position to resume at, and the
     * instruction to resume with, which is never negative. The positions differ only for a run, which gives back one
     * character each time it is resumed, so a run needs one choice however long it is.
     */
    private static final int CHOICE_SIZE = 3;
    private static final int INITIAL_STACK_SIZE = 48;
    /**
     * Hard cap on the backtracking stack, in bytes: V8's {@code RegExpStack::kMaximumStackSize}, {@code 64 * MB} in
     * {@code src/regexp/regexp-stack.h}. V8 bounds the bytes and lets the number of entries follow from their size. A
     * cap on entries would mean something else for each pattern.
     */
    private static final int MAX_STACK_BYTES = 64 * 1024 * 1024;
    private static final int MAX_STACK_SIZE = MAX_STACK_BYTES / Integer.BYTES;
    /** The last int of a saved state, which follows the value of every slot. */
    private static final int SAVED_STATE = -1;
    /** The last int of a saved {@link #skippedSteps}, which follows its value. */
    private static final int SKIPPED_STEPS = -2;

    /** Budget of backtracking steps for this search; 0 means unbounded. */
    private final long backtrackLimit;
    private long backtrackSteps;
    /** The generated code of the program, whose own numbers for the places to resume at are on the stack, or null. */
    private final CompiledRegExpProgram compiled;
    private final String input;
    private final int inputLength;
    /** Work left before the next call to {@link #interruptProbe}. */
    private long interruptCountdown = INTERRUPT_POLL_INTERVAL;
    /** The host's interrupt and deadline check, or null. */
    private final Runnable interruptProbe;
    /** Where {@link #backtrack} resumes. */
    int position;
    private final RegExpProgram program;
    /**
     * Characters that the runs since the latest choice will not give back. Backtracking past those runs spends as many
     * steps as giving the characters back one at a time would have.
     */
    private int skippedSteps;
    private int[] stack;
    private int stackTop;
    /** The backtracking interpreter uses {@link #store} to preserve slots it may need to restore. */
    private final int[] state;
    /** Whether a surrogate pair is one character. */
    private final boolean unicode;

    private RegExpMatcher(RegExpProgram program, CompiledRegExpProgram compiled, String input, long backtrackLimit,
            Runnable interruptProbe) {
        this.program = program;
        this.compiled = compiled;
        this.input = input;
        this.inputLength = input.length();
        this.unicode = program.unicode();
        this.backtrackLimit = backtrackLimit;
        this.interruptProbe = interruptProbe;
        this.state = new int[program.stateSize()];
    }

    /** Whether a position differs from the one in a slot. */
    boolean advances(int slot, int position) {
        return state[slot] != position;
    }

    /** The character that starts at a position. */
    int at(int position) {
        return unicode ? input.codePointAt(position) : input.charAt(position);
    }

    /**
     * Return to the latest choice above {@code base}, restoring the state it was made with, and leave where to resume
     * in {@link #position}.
     * <p>
     * The matcher is a backtracking engine, so a pattern like {@code /(a+)+$/} takes time exponential in the length of
     * the subject. Its stack stays shallow meanwhile, so counting the steps is what bounds it.
     *
     * @return the instruction to resume with, or -1 when no choice is left
     */
    int backtrack(int base) {
        spend(skippedSteps);
        skippedSteps = 0;
        while (stackTop > base) {
            int resume = stack[stackTop - 1];
            if (resume == SAVED_STATE) {
                restoreState();
                continue;
            }
            spend(1);
            poll(1);
            position = stack[stackTop - 2];
            if (position > stack[stackTop - 3]) {
                stack[stackTop - 2] = previous(position);
            } else {
                stackTop -= CHOICE_SIZE;
                if (stackTop > base && stack[stackTop - 1] == SKIPPED_STEPS) {
                    // The runs before this choice are now the ones since the latest choice.
                    skippedSteps = stack[stackTop - 2];
                    stackTop -= 2;
                }
            }
            return resume;
        }
        return -1;
    }

    /** Add a choice to the stack; see {@link #CHOICE_SIZE}. */
    void choose(int resume, int first, int last) {
        reserve(CHOICE_SIZE + 2);
        if (skippedSteps > 0) {
            stack[stackTop] = skippedSteps;
            stack[stackTop + 1] = SKIPPED_STEPS;
            stackTop += 2;
            skippedSteps = 0;
        }
        stack[stackTop] = last;
        stack[stackTop + 1] = first;
        stack[stackTop + 2] = resume;
        stackTop += CHOICE_SIZE;
    }

    /** Forget captures. */
    void clear(int from, int to) {
        for (int slot = from; slot < to; slot++) {
            store(slot, -1);
        }
    }

    /** Count a slot down, and return how much is left. */
    int countDown(int slot) {
        int left = state[slot] - 1;
        store(slot, left);
        poll(1);
        return left;
    }

    /** The start and the end of each capture, or -1 twice when it took no part in the match. */
    int[] createOffsets() {
        // This matcher belongs to one search. Transfer its state when it holds only capture offsets.
        int slots = program.captureCount() * 2;
        int[] offsets = state.length == slots ? state : Arrays.copyOf(state, slots);
        for (int i = 0; i < offsets.length; i += 2) {
            if (offsets[i] < 0 || offsets[i + 1] < 0) {
                offsets[i] = -1;
                offsets[i + 1] = -1;
            }
        }
        return offsets;
    }

    /**
     * Note what a run can do about a failure of the instructions after it.
     *
     * @param resume
     *            what follows the run
     * @param last
     *            the end of its mandatory characters
     * @param atomic
     *            whether giving characters back is futile
     */
    void finishRun(int resume, int last, int end, boolean atomic) {
        if (atomic) {
            skippedSteps += end - last;
        } else if (last < end) {
            choose(resume, previous(end), last);
        }
    }

    /** Whether a position is between the halves of a surrogate pair that is one character. */
    boolean isInsidePair(int position) {
        return unicode && position > 0 && position < inputLength && Character.isLowSurrogate(input.charAt(position))
                && Character.isHighSurrogate(input.charAt(position - 1));
    }

    /**
     * Execute the instructions from {@code pc} until the pattern or the lookaround they belong to matches.
     *
     * @param base
     *            the height of the stack below which choices belong to the caller
     * @return false when every path has failed
     */
    private boolean match(int pc, int cursor, int base) {
        int[] code = program.code();
        RegExpCharacterSet[] sets = program.sets();
        while (true) {
            // An instruction that matches continues the loop. One that does not leaves the switch.
            switch (code[pc]) {
                case RegExpProgram.CHAR -> {
                    if (cursor < inputLength && at(cursor) == code[pc + 1]) {
                        cursor += Character.charCount(code[pc + 1]);
                        pc += 2;
                        continue;
                    }
                }
                case RegExpProgram.SET -> {
                    if (cursor < inputLength) {
                        int character = at(cursor);
                        if (sets[code[pc + 1]].contains(character)) {
                            cursor += Character.charCount(character);
                            pc += 2;
                            continue;
                        }
                    }
                }
                case RegExpProgram.RUN -> {
                    int end = scan(sets[code[pc + 1]], cursor, code[pc + 3], true);
                    int last = skip(cursor, code[pc + 2], end);
                    poll(end - cursor);
                    if (last <= end) {
                        cursor = end;
                        finishRun(pc + 5, last, end, code[pc + 4] != 0);
                        pc += 5;
                        continue;
                    }
                }
                case RegExpProgram.SPLIT -> {
                    choose(code[pc + 2], cursor, cursor);
                    pc = code[pc + 1];
                    continue;
                }
                case RegExpProgram.GOTO -> {
                    pc = code[pc + 1];
                    continue;
                }
                case RegExpProgram.SAVE -> {
                    store(code[pc + 1], cursor);
                    pc += 2;
                    continue;
                }
                case RegExpProgram.EITHER -> {
                    if (cursor < inputLength) {
                        int character = at(cursor);
                        if (character == code[pc + 1] || character == code[pc + 2]) {
                            cursor += Character.charCount(character);
                            pc += 3;
                            continue;
                        }
                    }
                }
                case RegExpProgram.PAIR -> {
                    if (cursor + 1 < inputLength && input.charAt(cursor) == code[pc + 1]
                            && input.charAt(cursor + 1) == code[pc + 2]) {
                        cursor += 2;
                        pc += 3;
                        continue;
                    }
                }
                case RegExpProgram.LINE_START -> {
                    if (cursor == 0) {
                        pc++;
                        continue;
                    }
                }
                case RegExpProgram.LINE_START_MULTILINE -> {
                    if (startsLine(input, cursor)) {
                        pc++;
                        continue;
                    }
                }
                case RegExpProgram.LINE_END -> {
                    if (cursor == inputLength) {
                        pc++;
                        continue;
                    }
                }
                case RegExpProgram.LINE_END_MULTILINE -> {
                    if (endsLine(input, cursor)) {
                        pc++;
                        continue;
                    }
                }
                case RegExpProgram.WORD_BOUNDARY -> {
                    if (isBoundary(input, cursor, code[pc + 2] != 0) == (code[pc + 1] == 0)) {
                        pc += 3;
                        continue;
                    }
                }
                case RegExpProgram.BACK_REFERENCE -> {
                    int next = matchBackReference(code[pc + 1], cursor, code[pc + 2] != 0, code[pc + 3] != 0);
                    if (next >= 0) {
                        cursor = next;
                        pc += 4;
                        continue;
                    }
                }
                case RegExpProgram.LOOKAROUND -> {
                    if (matchLookaround(pc + 3, cursor, code[pc + 1] != 0)) {
                        pc = code[pc + 2];
                        continue;
                    }
                }
                case RegExpProgram.CLEAR -> {
                    clear(code[pc + 1], code[pc + 2]);
                    pc += 3;
                    continue;
                }
                case RegExpProgram.STORE -> {
                    store(code[pc + 1], code[pc + 2]);
                    pc += 3;
                    continue;
                }
                case RegExpProgram.LOOP -> {
                    pc = countDown(code[pc + 1]) != 0 ? code[pc + 2] : pc + 3;
                    continue;
                }
                case RegExpProgram.CHECK_ADVANCE -> {
                    if (advances(code[pc + 1], cursor)) {
                        pc += 2;
                        continue;
                    }
                }
                case RegExpProgram.PREVIOUS -> {
                    if (cursor > 0) {
                        cursor = previous(cursor);
                        pc++;
                        continue;
                    }
                }
                case RegExpProgram.MATCH -> {
                    return true;
                }
                default -> {
                    // FAIL
                }
            }
            pc = backtrack(base);
            if (pc < 0) {
                return false;
            }
            cursor = position;
        }
    }

    /** The position after the text of a capture, or before it when matching backward; -1 when the text differs. */
    int matchBackReference(int group, int position, boolean ignoreCase, boolean backward) {
        int slot = resolveNamedGroup(group) * 2;
        int start = state[slot];
        int length = state[slot + 1] - start;
        // A capture that has not finished matches the empty string.
        if (start < 0 || state[slot + 1] < 0 || length <= 0) {
            return position;
        }
        // Characters that differ only in case have the same length.
        int from = backward ? position - length : position;
        if (from < 0 || length > inputLength - from || isInsidePair(from) || isInsidePair(from + length)) {
            return -1;
        }
        for (int i = 0; i < length;) {
            int captured = at(start + i);
            int current = at(from + i);
            if (captured != current && (!ignoreCase || RegExpCharacterSet.canonicalize(captured,
                    unicode) != RegExpCharacterSet.canonicalize(current, unicode))) {
                return -1;
            }
            i += Character.charCount(captured);
        }
        return backward ? from : position + length;
    }

    /** Match the body of a lookaround. Only a positive one that matches keeps the captures its body has set. */
    boolean matchLookaround(int body, int position, boolean negative) {
        int height = stackTop;
        // Whether the latest choice, if there is one, has its copy of the state already.
        boolean saved = height == 0 || stack[height - 1] == SAVED_STATE;
        saveState();
        int base = stackTop;
        int skipped = skippedSteps;
        skippedSteps = 0;
        boolean matched = compiled == null
                ? match(body, position, base)
                : compiled.match(this, input, body, position, base);
        // The choices of the body go with it.
        stackTop = base;
        skippedSteps = skipped;
        if (negative || !matched) {
            restoreState();
        } else if (saved) {
            stackTop = height;
        }
        return matched != negative;
    }

    void poll(int work) {
        interruptCountdown = poll(interruptProbe, interruptCountdown, work);
    }

    /** The start of the character before a position. */
    int previous(int position) {
        return isInsidePair(position - 1) ? position - 2 : position - 1;
    }

    private void reserve(int size) {
        if (stack == null) {
            // Many patterns never need the stack.
            stack = new int[Math.max(INITIAL_STACK_SIZE, size)];
        } else if (size > stack.length - stackTop) {
            if (size > MAX_STACK_SIZE - stackTop) {
                throw new JSRangeErrorException("regular expression execution exceeded the backtracking stack limit");
            }
            stack = Arrays.copyOf(stack, Math.min(MAX_STACK_SIZE, Math.max(stack.length * 2, stackTop + size)));
        }
    }

    /** Start another attempt to match. */
    void reset() {
        Arrays.fill(state, -1);
    }

    /** The group a named back reference means: names can repeat in alternatives, of which at most one has matched. */
    private int resolveNamedGroup(int group) {
        String[] names = program.groupNames();
        if (names == null || group >= names.length || names[group] == null) {
            return group;
        }
        for (int other = Math.min(names.length, program.captureCount()) - 1; other > 0; other--) {
            if (names[group].equals(names[other]) && state[other * 2] >= 0 && state[other * 2 + 1] >= 0) {
                return other;
            }
        }
        return group;
    }

    private void restoreState() {
        stackTop -= state.length + 1;
        System.arraycopy(stack, stackTop, state, 0, state.length);
    }

    private void saveState() {
        reserve(state.length + 1);
        System.arraycopy(state, 0, stack, stackTop, state.length);
        stackTop += state.length + 1;
        stack[stackTop - 1] = SAVED_STATE;
    }

    /**
     * The end of the longest sequence of characters from a position that are all in the set, or all outside it.
     *
     * @param maximum
     *            the most characters to take
     * @param member
     *            whether the characters are in the set
     */
    int scan(RegExpCharacterSet set, int from, int maximum, boolean member) {
        return unicode
                ? scanCodePoints(input, set, from, maximum, member)
                : scanUnits(input, set, from, maximum, member);
    }

    /** The position a number of characters further on, or a position after {@code limit} when that comes first. */
    int skip(int position, int characters, int limit) {
        if (characters > limit - position) {
            return limit + 1;
        }
        if (!unicode) {
            return position + characters;
        }
        for (int i = 0; i < characters; i++) {
            if (position >= limit) {
                return limit + 1;
            }
            position += Character.charCount(input.codePointAt(position));
        }
        return position;
    }

    private void spend(long steps) {
        backtrackSteps += steps;
        checkBacktrackLimit(backtrackLimit, backtrackSteps);
    }

    /**
     * Change a slot. The first change after a choice saves the whole state for that choice, so choices with the same
     * state share one copy and the stack grows by at most one copy for each choice.
     */
    void store(int slot, int value) {
        if (stackTop > 0 && stack[stackTop - 1] != SAVED_STATE) {
            saveState();
        }
        state[slot] = value;
    }

    static void checkBacktrackLimit(long limit, long steps) {
        if (limit > 0 && steps > limit) {
            throw new JSRangeErrorException("regular expression execution exceeded the backtracking limit");
        }
    }

    /** The matcher of one search with generated code. */
    static RegExpMatcher create(RegExpProgram program, CompiledRegExpProgram compiled, String input,
            long backtrackLimit, Runnable interruptProbe) {
        return new RegExpMatcher(program, compiled, input, backtrackLimit, interruptProbe);
    }

    static boolean endsLine(String input, int position) {
        return position == input.length() || UnicodeData.isLineTerminator(input.charAt(position));
    }

    /**
     * Search for the first match.
     *
     * @return the offsets of {@link #createOffsets}, or null when there is no match
     */
    static int[] find(RegExpProgram program, String input, int startIndex, long backtrackLimit,
            Runnable interruptProbe) {
        if (program.sequence()) {
            return findSequence(program, input, startIndex, backtrackLimit, interruptProbe);
        }
        RegExpMatcher matcher = new RegExpMatcher(program, null, input, backtrackLimit, interruptProbe);
        // A search that would start inside a character starts at it.
        int position = matcher.isInsidePair(startIndex) ? startIndex - 1 : startIndex;
        if (program.anchored() && position > 0) {
            return null;
        }
        int last = program.sticky() || program.anchored() ? position : matcher.inputLength;
        while (true) {
            if (program.first() != null && position < last) {
                int candidate = matcher.scan(program.first(), position, Integer.MAX_VALUE, false);
                matcher.poll(candidate - position);
                position = candidate;
            }
            matcher.poll(1);
            matcher.reset();
            if (matcher.match(0, position, 0)) {
                return matcher.createOffsets();
            }
            if (program.leadingRun() != null) {
                position = matcher.scan(program.leadingRun(), position, Integer.MAX_VALUE, true);
            }
            if (position >= last) {
                return null;
            }
            position = matcher.skip(position, 1, last);
        }
    }

    /**
     * A successful sequence writes every offset. A retry preserves the prefix and rewrites every offset touched by the
     * suffix, so the result array needs no snapshot. Keep both budgets local so that eliminating the matcher allocation
     * does not depend on C2 inlining the search and the dispatch loop together.
     */
    private static int[] findSequence(RegExpProgram program, String input, int start, long backtrackLimit,
            Runnable interruptProbe) {
        if (program.anchored() && start > 0) {
            return null;
        }
        int[] code = program.code();
        RegExpCharacterSet[] sets = program.sets();
        int[] offsets = new int[program.stateSize()];
        int length = input.length();
        int last = program.sticky() || program.anchored() ? start : length;
        long countdown = INTERRUPT_POLL_INTERVAL;
        long steps = 0;
        while (true) {
            if (program.first() != null && start < last) {
                int candidate = scanUnits(input, program.first(), start, Integer.MAX_VALUE, false);
                countdown = poll(interruptProbe, countdown, candidate - start);
                start = candidate;
            }
            countdown = poll(interruptProbe, countdown, 1);
            int skipped = 0;
            int prefixSkipped = 0;
            int resume = 0;
            int minimum = 0;
            int end = 0;
            int position = start;
            int pc = 0;
            while (true) {
                // Adjacent captures can start or end at the same position. Save them all in one dispatch.
                int operation = code[pc++];
                while (operation == RegExpProgram.SAVE) {
                    offsets[code[pc++]] = position;
                    operation = code[pc++];
                }
                switch (operation) {
                    case RegExpProgram.CHAR -> {
                        if (position < length && input.charAt(position) == code[pc]) {
                            position++;
                            pc++;
                            continue;
                        }
                    }
                    case RegExpProgram.SET -> {
                        if (position < length && sets[code[pc]].contains(input.charAt(position))) {
                            position++;
                            pc++;
                            continue;
                        }
                    }
                    case RegExpProgram.RUN -> {
                        int next = scanUnits(input, sets[code[pc]], position, code[pc + 2], true);
                        countdown = poll(interruptProbe, countdown, next - position);
                        int extra = next - position - code[pc + 1];
                        if (extra >= 0) {
                            if (extra > 0 && code[pc + 3] == 0) {
                                resume = pc + 4;
                                minimum = next - extra;
                                end = next;
                                prefixSkipped = skipped;
                                skipped = 0;
                            } else {
                                skipped += extra;
                            }
                            position = next;
                            pc += 4;
                            continue;
                        }
                    }
                    case RegExpProgram.LINE_START -> {
                        if (position == 0) {
                            continue;
                        }
                    }
                    case RegExpProgram.LINE_END -> {
                        if (position == length) {
                            continue;
                        }
                    }
                    case RegExpProgram.MATCH -> {
                        return offsets;
                    }
                    default -> throw new AssertionError();
                }
                // As in backtrack, charge the suffix on each failure but the prefix only if every retry fails.
                steps += skipped;
                if (end == minimum) {
                    checkBacktrackLimit(backtrackLimit, steps);
                    break;
                }
                steps++;
                checkBacktrackLimit(backtrackLimit, steps);
                countdown = poll(interruptProbe, countdown, 1);
                position = --end;
                pc = resume;
                skipped = end == minimum ? prefixSkipped : 0;
            }
            if (program.leadingRun() != null) {
                start = scanUnits(input, program.leadingRun(), start, Integer.MAX_VALUE, true);
            }
            if (start >= last) {
                return null;
            }
            start++;
        }
    }

    /** Whether a word starts or ends at a position. */
    static boolean isBoundary(String input, int position, boolean ignoreCase) {
        return isWordCharacter(input, position - 1, ignoreCase) != isWordCharacter(input, position, ignoreCase);
    }

    private static boolean isWordCharacter(String input, int position, boolean ignoreCase) {
        if (position < 0 || position >= input.length()) {
            return false;
        }
        // No word character has surrogates.
        int character = input.charAt(position);
        // The long s and the Kelvin sign fold to ASCII letters. The compiler asks for this in Unicode mode only.
        return UnicodeData.isWordChar(character) || ignoreCase && (character == 0x017F || character == 0x212A);
    }

    static long poll(Runnable interruptProbe, long countdown, int work) {
        if (countdown > work) {
            return countdown - work;
        }
        if (interruptProbe != null) {
            interruptProbe.run();
        }
        return INTERRUPT_POLL_INTERVAL;
    }

    private static int scanCodePoints(String input, RegExpCharacterSet set, int position, int maximum, boolean member) {
        for (int left = maximum; left > 0 && position < input.length(); left--) {
            int character = input.codePointAt(position);
            if (set.contains(character) != member) {
                break;
            }
            position += Character.charCount(character);
        }
        return position;
    }

    private static int scanUnits(String input, RegExpCharacterSet set, int position, int maximum, boolean member) {
        int limit = position + Math.min(maximum, input.length() - position);
        while (position < limit && set.contains(input.charAt(position)) == member) {
            position++;
        }
        return position;
    }

    static boolean startsLine(String input, int position) {
        return position == 0 || UnicodeData.isLineTerminator(input.charAt(position - 1));
    }
}
