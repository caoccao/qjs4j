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

package com.caoccao.qjs4j.builtins.text;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.Arrays;

/**
 * Builds the result of a string function from many parts. It checks the length before each part. Short parts are copied
 * into a buffer, which costs less than a node of a rope for each of them. Long ones stay as they are.
 */
public final class StringResultBuilder {
    /** The characters after which the buffer becomes a node of the rope. */
    private static final int MAX_BUFFER_LENGTH = 4096;
    /** The digits and the sign of an int. */
    private static final int MAX_INTEGER_LENGTH = 11;
    private static final int MIN_CAPACITY = 16;
    /** A text of this length or more is not copied. */
    private static final int MIN_NODE_LENGTH = 1024;
    /** The characters since the last node. */
    private char[] buffer;
    private int bufferLength;
    private final JSContext context;
    private JSString rope = JSString.EMPTY;

    public StringResultBuilder(JSContext context) {
        this(context, MIN_CAPACITY);
    }

    /**
     * @param capacity
     *            the length that the result probably has
     */
    public StringResultBuilder(JSContext context, int capacity) {
        this.context = context;
        buffer = new char[Math.max(MIN_CAPACITY, Math.min(capacity, MAX_BUFFER_LENGTH))];
    }

    public void append(JSString text) {
        int length = text.length();
        if (length < MIN_NODE_LENGTH) {
            append(text.value(), 0, length);
        } else {
            requireLength(length);
            flush();
            rope = JSString.concat(rope, text);
        }
    }

    public void append(String text) {
        append(text, 0, text.length());
    }

    /** Append a part of a text. A caller that has not checked the length has to expect a {@link JSException}. */
    public void append(String text, int start, int end) {
        int length = end - start;
        if (length >= MIN_NODE_LENGTH) {
            append(new JSString(text.substring(start, end)));
            return;
        }
        requireLength(length);
        // This can replace the buffer.
        int position = reserve(length);
        text.getChars(start, end, buffer, position);
        bufferLength += length;
    }

    public JSString build() {
        flush();
        return rope;
    }

    /** Whether a text of the given length would make the result too long. A RangeError is pending then. */
    public boolean exceedsMaxLength(long addition) {
        if ((long) length() + addition <= JSString.MAX_LENGTH) {
            return false;
        }
        context.throwRangeError("Invalid string length");
        return true;
    }

    private void flush() {
        if (bufferLength > 0) {
            rope = JSString.concat(rope, new JSString(new String(buffer, 0, bufferLength)));
            bufferLength = 0;
        }
    }

    public int length() {
        return rope.length() + bufferLength;
    }

    private void requireLength(int addition) {
        if (exceedsMaxLength(addition)) {
            throw new JSException(context.getPendingException());
        }
    }

    /** Make room for a short text and return where it begins. */
    private int reserve(int length) {
        if (length > buffer.length - bufferLength) {
            if (bufferLength + length > MAX_BUFFER_LENGTH) {
                flush();
            }
            if (length > buffer.length - bufferLength) {
                buffer = Arrays.copyOf(buffer, Math.min(MAX_BUFFER_LENGTH, 2 * (bufferLength + length)));
            }
        }
        return bufferLength;
    }

    /**
     * Append the digits of an integer without a string for them.
     *
     * @return false with a RangeError pending when the result would be too long
     */
    boolean tryAppend(int value) {
        int end = reserve(MAX_INTEGER_LENGTH) + MAX_INTEGER_LENGTH;
        int start = end;
        // The remainders of a negative number are negative, too. The smallest one has no positive counterpart.
        int rest = value < 0 ? value : -value;
        do {
            buffer[--start] = (char) ('0' - rest % 10);
            rest /= 10;
        } while (rest != 0);
        if (value < 0) {
            buffer[--start] = '-';
        }
        int length = end - start;
        if (exceedsMaxLength(length)) {
            return false;
        }
        System.arraycopy(buffer, start, buffer, bufferLength, length);
        bufferLength += length;
        return true;
    }

    /**
     * Append a part of a text.
     *
     * @return false with a RangeError pending when the result would be too long
     */
    public boolean tryAppend(String text, int start, int end) {
        if (exceedsMaxLength((long) end - start)) {
            return false;
        }
        append(text, start, end);
        return true;
    }
}
