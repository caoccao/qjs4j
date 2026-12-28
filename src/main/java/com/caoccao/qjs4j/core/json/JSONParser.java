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

package com.caoccao.qjs4j.core.json;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.utils.Ascii;
import com.caoccao.qjs4j.utils.AsciiHex;

import java.util.*;

/**
 * Parses one JSON input and tracks primitive source text when a reviver requests it. Invalid input is reported with the
 * messages of V8's JsonParser, at the character where V8 stops.
 */
public final class JSONParser {
    /** How many characters of the input a message about an unexpected character shows on each side of it. */
    private static final int MAX_CONTEXT_CHARACTERS = 10;
    private final JSContext context;
    // Source tracking for primitive values within structured types (arrays/objects)
    // Tracks both the source text and original parsed value per (parent, key) pair
    private final IdentityHashMap<JSObject, Map<String, SourceEntry>> elementSources;
    private final JSValue reviver;
    private final String text;

    public JSONParser(JSContext context, String text, JSValue reviver) {
        this.context = context;
        this.reviver = reviver;
        this.text = text;
        elementSources = reviver != null ? new IdentityHashMap<>() : null;
    }

    /**
     * Check the input of JSON.rawJSON: one string, number, boolean or null, with nothing around it.
     */
    public void checkRawValue() {
        if (!text.isEmpty()) {
            char first = text.charAt(0);
            if (first == '[' || first == '{' || isWhitespace(first)) {
                throw unexpectedCharacter(0);
            }
            if (parseValue().endIndex == text.length()) {
                return;
            }
        }
        throw new JSONParseException("Invalid value for JSON.rawJSON");
    }

    /**
     * Describe a problem at a position of the input: {@code <problem> at position 5 (line 1 column 6)}.
     *
     * @param problem
     *            the problem
     * @param position
     *            the index of the character that is wrong, or the length of the input
     * @return the exception to throw
     */
    private JSONParseException errorAt(String problem, int position) {
        int line = 1;
        int lineStart = 0;
        int i = 0;
        while (i < position) {
            char character = text.charAt(i++);
            // A line feed after a carriage return belongs to the same line break.
            if (character == '\r' && i < position && text.charAt(i) == '\n') {
                i++;
            }
            if (character == '\r' || character == '\n') {
                line++;
                lineStart = i;
            }
        }
        return new JSONParseException(problem + " at position " + position + " (line " + line + " column "
                + (position - lineStart + 1) + ")");
    }

    /**
     * A primitive retains its source while its current value is SameValue to the parsed value.
     */
    private String getSourceForValue(String key, JSObject holder, JSValue currentValue) {
        Map<String, SourceEntry> sources = elementSources.get(holder);
        SourceEntry entry = sources == null ? null : sources.get(key);
        return entry != null && JSObject.sameValue(entry.originalValue, currentValue) ? entry.sourceText : null;
    }

    /**
     * Recursive internalize operation for JSON.parse reviver. Based on ES2024 25.5.1.1 InternalizeJSONProperty and
     * QuickJS internalize_json_property. Now supports context.source (json-parse-with-source proposal).
     */
    private JSValue internalizeJSONProperty(JSObject holder, String name) {
        JSValue value = holder.get(JSPropertyKey.fromString(name));
        if (context.hasPendingException()) {
            return null;
        }

        String sourceText = null;

        if (value instanceof JSObject object) {
            int isArray = JSTypeChecking.isArray(context, value);
            if (isArray < 0) {
                return null; // exception from revoked proxy
            }

            if (isArray == 1) {
                long length = JSONObject.arrayLength(context, object);
                for (long i = 0; i < length; i++) {
                    if (!reviveProperty(object, JSPropertyKey.fromIndexString(i))) {
                        return null;
                    }
                }
            } else {
                List<String> keys = JSONObject.getEnumerableStringKeys(context, object);
                for (String key : keys) {
                    if (!reviveProperty(object, JSPropertyKey.fromString(key))) {
                        return null;
                    }
                }
            }
            if (context.hasPendingException()) {
                return null;
            }
        } else {
            // For primitive values, look up the source text
            sourceText = getSourceForValue(name, holder, value);
        }

        // Call reviver function with (key, value, context)
        JSValue nameValue = new JSString(name);
        JSObject contextObject = context.createJSObject();
        if (sourceText != null) {
            contextObject.createDataProperty(JSPropertyKey.fromString("source"), new JSString(sourceText));
        }
        return JSCall.call(context, reviver, holder, nameValue, value, contextObject);
    }

