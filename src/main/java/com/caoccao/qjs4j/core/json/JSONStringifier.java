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
import com.caoccao.qjs4j.core.property.EnumerableProperties;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.utils.DtoaConverter;

import java.util.*;

/**
 * A single JSON.stringify invocation. It keeps the objects and arrays that it is inside of on the heap rather than on
 * the Java stack, because a script can nest them deeper than the stack.
 */
public final class JSONStringifier {
    /** How many objects of a long cycle an error names after the one it starts with, and before the last key. */
    private static final int CYCLE_PREFIX = 2;
    private static final int CYCLE_SUFFIX = 1;
    private static final int INTERRUPT_CHECK_INTERVAL = 4096;
    private static final int LONG_STRING = 1024;
    private static final long MAX_ARRAY_LENGTH = 0xFFFF_FFFFL;
    /**
     * How deep the output can become while a script produces it, for example a {@code toJSON} that returns an array of
     * itself, which never ends, and while it is indented, as its size grows with the square of the depth. V8 uses its
     * stack in these cases, which is enough for half as many levels. Without them the depth is that of the data.
     */
    private static final int MAX_PRODUCED_LEVELS = 10_000;
    private static final JSPropertyKey ROOT = JSPropertyKey.fromString("");
    /** Up to this depth, to search the levels for an object one by one is faster than a map. */
    private static final int SEARCHED_LEVELS = 16;
    private static final int SHORT_STRING = 16;
    private static final JSPropertyKey TO_JSON = JSPropertyKey.fromString("toJSON");
    private StringBuilder builder;
    private final JSContext context;
    private String gap;
    /** The gap once for each level; null without a gap. */
    private StringBuilder indent;
    /** The object or array that is being written, inside of its parents; null outside all of them. */
    private Level innermost;
    private final JSONObject json;
    /** The levels by the identity of their objects, or null while there have been few. */
    private Map<JSObject, Level> levelsByObject;
    private List<JSPropertyKey> propertyList;
    private JSValue replacerFunction;

    public JSONStringifier(JSContext context, JSONObject json) {
        this.context = context;
        this.json = json;
    }

    /** Copy runs between escapes, starting at the first character that has not already been written. */
    private void appendEscapedString(String string, int start) {
        int length = string.length();
        if (length >= LONG_STRING) {
            checkLength(length);
            // Without room for what comes after a long string, the buffer would become twice as large as necessary.
            builder.ensureCapacity(builder.length() + length + LONG_STRING);
        }
        // A surrogate pair can take the scan past a polling boundary in one step.
        int nextCheck = INTERRUPT_CHECK_INTERVAL - 1;
        for (int i = start; i < length; i++) {
            if (i >= nextCheck) {
                context.checkExecutionInterrupt();
                nextCheck += INTERRUPT_CHECK_INTERVAL;
            }
            char character = string.charAt(i);
            if (!needsEscape(character)) {
                continue;
            }
            if (Character.isHighSurrogate(character) && i + 1 < length
                    && Character.isLowSurrogate(string.charAt(i + 1))) {
                i++;
                continue;
            }
            builder.append(string, start, i);
            start = i + 1;
            if (Character.isSurrogate(character)) {
                QuotedString.appendUnicodeEscape(builder, character);
            } else {
                QuotedString.appendQuotedChar(builder, character);
            }
            checkLength(0);
        }
        if (start == 0) {
            builder.append(string);
        } else if (start < length) {
            builder.append(string, start, length);
        }
    }

    private void appendIndent() {
        if (indent != null) {
            builder.append('\n').append(indent);
        }
    }

    private void appendNumber(double value) {
        if (Double.isFinite(value)) {
            DtoaConverter.append(builder, value);
        } else {
            builder.append("null");
        }
    }

    /** Keep the primitive writes independent of the handling of nested objects and wrappers. */
    private void appendPrimitive(JSValue value) {
        if (value instanceof JSString string) {
            appendQuotedString(string.value());
        } else if (value instanceof JSNumber number) {
            appendNumber(number.value());
        } else {
            builder.append(value instanceof JSBoolean jsBoolean ? String.valueOf(jsBoolean.value()) : "null");
        }
    }

    /**
     * Escape a string for JSON output. Based on QuickJS JS_ToQuotedString. Escapes lone surrogates (0xD800-0xDFFF) as
     * unicode escape sequences.
     */
    private void appendQuotedString(String string) {
        int length = string.length();
        builder.append('"');
        if (length < SHORT_STRING) {
            for (int i = 0; i < length; i++) {
                char c = string.charAt(i);
                if (needsEscape(c)) {
                    appendEscapedString(string, i);
                    break;
                }
                builder.append(c);
            }
        } else {
            appendEscapedString(string, 0);
        }
        builder.append('"');
    }

