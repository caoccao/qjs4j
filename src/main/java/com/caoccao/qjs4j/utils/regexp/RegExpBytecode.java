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
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.Arrays;

/**
 * Represents compiled regex bytecode. Based on QuickJS libregexp.h.
 */
public record RegExpBytecode(byte[] instructions, int flags, int captureCount, int registerCount,
        String[] groupNames) implements RegExpFlags {
    public static final int FLAG_DOTALL = 1 << 3;
    // Regex flags
    public static final int FLAG_GLOBAL = 1 << 0;
    public static final int FLAG_IGNORECASE = 1 << 1;
    public static final int FLAG_INDICES = 1 << 6;
    public static final int FLAG_MULTILINE = 1 << 2;
    public static final int FLAG_NAMED_GROUPS = 1 << 7;
    public static final int FLAG_STICKY = 1 << 5;
    public static final int FLAG_UNICODE = 1 << 4;
    public static final int FLAG_UNICODE_SETS = 1 << 8;

    /** Flag order in the compiled bytecode's string representation. */
    private static final String FLAG_CHARACTERS = "gimsuydv";
    private static final int[] FLAG_BITS = {FLAG_GLOBAL, FLAG_IGNORECASE, FLAG_MULTILINE, FLAG_DOTALL, FLAG_UNICODE,
            FLAG_STICKY, FLAG_INDICES, FLAG_UNICODE_SETS};

    public RegExpBytecode(byte[] instructions, int flags, int captureCount) {
        this(instructions, flags, captureCount, ExecutionLimits.MAX_REGISTERS, null);
    }

    /**
     * Parse flags from a flag string (e.g., "gi", "gim").
     */
    public static int parseFlags(String flagString) {
        int flags = 0;
        if (flagString != null) {
            for (int i = 0; i < flagString.length(); i++) {
                char character = flagString.charAt(i);
                int index = FLAG_CHARACTERS.indexOf(character);
                if (index < 0 || (flags & FLAG_BITS[index]) != 0) {
                    throw new JSSyntaxErrorException("Invalid regular expression flags");
                }
                int flagBit = FLAG_BITS[index];
                flags |= flagBit;
            }
        }
        if ((flags & FLAG_UNICODE) != 0 && (flags & FLAG_UNICODE_SETS) != 0) {
            throw new JSSyntaxErrorException("Invalid regular expression flags");
        }
        return flags;
    }

    /**
     * Convert flags to a string.
     */
    public String flagsToString() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < FLAG_BITS.length; i++) {
            if ((flags & FLAG_BITS[i]) != 0) {
                builder.append(FLAG_CHARACTERS.charAt(i));
            }
        }
        return builder.toString();
    }

    /**
     * Read a 16-bit unsigned value from bytecode (little-endian).
     */
    static int readU16(byte[] bytecode, int offset) {
        return ByteArrayAccess.read16(bytecode, offset);
    }

    /**
     * Read a 32-bit unsigned value from bytecode (little-endian).
     */
    static int readU32(byte[] bytecode, int offset) {
        return ByteArrayAccess.read32(bytecode, offset);
    }

    /**
     * Whether a single UTF-16 literal search can run this program without missing an interrupt poll. The compiler wraps
     * the body in SAVE_START 0, SAVE_END 0 and MATCH. Only a sequence of exact CHAR instructions can use the source
     * string itself as the search term. In Unicode mode a surrogate must never match half of a code point.
     */
    public boolean canSearchLiteral(String source, int inputLength) {
        // An unsuccessful search also tries the position just beyond the last character.
        if (inputLength >= RegExpEngine.INTERRUPT_POLL_INTERVAL - 1 || source.isEmpty() || source.length() > inputLength
                || isSticky() || captureCount != 1) {
            return false;
        }
        int first = RegExpOpcode.SAVE_START.getLength();
        int end = first + source.length() * RegExpOpcode.CHAR.getLength();
        if (instructions.length != end + RegExpOpcode.SAVE_END.getLength() + RegExpOpcode.MATCH.getLength()
                || instructions[0] != RegExpOpcodeCodes.SAVE_START || readU16(instructions, 1) != 0
                || instructions[end] != RegExpOpcodeCodes.SAVE_END || readU16(instructions, end + 1) != 0
                || instructions[instructions.length - 1] != RegExpOpcodeCodes.MATCH) {
            return false;
        }
        boolean unicode = isUnicode() || hasUnicodeSets();
        for (int i = 0, pc = first; i < source.length(); i++, pc += RegExpOpcode.CHAR.getLength()) {
            char unit = source.charAt(i);
            if (instructions[pc] != RegExpOpcodeCodes.CHAR || readU16(instructions, pc + 1) != unit
                    || (unicode && Character.isSurrogate(unit))) {
                return false;
            }
        }
        return true;
    }

    public boolean hasUnicodeSets() {
        return (flags & FLAG_UNICODE_SETS) != 0;
    }

    @Override
    public String toString() {
        return "RegExpBytecode{" + "instructions=" + instructions.length + " bytes, " + "flags=" + flagsToString()
                + ", " + "captureCount=" + captureCount
                + (groupNames != null ? ", groupNames=" + Arrays.toString(groupNames) : "") + '}';
    }

    /**
     * Registers the matcher must be able to hold.
     * <p>
     * Only the zero-advance check allocates one, so most patterns use none and the maximum any pattern can reach is
     * {@link ExecutionLimits#MAX_REGISTERS}. The matcher saves and restores this many on every backtrack point where
     * state changed, so sizing it to what the pattern actually uses — rather than always to the maximum — is what keeps
     * the backtrack stack inside the memory budget for a long subject.
     */
    public static final class ExecutionLimits {
        /**
         * The register operand is an unsigned byte.
         */
        public static final int MAX_REGISTERS = 256;

        private ExecutionLimits() {
        }
    }
}
