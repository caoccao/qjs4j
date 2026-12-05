/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.regexp;

import static com.caoccao.qjs4j.regexp.RegExpBytecode.readU16;
import static com.caoccao.qjs4j.regexp.RegExpBytecode.readU32;
import static com.caoccao.qjs4j.regexp.RegExpEngine.INTERRUPT_POLL_INTERVAL;
import com.caoccao.qjs4j.regexp.RegExpEngine.MatchResult;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.unicode.CharacterProperties;
import com.caoccao.qjs4j.unicode.UnicodeData;
import java.util.Arrays;
import java.util.Objects;

/** The captures, input cursor and backtracking budget of one RegExp execution. */
final class RegExpMatcher {
    /**
     * Ints per entry on the backtrack stack: {@code pc}, {@code pos}, {@code stateOffset}.
     * <p>
     * Saved state lives in {@link #stateData} and is written only when it actually changes, so an entry is 12 bytes and
     * the budget buys a comparable amount of backtracking to V8's. Captures and registers held inline in every entry,
     * sized for 16 registers, would cost {@code 3 + 2 * captureCount + 16} ints per backtrack point — 84 bytes for a
     * group-less pattern, against the 4 bytes of a V8 slot. Test262's {@code property-escapes} tests match a greedy
     * {@code +} against every code point in Unicode, ~1.11 million backtrack points, which at 84 bytes each is ~93 MiB:
     * above V8's whole 64 MiB budget, for a pattern V8 matches comfortably.
     * <p>
     * A state is {@code 2 * captureCount + registerCount} ints, with the real register count the compiler reports
     * rather than a fixed 16: almost no pattern allocates any registers — only the zero-advance check does. Together
     * the compact entry and the sized state are what let {@code /^([\s\S])+$/u}, which dirties state on every iteration
     * and so cannot share a saved copy, match the same subject V8 matches.
     */
    private static final int BACKTRACK_ENTRY_SIZE = 3;
    private static final int INITIAL_BACKTRACK_ENTRIES = 64;
    private static final int INITIAL_SAVED_STATES = 4;
    /**
     * Hard cap on the backtracking stack, in bytes — V8's {@code RegExpStack::kMaximumStackSize}, {@code 64 * MB} in
     * {@code src/regexp/regexp-stack.h}.
     * <p>
     * A cap in <em>entries</em> is not a memory bound and does not correspond to anything V8 has: V8 bounds the bytes
     * and lets the entry count fall out of the frame size. Counting entries instead made the budget mean different
     * things for different patterns — at 2<sup>20</sup> entries a one-group pattern reserved 21 ints each and a
     * 100,000-group pattern 200,019 — and it silently set the real ceiling far below V8's for ordinary patterns.
     *
     * @see #MAX_BACKTRACK_INTS
     */
    private static final int MAX_BACKTRACK_BYTES = 64 * 1024 * 1024;
    /**
     * {@link #MAX_BACKTRACK_BYTES} expressed in {@code int} slots, which is what the two stacks are measured in. The
     * entry stack and the saved-state store share this one budget.
     */
    private static final int MAX_BACKTRACK_INTS = MAX_BACKTRACK_BYTES / Integer.BYTES;

    // The backtrack stack proper: BACKTRACK_ENTRY_SIZE ints per entry, [pc, pos, stateOffset].
    private int[] backtrackData;
    /**
     * Budget of backtracking steps for this match attempt; 0 means unbounded.
     */
    private final long backtrackLimit;
    /**
     * Backtracking steps consumed so far.
     */
    private long backtrackSteps;
    private int backtrackTop;
    private final int captureCount;
    private final int[] captureEnds;
    private final int[] captureStarts;
    private final int[] codePoints;
    private final String[] groupNames;
    private final String input;
    private final int inputLength;
    /**
     * Steps left before the next call to {@link #interruptProbe}.
     */
    private int interruptCountdown = INTERRUPT_POLL_INTERVAL;
    /**
     * The host's interrupt and deadline check, or null.
     */
    private final Runnable interruptProbe;
    private int lastStateOffset;
    private int pos; // Current position in code points
    private final RegExpBytecode program;
    /**
     * Registers this pattern allocated, from the compiler. Sized to what the pattern uses rather than to
     * {@link RegExpBytecode.ExecutionLimits#MAX_REGISTERS}: the saved state is copied on every backtrack point where
     * state changed, and 16 registers is 64 bytes per point that almost no pattern needs.
     */
    private final int registerCount;
    private final int[] registers; // Registers for loop counters and position tracking (QuickJS
    // capture[2*captureCount+...])
    // Saved captures and registers, appended only when they have actually changed since the
    // last save. Consecutive entries with unmodified state share one copy by pointing at the
    // same offset, which is what keeps a greedy loop's backtrack points at 12 bytes each.
    private int[] stateData;
    private boolean stateDirty; // true if captures/registers modified since last state save
    /**
     * Ints per saved state: {@code captureCount * 2 + registerCount}.
     */
    private final int stateSize;
    private int stateTop;
    private final boolean unicode;