    public JSValue parse() {
        ParseResult result = parseValue();
        int end = skipWhitespace(result.endIndex);
        if (end != text.length()) {
            throw errorAt("Unexpected non-whitespace character after JSON", end);
        }
        if (reviver == null) {
            return result.value;
        }
        JSObject root = context.createJSObject();
        root.createDataProperty(JSPropertyKey.fromString(""), result.value);
        recordElementSource(root, "", result);
        JSValue revived = internalizeJSONProperty(root, "");
        return revived == null || context.hasPendingException() ? JSUndefined.INSTANCE : revived;
    }

    private ParseResult parseLiteral(int start, String literal, JSValue value) {
        if (!text.startsWith(literal, start)) {
            int matched = 1;
            while (start + matched < text.length() && text.charAt(start + matched) == literal.charAt(matched)) {
                matched++;
            }
            throw unexpectedCharacter(start + matched);
        }
        return new ParseResult(value, start + literal.length(), start);
    }

    private ParseResult parseNumber(int start) {
        int i = start;

        // Optional minus
        if (i < text.length() && text.charAt(i) == '-') {
            i++;
        }

        // Digits
        if (i >= text.length() || !Ascii.isDigit(text.charAt(i))) {
            throw errorAt("No number after minus sign in JSON", i);
        }

        // Integer part
        if (text.charAt(i) == '0') {
            i++;
            // Leading zero must not be followed by another digit
            if (i < text.length() && Ascii.isDigit(text.charAt(i))) {
                throw unexpectedCharacter(i);
            }
        } else {
            while (i < text.length() && Ascii.isDigit(text.charAt(i))) {
                context.checkExecutionInterrupt();
                i++;
            }
        }

        // Optional fraction
        if (i < text.length() && text.charAt(i) == '.') {
            i = readNumberDigits(i + 1, "Unterminated fractional number in JSON");
        }

        // Optional exponent
        if (i < text.length() && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            i++;
            if (i < text.length() && (text.charAt(i) == '+' || text.charAt(i) == '-')) {
                i++;
            }
            i = readNumberDigits(i, "Exponent part is missing a number in JSON");
        }

        String numberString = text.substring(start, i);
        return new ParseResult(JSNumber.of(Double.parseDouble(numberString)), i, start);
    }

    /**
     * Parse an object's property name and the colon after it.
     *
     * @return the index of the value
     */
    private int parseObjectKey(ParseFrame frame, int start) {
        ParseResult keyResult = parsePropertyName(start, frame.count);
        frame.key = ((JSString) keyResult.value).value();
        int i = skipWhitespace(keyResult.endIndex);
        if (i >= text.length() || text.charAt(i) != ':') {
            throw errorAt("Expected ':' after property name in JSON", i);
        }
        return skipWhitespace(i + 1);
    }

    private ParseResult parsePropertyName(int start, int propertyCount) {
        if (start >= text.length() || text.charAt(start) != '"') {
            throw errorAt(propertyCount > 0
                    ? "Expected double-quoted property name in JSON"
                    : "Expected property name or '}' in JSON", start);
        }
        return parseQuotedString(start, true);
    }

