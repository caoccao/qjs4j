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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A piece of a formatted number or range.
 *
 * @param type
 *            the type of the piece, as {@code formatToParts} names it
 * @param text
 *            the text
 * @param source
 *            the number of a range that the piece belongs to, as {@code formatRangeToParts} names it, or null
 */
public record NumberPart(String type, String text, String source) {
    static final String COMPACT = "compact";
    static final String CURRENCY = "currency";
    static final String GROUP = "group";
    static final String LITERAL = "literal";
    static final String MINUS_SIGN = "minusSign";
    static final String PERCENT_SIGN = "percentSign";
    static final String PLUS_SIGN = "plusSign";
    /** The source of what the numbers of a range have in common. */
    static final String SHARED = "shared";
    static final String UNIT = "unit";

    NumberPart(String type, String text) {
        this(type, text, null);
    }

    /**
     * Append a piece, joined with the one before it when both are literals of the same number. As in ICU, what is next
     * to a literal that both numbers of a range share, such as a mark for the text direction, is a part of it.
     */
    private static void append(List<NumberPart> parts, String type, String text, String source) {
        if (text.isEmpty()) {
            return;
        }
        NumberPart last = parts.isEmpty() ? null : parts.get(parts.size() - 1);
        if (last != null && last.type.equals(LITERAL) && type.equals(LITERAL)
                && (Objects.equals(source, last.source) || SHARED.equals(source) || SHARED.equals(last.source))) {
            parts.set(parts.size() - 1,
                    new NumberPart(type, last.text + text, SHARED.equals(source) ? source : last.source));
        } else {
            parts.add(new NumberPart(type, text, source));
        }
    }

    /** Whether a character at the edge of a piece is a literal of its own: spaces and marks for the text direction. */
    private static boolean isLiteral(char character) {
        return Character.getType(character) == Character.SPACE_SEPARATOR || character == '\t' || character == '\u061C'
                || character == '\u200E' || character == '\u200F' || character >= '\u202A' && character <= '\u202E'
                || character >= '\u2066' && character <= '\u2069';
    }

    /**
     * Separate the spaces around the text of each piece as literals.
     *
     * @param parts
     *            the pieces
     * @return the pieces, as a script gets them
     */
    static List<NumberPart> separateLiterals(List<NumberPart> parts) {
        List<NumberPart> result = new ArrayList<>(parts.size() + 2);
        for (NumberPart part : parts) {
            String text = part.text;
            int start = 0;
            int end = text.length();
            if (!part.type.equals(LITERAL) && !part.type.equals(GROUP)) {
                while (start < end && isLiteral(text.charAt(start))) {
                    start++;
                }
                while (end > start && isLiteral(text.charAt(end - 1))) {
                    end--;
                }
            }
            append(result, LITERAL, text.substring(0, start), part.source);
            append(result, part.type, text.substring(start, end), part.source);
            append(result, LITERAL, text.substring(end), part.source);
        }
        return result;
    }

    /**
     * The text of all pieces.
     *
     * @param parts
     *            the pieces
     * @return the text
     */
    public static String text(List<NumberPart> parts) {
        StringBuilder text = new StringBuilder();
        for (NumberPart part : parts) {
            text.append(part.text);
        }
        return text.toString();
    }

    static List<NumberPart> withSource(List<NumberPart> parts, String source) {
        return source == null
                ? parts
                : parts.stream().map(part -> new NumberPart(part.type, part.text, source)).toList();
    }
}