    private Level arrayLevel(JSObject object) {
        long length = object instanceof JSArray array ? array.getLength() : JSONObject.arrayLength(context, object);
        if (length > MAX_ARRAY_LENGTH) {
            // Only a proxy has so many elements, and their text would be too long.
            throw new JSException(context.throwRangeError("Invalid string length"));
        }
        int written = 0;
        if (object instanceof JSArray array && replacerFunction == null && indent == null) {
            written = writeDataElements(array, length);
            if (written == length) {
                builder.append(']');
                return null;
            }
        }
        return remainingElements(object, length, written);
    }

    /** A dense array element that needs neither a lookup nor an index string for a call to script. */
    private boolean canWriteElement(JSValue value) {
        return replacerFunction == null && (isJSONPrimitive(value) || value instanceof JSObject object
                && !JSTypeChecking.isCallable(object) && JSObject.PROPERTY_LAYOUT.lacks(object, TO_JSON));
    }

    /**
     * Throw a RangeError if the output is longer than a string can be.
     *
     * @param addition
     *            the number of characters that are certain to be added
     */
    private void checkLength(int addition) {
        if ((long) builder.length() + addition > JSString.MAX_LENGTH) {
            throw new JSException(context.throwRangeError("Invalid string length"));
        }
    }

    /**
     * V8's message for an object that contains itself: "Converting circular structure to JSON\n --> starting at object
     * with constructor 'X'\n --- property 'y' closes the circle". Of a long cycle it names the first and the last
     * objects only.
     *
     * @param start
     *            the level of the object that the innermost level contains again
     */
    private String describeCycle(Level start) {
        StringBuilder message = new StringBuilder(
                "Converting circular structure to JSON\n    --> starting at object with ")
                .append(start.describeConstructor());
        List<Level> cycle = new ArrayList<>();
        for (Level level = innermost; level != start; level = level.parent) {
            cycle.add(level);
        }
        Collections.reverse(cycle);
        int prefixEnd = Math.min(cycle.size(), CYCLE_PREFIX);
        int suffix = Math.max(prefixEnd, cycle.size() - CYCLE_SUFFIX);
        for (int i = 0; i < cycle.size(); i++) {
            if (i == prefixEnd && i < suffix) {
                message.append("\n    |     ...");
                i = suffix;
            }
            Level level = cycle.get(i);
            message.append("\n    |     ").append(level.parent.describeKey()).append(" -> object with ")
                    .append(level.describeConstructor());
        }
        return message.append("\n    --- ").append(innermost.describeKey()).append(" closes the circle").toString();
    }

    /** The level of an object that is being written, or null. */
    private Level findLevel(JSObject object) {
        if (levelsByObject != null) {
            return levelsByObject.get(object);
        }
        Level level = innermost;
        while (level != null && level.object != object) {
            level = level.parent;
        }
        return level;
    }

    private String indentation(JSValue space) {
        JSValue value = unboxStringOrNumber(space);
        if (value instanceof JSNumber number) {
            return " ".repeat(Math.min(10, Math.max(0, (int) number.value())));
        }
        if (value instanceof JSString string) {
            return string.value().substring(0, Math.min(10, string.value().length()));
        }
        return "";
    }

    /**
     * Whether an object goes to the output as it is stored in the object or array around it, without indentation and
     * without a function of the script that could have made it.
     */
    private boolean isPlainData(JSObject object) {
        return indent == null && replacerFunction == null && innermost.isStored(object);
    }

