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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.utils.DtoaConverter;

import java.util.ArrayDeque;
import java.util.Objects;

/**
 * Represents a JavaScript string value.
 * <p>
 * A long concatenation is kept as a rope — a node over its two halves — and flattened into one Java {@link String} the
 * first time its characters are needed, as QuickJS does. Copying both operands on every concatenation would make
 * building a string with {@code s += 'x'} in a loop quadratic: 200,000 appends take 38 times as long as in QuickJS. The
 * length of a rope is known without flattening it, so a loop that reads {@code s.length} as it appends stays linear
 * too.
 */
public final class JSString extends JSValue {
    public static final JSString EMPTY = new JSString("");
    /**
     * Maximum length of a JavaScript string, in UTF-16 code units.
     * <p>
     * Operations that would produce a longer string raise {@code RangeError: Invalid string length} rather than
     * exhausting the heap with an {@link OutOfMemoryError}.
     * <p>
     * Matches the 64-bit V8 string representation limit. Ropes can represent this length without a flat allocation;
     * operations that materialize characters still require sufficient host heap.
     */
    public static final int MAX_LENGTH = (1 << 29) - 24;
    public static final String NAME = "String";

    /**
     * Concatenations shorter than this are copied at once: a rope node costs more than copying a short string.
     */
    static final int ROPE_MIN_LENGTH = 256;

    /**
     * The characters of a string that was not a rope at first, or null. It is the same as {@link #value}, but a
     * comparison in a hot loop can read it without the cost of a volatile field: the processor need not finish the read
     * before the next one, and the JIT compiler can move it out of the loop. With compressed references, a string is
     * not larger for it, because the JVM rounds the size of an object up to a multiple of eight bytes.
     */
    private final String flatText;
    private JSString left;
    private final int length;
    private JSString right;
    /**
     * The characters, or null for a rope not flattened yet. Volatile so that a string flattened on one thread reads
     * consistently on another.
     */
    private volatile String value;
    private JSString(JSString left, JSString right, int length) {
        this.value = null;
        this.flatText = null;
        this.length = length;
        this.left = left;
        this.right = right;
    }

    public JSString(String value) {
        this.flatText = Objects.requireNonNull(value, "A JavaScript string cannot be null");
        this.length = value.length();
        // Creating a string is cheaper with the volatile field at the end.
        this.value = value;
    }

    /**
     * Append or prepend copies of a string. Pack short copies into a single leaf, then double by sharing both children
     * of a rope. Only the set bits of the number of blocks need a join with the base.
     *
     * @throws IllegalArgumentException
     *             if the count is negative or the result would exceed {@link #MAX_LENGTH}
     */
    public JSString concatRepeated(JSString piece, int count, boolean prepend) {
        if (count < 0 || length + (long) piece.length * count > MAX_LENGTH) {
            throw new IllegalArgumentException("Invalid string length");
        }
        JSString text = this;
        if (count == 0 || piece.length == 0) {
            return text;
        }
        int copies = Math.min(count, ROPE_MIN_LENGTH / piece.length);
        if (copies > 1) {
            int rest = count % copies;
            if (rest != 0) {
                text = text.join(new JSString(piece.value().repeat(rest)), prepend);
            }
            piece = new JSString(piece.value().repeat(copies));
            count /= copies;
        }
        while (true) {
            if ((count & 1) != 0) {
                text = text.join(piece, prepend);
            }
            count >>>= 1;
            if (count == 0) {
                return text;
            }
            piece = new JSString(piece, piece, piece.length * 2);
        }
    }

    @Override
    public boolean equals(Object object) {
        return object == this || object instanceof JSString other && hasSameText(other);
    }