    private RegExpMatcher(RegExpBytecode program, String input, int[] codePoints, long backtrackLimit,
            Runnable interruptProbe) {
        this.program = program;
        this.input = input;
        this.codePoints = codePoints;
        this.unicode = codePoints != null;
        this.inputLength = unicode ? codePoints.length : input.length();
        this.backtrackLimit = backtrackLimit;
        this.interruptProbe = interruptProbe;
        this.registerCount = Math.max(0,
                Math.min(program.registerCount(), RegExpBytecode.ExecutionLimits.MAX_REGISTERS));
        this.captureCount = program.captureCount();
        this.groupNames = program.groupNames();
        this.captureStarts = new int[captureCount];
        this.captureEnds = new int[captureCount];
        this.registers = new int[registerCount];
        this.stateSize = captureCount * 2 + registerCount;
        this.stateDirty = true;
    }

    /**
     * ES spec Canonicalize for case-insensitive matching. Non-Unicode mode: toUpperCase, but if ch >= 128 and result <
     * 128, return ch unchanged. Unicode mode: simple case fold.
     */
    private int canonicalize(int ch) {
        if (unicode) {
            return CharacterProperties.caseFold(ch);
        }
        int upper = Character.toUpperCase(ch);
        // ES2024 22.2.2.8.2: if ch >= 128 and upper < 128, return ch unchanged
        if (ch >= 128 && upper < 128) {
            return ch;
        }
        return upper;
    }

    private int charOffset(int from, int to, int offset) {
        if (!unicode) {
            return to;
        }
        for (int i = from; i < to && i < inputLength; i++) {
            offset += Character.charCount(inputAt(i));
        }
        return offset;
    }

    private boolean codePointEqualsIgnoreCaseUnicode(int leftCodePoint, int rightCodePoint) {
        if (leftCodePoint == rightCodePoint) {
            return true;
        }
        // U+0130 and U+0131 fold only to themselves under simple case folding (their i/I foldings are Turkic),
        // but Java's case-insensitive comparison relates them to i and I: /[İ]/iu matched "i", as V8 does not.
        if (leftCodePoint == 0x0130 || leftCodePoint == 0x0131 || rightCodePoint == 0x0130
                || rightCodePoint == 0x0131) {
            return false;
        }
        String leftString = new String(Character.toChars(leftCodePoint));
        String rightString = new String(Character.toChars(rightCodePoint));
        return leftString.equalsIgnoreCase(rightString);
    }

    private void copyCapturesFrom(RegExpMatcher other) {
        stateDirty = true;
        System.arraycopy(other.captureStarts, 0, captureStarts, 0, captureCount);
        System.arraycopy(other.captureEnds, 0, captureEnds, 0, captureCount);
    }

    private MatchResult createResult() {
        // Save the end position of the overall match (capture group 0)
        if (captureCount > 0) {
            captureEnds[0] = pos;
        }

        int startIndex = captureCount > 0 ? captureStarts[0] : -1;
        int endIndex = captureCount > 0 ? captureEnds[0] : -1;

        String[] captures = new String[captureCount];
        int[][] indices = new int[captureCount][2];

        for (int i = 0; i < captureCount; i++) {
            if (captureStarts[i] >= 0 && captureEnds[i] >= 0) {
                int start = captureStarts[i];
                int end = captureEnds[i];

                int charStart = charOffset(0, start, 0);
                int charEnd = charOffset(start, end, charStart);

                captures[i] = input.substring(charStart, charEnd);
                indices[i][0] = charStart;
                indices[i][1] = charEnd;
            } else {
                indices[i][0] = -1;
                indices[i][1] = -1;
            }
        }

        return new MatchResult(true, startIndex, endIndex, captures, indices);
    }

