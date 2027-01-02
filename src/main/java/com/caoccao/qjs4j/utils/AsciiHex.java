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

package com.caoccao.qjs4j.utils;

import java.util.Arrays;

/** Decodes ASCII hexadecimal digits and byte strings. */
public final class AsciiHex {
    private static final byte[] HEX_VALUES = hexValues();

    private AsciiHex() {
    }

    private static byte[] hexValues() {
        byte[] values = new byte[128];
        Arrays.fill(values, (byte) -1);
        for (int i = 0; i < 16; i++) {
            if (i < 10) {
                values['0' + i] = (byte) i;
            } else {
                values['a' + i - 10] = (byte) i;
                values['A' + i - 10] = (byte) i;
            }
        }
        return values;
    }

    public static byte[] parseHex(String text) {
        int length = text.length();
        if ((length & 1) != 0) {
            throw new IllegalArgumentException("Hex text must have an even length");
        }
        byte[] bytes = new byte[length / 2];
        for (int i = 0; i < length; i += 2) {
            int high = value(text.charAt(i));
            int low = value(text.charAt(i + 1));
            if ((high | low) < 0) {
                throw new IllegalArgumentException("Invalid ASCII hex digit at index " + (high < 0 ? i : i + 1));
            }
            bytes[i / 2] = (byte) ((high << 4) | low);
        }
        return bytes;
    }

    /** Read a fixed-width sequence of one to seven hexadecimal digits. */
    public static int read(String text, int start, int count) {
        if (count < 1 || count > 7 || start < 0 || start > text.length() - count) {
            return -1;
        }
        int result = 0;
        for (int i = start; i < start + count; i++) {
            int digit = value(text.charAt(i));
            if (digit < 0) {
                return -1;
            }
            result = (result << 4) | digit;
        }
        return result;
    }

    public static int value(int character) {
        return character >= 0 && character < HEX_VALUES.length ? HEX_VALUES[character] : -1;
    }
}