    /**
     * Check and transform value according to toJSON and replacer. Based on QuickJS js_json_check. Returns the processed
     * value, or null on exception.
     */
    private JSValue jsonCheck(JSValue holder, JSValue value, JSPropertyKey key) {
        if (value instanceof JSObject || value instanceof JSBigInt) {
            JSValue toJSON;
            if (value instanceof JSObject object) {
                toJSON = JSObject.PROPERTY_LAYOUT.lacks(object, TO_JSON) ? JSUndefined.INSTANCE : object.get(TO_JSON);
            } else {
                // Use the primitive BigInt as receiver for an inherited getter.
                JSObject boxed = JSTypeConversions.toObject(context, value);
                toJSON = boxed == null ? null : boxed.get(TO_JSON, value);
            }
            if (context.hasPendingException()) {
                return null;
            }
            if (JSTypeChecking.isCallable(toJSON)) {
                value = JSCall.call(context, toJSON, value, new JSString(key.toPropertyString()));
                if (value == null) {
                    return null;
                }
            }
        }

        // Apply replacer function
        if (replacerFunction != null) {
            value = JSCall.call(context, replacerFunction, holder, new JSString(key.toPropertyString()), value);
            if (value == null) {
                return null;
            }
        }

        // Determine what to keep based on the tag
        // Following QuickJS js_json_check: keep objects (non-function), strings, numbers, booleans, null, bigint
        if (value instanceof JSObject) {
            if (JSTypeChecking.isCallable(value)) {
                return JSUndefined.INSTANCE;
            }
            return value;
        }
        // A BigInt still has to raise a TypeError. Symbols and undefined are omitted.
        return isJSONPrimitive(value) || value instanceof JSBigInt ? value : JSUndefined.INSTANCE;
    }

    /** What {@link #objectLevel} does for an object with elements, which come first, or with a list of names. */
    private Level listedLevel(JSObject object) {
        int written = 0;
        EnumerableProperties named = propertyList != null ? null : object.findEnumerableProperties();
        if (named != null && replacerFunction == null && indent == null) {
            int[] indices = object.getElementIndices();
            written = writeDataElements(object, indices);
            if (written == indices.length) {
                if (named.getNameCount() == 0) {
                    builder.append('}');
                    return null;
                }
                Level level = remainingProperties(object, named, 0);
                level.hasContent = written != 0;
                return level;
            }
        }
        List<JSPropertyKey> keys = propertyList != null ? propertyList : enumerableKeys(context, object);
        Level level = new Level(innermost, object, keys, null, keys.size());
        level.position = written;
        level.hasContent = written != 0;
        return level;
    }

    /** Return the continuation for the remaining properties, or null if the whole object was written. */
    private Level objectLevel(JSObject object) {
        JSShape shape = propertyList == null ? object.getPlainShape() : null;
        if (shape == null) {
            return listedLevel(object);
        }
        EnumerableProperties properties = shape.getEnumerableProperties();
        context.checkExecutionInterrupt();
        if (replacerFunction == null && indent == null && !properties.hasAccessors()) {
            return writeDataProperties(object, properties);
        }
        return remainingProperties(object, properties, 0);
    }

    /**
     * Start an object or array and keep a level only while there is more to write.
     *
     * @return true if the value is complete
     */
    private boolean openLevel(JSObject object) {
        Level start = findLevel(object);
        if (start != null) {
            context.throwTypeError(describeCycle(start));
            return false;
        }
        if (innermost != null && innermost.depth >= MAX_PRODUCED_LEVELS && !isPlainData(object)) {
            context.throwStackOverflow();
            return false;
        }
        int isArray = JSTypeChecking.isArray(context, object);
        if (isArray < 0) {
            return false;
        }
        builder.append(isArray == 1 ? '[' : '{');
        Level next = isArray == 1 ? arrayLevel(object) : objectLevel(object);
        if (context.hasPendingException()) {
            return false;
        }
        if (next == null) {
            return true;
        }
        push(next);
        return false;
    }

    private void push(Level next) {
        innermost = next;
        if (levelsByObject != null) {
            levelsByObject.put(next.object, next);
        } else if (innermost.depth > SEARCHED_LEVELS) {
            levelsByObject = new IdentityHashMap<>();
            for (Level level = innermost; level != null; level = level.parent) {
                levelsByObject.put(level.object, level);
            }
        }
        if (indent != null) {
            indent.append(gap);
        }
    }

    /**
     * Finish processing a property, including any calls to toJSON and the replacer.
     *
     * @param value
     *            the value read directly, or null if an ordinary lookup is needed
     * @return the value; null with an exception pending
     */
    private JSValue readProperty(JSObject holder, JSPropertyKey key, JSValue value) {
        if (value == null) {
            value = holder.get(key);
            if (context.hasPendingException()) {
                return null;
            }
        }
        value = jsonCheck(holder, value == null ? JSUndefined.INSTANCE : value, key);
        return context.hasPendingException() ? null : value;
    }

    private Level remainingElements(JSObject object, long length, int written) {
        Level level = new Level(innermost, object, null, null, length);
        level.position = written;
        return level;
    }

