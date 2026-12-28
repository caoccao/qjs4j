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

/** Decodes a single ASCII hexadecimal digit, including in code-point input. */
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
