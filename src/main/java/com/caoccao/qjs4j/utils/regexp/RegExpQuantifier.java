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

import com.caoccao.qjs4j.utils.ByteArrayAccess;
import static com.caoccao.qjs4j.utils.regexp.RegExpCompiler.*;

/** Parses repetition bounds and emits the corresponding loop bytecode. */
record RegExpQuantifier(int min, int max) {
    private static final RegExpQuantifier STAR = new RegExpQuantifier(0, Integer.MAX_VALUE);
    private static final RegExpQuantifier PLUS = new RegExpQuantifier(1, Integer.MAX_VALUE);
    private static final RegExpQuantifier OPTIONAL = new RegExpQuantifier(0, 1);
    /**
     * The most bytecode, in bytes, that the mandatory repetitions of one quantifier may expand to by copying the atom;
     * a larger {@code {n}} is a counted loop instead. Copying runs one instruction per repetition where the loop runs
     * two, which is worth keeping for {@code \d{4}} or {@code a{32}}, but a copied atom can itself be copied atoms, so
     * nested counted quantifiers multiply: copying up to 4,096 repetitions of anything made
     * {@code (?:(?:a{4096}){4096}){4096}} 2^36 copies of {@code a} and an uncatchable {@link OutOfMemoryError}. With a
     * byte bound the inner {@code a{4096}} is still copied and the two outer levels loop over it. QuickJS never copies.
     */
    private static final int MAX_UNROLLED_QUANTIFIER_BYTES = 16 * 1024;
    /**
     * The most bytecode, in bytes, that all the quantifiers of one pattern together may produce by copying atoms; later
     * quantifiers loop. It bounds a pattern made of many sibling quantifiers, each within its own limit.
     */
    private static final int MAX_UNROLLED_PATTERN_BYTES = 256 * 1024;

    /** Consume a complete quantifier. Leave an incomplete brace expression at its opening brace. */
    static RegExpQuantifier read(RegExpCompilation context) {
        int start = context.position;
        switch (context.codePoints[start]) {
            case '*' :
                context.position++;
                return STAR;
            case '+' :
                context.position++;
                return PLUS;
            case '?' :
                context.position++;
                return OPTIONAL;
            case '{' :
                break;
            default :
                return null;
        }
        context.position++;
        int min = readDecimal(context);
        if (min >= 0) {
            int max = min;
            if (context.consume(',')) {
                max = readDecimal(context);
                if (max < 0) {
                    max = Integer.MAX_VALUE;
                }
            }
            if (context.consume('}')) {
                return new RegExpQuantifier(min, max);
            }
        }
        context.position = start;
        return null;
    }

    private static int readDecimal(RegExpCompilation context) {
        int start = context.position;
        long value = 0;
        while (context.hasMore()) {
            int digit = context.peek() - '0';
            if (digit < 0 || digit > 9) {
                break;
            }
            value = Math.min(Integer.MAX_VALUE, value * 10 + digit);
            context.position++;
        }
        return context.position == start ? -1 : (int) value;
    }

    private static AtomBehavior analyzeAtom(byte[] code, boolean hasCaptures) {
        boolean advances = false;
        for (int position = 0; position < code.length;) {
            RegExpOpcode opcode = RegExpOpcode.fromCode(code[position] & 0xFF);
            int length = opcode.getLength();
            switch (opcode) {
                case RANGE, RANGE_I, RANGE32, RANGE32_I, NOT_RANGE, NOT_RANGE_I -> {
                    advances = true;
                    // RANGE stores its payload length as a little-endian u32 immediately after the opcode.
                    length = 5 + RegExpBytecode.readU32(code, position + 1);
                }
                case CHAR, CHAR_I, CHAR32, CHAR32_I, DOT, ANY, SPACE, NOT_SPACE, PREV -> advances = true;
                case LINE_START, LINE_START_M, LINE_END, LINE_END_M, WORD_BOUNDARY, WORD_BOUNDARY_I, NOT_WORD_BOUNDARY,
                        NOT_WORD_BOUNDARY_I, SAVE_START, SAVE_END, SAVE_RESET, SET_CHAR_POS, SET_I32 -> {
                    // Neither consumes input nor branches.
                }
                default -> {
                    // A branch or backreference can bypass later instructions.
                    return advances ? AtomBehavior.CONSUMES_WITH_BRANCH : AtomBehavior.UNKNOWN;
                }
            }
            if (advances && !hasCaptures) {
                return AtomBehavior.CONSUMES;
            }
            position += length;
        }
        return advances ? AtomBehavior.CONSUMES : AtomBehavior.EMPTY;
    }

