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

import java.util.*;
import com.caoccao.qjs4j.utils.unicode.*;
import static com.caoccao.qjs4j.utils.regexp.RegExpEscapes.*;
import static com.caoccao.qjs4j.utils.regexp.RegExpCompiler.*;
import static com.caoccao.qjs4j.utils.regexp.RegExpCharacterClass.*;

/** UnicodeSets operands, string disjunctions and set operations in v-mode character classes. */
record RegExpUnicodeSet(int[] ranges, List<int[]> sequences, Integer singleCodePoint) {
    private static boolean isInvalidUnicodeSetsClassSinglePunctuator(int character) {
        return character == '(' || character == ')' || character == '[' || character == '{' || character == '}'
                || character == '/' || character == '-' || character == '|';
    }

    private static boolean isInvalidUnicodeSetsDoublePunctuator(RegExpCompilation context, int character) {
        if (!isUnicodeSetsReservedDoublePunctuator(character)) {
            return false;
        }
        int nextPosition = context.position + 1;
        return nextPosition < context.codePoints.length && context.codePoints[nextPosition] == character;
    }

    private static boolean isUnicodeSetsClassEnd(RegExpCompilation context) {
        return !context.hasMore() || context.peek() == ']';
    }

    private static boolean isUnicodeSetsOperatorAt(RegExpCompilation context, String operator) {
        if (context.position + operator.length() > context.codePoints.length) {
            return false;
        }
        for (int i = 0; i < operator.length(); i++) {
            if (context.codePoints[context.position + i] != operator.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Whether a character can be escaped in a class although it means nothing (ClassSetReservedPunctuator). */
    static boolean isReservedPunctuator(int character) {
        return character < 0x80 && "&-!#%,:;<=>@`~".indexOf(character) >= 0;
    }

    private static boolean isUnicodeSetsReservedDoublePunctuator(int character) {
        return character == '&' || character == '!' || character == '#' || character == '$' || character == '%'
                || character == '*' || character == '+' || character == ',' || character == '.' || character == ':'
                || character == ';' || character == '<' || character == '=' || character == '>' || character == '?'
                || character == '@' || character == '^' || character == '`' || character == '~';
    }

    private static RegExpUnicodeSet parseUnicodeSetsElement(RegExpCompilation context) {
        if (!context.hasMore()) {
            throw new RegExpSyntaxException("Unterminated character class");
        }
        int currentChar = context.peek();
        if (currentChar == '\\') {
            context.position++;
            return parseUnicodeSetsEscapeElement(context);
        }
        return single(readCharacter(context));
    }

    private static RegExpUnicodeSet parseUnicodeSetsEscapeElement(RegExpCompilation context) {
        if (!context.hasMore()) {
            throw new RegExpSyntaxException("\\ at end of pattern");
        }
        int escapedChar = context.peek();
        if (escapedChar == 'q') {
            return parseUnicodeSetsStringLiteralSet(context);
        }
        if (escapedChar == 'p' || escapedChar == 'P') {
            context.position++;
            return parseUnicodeSetsPropertyEscapeSet(context, escapedChar == 'P');
        }

        if ("dDwWsS".indexOf(escapedChar) >= 0) {
            context.position++;
            return new RegExpUnicodeSet(characterClassRanges(context, escapedChar), List.of(), null);
        }
        UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        int parsedValue = parseClassEscape(context, ranges);
        if (parsedValue == -1) {
            return new RegExpUnicodeSet(UnicodeRangeBuilder.normalize(ranges.toArray()), List.of(), null);
        }
        return single(parsedValue);
    }

    /**
     * ClassSetExpression in {@code v} mode: exactly one of a union, an intersection ({@code &&}) or a subtraction
     * ({@code --}), whose operands are nested classes, escapes or single characters but not ranges. The operators used
     * to be accepted in any mix, as in {@code [a&&b--c]} and {@code [ab&&c]}, and {@code [a&&&b]} was accepted.
     */
    private static RegExpUnicodeSet parseUnicodeSetsExpression(RegExpCompilation context) {
        if (isUnicodeSetsClassEnd(context)) {
            return new RegExpUnicodeSet(new int[0], List.of(), null);
        }
        // A class cannot start with an operator; V8 reports a leading "--" as two stray '-' characters.
        if (isUnicodeSetsOperatorAt(context, "&&")) {
            throw new RegExpSyntaxException("Invalid set operation in character class");
        }
        if (isUnicodeSetsOperatorAt(context, "--")) {
            throw new RegExpSyntaxException("Invalid character in character class");
        }
        context.lastUnicodeSetsOperandWasRange = false;
        RegExpUnicodeSet result = parseUnicodeSetsOperand(context);
        String operator = isUnicodeSetsOperatorAt(context, "&&")
                ? "&&"
                : isUnicodeSetsOperatorAt(context, "--") ? "--" : null;
        if (operator != null) {
            if (context.lastUnicodeSetsOperandWasRange) {
                throw new RegExpSyntaxException("Invalid set operation in character class");
            }
            while (isUnicodeSetsOperatorAt(context, operator)) {
                context.position += 2;
                // ClassIntersection :: ClassSetOperand && [lookahead ≠ &] ClassSetOperand
                if ("&&".equals(operator) && context.at('&')) {
                    throw new RegExpSyntaxException("Invalid character in character class");
                }
                context.lastUnicodeSetsOperandWasRange = false;
                RegExpUnicodeSet right = parseUnicodeSetsOperand(context);
                if (context.lastUnicodeSetsOperandWasRange) {
                    throw new RegExpSyntaxException("Invalid set operation in character class");
                }
                result = result.withCaseVariants(context).filter(right.withCaseVariants(context),
                        "&&".equals(operator));
            }
            if (!isUnicodeSetsClassEnd(context)) {
                throw new RegExpSyntaxException("Invalid set operation in character class");
            }
            return result.normalized();
        }
        if (isUnicodeSetsClassEnd(context)) {
            return result.normalized();
        }
        Union union = new Union();
        union.add(result);
        while (!isUnicodeSetsClassEnd(context)) {
            if (isUnicodeSetsOperatorAt(context, "&&") || isUnicodeSetsOperatorAt(context, "--")) {
                throw new RegExpSyntaxException("Invalid set operation in character class");
            }
            union.add(parseUnicodeSetsOperand(context));
        }
        return union.finish(null);
    }

    private static RegExpUnicodeSet parseUnicodeSetsOperand(RegExpCompilation context) {
        if (!context.hasMore()) {
            throw new RegExpSyntaxException("Unterminated character class");
        }
        if (context.peek() == '[') {
            RegExpUnicodeSet nested = read(context);
            context.lastUnicodeSetsOperandWasRange = false;
            rejectRange(context);
            return nested;
        }
        RegExpUnicodeSet firstElement = parseUnicodeSetsElement(context);
        if (firstElement.singleCodePoint() == null) {
            rejectRange(context);
            return firstElement;
        }
        if (context.position + 1 == context.codePoints.length && context.peek() == '-') {
            // A range cut off by the end of the pattern: the class is unterminated, as V8 reports it.
            throw new RegExpSyntaxException("Unterminated character class");
        }
        if (context.at('-') && !isUnicodeSetsOperatorAt(context, "--")
                && context.position + 1 < context.codePoints.length
                && context.codePoints[context.position + 1] != ']') {
            int rangeStart = firstElement.singleCodePoint();
            context.position++;
            boolean nestedClass = context.at('[');
            RegExpUnicodeSet rangeEndElement = nestedClass ? read(context) : parseUnicodeSetsElement(context);
            if (nestedClass || rangeEndElement.singleCodePoint() == null) {
                throw new RegExpSyntaxException("Invalid character class");
            }
            int rangeEnd = rangeEndElement.singleCodePoint();
            if (rangeStart > rangeEnd) {
                throw new RegExpSyntaxException("Range out of order in character class");
            }
            context.lastUnicodeSetsOperandWasRange = true;
            rejectRange(context);
            return new RegExpUnicodeSet(new int[]{rangeStart, rangeEnd}, List.of(), null);
        }
        return firstElement;
    }

    /** Only a character can begin a range, not the operand that has just been read. */
    private static void rejectRange(RegExpCompilation context) {
        if (context.at('-') && !isUnicodeSetsOperatorAt(context, "--")) {
            throw new RegExpSyntaxException(context.position + 1 == context.codePoints.length
                    ? "Unterminated character class"
                    : "Invalid character class");
        }
    }

    private static RegExpUnicodeSet parseUnicodeSetsPropertyEscapeSet(RegExpCompilation context, boolean inverted) {
        RegExpUnicodeSet set = readProperty(context, !inverted, true);
        if (inverted) {
            return set.inverted(context);
        }
        return set.sequences().isEmpty() ? set : set.normalized();
    }

    private static RegExpUnicodeSet parseUnicodeSetsStringLiteralSet(RegExpCompilation context) {
        context.position++; // Skip 'q'
        if (!context.consume('{')) {
            throw new RegExpSyntaxException("Invalid escape");
        }
        List<int[]> sequences = new ArrayList<>();
        do {
            List<Integer> characters = new ArrayList<>();
            while (!context.at('|') && !context.at('}')) {
                if (!context.hasMore()) {
                    throw new RegExpSyntaxException("Unterminated character class");
                }
                characters.add(readCharacter(context));
            }
            sequences.add(toIntArray(characters));
        } while (context.consume('|'));
        context.position++; // Skip '}'
        return new RegExpUnicodeSet(new int[0], sequences, null).normalized();
    }

    static RegExpUnicodeSet read(RegExpCompilation context) {
        context.position++; // Skip '['

        boolean inverted = context.consume('^');

        RegExpUnicodeSet extendedClassSet = parseUnicodeSetsExpression(context);
        if (!context.consume(']')) {
            throw new RegExpSyntaxException("Unterminated character class");
        }

        if (inverted) {
            if (!extendedClassSet.sequences().isEmpty()) {
                throw new RegExpSyntaxException("Negated character class may contain strings");
            }
            extendedClassSet = extendedClassSet.inverted(context);
        }

        return extendedClassSet;
    }

    /** Read a ClassSetCharacter, or an escape of one, with V8's message for each character that cannot be one. */
    private static int readCharacter(RegExpCompilation context) {
        int character = context.peek();
        if (character == '\\') {
            context.position++;
            if (!context.hasMore()) {
                throw new RegExpSyntaxException("\\ at end of pattern");
            }
            return RegExpCharacterClass.readClassCharacterEscape(context, context.read());
        }
        if (character == ']' || isInvalidUnicodeSetsClassSinglePunctuator(character)) {
            throw new RegExpSyntaxException("Invalid character in character class");
        }
        if (isInvalidUnicodeSetsDoublePunctuator(context, character)) {
            throw new RegExpSyntaxException("Invalid set operation in character class");
        }
        return context.read();
    }

    private static RegExpUnicodeSet single(int codePoint) {
        return new RegExpUnicodeSet(new int[]{codePoint, codePoint}, List.of(), codePoint);
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
    }

    private RegExpUnicodeSet normalized() {
        if (sequences.isEmpty()) {
            return this; // Range-only operands are normalized at their source.
        }
        Union union = new Union();
        union.add(this);
        return union.finish(singleCodePoint);
    }

    private RegExpUnicodeSet filter(RegExpUnicodeSet right, boolean intersect) {
        int[] filtered = UnicodePropertyResolver.intersectRanges(ranges,
                intersect ? right.ranges : UnicodePropertyResolver.invertRanges(right.ranges));
        if (sequences.isEmpty() || right.sequences.isEmpty()) {
            return new RegExpUnicodeSet(filtered, intersect ? List.of() : sequences, null);
        }
        Set<Sequence> keys = new HashSet<>();
        for (int[] sequence : right.sequences) {
            keys.add(new Sequence(sequence));
        }
        List<int[]> kept = new ArrayList<>();
        for (int[] sequence : sequences) {
            if (keys.contains(new Sequence(sequence)) == intersect) {
                kept.add(sequence);
            }
        }
        return new RegExpUnicodeSet(filtered, kept, null);
    }

    /** The code points outside this set. */
    RegExpUnicodeSet inverted(RegExpCompilation context) {
        return new RegExpUnicodeSet(UnicodePropertyResolver.invertRanges(withCaseVariants(context).ranges), List.of(),
                null);
    }

    /** The same set, or when the pattern ignores case an equivalent one that another set can be compared with. */
    private RegExpUnicodeSet withCaseVariants(RegExpCompilation context) {
        if (!context.isIgnoreCase()) {
            return this;
        }
        List<int[]> folded = new ArrayList<>();
        for (int[] sequence : sequences) {
            folded.add(Arrays.stream(sequence).map(CharacterProperties::caseFold).toArray());
        }
        return new RegExpUnicodeSet(RegExpCharacterSet.withCaseVariants(ranges), folded, singleCodePoint);
    }

    private record Sequence(int[] points) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Sequence sequence && Arrays.equals(points, sequence.points);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(points);
        }
    }

    private static final class Union {
        private final UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        private final Set<Sequence> seen = new HashSet<>();
        private final List<int[]> strings = new ArrayList<>();

        void add(RegExpUnicodeSet operand) {
            ranges.addAll(operand.ranges);
            for (int[] sequence : operand.sequences) {
                if (sequence.length == 1) {
                    ranges.add(sequence[0], sequence[0]);
                } else if (seen.add(new Sequence(sequence))) {
                    strings.add(sequence);
                }
            }
        }

        RegExpUnicodeSet finish(Integer single) {
            return new RegExpUnicodeSet(UnicodeRangeBuilder.normalize(ranges.toArray()), strings, single);
        }
    }
}