    private ParseResult parseQuotedString(int start, boolean propertyName) {
        StringBuilder builder = null;
        int segmentStart = start + 1;
        int i = start + 1;

        while (i < text.length()) {

            context.checkExecutionInterrupt();
            char character = text.charAt(i);

            if (character == '"') {
                String decoded = builder == null
                        ? text.substring(segmentStart, i)
                        : builder.append(text, segmentStart, i).toString();
                JSString value = new JSString(decoded);
                return propertyName ? new ParseResult(value, i + 1) : new ParseResult(value, i + 1, start);
            }

            if (character == '\\') {
                if (builder == null) {
                    builder = new StringBuilder();
                }
                builder.append(text, segmentStart, i);
                i++;
                if (i >= text.length()) {
                    throw unexpectedCharacter(i);
                }
                char escaped = text.charAt(i);
                switch (escaped) {
                    case '"' -> builder.append('"');
                    case '\\' -> builder.append('\\');
                    case '/' -> builder.append('/');
                    case 'b' -> builder.append('\b');
                    case 'f' -> builder.append('\f');
                    case 'n' -> builder.append('\n');
                    case 'r' -> builder.append('\r');
                    case 't' -> builder.append('\t');
                    case 'u' -> {
                        // Unicode escape
                        int codePoint = AsciiHex.read(text, i + 1, 4);
                        if (codePoint < 0) {
                            int invalid = i + 1;
                            while (invalid < text.length() && AsciiHex.value(text.charAt(invalid)) >= 0) {
                                invalid++;
                            }
                            throw errorAt("Bad Unicode escape in JSON", invalid);
                        }
                        builder.append((char) codePoint);
                        i += 4;
                    }
                    // V8 looks up what an escape means in a table for the characters up to U+00FF.
                    default ->
                        throw escaped <= 0xFF ? errorAt("Bad escaped character in JSON", i) : unexpectedCharacter(i);
                }
                segmentStart = i + 1;
            } else if (character <= 0x1F) {
                throw errorAt("Bad control character in string literal in JSON", i);
            }
            i++;
        }

        throw errorAt("Unterminated string in JSON", i);
    }

    /**
     * Parse a JSON value without recursion: arrays and objects being filled are kept on an explicit stack, so the
     * nesting depth costs heap rather than Java stack. Recursing once per level would make
     * {@code JSON.parse("[".repeat(100000) + "]".repeat(100000))}, which V8 parses, overflow into a {@code RangeError}
     * — or into a raw {@link StackOverflowError} on a thread with a small stack.
     */
    private ParseResult parseValue() {

        int length = text.length();
        Deque<ParseFrame> stack = new ArrayDeque<>();
        int i = 0;
        while (true) {
            context.checkExecutionInterrupt();
            // Read one value; an array or object that is not empty is opened instead, and read element by element.
            i = skipWhitespace(i);
            if (i >= length) {
                throw unexpectedCharacter(i);
            }
            char character = text.charAt(i);
            ParseResult completed;
            if (character == '[' || character == '{') {
                boolean isArray = character == '[';
                JSObject container = isArray ? context.createJSArray() : context.createJSObject();
                int next = skipWhitespace(i + 1);
                if (next < length && text.charAt(next) == (isArray ? ']' : '}')) {

                    completed = new ParseResult(container, next + 1);
                } else {
                    ParseFrame frame = new ParseFrame(container);
                    stack.push(frame);
                    i = isArray ? next : parseObjectKey(frame, next);
                    continue;
                }
            } else {
                completed = switch (character) {
                    case '"' -> parseQuotedString(i, false);
                    case 't' -> parseLiteral(i, "true", JSBoolean.TRUE);
                    case 'f' -> parseLiteral(i, "false", JSBoolean.FALSE);
                    case 'n' -> parseLiteral(i, "null", JSNull.INSTANCE);
                    case '-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> parseNumber(i);
                    default -> throw unexpectedCharacter(i);
                };
            }
            // Hand the completed value to the containers it closes, innermost first.
            while (true) {
                context.checkExecutionInterrupt();
                ParseFrame frame = stack.peek();
                if (frame == null) {
                    return completed;
                }
                boolean isArray = frame.container instanceof JSArray;
                if (isArray) {
                    JSArray array = (JSArray) frame.container;
                    array.push(completed.value);
                    if (elementSources != null && completed.sourceStart >= 0) {
                        recordElementSource(array, String.valueOf(frame.count), completed);
                    }
                } else {
                    // CreateDataProperty, not [[Set]], so __proto__ is an ordinary property.
                    frame.container.createDataProperty(JSPropertyKey.fromString(frame.key), completed.value);
                    recordElementSource(frame.container, frame.key, completed);
                }
                frame.count++;
                i = skipWhitespace(completed.endIndex);
                if (i < length && text.charAt(i) == (isArray ? ']' : '}')) {
                    stack.pop();
                    completed = new ParseResult(frame.container, i + 1);
                    continue;
                }
                if (i >= length || text.charAt(i) != ',') {
                    throw errorAt(isArray
                            ? "Expected ',' or ']' after array element in JSON"
                            : "Expected ',' or '}' after property value in JSON", i);
                }
                i = skipWhitespace(i + 1);
                if (!isArray) {
                    i = parseObjectKey(frame, i);
                }
                break;
            }
        }
    }