    private Level remainingProperties(JSObject object, EnumerableProperties properties, int written) {
        Level level = new Level(innermost, object, null, properties, properties.getNameCount());
        level.position = written;
        level.hasContent = written != 0;
        return level;
    }

    private List<JSPropertyKey> replacerProperties(JSObject replacer) {
        Set<String> keys = new LinkedHashSet<>();
        long length = JSONObject.arrayLength(context, replacer);
        for (long i = 0; i < length && !context.hasPendingException(); i++) {
            context.checkExecutionInterrupt();
            JSValue item = replacer.get(JSPropertyKey.fromIndexString(i));
            if (context.hasPendingException()) {
                break;
            }
            if (item instanceof JSString string) {
                keys.add(string.value());
            } else if (item instanceof JSNumber || item instanceof JSStringObject || item instanceof JSNumberObject) {
                JSString key = JSTypeConversions.toString(context, item);
                if (!context.hasPendingException()) {
                    keys.add(key.value());
                }
            }
        }
        List<JSPropertyKey> properties = new ArrayList<>(keys.size());
        for (String key : keys) {
            properties.add(JSPropertyKey.fromString(key));
        }
        return properties;
    }

    private void startItem(int index) {
        context.checkExecutionInterrupt();
        checkLength(0);
        if (index != 0) {
            builder.append(',');
        }
    }

    private void startProperty(int index, JSPropertyKey name) {
        startItem(index);
        appendQuotedString(name.toPropertyString());
        builder.append(':');
    }

