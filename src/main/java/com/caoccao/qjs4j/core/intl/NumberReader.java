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

package com.caoccao.qjs4j.core.intl;

/**
 * Reads the numbers of generated data, which have five bits in each character, the lowest first. The sixth bit says
 * that another character follows.
 */
public final class NumberReader {
    private static final int[] DIGITS = new int[128];
    static {
        String digits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-";
        for (int index = 0; index < digits.length(); index++) {
            DIGITS[digits.charAt(index)] = index;
        }
    }
    private int part;
    private final String[] parts;

    private int position;

    /**
     * Create a reader for one text.
     *
     * @param text
     *            the text
     */
    public NumberReader(String text) {
        this(new String[]{text}, 0);
    }

    /**
     * Create a reader.
     *
     * @param parts
     *            the parts of the text
     * @param part
     *            the first one to read
     */
    public NumberReader(String[] parts, int part) {
        this.parts = parts;
        this.part = part;
    }

    /**
     * Whether another number follows.
     *
     * @return false at the end of the last part
     */
    public boolean hasNext() {
        return part < parts.length - 1 || part < parts.length && position < parts[part].length();
    }

    /**
     * Read a number.
     *
     * @return the number, which is not negative
     */
    public int next() {
        int value = 0;
        int shift = 0;
        while (true) {
            if (position == parts[part].length()) {
                part++;
                position = 0;
            }
            int digit = DIGITS[parts[part].charAt(position++)];
            value |= (digit & 31) << shift;
            if (digit < 32) {
                return value;
            }
            shift += 5;
        }
    }

    /**
     * Read a number with a sign, which is in its lowest bit. It may be the difference of two unsigned numbers.
     *
     * @return the number
     */
    public long signed() {
        long value = 0;
        int shift = 0;
        while (true) {
            if (position == parts[part].length()) {
                part++;
                position = 0;
            }
            int digit = DIGITS[parts[part].charAt(position++)];
            value |= (digit & 31L) << shift;
            if (digit < 32) {
                return (value & 1) == 0 ? value >>> 1 : -(value >>> 1);
            }
            shift += 5;
        }
    }
}