    private enum AtomBehavior {
        CONSUMES(false, false),
        CONSUMES_WITH_BRANCH(false, true),
        EMPTY(true, false),
        UNKNOWN(true, true);
        final boolean checkAdvance;
        final boolean resetCaptures;
        AtomBehavior(boolean checkAdvance, boolean resetCaptures) {
            this.checkAdvance = checkAdvance;
            this.resetCaptures = resetCaptures;
        }
    }

    void requireOrder() {
        if (max < min) {
            throw new RegExpSyntaxException("numbers out of order in {} quantifier");
        }
    }

    void emit(RegExpCompilation context, int atomStart, int captureCountBeforeAtom, int captureCount) {
        boolean greedy = true;
        // Check for non-greedy modifier '?'
        if (context.at('?')) {
            greedy = false;
            context.position++;
        }

        // Get the atom bytecode
        int atomEnd = context.buffer.size();
        int atomSize = atomEnd - atomStart;
        byte[] atomCode = context.buffer.getRange(atomStart, atomSize);

        // Remove the atom from the buffer
        context.buffer.truncate(atomStart);

        boolean hasCapturesInAtom = captureCountBeforeAtom != captureCount;
        AtomBehavior behavior = analyzeAtom(atomCode, hasCapturesInAtom);
        boolean addZeroAdvanceCheck = behavior.checkAdvance;
        boolean needCaptureReset = hasCapturesInAtom && behavior.resetCaptures;
        if (needCaptureReset) {
            // Prepend SAVE_RESET to the atom code so captures are cleared at each iteration
            int prefixLength = RegExpOpcode.SAVE_RESET.getLength();
            byte[] newAtomCode = new byte[prefixLength + atomCode.length];
            newAtomCode[0] = (byte) RegExpOpcode.SAVE_RESET.getCode();
            ByteArrayAccess.write16(newAtomCode, 1, captureCountBeforeAtom);
            ByteArrayAccess.write16(newAtomCode, 3, captureCount - 1);
            System.arraycopy(atomCode, 0, newAtomCode, prefixLength, atomCode.length);
            atomCode = newAtomCode;
            atomSize = atomCode.length;
        }
        if (hasCapturesInAtom && min == 0) {
            // When quant_min == 0 and all captures are always initialized in the atom,
            // we still need a one-time reset before the SPLIT for the case where the
            // atom is not executed at all (following QuickJS). This is also needed when
            // per-iteration resets are injected, because the zero-iteration branch skips
            // the atom bytecode entirely.
            context.emitU16(RegExpOpcode.SAVE_RESET, captureCountBeforeAtom);
            context.buffer.appendU16(captureCount - 1);
        }

        // Allocate a unique register for this quantifier's advance check to avoid
        // conflicts with nested quantifiers that also use SET_CHAR_POS/CHECK_ADVANCE.
        int advanceRegister = addZeroAdvanceCheck ? allocateRegister(context) : 0;

        // Implement quantifier using SPLIT opcodes
        if (min == 0 && max == 1) {
            // ? quantifier: SPLIT then atom
            // Greedy: try atom first, then skip
            // Non-greedy: try skip first, then atom
            if (addZeroAdvanceCheck) {
                context.emitU8(RegExpOpcode.SET_CHAR_POS, advanceRegister);
            }
            context.emitU32(greedy ? RegExpOpcode.SPLIT_NEXT_FIRST : RegExpOpcode.SPLIT_GOTO_FIRST,
                    atomSize + (addZeroAdvanceCheck ? 2 : 0));
            context.buffer.append(atomCode);
            if (addZeroAdvanceCheck) {
                context.emitU8(RegExpOpcode.CHECK_ADVANCE, advanceRegister);
            }
        } else if (min == 0 && max == Integer.MAX_VALUE) {
            // * quantifier: SPLIT (skip or continue), SET_CHAR_POS?, atom, CHECK_ADVANCE?, GOTO back
            // Following QuickJS: if atom can match empty, insert SET_CHAR_POS before atom and
            // CHECK_ADVANCE after atom to prevent infinite loops on zero-width patterns.
            emitUnboundedRepeat(context, atomCode, greedy, addZeroAdvanceCheck, advanceRegister);
        } else if (min == 1 && max == Integer.MAX_VALUE) {
            // + quantifier: atom, then SPLIT back or continue
            // With advance check: atom, SET_CHAR_POS, SPLIT, SET_CHAR_POS, atom, CHECK_ADVANCE, GOTO SPLIT
            if (addZeroAdvanceCheck) {
                // First iteration (no advance check needed)
                context.buffer.append(atomCode);
                emitUnboundedRepeat(context, atomCode, greedy, true, advanceRegister);
            } else {
                context.buffer.append(atomCode);
                int loopStart = context.buffer.size() - atomSize;
                context.emit(greedy ? RegExpOpcode.SPLIT_GOTO_FIRST : RegExpOpcode.SPLIT_NEXT_FIRST);
                int offset = loopStart - (context.buffer.size() + 4);
                context.buffer.appendU32(offset);
            }
        } else {
            // Copy the atom for the mandatory repetitions while the copies stay small; count them otherwise. An atom
            // that emits no instructions, such as (?:), matches the empty string and sets no capture, so its
            // mandatory repetitions emit nothing, however many there are.
            long unrolledSize = (long) min * atomSize;
            if (atomSize == 0) {
                // Nothing to repeat.
            } else if (unrolledSize > MAX_UNROLLED_QUANTIFIER_BYTES
                    || context.unrolledBytes + unrolledSize > MAX_UNROLLED_PATTERN_BYTES) {
                int register = allocateRegister(context);
                emitCounter(context, register, min);
                int loopStart = context.buffer.size();
                context.buffer.append(atomCode);
                emitLoop(context, register, loopStart);
                // The counter is dead once the loop has run; the optional repetitions below can count in it.
                context.nextRegister = register;
            } else {
                context.unrolledBytes += unrolledSize;
                for (int i = 0; i < min; i++) {
                    context.buffer.append(atomCode);
                }
            }
            if (max != min) {
                if (max == Integer.MAX_VALUE) {
                    // {n,} - unbounded: use loop with advance check if needed
                    emitUnboundedRepeat(context, atomCode, greedy, addZeroAdvanceCheck, advanceRegister);
                } else {
                    int remaining = max - min;
                    int register = allocateRegister(context);
                    emitCounter(context, register, remaining);
                    int loopStart = context.buffer.size();
                    context.emitU32(greedy ? RegExpOpcode.SPLIT_NEXT_FIRST : RegExpOpcode.SPLIT_GOTO_FIRST,
                            atomSize + 6 + (addZeroAdvanceCheck ? 4 : 0));
                    emitRepeatedAtom(context, atomCode, addZeroAdvanceCheck, advanceRegister);
                    emitLoop(context, register, loopStart);
                }
            }
        }
    }

