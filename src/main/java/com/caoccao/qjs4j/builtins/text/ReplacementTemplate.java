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

import java.util.Arrays;

/**
 * The tokens of a replacement text, which GetSubstitution (ES2024 22.1.3.19.1) replaces with parts of a match. The text
 * is only searched once for all matches of a call, as V8's {@code CompiledReplacement} does.
 */
public final class ReplacementTemplate {
    /** A part that stands for itself. */
    private static final int LITERAL = -1;
    /** A part that is the name of a group. */
    private static final int NAME = -2;
    /** The integers that describe a part: its kind, which can be the number of a group, its start and its end. */
    private static final int PART_LENGTH = 3;
    /** A part that stands for the text before the match. */
    private static final int PREFIX = -3;
    /** A part that stands for the text after the match. */
    private static final int SUFFIX = -4;
    private int length;
    private int[] parts = new int[4 * PART_LENGTH];
    private final String text;

    private ReplacementTemplate(String text) {
        this.text = text;
    }

    private void add(int kind, int start, int end) {
        if (kind == LITERAL && length > 0 && parts[length - PART_LENGTH] == LITERAL && parts[length - 1] == start) {
            parts[length - 1] = end;
            return;
        }
        if (length == parts.length) {
            parts = Arrays.copyOf(parts, 2 * length);
        }
        parts[length] = kind;
        parts[length + 1] = start;
        parts[length + 2] = end;
        length += PART_LENGTH;
    }

    /**
     * Append the text that replaces a match.
     *
     * @param input
     *            the string that has been searched
     * @param start
     *            where the match starts
     * @param end
     *            where it ends
     * @return false with an exception pending when a group could not be read or the result would be too long
     */
    public boolean append(JSContext context, StringResultBuilder result, String input, int start, int end,
            Groups groups) {
        for (int i = 0; i < length; i += PART_LENGTH) {
            int from = parts[i + 1];
            int to = parts[i + 2];
            boolean appended = switch (parts[i]) {
                case LITERAL -> result.tryAppend(text, from, to);
                case NAME -> groups.append(result, text.substring(from, to));
                case PREFIX -> result.tryAppend(input, 0, start);
                case SUFFIX -> result.tryAppend(input, end, input.length());
                default -> groups.append(result, parts[i]);
            };
            if (!appended) {
                return false;
            }
            context.checkExecutionInterrupt();
        }
        return true;
    }

    /** Add the part that a dollar sign starts, which is not the last character, and return where the next one is. */
    private int parseToken(int start, int groupCount, boolean named) {
        char type = text.charAt(start + 1);
        int next = start + 2;
        switch (type) {
            case '$' -> add(LITERAL, start + 1, next);
            case '&' -> add(0, start, next);
            case '`' -> add(PREFIX, start, next);
            case '\'' -> add(SUFFIX, start, next);
            case '<' -> {
                int end = named ? text.indexOf('>', next) : -1;
                if (end >= 0) {
                    add(NAME, next, end);
                    return end + 1;
                }
                add(LITERAL, start, next);
            }
            default -> {
                int group = type >= '0' && type <= '9' ? type - '0' : 0;
                if (next < text.length() && type >= '0' && type <= '9') {
                    char digit = text.charAt(next);
                    int pair = group * 10 + digit - '0';
                    if (digit >= '0' && digit <= '9' && pair > 0 && pair < groupCount) {
                        add(pair, start, next + 1);
                        return next + 1;
                    }
                }
                if (group == 0 || group >= groupCount) {
                    // Only the dollar sign is certain not to start another token.
                    add(LITERAL, start, start + 1);
                    return start + 1;
                }
                add(group, start, next);
            }
        }
        return next;
    }

    /**
     * Find the tokens of a replacement text.
     *
     * @param groupCount
     *            the number of groups that a match has, of which the first one is the match itself
     * @param named
     *            whether groups can have names
     */
    public static ReplacementTemplate parse(String text, int groupCount, boolean named) {
        ReplacementTemplate template = new ReplacementTemplate(text);
        int size = text.length();
        int position = 0;
        while (position < size) {
            int token = text.indexOf('$', position);
            if (token < 0 || token == size - 1) {
                template.add(LITERAL, position, size);
                break;
            }
            if (token > position) {
                template.add(LITERAL, position, token);
            }
            position = template.parseToken(token, groupCount, named);
        }
        return template;
    }

    /** The groups of a match, of which the first one is the match itself. */
    public interface Groups {
        /**
         * Append a group by its number. One that took no part in the match is empty.
         *
         * @return false with a RangeError pending when the result would be too long
         */
        boolean append(StringResultBuilder result, int group);

        /**
         * Append a group by its name. One that does not exist or took no part in the match is empty.
         *
         * @return false with an exception pending
         */
        boolean append(StringResultBuilder result, String name);
    }
}
