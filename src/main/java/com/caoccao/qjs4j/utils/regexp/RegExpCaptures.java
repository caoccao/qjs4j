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

import com.caoccao.qjs4j.utils.unicode.UnicodeData;
import java.util.*;
import static com.caoccao.qjs4j.utils.regexp.RegExpCompiler.*;
import static com.caoccao.qjs4j.utils.regexp.RegExpEscapes.*;

/** Capture numbering and name resolution for a single regular expression. */
final class RegExpCaptures {
    /**
     * Maximum number of capture groups in one pattern, counting group 0: V8's limit, 32,767 explicit groups. Capture
     * indices are encoded in two bytes.
     * <p>
     * QuickJS's limit of 255, set by its one-byte encoding, would make a pattern with 255 groups that V8 compiles a
     * {@code SyntaxError}. A large capture count does not set an unbounded cost: each saved backtrack state grows by
     * two ints per capture, and the backtrack store is capped at 64 MB, past which a match is a {@code RangeError}.
     */
    static final int CAPTURE_COUNT_MAX = 32_768;
    private int count = 1; // Capture zero is the entire match.
    private final Map<String, Integer> indices;
    private List<String> names;
    private final int totalCount;

    private RegExpCaptures(int totalCount, Map<String, Integer> indices) {
        this.totalCount = totalCount;
        this.indices = indices;
    }

    int add(String name) {
        if (count >= CAPTURE_COUNT_MAX) {
            throw new RegExpSyntaxException("Too many captures");
        }
        int index = count++;
        if (name != null) {
            if (names == null) {
                names = new ArrayList<>();
            }
            while (names.size() < index) {
                names.add(null);
            }
            names.add(name);
        }
        return index;
    }

    int count() {
        return count;
    }

    boolean hasNames() {
        return !indices.isEmpty();
    }

    Integer indexOf(String name) {
        return indices.get(name);
    }

    String[] names() {
        if (!hasNames()) {
            return null;
        }
        return names == null ? new String[count] : names.toArray(new String[count]);
    }

    int totalCount() {
        return totalCount;
    }

    private static RegExpSyntaxException invalidName() {
        return new RegExpSyntaxException("Invalid capture group name");
    }

    /** Read the name of a group, up to the {@code >} that ends it. */
    private static GroupNameParseResult parseGroupName(int[] codePoints, int startPosition) {
        StringBuilder name = new StringBuilder();
        int position = startPosition;

        while (position < codePoints.length) {
            int codePoint = codePoints[position];
            if (codePoint == '>') {
                if (name.length() == 0) {
                    throw invalidName();
                }
                return new GroupNameParseResult(name.toString(), position + 1);
            }

            if (codePoint == '\\') {
                EscapedCodePoint escapedCodePoint = tryParseUnicodeEscapeAt(codePoints, position, true);
                if (escapedCodePoint == null) {
                    throw position + 1 < codePoints.length && codePoints[position + 1] == 'u'
                            ? new RegExpSyntaxException("Invalid Unicode escape")
                            : invalidName();
                }
                codePoint = escapedCodePoint.codePoint();
                position = escapedCodePoint.nextPosition();
                if (Character.isHighSurrogate((char) codePoint) && position < codePoints.length
                        && codePoints[position] == '\\') {
                    EscapedCodePoint trailingEscapedCodePoint = tryParseUnicodeEscapeAt(codePoints, position, true);
                    if (trailingEscapedCodePoint != null
                            && Character.isLowSurrogate((char) trailingEscapedCodePoint.codePoint())) {
                        codePoint = Character.toCodePoint((char) codePoint,
                                (char) trailingEscapedCodePoint.codePoint());
                        position = trailingEscapedCodePoint.nextPosition();
                    }
                }
            } else {
                // In non-unicode mode, codePoints may be UTF-16 code units.
                // Combine surrogate pairs for group names (which use Unicode ID_Start/ID_Continue).
                if (Character.isHighSurrogate((char) codePoint) && position + 1 < codePoints.length
                        && Character.isLowSurrogate((char) codePoints[position + 1])) {
                    codePoint = Character.toCodePoint((char) codePoint, (char) codePoints[position + 1]);
                    position += 2;
                } else {
                    position++;
                }
            }

            if (name.length() == 0) {
                if (!UnicodeData.isIdentifierStart(codePoint)) {
                    throw invalidName();
                }
            } else if (!UnicodeData.isIdentifierPart(codePoint)) {
                throw invalidName();
            }
            name.appendCodePoint(codePoint);
        }

        throw invalidName();
    }

    static String readName(RegExpCompilation context) {
        GroupNameParseResult result = parseGroupName(context.codePoints, context.position);
        context.position = result.nextPosition();
        return result.name();
    }

    static RegExpCaptures scan(int[] source, boolean mayHaveNames) {
        Map<String, Integer> indices = mayHaveNames ? new HashMap<>() : Map.of();
        Deque<Alternatives> groups = mayHaveNames ? new ArrayDeque<>() : null;
        if (groups != null) {
            groups.push(new Alternatives());
        }
        int next = 1;
        boolean inClass = false;
        for (int i = 0; i < source.length; i++) {
            int character = source[i];
            if (character == '\\') {
                i++;
            } else if (inClass) {
                inClass = character != ']';
            } else if (character == '[') {
                inClass = true;
            } else if (character == '|' && groups != null) {
                groups.peek().nextBranch();
            } else if (character == ')' && groups != null && groups.size() > 1) {
                Alternatives finished = groups.pop();
                groups.peek().merge(finished);
            } else if (character == '(') {
                if (i + 1 >= source.length || source[i + 1] != '?') {
                    next++;
                } else if (i + 2 < source.length && source[i + 2] == '<'
                        && (i + 3 == source.length || source[i + 3] != '=' && source[i + 3] != '!')) {
                    GroupNameParseResult named;
                    try {
                        named = parseGroupName(source, i + 3);
                    } catch (RegExpSyntaxException ignored) {
                        // It is reported when the pattern is compiled, after the errors before it.
                        named = null;
                    }
                    if (named != null) {
                        if (!groups.peek().current.add(named.name())) {
                            throw new RegExpSyntaxException("Duplicate capture group name");
                        }
                        indices.putIfAbsent(named.name(), next);
                        i = named.nextPosition() - 1;
                    }
                    next++;
                }
                if (groups != null) {
                    groups.push(new Alternatives());
                }
            }
        }
        return new RegExpCaptures(next, indices);
    }

    /** Names in sibling alternatives may be repeated. Closing a group exposes all its names to the parent branch. */
    private static final class Alternatives {
        final Set<String> completed = new HashSet<>();
        final Set<String> current = new HashSet<>();

        void merge(Alternatives nested) {
            current.addAll(nested.current);
            current.addAll(nested.completed);
        }

        void nextBranch() {
            completed.addAll(current);
            current.clear();
        }
    }

    private record GroupNameParseResult(String name, int nextPosition) {
    }
}