    /**
     * Registers follow the stack discipline of QuickJS's loop counters: a quantifier's registers are released once its
     * term is complete, so sibling quantifiers share them and only nesting depth consumes new ones. Backtracking
     * restores a sibling's registers along with the captures, so reuse cannot corrupt a loop that is resumed.
     */
    private int allocateRegister(RegExpCompilation context) {
        if (context.nextRegister >= RegExpBytecode.ExecutionLimits.MAX_REGISTERS) {
            throw new RegExpSyntaxException("Regular expression requires too many registers");
        }
        int register = context.nextRegister++;
        context.registerPeak = Math.max(context.registerPeak, context.nextRegister);
        context.registerCount = Math.max(context.registerCount, context.nextRegister);
        return register;
    }

    private void emitCounter(RegExpCompilation context, int register, int count) {
        context.emitU8(RegExpOpcode.SET_I32, register);
        context.buffer.appendU32(count);
    }

    private void emitLoop(RegExpCompilation context, int register, int target) {
        context.emitU8(RegExpOpcode.LOOP, register);
        context.buffer.appendU32(target - (context.buffer.size() + 4));
    }

    private static void emitRepeatedAtom(RegExpCompilation context, byte[] atomCode, boolean addZeroAdvanceCheck,
            int advanceRegister) {
        if (addZeroAdvanceCheck) {
            context.emitU8(RegExpOpcode.SET_CHAR_POS, advanceRegister);
        }
        context.buffer.append(atomCode);
        if (addZeroAdvanceCheck) {
            context.emitU8(RegExpOpcode.CHECK_ADVANCE, advanceRegister);
        }
    }

    private static void emitUnboundedRepeat(RegExpCompilation context, byte[] atomCode, boolean greedy,
            boolean addZeroAdvanceCheck, int advanceRegister) {
        int advanceCheckSize = addZeroAdvanceCheck ? 4 : 0; // SET_CHAR_POS(2) + CHECK_ADVANCE(2)
        int loopStart = context.buffer.size();
        context.emitU32(greedy ? RegExpOpcode.SPLIT_NEXT_FIRST : RegExpOpcode.SPLIT_GOTO_FIRST,
                atomCode.length + 5 + advanceCheckSize); // Skip atom + GOTO + advance checks
        emitRepeatedAtom(context, atomCode, addZeroAdvanceCheck, advanceRegister);
        context.emit(RegExpOpcode.GOTO);
        int offset = loopStart - (context.buffer.size() + 4);
        context.buffer.appendU32(offset);
    }

}