    public JSValue stringify(JSValue[] args) {
        JSValue value = args[0];

        if (args.length > 1) {
            JSValue replacer = args[1];
            // V8 looks for an array first, which only makes a difference for a revoked proxy of a function.
            if (replacer instanceof JSObject object && JSTypeChecking.isArray(context, object) == 1) {
                propertyList = replacerProperties(object);
            } else if (JSTypeChecking.isCallable(replacer)) {
                replacerFunction = replacer;
            }
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
        gap = args.length > 2 ? indentation(args[2]) : "";
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (!gap.isEmpty()) {
            indent = new StringBuilder();
        }

        // Only a callable replacer can observe the root holder as its receiver.
        JSValue holder = JSUndefined.INSTANCE;
        if (replacerFunction != null) {
            JSObject root = context.createJSObject();
            root.createDataProperty(ROOT, value);
            holder = root;
        }
        JSValue processedValue = jsonCheck(holder, value, ROOT);
        if (processedValue == null || context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (processedValue instanceof JSUndefined) {
            return JSUndefined.INSTANCE;
        }

        builder = new StringBuilder(initialCapacity(processedValue));
        if (!writeValue(processedValue)) {
            writeLevels();
        }
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        checkLength(0);
        return new JSString(builder.toString());
    }

    private JSValue unboxStringOrNumber(JSValue value) {
        if (value instanceof JSStringObject) {
            return JSTypeConversions.toString(context, value);
        }
        if (value instanceof JSNumberObject) {
            return JSTypeConversions.toNumber(context, value);
        }
        return value;
    }

    /** Stop before a hole, accessor or non-primitive. Only the general walk can observe a prototype or call script. */
    private int writeDataElements(JSArray array, long length) {
        int count = (int) Math.min(length, Integer.MAX_VALUE);
        if (array.hasUnboxedElements()) {
            for (int i = 0; i < count; i++) {
                double number = array.getDenseNumber(i);
                if (!JSArray.isDenseNumber(number)) {
                    return i;
                }
                startItem(i);
                appendNumber(number);
            }
        } else {
            for (int i = 0; i < count; i++) {
                JSValue value = array.getDenseElement(i);
                if (!isJSONPrimitive(value)) {
                    return i;
                }
                startItem(i);
                appendPrimitive(value);
            }
        }
        return count;
    }

    /** The same for the elements of a plain object. Return how many of them have been written. */
    private int writeDataElements(JSObject object, int[] indices) {
        for (int i = 0; i < indices.length; i++) {
            double number = JSObject.getUnboxedElement(object, indices[i]);
            JSValue value = JSArray.isDenseNumber(number) ? null : object.getOwnElement(indices[i]);
            if (value != null && !isJSONPrimitive(value)) {
                return i;
            }
            startItem(i);
            builder.append('"').append(indices[i]).append("\":");
            if (value == null) {
                appendNumber(number);
            } else {
                appendPrimitive(value);
            }
        }
        return indices.length;
    }

    /**
     * The shape check covers the leading fields until something can call script. An array with no toJSON of its own or
     * inherited can contribute its primitive elements without releasing that guarantee. At the first unread field or
     * element the general walk takes over, so nesting never recurses.
     */
    private Level writeDataProperties(JSObject object, EnumerableProperties properties) {
        int count = properties.getNameCount();
        int[] offsets = properties.getOffsets();
        JSPropertyKey[] names = properties.getKeys();
        for (int i = 0; i < count; i++) {
            JSValue value = JSObject.PROPERTY_LAYOUT.read(object, offsets[i]);
            if (isJSONPrimitive(value)) {
                startProperty(i, names[i]);
                appendPrimitive(value);
            } else if (value instanceof JSArray array && findLevel(array) == null
                    && JSObject.PROPERTY_LAYOUT.lacks(array, TO_JSON)) {
                startProperty(i, names[i]);
                builder.append('[');
                long length = array.getLength();
                int written = writeDataElements(array, length);
                if (written != length) {
                    // The child can run script from here. Snapshot the parent before resuming the child.
                    push(remainingProperties(object, properties, i + 1));
                    return remainingElements(array, length, written);
                }
                builder.append(']');
            } else {
                return remainingProperties(object, properties, i);
            }
        }
        builder.append('}');
        return null;
    }

    /**
     * Write the elements of an array from its position on, up to one that is a level of its own.
     *
     * @return whether that was all of them; false as well with an exception pending
     */
    private boolean writeElements(Level level) {
        while (level.position < level.length) {
            context.checkExecutionInterrupt();
            checkLength(0);
            long index = level.position++;
            if (index > 0) {
                builder.append(',');
            }
            appendIndent();
            JSValue value = level.object instanceof JSArray array && index <= Integer.MAX_VALUE
                    ? array.getDenseElement((int) index)
                    : null;
            if (!canWriteElement(value)) {
                value = readProperty(level.object, JSPropertyKey.fromIndex(index), value);
            }
            if (value == null) {
                return false;
            }
            if (value instanceof JSUndefined) {
                builder.append("null");
            } else if (!writeValue(value)) {
                return false;
            }
        }
        return true;
    }

    /** Write the levels until none is left, or an exception is pending. */
    private void writeLevels() {
        while (innermost != null && !context.hasPendingException()) {
            Level level = innermost;
            boolean array = level.isArray();
            if (array ? writeElements(level) : writeProperties(level)) {
                innermost = level.parent;
                if (levelsByObject != null) {
                    levelsByObject.remove(level.object);
                }
                if (indent != null) {
                    indent.setLength(indent.length() - gap.length());
                }
                if (array ? level.length > 0 : level.hasContent) {
                    appendIndent();
                }
                builder.append(array ? ']' : '}');
            }
        }
    }

    /**
     * Write the properties of an object from its position on, up to one whose value is a level of its own.
     *
     * @return whether that was all of them; false as well with an exception pending
     */
    private boolean writeProperties(Level level) {
        while (level.position < level.length) {
            context.checkExecutionInterrupt();
            checkLength(0);
            int index = (int) level.position++;
            JSPropertyKey key = level.keyAt(index);
            JSValue value = level.properties == null ? null : level.properties.readDataProperty(level.object, index);
            if (replacerFunction != null || !isJSONPrimitive(value)) {
                value = readProperty(level.object, key, value);
            }
            if (value == null) {
                return false;
            }
            if (value instanceof JSUndefined) {
                continue;
            }
            if (level.hasContent) {
                builder.append(',');
            }
            level.hasContent = true;
            appendIndent();
            appendQuotedString(key.toPropertyString());
            builder.append(':');
            if (indent != null) {
                builder.append(' ');
            }
            if (!writeValue(value)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Write a value that {@link #jsonCheck} has let through. Based on QuickJS js_json_to_str.
     *
     * @return whether the value is complete; false when it is now the innermost level, or an exception is pending
     */
    private boolean writeValue(JSValue value) {
        // Wrapper objects stand for what they wrap, by way of ToNumber and ToString.
        if (value instanceof JSObject) {
            value = unboxStringOrNumber(value);
            if (context.hasPendingException()) {
                return false;
            }
            if (value instanceof JSBooleanObject booleanObject) {
                value = booleanObject.getPrimitiveValue();
            } else if (value instanceof JSBigIntObject bigIntObject) {
                value = bigIntObject.getPrimitiveValue();
            }
        }
        if (value instanceof JSObject object) {
            if (json.isRawJSONObject(object) && object.get("rawJSON") instanceof JSString raw) {
                builder.append(raw.value());
                return true;
            }
            return openLevel(object);
        }
        if (value instanceof JSBigInt) {
            context.throwTypeError("Do not know how to serialize a BigInt");
            return false;
        }
        appendPrimitive(value);
        return true;
    }

    /**
     * The own enumerable properties of an object with names that are strings (ES2024 EnumerableOwnProperties). Finding
     * them can run the traps of a proxy, which can leave an exception pending.
     */
    public static List<JSPropertyKey> enumerableKeys(JSContext context, JSObject object) {
        JSShape shape = object.getPlainShape();
        if (shape != null) {
            // The shape has the list, and asking runs no script.
            EnumerableProperties properties = shape.getEnumerableProperties();
            context.checkExecutionInterrupt();
            return Arrays.asList(properties.getKeys()).subList(0, properties.getNameCount());
        }
        boolean plain = object.getClass() == JSObject.class;
        List<JSPropertyKey> ownKeys = plain ? Arrays.asList(object.enumerableKeys()) : object.getOwnPropertyKeys();
        List<JSPropertyKey> keys = new ArrayList<>(ownKeys.size());
        for (JSPropertyKey key : ownKeys) {
            context.checkExecutionInterrupt();
            if (!key.isSymbol() && (plain || object.isOwnPropertyEnumerable(key))) {
                keys.add(key);
            } else if (context.hasPendingException()) {
                break;
            }
        }
        return keys;
    }

    /** Reserve a little space per field or element, bounded even for sparse arrays and objects with many omissions. */
    private static int initialCapacity(JSValue value) {
        if (value instanceof JSArray array) {
            return Math.max(16, 4 * (int) Math.min(array.getLength(), 64));
        }
        if (value instanceof JSObject object) {
            JSShape shape = object.getPlainShape();
            if (shape != null) {
                return 16 * Math.max(1, Math.min(shape.getPropertyCount(), 8));
            }
        }
        return 16;
    }

    /** The values that can be written as stored when there is no replacer function. */
    private static boolean isJSONPrimitive(JSValue value) {
        return value instanceof JSString || value instanceof JSNumber || value instanceof JSBoolean
                || value instanceof JSNull;
    }

    private static boolean needsEscape(char c) {
        return c < ' ' || c == '"' || c == '\\' || Character.isSurrogate(c);
    }

    /** An object or an array that is being written. */
    private static final class Level {
        /** The number of levels up to this one. */
        final int depth;
        /** Whether a property has been written. */
        boolean hasContent;
        /** Replacer keys or keys obtained by ordinary enumeration without a shape. */
        final List<JSPropertyKey> keys;
        final long length;
        /** The keys of a plain object. Only the first length entries are strings. */
        final JSPropertyKey[] names;
        final JSObject object;
        final Level parent;
        /** The number of elements or properties that have been started. */
        long position;
        /** The keys and offsets of a plain object without a replacer list. */
        final EnumerableProperties properties;

        Level(Level parent, JSObject object, List<JSPropertyKey> keys, EnumerableProperties properties, long length) {
            this.parent = parent;
            this.depth = parent == null ? 1 : parent.depth + 1;
            this.object = object;
            this.keys = keys;
            this.properties = properties;
            // Snapshot the keys before a child can change an owned shape in place.
            names = properties == null ? null : properties.getKeys();
            this.length = length;
        }

        String describeConstructor() {
            return "constructor '" + object.getConstructorNameForDiagnostics() + "'";
        }

        /** What the element or property that has been started last is called in an error. */
        String describeKey() {
            if (isArray()) {
                return "index " + (position - 1);
            }
            String key = keyAt((int) position - 1).toPropertyString();
            return key.isEmpty() ? "<anonymous>" : "property '" + key + "'";
        }

        boolean isArray() {
            return keys == null && properties == null;
        }

        /**
         * Whether the element or property that has been started last has the value, rather than a function returns it.
         */
        boolean isStored(JSObject value) {
            if (object.isProxy()) {
                return false;
            }
            JSPropertyKey key = isArray() ? JSPropertyKey.fromIndex(position - 1) : keyAt((int) position - 1);
            JSPropertyDescriptor descriptor = object.getOwnPropertyDescriptor(key);
            return descriptor != null && descriptor.isDataDescriptor() && descriptor.getValue() == value;
        }

        JSPropertyKey keyAt(int index) {
            return names == null ? keys.get(index) : names[index];
        }
    }
}