    /**
     * Flatten a rope into one string, without recursion: a rope built by appending in a loop is as deep as it is long.
     */
    private String flatten() {
        StringBuilder stringBuilder = new StringBuilder(length);
        ArrayDeque<JSString> pending = new ArrayDeque<>();
        pending.push(this);
        while (!pending.isEmpty()) {
            JSString node = pending.pop();
            String nodeValue = node.value;
            if (nodeValue != null) {
                stringBuilder.append(nodeValue);
            } else {
                pending.push(node.right);
                pending.push(node.left);
            }
        }
        String flattened = stringBuilder.toString();
        value = flattened;
        left = null;
        right = null;
        return flattened;
    }

    @Override
    public int hashCode() {
        return value().hashCode();
    }

    /** Whether both strings have the same characters. A rope of another length need not be flattened. */
    boolean hasSameText(JSString other) {
        String text = flatText;
        String otherText = other.flatText;
        return text != null && otherText != null
                ? text.equals(otherText)
                : length == other.length && value().equals(other.value());
    }

    /**
     * Whether this string is still a rope, its characters not yet materialized.
     *
     * @return true for an unflattened rope
     */
    boolean isRope() {
        return value == null;
    }

    /** The pieces are already packed. Joining them never needs to rebuild a short leaf at the end of a rope. */
    private JSString join(JSString piece, boolean prepend) {
        if (length == 0) {
            return piece;
        }
        JSString first = prepend ? piece : this;
        JSString second = prepend ? this : piece;
        int total = length + piece.length;
        return total < ROPE_MIN_LENGTH
                ? new JSString(first.value().concat(second.value()))
                : new JSString(first, second, total);
    }

    /**
     * The length in UTF-16 code units, known without flattening a rope.
     *
     * @return the length
     */
    public int length() {
        return length;
    }

    /**
     * The code units from {@code start} up to {@code end}, or the empty string when there are none. As in V8, a range
     * that copies nothing or one code unit returns a string that already exists.
     *
     * @param start
     *            the first index, from 0 to the length
     * @param end
     *            the index after the last, up to the length
     * @return the string of the range
     */
    public JSString substring(int start, int end) {
        if (end <= start) {
            return EMPTY;
        }
        if (end - start == length) {
            return this;
        }
        String text = value();
        return end - start == 1 ? of(text.charAt(start)) : new JSString(text.substring(start, end));
    }

    @Override
    public Object toJavaObject() {
        return value();
    }

    @Override
    public String toString() {
        return value();
    }

    @Override
    public JSValueType type() {
        return JSValueType.STRING;
    }

    /**
     * The characters, flattening a rope on first use.
     *
     * @return the string
     */
    public String value() {
        String currentValue = value;
        return currentValue != null ? currentValue : flatten();
    }

    /** Concatenate a number and a string, as {@link #concat(JSString, double)} does. */
    private static JSString concat(double left, JSString right) {
        int integer = (int) left;
        return integer == left && right.length > 0 && right.length < ROPE_MIN_LENGTH - Integers.MAX_LENGTH
                ? new JSString(integer + right.value())
                : concat(ofNumber(left), right);
    }

    /** Concatenate a string and a number without a string for the number alone, unless the result is long. */
    private static JSString concat(JSString left, double right) {
        int integer = (int) right;
        return integer == right && left.length > 0 && left.length < ROPE_MIN_LENGTH - Integers.MAX_LENGTH
                ? new JSString(left.value() + integer)
                : concat(left, ofNumber(right));
    }

    /**
     * Concatenate two strings, keeping a long result as a rope. The caller checks the result against
     * {@link #MAX_LENGTH}.
     *
     * @param left
     *            the first string
     * @param right
     *            the second string
     * @return the concatenation
     */
    public static JSString concat(JSString left, JSString right) {
        if (left.length == 0) {
            return right;
        }
        if (right.length == 0) {
            return left;
        }
        int length = left.length + right.length;
        if (length < ROPE_MIN_LENGTH) {
            return new JSString(left.value() + right.value());
        }
        // Appending a short string to a rope that ends in a short leaf rebuilds the leaf instead of adding a node:
        // one node per appended character would cost tens of bytes for every two-byte character.
        JSString leftLeft = left.left;
        JSString leftRight = left.right;
        // A rope node always has both children.
        if (right.length < ROPE_MIN_LENGTH && leftLeft != null && leftRight.value != null
                && leftRight.length + right.length < ROPE_MIN_LENGTH) {
            return new JSString(leftLeft, new JSString(leftRight.value + right.value()), length);
        }
        return new JSString(left, right, length);
    }