    private int readNumberDigits(int i, String problemWithoutDigit) {
        if (i >= text.length() || !Ascii.isDigit(text.charAt(i))) {
            throw errorAt(problemWithoutDigit, i);
        }
        while (i < text.length() && Ascii.isDigit(text.charAt(i))) {
            context.checkExecutionInterrupt();
            i++;
        }
        return i;
    }

    private void recordElementSource(JSObject parent, String key, ParseResult result) {
        // Structured types (objects/arrays) have sourceStart=-1, skip them
        if (elementSources == null || result.sourceStart < 0) {
            return;
        }
        elementSources.computeIfAbsent(parent, k -> new HashMap<>()).put(key,
                new SourceEntry(text.substring(result.sourceStart, result.endIndex), result.value));
    }

    private boolean reviveProperty(JSObject holder, JSPropertyKey key) {
        context.checkExecutionInterrupt();
        if (context.hasPendingException()) {
            return false;
        }
        JSValue result = internalizeJSONProperty(holder, key.toPropertyString());
        if (context.hasPendingException()) {
            return false;
        }
        // InternalizeJSONProperty ignores a false result from [[Delete]] or CreateDataProperty.
        if (result instanceof JSUndefined) {
            holder.delete(key, false);
        } else {
            holder.createDataProperty(key, result);
        }
        return !context.hasPendingException();
    }

    private int skipWhitespace(int start) {
        int i = start;
        while (i < text.length()) {
            context.checkExecutionInterrupt();
            char character = text.charAt(i);
            if (isWhitespace(character)) {
                i++;
            } else {
                break;
            }
        }
        return i;
    }

    /**
     * Describe a character that nothing in JSON has where it stands. V8 names strings and numbers by their kind, and
     * any other character with the input around it. The inputs that come from passing something else than text are only
     * quoted.
     *
     * @param position
     *            the index of the character, or the length of the input for its end
     * @return the exception to throw
     */
    private JSONParseException unexpectedCharacter(int position) {
        int length = text.length();
        if (position >= length) {
            return new JSONParseException("Unexpected end of JSON input");
        }
        char character = text.charAt(position);
        if (character == '"') {
            return errorAt("Unexpected string in JSON", position);
        }
        if (character == '-' || Ascii.isDigit(character)) {
            return errorAt("Unexpected number in JSON", position);
        }
        switch (text) {
            case "[object Object]", "undefined", "Infinity", "NaN" -> {
                return new JSONParseException("\"" + text + "\" is not valid JSON");
            }
        }
        boolean shorten = length > 2 * MAX_CONTEXT_CHARACTERS;
        // As in V8, the dots before the input also stand where the context starts with its first character.
        boolean cutBefore = shorten && position >= MAX_CONTEXT_CHARACTERS;
        boolean cutAfter = shorten && position + MAX_CONTEXT_CHARACTERS < length;
        String context = text.substring(cutBefore ? position - MAX_CONTEXT_CHARACTERS : 0,
                cutAfter ? position + MAX_CONTEXT_CHARACTERS : length);
        return new JSONParseException("Unexpected token '" + character + "', " + (cutBefore ? "..." : "") + "\""
                + context + "\"" + (cutAfter ? "..." : "") + " is not valid JSON");
    }

    /**
     * Check if a char is a JSON whitespace character (tab, newline, carriage return, space).
     */
    public static boolean isWhitespace(char character) {
        return character == 0x0009 || character == 0x000A || character == 0x000D || character == 0x0020;
    }

    /**
     * Invalid input, with the message of the SyntaxError for it.
     */
    public static final class JSONParseException extends RuntimeException {
        JSONParseException(String message) {
            super(message);
        }
    }

    /**
     * An array or object the parser is filling: the number of completed members and the pending object key.
     */
    private static final class ParseFrame {
        private final JSObject container;
        private int count;
        private String key;

        private ParseFrame(JSObject container) {
            this.container = container;
        }
    }

    private record ParseResult(JSValue value, int endIndex, int sourceStart) {
        ParseResult(JSValue value, int endIndex) {
            this(value, endIndex, -1);
        }

    }
    /**
     * Tracks the source text and original parsed value for a property. Used to detect when a reviver has modified a
     * value (source becomes undefined).
     */
    private record SourceEntry(String sourceText, JSValue originalValue) {
    }
}
