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

import static com.caoccao.qjs4j.utils.regexp.RegExpBytecode.readU16;
import static com.caoccao.qjs4j.utils.regexp.RegExpBytecode.readU32;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Decodes the bytecode of a pattern into a {@link RegExpProgram}.
 * <p>
 * A greedy loop over one character, such as {@code [a-z]+} or {@code \d*}, becomes a single {@link RegExpProgram#RUN}.
 * The matcher can then scan the characters in a loop of its own and needs one backtrack entry for all of them.
 * <p>
 * Often it needs none. When what follows cannot start with a character of the run, giving characters back is futile:
 * the next character is then always one of the run's. {@code [a-z]+\d} is an example. V8 calls these loops atomic
 * ({@code AtomicLoopKind} in {@code src/regexp/regexp-nodes.h}).
 */
final class RegExpProgramDecoder {
    /**
     * Instructions to follow when looking for the characters a match can start with. A question that takes longer than
     * this goes unanswered, so decoding stays linear in the size of the pattern.
     */
    private static final int MAX_STEPS = 64;
    private static final int UNBOUNDED = Integer.MAX_VALUE;

    private final byte[] bytes;
    private final int captureCount;
    private int[] code;
    /** The index in {@link #code} of the instruction decoded from each byte offset, or -1. */
    private final int[] indexes;
    private int lastSetEnd;
    /** Where the instruction starts whose set is the last one in {@link #sets}. */
    private int lastSetStart;
    private final RegExpBytecode program;
    private final List<RegExpCharacterSet> sets = new ArrayList<>();
    private int size;
    private int steps;
    private final boolean unicode;

    private RegExpProgramDecoder(RegExpBytecode program) {
        this.program = program;
        this.bytes = program.instructions();
        this.captureCount = program.captureCount();
        this.unicode = program.isUnicode() || program.hasUnicodeSets();
        this.code = new int[bytes.length + 16];
        this.indexes = new int[bytes.length + 1];
        Arrays.fill(indexes, -1);
    }

    /**
     * Collect the characters that the next one must be among for the instructions from {@code pc} to match, given that
     * the subject does not end here.
     *
     * @return false when the characters are unknown, or when the instructions can match without consuming one
     */
    private boolean collectFirst(int pc, List<RegExpCharacterSet> first) {
        while (++steps <= MAX_STEPS) {
            int operation = code[pc];
            switch (operation) {
                case RegExpProgram.CHAR, RegExpProgram.PAIR -> {
                    return first.add(RegExpCharacterSet.of(code[pc + 1]));
                }
                case RegExpProgram.EITHER -> {
                    return first.add(RegExpCharacterSet.of(code[pc + 1], code[pc + 2]));
                }
                case RegExpProgram.SET -> {
                    return first.add(sets.get(code[pc + 1]));
                }
                case RegExpProgram.RUN -> {
                    first.add(sets.get(code[pc + 1]));
                    if (code[pc + 2] > 0) {
                        return true;
                    }
                    pc += RegExpProgram.length(operation);
                }
                case RegExpProgram.SPLIT -> {
                    if (!collectFirst(code[pc + 1], first)) {
                        return false;
                    }
                    pc = code[pc + 2];
                }
                case RegExpProgram.LOOP -> {
                    if (!collectFirst(code[pc + 2], first)) {
                        return false;
                    }
                    pc += RegExpProgram.length(operation);
                }
                case RegExpProgram.GOTO -> pc = code[pc + 1];
                // An assertion consumes nothing. Taking it to hold can only add characters.
                case RegExpProgram.LOOKAROUND -> pc = code[pc + 2];
                case RegExpProgram.CHECK_ADVANCE, RegExpProgram.CLEAR, RegExpProgram.LINE_START,
                        RegExpProgram.LINE_START_MULTILINE, RegExpProgram.SAVE, RegExpProgram.STORE,
                        RegExpProgram.WORD_BOUNDARY ->
                    pc += RegExpProgram.length(operation);
                case RegExpProgram.LINE_END, RegExpProgram.FAIL -> {
                    return true;
                }
                case RegExpProgram.LINE_END_MULTILINE -> {
                    return first.add(RegExpCharacterSet.LINE_TERMINATORS);
                }
                default -> {
                    return false;
                }
            }
        }
        return false;
    }

    private RegExpProgram decode() {
        int pc = 0;
        while (pc < bytes.length) {
            indexes[pc] = size;
            int next = decodeRun(pc);
            pc = next > 0 ? next : decodeInstruction(pc);
        }
        // Execution that leaves the instructions fails, as it does at an unknown opcode.
        indexes[pc] = size;
        code = Arrays.copyOf(code, size + 1);
        code[size] = RegExpProgram.FAIL;
        linkJumps();
        int leadingRun = -1;
        for (int index = 0; index < size; index += RegExpProgram.length(code[index])) {
            if (code[index] == RegExpProgram.RUN && isAtomic(index)) {
                code[index + 4] = 1;
                // The rest of the pattern cannot tell where such a run began, only where it ended.
                if (index == RegExpProgram.length(RegExpProgram.SAVE) && code[0] == RegExpProgram.SAVE
                        && code[index + 3] == UNBOUNDED) {
                    leadingRun = code[index + 1];
                }
            }
        }
        List<RegExpCharacterSet> first = new ArrayList<>();
        steps = 0;
        boolean known = collectFirst(0, first);
        steps = 0;
        boolean sequence = isSequence();
        int stateSize = captureCount * 2 + (sequence ? 0 : program.registerCount());
        return new RegExpProgram(code, sets.toArray(RegExpCharacterSet[]::new), captureCount, stateSize,
                program.groupNames(), unicode, program.isSticky(), isAnchored(0), sequence,
                known ? RegExpCharacterSet.union(first) : null, leadingRun < 0 ? null : sets.get(leadingRun));
    }

    private int decodeInstruction(int pc) {
        RegExpOpcode opcode = RegExpOpcode.fromCode(bytes[pc] & 0xFF);
        int next = pc + opcode.getLength();
        switch (opcode) {
            case CHAR, CHAR_I, CHAR32, CHAR32_I -> emitLiteral(pc, opcode);
            case DOT, ANY, SPACE, NOT_SPACE, RANGE, RANGE_I, NOT_RANGE, NOT_RANGE_I -> {
                emit(RegExpProgram.SET, readSet(pc));
                next = pc + singleCharacterLength(pc);
            }
            case LINE_START -> emit(RegExpProgram.LINE_START);
            case LINE_START_M -> emit(RegExpProgram.LINE_START_MULTILINE);
            case LINE_END -> emit(RegExpProgram.LINE_END);
            case LINE_END_M -> emit(RegExpProgram.LINE_END_MULTILINE);
            case WORD_BOUNDARY -> emit(RegExpProgram.WORD_BOUNDARY, 0, 0);
            case WORD_BOUNDARY_I -> emit(RegExpProgram.WORD_BOUNDARY, 0, 1);
            case NOT_WORD_BOUNDARY -> emit(RegExpProgram.WORD_BOUNDARY, 1, 0);
            case NOT_WORD_BOUNDARY_I -> emit(RegExpProgram.WORD_BOUNDARY, 1, 1);
            case SAVE_START -> emit(RegExpProgram.SAVE, readU16(bytes, pc + 1) * 2);
            case SAVE_END -> emit(RegExpProgram.SAVE, readU16(bytes, pc + 1) * 2 + 1);
            case SAVE_RESET -> emit(RegExpProgram.CLEAR, readU16(bytes, pc + 1) * 2, readU16(bytes, pc + 3) * 2 + 2);
            case SET_CHAR_POS -> emit(RegExpProgram.SAVE, register(pc));
            case SET_I32 -> emit(RegExpProgram.STORE, register(pc), readU32(bytes, pc + 2));
            case LOOP -> emit(RegExpProgram.LOOP, register(pc), next + readU32(bytes, pc + 2));
            case CHECK_ADVANCE -> emit(RegExpProgram.CHECK_ADVANCE, register(pc));
            case PREV -> emit(RegExpProgram.PREVIOUS);
            case GOTO -> emit(RegExpProgram.GOTO, jumpTarget(pc));
            case SPLIT_NEXT_FIRST -> emit(RegExpProgram.SPLIT, next, jumpTarget(pc));
            case SPLIT_GOTO_FIRST -> emit(RegExpProgram.SPLIT, jumpTarget(pc), next);
            case BACK_REFERENCE -> emit(RegExpProgram.BACK_REFERENCE, readU16(bytes, pc + 1), 0, 0);
            case BACK_REFERENCE_I -> emit(RegExpProgram.BACK_REFERENCE, readU16(bytes, pc + 1), 1, 0);
            case BACKWARD_BACK_REFERENCE -> emit(RegExpProgram.BACK_REFERENCE, readU16(bytes, pc + 1), 0, 1);
            case BACKWARD_BACK_REFERENCE_I -> emit(RegExpProgram.BACK_REFERENCE, readU16(bytes, pc + 1), 1, 1);
            case LOOKAHEAD, LOOKBEHIND -> emit(RegExpProgram.LOOKAROUND, 0, jumpTarget(pc));
            case NEGATIVE_LOOKAHEAD, NEGATIVE_LOOKBEHIND -> emit(RegExpProgram.LOOKAROUND, 1, jumpTarget(pc));
            case MATCH, LOOKAHEAD_MATCH, LOOKBEHIND_MATCH, NEGATIVE_LOOKAHEAD_MATCH, NEGATIVE_LOOKBEHIND_MATCH ->
                emit(RegExpProgram.MATCH);
            default -> emit(RegExpProgram.FAIL);
        }
        return next;
    }

    /**
     * Decode a greedy loop over one character, in any of the forms {@link RegExpQuantifier#emit} gives it.
     *
     * @return the offset after the loop, or 0 when there is none at {@code pc}
     */
    private int decodeRun(int pc) {
        int atom = pc;
        int maximum = UNBOUNDED;
        int register = -1;
        if (opcodeAt(pc) == RegExpOpcodeCodes.SET_I32) {
            // {n} counts the repetitions of the atom, {n,m} those of an optional atom.
            register = bytes[pc + 1];
            maximum = readU32(bytes, pc + 2);
            atom += RegExpOpcode.SET_I32.getLength();
        }
        int loop = atom;
        boolean optional = opcodeAt(atom) == RegExpOpcodeCodes.SPLIT_NEXT_FIRST;
        if (optional) {
            atom += RegExpOpcode.SPLIT_NEXT_FIRST.getLength();
        }
        int atomLength = singleCharacterLength(atom);
        if (atomLength == 0) {
            return 0;
        }
        int end = atom + atomLength;
        int minimum = optional ? 0 : 1;
        if (register >= 0) {
            if (opcodeAt(end) != RegExpOpcodeCodes.LOOP || bytes[end + 1] != register) {
                return 0;
            }
            int next = end + RegExpOpcode.LOOP.getLength();
            if (next + readU32(bytes, end + 2) != loop) {
                return 0;
            }
            minimum = optional ? 0 : maximum;
            end = next;
        } else if (optional) {
            if (opcodeAt(end) == RegExpOpcodeCodes.GOTO && jumpTarget(end) == loop) {
                end += RegExpOpcode.GOTO.getLength();
            } else {
                maximum = 1;
            }
        } else if (opcodeAt(end) == RegExpOpcodeCodes.SPLIT_GOTO_FIRST && jumpTarget(end) == loop) {
            end += RegExpOpcode.SPLIT_GOTO_FIRST.getLength();
        } else {
            return 0;
        }
        if (optional && jumpTarget(loop) != end) {
            return 0;
        }
        emit(RegExpProgram.RUN, readSet(atom), minimum, maximum, 0);
        return end;
    }

    private void emit(int... instruction) {
        if (instruction.length > code.length - size) {
            code = Arrays.copyOf(code, code.length * 2);
        }
        System.arraycopy(instruction, 0, code, size, instruction.length);
        size += instruction.length;
    }

    private void emitLiteral(int pc, RegExpOpcode opcode) {
        int character = readLiteral(pc);
        if (!unicode && character > Character.MAX_VALUE) {
            emit(RegExpProgram.PAIR, Character.highSurrogate(character), Character.lowSurrogate(character));
            return;
        }
        boolean ignoreCase = opcode == RegExpOpcode.CHAR_I || opcode == RegExpOpcode.CHAR32_I;
        int[] variants = ignoreCase ? RegExpCharacterSet.caseVariants(character, unicode) : new int[0];
        switch (variants.length) {
            case 0 -> emit(RegExpProgram.CHAR, character);
            case 1 -> emit(RegExpProgram.EITHER, Math.min(character, variants[0]), Math.max(character, variants[0]));
            default -> emit(RegExpProgram.SET, readSet(pc));
        }
    }

    /** Whether every path from an instruction starts with {@code ^}. */
    private boolean isAnchored(int pc) {
        while (++steps <= MAX_STEPS) {
            int operation = code[pc];
            switch (operation) {
                case RegExpProgram.LINE_START -> {
                    return true;
                }
                case RegExpProgram.SPLIT -> {
                    if (!isAnchored(code[pc + 1])) {
                        return false;
                    }
                    pc = code[pc + 2];
                }
                case RegExpProgram.GOTO -> pc = code[pc + 1];
                case RegExpProgram.CLEAR, RegExpProgram.SAVE, RegExpProgram.STORE ->
                    pc += RegExpProgram.length(operation);
                default -> {
                    return false;
                }
            }
        }
        return false;
    }

    /** Whether what follows a run fails at every position before the end of the run, or never fails at the end. */
    private boolean isAtomic(int run) {
        int next = run + RegExpProgram.length(RegExpProgram.RUN);
        List<RegExpCharacterSet> first = new ArrayList<>();
        steps = 0;
        if (!collectFirst(next, first)) {
            return isTotal(next);
        }
        RegExpCharacterSet set = sets.get(code[run + 1]);
        for (RegExpCharacterSet candidate : first) {
            if (set.intersects(candidate)) {
                return isTotal(next);
            }
        }
        return true;
    }

    /**
     * The sequence matcher reads UTF-16 code units and has room for one run that can give characters back. It never
     * reads a saved value. Every path to MATCH must write all slots, and a retry always repeats the same suffix.
     */
    private boolean isSequence() {
        if (unicode) {
            return false;
        }
        boolean hasChoice = false;
        boolean[] saved = new boolean[captureCount * 2];
        int remaining = saved.length;
        for (int pc = 0; pc < size; pc += RegExpProgram.length(code[pc])) {
            switch (code[pc]) {
                case RegExpProgram.CHAR, RegExpProgram.SET, RegExpProgram.LINE_START, RegExpProgram.LINE_END -> {
                    // Advance one code unit or assert a position.
                }
                case RegExpProgram.SAVE -> {
                    int slot = code[pc + 1];
                    if (slot >= saved.length) {
                        return false;
                    }
                    if (!saved[slot]) {
                        saved[slot] = true;
                        remaining--;
                    }
                }
                case RegExpProgram.RUN -> {
                    if (code[pc + 4] == 0 && code[pc + 2] != code[pc + 3]) {
                        if (hasChoice) {
                            return false;
                        }
                        hasChoice = true;
                    }
                }
                case RegExpProgram.MATCH -> {
                    return remaining == 0;
                }
                default -> {
                    return false;
                }
            }
        }
        return false;
    }

    /** Whether the instructions from {@code pc} always match. */
    private boolean isTotal(int pc) {
        for (int step = 0; step < MAX_STEPS; step++) {
            int operation = code[pc];
            switch (operation) {
                case RegExpProgram.MATCH -> {
                    return true;
                }
                case RegExpProgram.RUN -> {
                    if (code[pc + 2] > 0) {
                        return false;
                    }
                }
                case RegExpProgram.CLEAR, RegExpProgram.SAVE, RegExpProgram.STORE -> {
                    // These cannot fail.
                }
                default -> {
                    return false;
                }
            }
            pc += RegExpProgram.length(operation);
        }
        return false;
    }

    private int jumpTarget(int pc) {
        return pc + 5 + readU32(bytes, pc + 1);
    }

    /** Replace the byte offsets that jumps have as targets by the indexes of the instructions there. */
    private void linkJumps() {
        for (int index = 0; index < size; index += RegExpProgram.length(code[index])) {
            switch (code[index]) {
                case RegExpProgram.GOTO -> linkOperand(index + 1);
                case RegExpProgram.LOOKAROUND, RegExpProgram.LOOP -> linkOperand(index + 2);
                case RegExpProgram.SPLIT -> {
                    linkOperand(index + 1);
                    linkOperand(index + 2);
                }
                default -> {
                    // No other instruction jumps.
                }
            }
        }
    }

    private void linkOperand(int operand) {
        int index = indexes[code[operand]];
        if (index < 0) {
            throw new IllegalStateException("A RegExp jump leads into an instruction");
        }
        code[operand] = index;
    }

    private int opcodeAt(int pc) {
        return pc < bytes.length ? bytes[pc] : -1;
    }

    private int readLiteral(int pc) {
        int opcode = bytes[pc];
        return opcode == RegExpOpcodeCodes.CHAR || opcode == RegExpOpcodeCodes.CHAR_I
                ? readU16(bytes, pc + 1)
                : readU32(bytes, pc + 1);
    }

    /** The index of the set of the single-character instruction at {@code pc}. */
    private int readSet(int pc) {
        int opcode = bytes[pc];
        int end = pc + singleCharacterLength(pc);
        // A quantifier with a count repeats its atom, so the same class often comes several times in a row.
        if (sameRange(bytes, pc, end, lastSetStart, lastSetEnd)) {
            return sets.size() - 1;
        }
        lastSetStart = pc;
        lastSetEnd = end;
        sets.add(switch (opcode) {
            case RegExpOpcodeCodes.DOT -> RegExpCharacterSet.DOT;
            case RegExpOpcodeCodes.ANY -> RegExpCharacterSet.ANY;
            case RegExpOpcodeCodes.SPACE -> RegExpCharacterSet.SPACE;
            case RegExpOpcodeCodes.NOT_SPACE -> RegExpCharacterSet.NOT_SPACE;
            case RegExpOpcodeCodes.CHAR, RegExpOpcodeCodes.CHAR32 -> RegExpCharacterSet.of(readLiteral(pc));
            case RegExpOpcodeCodes.CHAR_I, RegExpOpcodeCodes.CHAR32_I ->
                RegExpCharacterSet.folded(new int[]{readLiteral(pc), readLiteral(pc)}, false, unicode);
            default -> {
                int[] pairs = new int[readU32(bytes, pc + 5) * 2];
                for (int i = 0; i < pairs.length; i++) {
                    pairs[i] = readU32(bytes, pc + 9 + i * Integer.BYTES);
                }
                boolean negated = opcode == RegExpOpcodeCodes.NOT_RANGE || opcode == RegExpOpcodeCodes.NOT_RANGE_I;
                boolean ignoreCase = opcode == RegExpOpcodeCodes.RANGE_I || opcode == RegExpOpcodeCodes.NOT_RANGE_I;
                yield ignoreCase
                        ? RegExpCharacterSet.folded(pairs, negated, unicode)
                        : RegExpCharacterSet.sorted(pairs, negated);
            }
        });
        return sets.size() - 1;
    }

    private int register(int pc) {
        return captureCount * 2 + (bytes[pc + 1] & 0xFF);
    }

    private boolean sameRange(byte[] values, int start, int end, int otherStart, int otherEnd) {
        int length = end - start;
        if (length != otherEnd - otherStart || otherStart < 0) {
            return false;
        }
        for (int index = 0; index < length; index++) {
            if (values[start + index] != values[otherStart + index]) {
                return false;
            }
        }
        return true;
    }

    /** The length of the instruction at {@code pc} when it matches exactly one character, otherwise 0. */
    private int singleCharacterLength(int pc) {
        int opcode = opcodeAt(pc);
        return switch (opcode) {
            case RegExpOpcodeCodes.CHAR, RegExpOpcodeCodes.CHAR_I, RegExpOpcodeCodes.DOT, RegExpOpcodeCodes.ANY,
                    RegExpOpcodeCodes.SPACE, RegExpOpcodeCodes.NOT_SPACE ->
                RegExpOpcode.fromCode(opcode).getLength();
            // Without code points, a supplementary character is two characters.
            case RegExpOpcodeCodes.CHAR32, RegExpOpcodeCodes.CHAR32_I ->
                unicode ? RegExpOpcode.fromCode(opcode).getLength() : 0;
            case RegExpOpcodeCodes.RANGE, RegExpOpcodeCodes.RANGE_I, RegExpOpcodeCodes.NOT_RANGE,
                    RegExpOpcodeCodes.NOT_RANGE_I ->
                5 + readU32(bytes, pc + 1);
            default -> 0;
        };
    }

    static RegExpProgram decode(RegExpBytecode program) {
        return new RegExpProgramDecoder(program).decode();
    }
}