    /** Whether a value is a string with certain characters. */
    public static boolean isSameText(JSValue value, JSString text) {
        return value == text || value instanceof JSString string && string.hasSameText(text);
    }

    /** The ordinary, non-interned primitive string for one UTF-16 code unit. */
    public static JSString of(char codeUnit) {
        return codeUnit < Ascii.STRINGS.length ? Ascii.STRINGS[codeUnit] : new JSString(String.valueOf(codeUnit));
    }

    /** The string of a boolean, null or undefined, or null for any other value. */
    private static JSString ofConstant(JSValue value) {
        return value instanceof JSBoolean || value instanceof JSNull || value instanceof JSUndefined
                ? new JSString(value.toString())
                : null;
    }

    /**
     * The string that a number converts to. As in V8, small integers share their strings.
     *
     * @param value
     *            the number
     * @return the string
     */
    public static JSString ofNumber(double value) {
        int integer = (int) value;
        if (integer != value) {
            return new JSString(DtoaConverter.convert(value));
        }
        return integer >= 0 && integer < Integers.STRINGS.length
                ? Integers.STRINGS[integer]
                : new JSString(Integer.toString(integer));
    }

    /** The concatenation of a number and a string, or null when it could be too long. */
    public static JSString tryConcat(double left, JSString right) {
        return right.length <= MAX_LENGTH - DtoaConverter.MAX_SHORTEST_LENGTH ? concat(left, right) : null;
    }

    /** The concatenation of a string and a number, or null when it could be too long. */
    public static JSString tryConcat(JSString left, double right) {
        return left.length <= MAX_LENGTH - DtoaConverter.MAX_SHORTEST_LENGTH ? concat(left, right) : null;
    }

    /**
     * Add two primitives of which at least one is a string. That runs no script and changes nothing.
     *
     * @param left
     *            the left operand
     * @param right
     *            the right operand
     * @return the concatenation, or null when neither operand is a string, one of them needs a conversion that is not
     *         as simple, or the result would be too long
     */
    public static JSString tryConcat(JSValue left, JSValue right) {
        if (left instanceof JSString leftString) {
            if (right instanceof JSNumber number) {
                return tryConcat(leftString, number.value());
            }
            JSString rightString = right instanceof JSString string ? string : ofConstant(right);
            return rightString != null && (long) leftString.length + rightString.length <= MAX_LENGTH
                    ? concat(leftString, rightString)
                    : null;
        }
        if (!(right instanceof JSString rightString)) {
            return null;
        }
        if (left instanceof JSNumber number) {
            return tryConcat(number.value(), rightString);
        }
        JSString leftString = ofConstant(left);
        return leftString != null && (long) leftString.length + rightString.length <= MAX_LENGTH
                ? concat(leftString, rightString)
                : null;
    }

    private static final class Ascii {
        private static final JSString[] STRINGS = new JSString[128];
        static {
            for (char i = 0; i < STRINGS.length; i++) {
                STRINGS[i] = new JSString(String.valueOf(i));
            }
        }
    }

    private static final class Integers {
        /** The digits and the sign of an int. */
        private static final int MAX_LENGTH = 11;
        private static final JSString[] STRINGS = new JSString[1024];
        static {
            for (int i = 0; i < STRINGS.length; i++) {
                STRINGS[i] = new JSString(Integer.toString(i));
            }
        }
    }
}