    /**
     * Execute the bytecode starting from the given instruction pointer.
     */
    private boolean execute(int start, int end, boolean assertionBody) {
        byte[] bc = program.instructions();
        int pc = start;
        resetBacktrack();

        while (true) {
            match : while (pc < end) {
                int op = bc[pc] & 0xFF;

                switch (op) {
                    case RegExpOpcodeCodes.CHAR, RegExpOpcodeCodes.CHAR_I -> {
                        if (!matchChar(readU16(bc, pc + 1), op == RegExpOpcodeCodes.CHAR_I)) {
                            break match;
                        }
                        pc += 3;
                    }
                    case RegExpOpcodeCodes.CHAR32, RegExpOpcodeCodes.CHAR32_I -> {
                        if (!matchChar(readU32(bc, pc + 1), op == RegExpOpcodeCodes.CHAR32_I)) {
                            break match;
                        }
                        pc += 5;
                    }

                    case RegExpOpcodeCodes.DOT -> {
                        if (!matchDot()) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.ANY -> {
                        if (!matchAny()) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.LINE_START, RegExpOpcodeCodes.LINE_START_M -> {
                        if (!matchLineStart(op == RegExpOpcodeCodes.LINE_START_M)) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.LINE_END, RegExpOpcodeCodes.LINE_END_M -> {
                        if (!matchLineEnd(op == RegExpOpcodeCodes.LINE_END_M)) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.MATCH -> {
                        return true;
                    }

                    case RegExpOpcodeCodes.LOOKAHEAD, RegExpOpcodeCodes.LOOKBEHIND,
                            RegExpOpcodeCodes.NEGATIVE_LOOKAHEAD, RegExpOpcodeCodes.NEGATIVE_LOOKBEHIND -> {
                        int len = readU32(bc, pc + 1);
                        RegExpMatcher assertion = executeAssertion(pc + 5, len, end);
                        boolean negative = op == RegExpOpcodeCodes.NEGATIVE_LOOKAHEAD
                                || op == RegExpOpcodeCodes.NEGATIVE_LOOKBEHIND;
                        if ((assertion != null) == negative) {
                            break match;
                        }
                        if (assertion != null) {
                            copyCapturesFrom(assertion);
                        }
                        pc += 5 + len;
                    }

                    case RegExpOpcodeCodes.LOOKAHEAD_MATCH, RegExpOpcodeCodes.NEGATIVE_LOOKAHEAD_MATCH,
                            RegExpOpcodeCodes.LOOKBEHIND_MATCH, RegExpOpcodeCodes.NEGATIVE_LOOKBEHIND_MATCH -> {
                        return true;
                    }

                    case RegExpOpcodeCodes.SAVE_START -> {
                        int captureIndex = readU16(bc, pc + 1);
                        saveStart(captureIndex);
                        pc += 3;
                    }

                    case RegExpOpcodeCodes.SAVE_END -> {
                        int captureIndex = readU16(bc, pc + 1);
                        saveEnd(captureIndex);
                        pc += 3;
                    }

                    case RegExpOpcodeCodes.RANGE, RegExpOpcodeCodes.RANGE_I, RegExpOpcodeCodes.NOT_RANGE,
                            RegExpOpcodeCodes.NOT_RANGE_I -> {
                        // The size of a large Unicode class can exceed 16 bits.
                        int length = readU32(bc, pc + 1);
                        boolean ignoreCase = op == RegExpOpcodeCodes.RANGE_I || op == RegExpOpcodeCodes.NOT_RANGE_I;
                        boolean negated = op == RegExpOpcodeCodes.NOT_RANGE || op == RegExpOpcodeCodes.NOT_RANGE_I;
                        if (!matchRange(bc, pc + 5, ignoreCase, negated)) {
                            break match;
                        }
                        pc += 5 + length;
                    }
                    case RegExpOpcodeCodes.SPACE, RegExpOpcodeCodes.NOT_SPACE -> {
                        if (!matchSpace(op == RegExpOpcodeCodes.NOT_SPACE)) {
                            break match;
                        }
                        pc++;
                    }
                    case RegExpOpcodeCodes.BACK_REFERENCE, RegExpOpcodeCodes.BACK_REFERENCE_I,
                            RegExpOpcodeCodes.BACKWARD_BACK_REFERENCE, RegExpOpcodeCodes.BACKWARD_BACK_REFERENCE_I -> {
                        boolean backward = op == RegExpOpcodeCodes.BACKWARD_BACK_REFERENCE
                                || op == RegExpOpcodeCodes.BACKWARD_BACK_REFERENCE_I;
                        boolean folded = op == RegExpOpcodeCodes.BACK_REFERENCE_I
                                || op == RegExpOpcodeCodes.BACKWARD_BACK_REFERENCE_I;
                        if (!matchBackReference(readU16(bc, pc + 1), folded, backward)) {
                            break match;
                        }
                        pc += 3;
                    }

                    case RegExpOpcodeCodes.GOTO -> {
                        int offset = readU32(bc, pc + 1);
                        pc += 5 + offset;
                    }

                    case RegExpOpcodeCodes.WORD_BOUNDARY, RegExpOpcodeCodes.WORD_BOUNDARY_I -> {
                        if (!matchWordBoundary(op == RegExpOpcodeCodes.WORD_BOUNDARY_I)) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.NOT_WORD_BOUNDARY, RegExpOpcodeCodes.NOT_WORD_BOUNDARY_I -> {
                        if (!matchNotWordBoundary(op == RegExpOpcodeCodes.NOT_WORD_BOUNDARY_I)) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.SPLIT_GOTO_FIRST -> {
                        int offset = readU32(bc, pc + 1);
                        pushBacktrack(pc + 5);
                        pc = pc + 5 + offset;
                    }

                    case RegExpOpcodeCodes.SPLIT_NEXT_FIRST -> {
                        int offset = readU32(bc, pc + 1);
                        pushBacktrack(pc + 5 + offset);
                        pc += 5;
                    }

                    case RegExpOpcodeCodes.SET_I32 -> {
                        int register = bc[pc + 1] & 0xFF;
                        stateDirty = true;
                        registers[register] = readU32(bc, pc + 2);
                        pc += 6;
                    }

                    case RegExpOpcodeCodes.LOOP -> {
                        int register = bc[pc + 1] & 0xFF;
                        stateDirty = true;
                        pc += --registers[register] != 0 ? 6 + readU32(bc, pc + 2) : 6;
                        pollInterrupt();
                    }

                    case RegExpOpcodeCodes.SET_CHAR_POS -> {
                        int regIdx = bc[pc + 1] & 0xFF;
                        if (regIdx < registers.length) {
                            stateDirty = true;
                            registers[regIdx] = pos;
                        }
                        pc += 2;
                    }

                    case RegExpOpcodeCodes.CHECK_ADVANCE -> {
                        int regIdx = bc[pc + 1] & 0xFF;
                        if (regIdx < registers.length && registers[regIdx] == pos) {
                            break match;
                        }
                        pc += 2;
                    }

                    case RegExpOpcodeCodes.PREV -> {
                        if (!movePrevious()) {
                            break match;
                        }
                        pc += 1;
                    }

                    case RegExpOpcodeCodes.SAVE_RESET -> {
                        int startCapture = readU16(bc, pc + 1);
                        int endCapture = readU16(bc, pc + 3);
                        stateDirty = true;
                        for (int i = startCapture; i <= endCapture && i < captureCount; i++) {
                            captureStarts[i] = -1;
                            captureEnds[i] = -1;
                        }
                        pc += 5;
                    }

                    default -> {
                        break match;
                    }
                }
            }
            if (pc == end && assertionBody) {
                return true;
            }
            if (!hasBacktrack()) {
                return false;
            }
            pc = popBacktrack();
        }
    }

    private RegExpMatcher executeAssertion(int start, int length, int enclosingEnd) {
        // The closing opcode is the assertion's success boundary. Its jumps are relative,
        // so nested assertions can execute the same instruction array as the outer match.
        int end = start;
        if (length > 0) {
            Objects.checkFromIndexSize(start, length, enclosingEnd);
            end = start + length - 1;
        }
        RegExpMatcher nested = new RegExpMatcher(program, input, codePoints, remainingBacktrackBudget(),
                interruptProbe);
        nested.pos = pos;
        nested.copyCapturesFrom(this);
        try {
            return nested.execute(start, end, true) ? nested : null;
        } finally {
            backtrackSteps += nested.backtrackSteps;
        }
    }

    /**
     * Double an int stack, refusing to let the two stacks together exceed {@link #MAX_BACKTRACK_INTS}.
     * <p>
     * The two share one budget because they are two halves of the same structure; bounding them separately would let
     * the pair reach twice V8's ceiling.
     *
     * @param array
     *            the stack to grow
     * @param required
     *            the length it must reach
     * @param otherLength
     *            the length of the other stack, which shares the budget
     * @return the grown array
     * @throws JSRangeErrorException
     *             when the budget cannot accommodate {@code required}
     */
    private int[] growWithinBudget(int[] array, int required, int otherLength) {
        // Computed in long: required and otherLength are both ints, but their sum is not
        // guaranteed to be, and a wrapped sum would silently pass the check.
        long budget = MAX_BACKTRACK_INTS - (long) otherLength;
        if ((long) required > budget) {
            throw new JSRangeErrorException("regular expression execution exceeded the backtracking stack limit");
        }
        long grown = Math.max((long) array.length * 2, required);
        return Arrays.copyOf(array, (int) Math.min(budget, grown));
    }

    private boolean hasBacktrack() {
        return backtrackTop > 0;
    }

    private int inputAt(int index) {
        return unicode ? codePoints[index] : input.charAt(index);
    }

    private boolean isInFoldedRanges(byte[] bc, int offset, int numRanges, int ch) {
        int canonCh = canonicalize(ch);
        for (int i = 0; i < numRanges; i++) {
            int start = readU32(bc, offset);
            int end = readU32(bc, offset + 4);
            offset += 8;

            int canonStart = canonicalize(start);
            int canonEnd = canonicalize(end);
            if ((canonCh >= canonStart && canonCh <= canonEnd)
                    || (unicode && start == end && codePointEqualsIgnoreCaseUnicode(ch, start))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Test a code point against sorted, disjoint inclusive ranges encoded in bytecode.
     */
    private boolean isInSortedRanges(byte[] bc, int offset, int numRanges, int ch) {
        int low = 0;
        int high = numRanges - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int rangeOffset = offset + middle * 8;
            int start = readU32(bc, rangeOffset);
            if (ch < start) {
                high = middle - 1;
                continue;
            }
            int end = readU32(bc, rangeOffset + 4);
            if (ch > end) {
                low = middle + 1;
                continue;
            }
            return true;
        }
        return false;
    }

    private boolean isWordChar(int ch, boolean ignoreCase) {
        // Word characters: [a-zA-Z0-9_]
        if (ch < 256) {
            return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '_';
        }
        // For Unicode mode with ignore case, handle special characters
        // 0x017f: Latin Small Letter Long S
        // 0x212a: Kelvin Sign
        return ignoreCase && (ch == 0x017f || ch == 0x212a);
    }

    private boolean matchAny() {
        if (pos >= inputLength) {
            return false;
        }
        pos++;
        return true;
    }

    private boolean matchBackReference(int groupNum, boolean ignoreCase, boolean backward) {
        groupNum = resolveNamedBackReferenceGroup(groupNum);
        if (groupNum >= captureCount || captureStarts[groupNum] == -1 || captureEnds[groupNum] == -1) {
            return true;
        }
        int start = captureStarts[groupNum];
        int length = captureEnds[groupNum] - start;
        if (backward && length <= 0) {
            return true;
        }
        if (backward ? length > pos : length > inputLength - pos) {
            return false;
        }
        int inputStart = backward ? pos - length : pos;
        for (int i = 0; i < length; i++) {
            int captured = inputAt(start + i);
            int current = inputAt(inputStart + i);
            if (captured != current && (!ignoreCase || canonicalize(captured) != canonicalize(current))) {
                return false;
            }
        }
        pos = backward ? inputStart : pos + length;
        return true;
    }

    private boolean matchChar(int ch, boolean ignoreCase) {
        if (pos >= inputLength) {
            return false;
        }
        if (!unicode && ch > 0xFFFF) {
            if (pos + 1 >= inputLength || inputAt(pos) != Character.highSurrogate(ch)
                    || inputAt(pos + 1) != Character.lowSurrogate(ch)) {
                return false;
            }
            pos += 2;
            return true;
        }
        int current = inputAt(pos);
        if (current != ch && (!ignoreCase || canonicalize(current) != canonicalize(ch))) {
            return false;
        }
        pos++;
        return true;
    }

    private boolean matchDot() {
        if (pos >= inputLength) {
            return false;
        }
        int ch = inputAt(pos);
        // Dot matches everything except line terminators
        if (UnicodeData.isLineTerminator(ch)) {
            return false;
        }
        pos++;
        return true;
    }

    private boolean matchLineEnd(boolean multilineMode) {
        if (pos >= inputLength) {
            return true;
        }
        return multilineMode && UnicodeData.isLineTerminator(inputAt(pos));
    }

    private boolean matchLineStart(boolean multilineMode) {
        if (pos == 0) {
            return true;
        }
        return multilineMode && pos < inputLength && UnicodeData.isLineTerminator(inputAt(pos - 1));
    }

    private boolean matchNotWordBoundary(boolean ignoreCase) {
        return !matchWordBoundary(ignoreCase);
    }

    private boolean matchRange(byte[] bc, int offset, boolean ignoreCase, boolean negated) {
        if (pos >= inputLength) {
            return false;
        }
        int ch = inputAt(pos);
        int count = readU32(bc, offset);
        boolean contains = ignoreCase
                ? isInFoldedRanges(bc, offset + 4, count, ch)
                : isInSortedRanges(bc, offset + 4, count, ch);
        if (contains == negated) {
            return false;
        }
        pos++;
        return true;
    }

    private boolean matchSpace(boolean negated) {
        if (pos >= inputLength) {
            return false;
        }
        int ch = inputAt(pos);
        // JavaScript whitespace: space, tab, line terminators, Unicode Zs category
        boolean space = ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\f' || ch == 0x0B || ch == 0x00A0
                || ch == 0xFEFF || ch == 0x2028 || ch == 0x2029 || Character.getType(ch) == Character.SPACE_SEPARATOR;
        if (space != negated) {
            pos++;
            return true;
        }
        return false;
    }

    private boolean matchWordBoundary(boolean ignoreCase) {
        boolean before = pos > 0 && isWordChar(inputAt(pos - 1), ignoreCase);
        boolean after = pos < inputLength && isWordChar(inputAt(pos), ignoreCase);
        return before != after;
    }

    private boolean movePrevious() {
        if (pos <= 0) {
            return false;
        }
        pos--;
        return true;
    }

    private void pollInterrupt() {
        if (interruptProbe != null && --interruptCountdown <= 0) {
            interruptCountdown = INTERRUPT_POLL_INTERVAL;
            interruptProbe.run();
        }
    }

    private int popBacktrack() {
        // The matcher is a backtracking engine, so a pattern like /(a+)+$/ takes time
        // exponential in the input length. Counting pops bounds that: the stack depth stays
        // small during exponential blow-up, so a depth limit alone would not catch it.
        if (backtrackLimit > 0 && ++backtrackSteps > backtrackLimit) {
            throw new JSRangeErrorException("regular expression execution exceeded the backtracking limit");
        }
        pollInterrupt();
        backtrackTop -= BACKTRACK_ENTRY_SIZE;
        int base = backtrackTop;
        pos = backtrackData[base + 1];
        int stateOffset = backtrackData[base + 2];
        System.arraycopy(stateData, stateOffset, captureStarts, 0, captureCount);
        System.arraycopy(stateData, stateOffset + captureCount, captureEnds, 0, captureCount);
        System.arraycopy(stateData, stateOffset + captureCount + captureCount, registers, 0, registerCount);
        // The popped entry no longer owns a slot in the saved-state store. Retain only the
        // states referenced by entries that remain on the stack. Offsets are non-decreasing —
        // an entry either appends a state or reuses the previous entry's — so the final entry
        // also references the final live state. Keeping the popped entry's state here would leak
        // one state on every pop/push cycle and make a shallow alternation accumulate saved
        // states for the whole match.
        if (backtrackTop == 0) {
            stateTop = 0;
            lastStateOffset = 0;
        } else {
            lastStateOffset = backtrackData[backtrackTop - BACKTRACK_ENTRY_SIZE + 2];
            stateTop = lastStateOffset + stateSize;
        }
        stateDirty = true;
        return backtrackData[base];
    }

    private void pushBacktrack(int pc) {
        if (backtrackData == null) {
            // Straight-line patterns and lookarounds never need either backtracking stack.
            backtrackData = new int[BACKTRACK_ENTRY_SIZE * INITIAL_BACKTRACK_ENTRIES];
            stateData = new int[stateSize * INITIAL_SAVED_STATES];
        }
        if (stateDirty || stateTop == 0) {
            if (stateTop + stateSize > stateData.length) {
                stateData = growWithinBudget(stateData, stateTop + stateSize, backtrackData.length);
            }
            lastStateOffset = stateTop;
            System.arraycopy(captureStarts, 0, stateData, stateTop, captureCount);
            System.arraycopy(captureEnds, 0, stateData, stateTop + captureCount, captureCount);
            System.arraycopy(registers, 0, stateData, stateTop + captureCount + captureCount, registerCount);
            stateTop += stateSize;
            stateDirty = false;
        }
        if (backtrackTop + BACKTRACK_ENTRY_SIZE > backtrackData.length) {
            backtrackData = growWithinBudget(backtrackData, backtrackTop + BACKTRACK_ENTRY_SIZE, stateData.length);
        }
        int base = backtrackTop;
        backtrackData[base] = pc;
        backtrackData[base + 1] = pos;
        backtrackData[base + 2] = lastStateOffset;
        backtrackTop += BACKTRACK_ENTRY_SIZE;
    }

    /**
     * Budget available to a nested match (a lookaround).
     *
     * @return the unspent part of this context's budget, or 0 when unbounded
     * @throws JSRangeErrorException
     *             when this context has already exhausted its budget
     */
    private long remainingBacktrackBudget() {
        if (backtrackLimit <= 0) {
            return 0;
        }
        long remaining = backtrackLimit - backtrackSteps;
        if (remaining <= 0) {
            throw new JSRangeErrorException("regular expression execution exceeded the backtracking limit");
        }
        return remaining;
    }

    private void reset(int startPos) {
        this.pos = startPos;
        Arrays.fill(captureStarts, -1);
        Arrays.fill(captureEnds, -1);
        if (captureCount > 0) {
            captureStarts[0] = startPos;
        }
        stateDirty = true;
    }

    /**
     * Discard both stacks before a match attempt.
     * <p>
     * The saved-state store has to be reset alongside the entry stack: leaving {@code stateTop} where the previous
     * attempt left it would make the next attempt append states above stale data and count them against the budget.
     */
    private void resetBacktrack() {
        backtrackTop = 0;
        stateTop = 0;
        lastStateOffset = 0;
        stateDirty = true;
    }

    private int resolveNamedBackReferenceGroup(int groupNum) {
        if (groupNames == null || groupNum <= 0 || groupNum >= captureCount || groupNum >= groupNames.length) {
            return groupNum;
        }
        String groupName = groupNames[groupNum];
        if (groupName == null) {
            return groupNum;
        }
        int resolvedGroupNum = groupNum;
        for (int captureIndex = groupNum + 1; captureIndex < captureCount
                && captureIndex < groupNames.length; captureIndex++) {
            if (!groupName.equals(groupNames[captureIndex])) {
                continue;
            }
            if (captureStarts[captureIndex] >= 0 && captureEnds[captureIndex] >= 0) {
                resolvedGroupNum = captureIndex;
            }
        }
        if (captureStarts[resolvedGroupNum] >= 0 && captureEnds[resolvedGroupNum] >= 0) {
            return resolvedGroupNum;
        }
        for (int captureIndex = groupNum - 1; captureIndex > 0 && captureIndex < groupNames.length; captureIndex--) {
            if (!groupName.equals(groupNames[captureIndex])) {
                continue;
            }
            if (captureStarts[captureIndex] >= 0 && captureEnds[captureIndex] >= 0) {
                return captureIndex;
            }
        }
        return groupNum;
    }

    private void saveEnd(int captureIndex) {
        if (captureIndex < captureCount) {
            stateDirty = true;
            captureEnds[captureIndex] = pos;
        }
    }

    private void saveStart(int captureIndex) {
        if (captureIndex < captureCount) {
            stateDirty = true;
            captureStarts[captureIndex] = pos;
        }
    }

    static MatchResult find(RegExpBytecode program, String input, int startIndex, long backtrackLimit,
            Runnable interruptProbe) {
        boolean unicode = program.isUnicode() || program.hasUnicodeSets();
        RegExpMatcher matcher = new RegExpMatcher(program, input, unicode ? input.codePoints().toArray() : null,
                backtrackLimit, interruptProbe);
        int first = unicode ? input.codePointCount(0, startIndex) : startIndex;
        int last = program.isSticky() ? first : matcher.inputLength;
        for (int pos = first; pos <= last; pos++) {
            matcher.pollInterrupt();
            matcher.reset(pos);
            if (matcher.execute(0, program.instructions().length, false)) {
                return matcher.createResult();
            }
        }
        return null;
    }
}
