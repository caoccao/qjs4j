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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Locale;

/**
 * The options argument of an Intl constructor or of a method that creates its formatter, read one option at a time as
 * ECMA-402's GetOption and V8 do.
 * <p>
 * A read that fails leaves its error pending, and every read after it returns null without running script. A caller can
 * therefore read several options and check once, before it uses any of them.
 *
 * @param context
 *            the context of the running code
 * @param object
 *            the object to read
 * @param service
 *            what the errors name: {@code Intl.NumberFormat}, or {@code Number.prototype.toLocaleString}
 */
public record IntlOptions(JSContext context, JSObject object, String service) {
    private static final String[] NUMERIC_WIDTHS = {"numeric", "2-digit"};
    private static final String[] TEXT_WIDTHS = {"long", "short", "narrow"};

    /**
     * An option that is one of a few words.
     *
     * @param fallback
     *            the result when the option is undefined
     * @return the word; the fallback; null with an exception pending
     */
    public String choice(JSPropertyKey key, String fallback, String... allowed) {
        String value = string(key);
        if (value == null) {
            return context.hasPendingException() ? null : fallback;
        }
        for (String word : allowed) {
            if (word.equals(value)) {
                return value;
            }
        }
        return rejectValue(key, value);
    }

    /** GetNumberOption: a number in a range, rounded down; null when the option is undefined or a read failed. */
    Integer integer(JSPropertyKey key, int minimum, int maximum) {
        return integer(key, read(key), minimum, maximum);
    }

    /** DefaultNumberOption for a value already read from the option. */
    Integer integer(JSPropertyKey key, JSValue value, int minimum, int maximum) {
        if (context.hasPendingException() || value instanceof JSUndefined) {
            return null;
        }
        double number = JSTypeConversions.toDouble(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        if (!(number >= minimum && number <= maximum)) {
            return rejectNumber(key);
        }
        return (int) Math.floor(number);
    }

    void localeMatcher() {
        choice(JSPropertyKey.LOCALE_MATCHER, null, "best fit", "lookup");
    }

    /** A boolean option; null when it is undefined or a read failed. */
    Boolean logical(JSPropertyKey key) {
        JSValue value = read(key);
        return value instanceof JSUndefined ? null : JSTypeConversions.toBoolean(value) == JSBoolean.TRUE;
    }

    /** The numbering system, which must have the form of one; null when it is undefined or a read failed. */
    String numberingSystem() {
        String value = unicodeType(JSPropertyKey.NUMBERING_SYSTEM);
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    String numericWidth(JSPropertyKey key) {
        return choice(key, null, NUMERIC_WIDTHS);
    }

    /** The option's value as it is; undefined after a failed read. */
    public JSValue read(JSPropertyKey key) {
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue value = object.get(key);
        return context.hasPendingException() || value == null ? JSUndefined.INSTANCE : value;
    }

    public <T> T rejectNumber(JSPropertyKey key) {
        return context.rejectRangeError(key.toPropertyString() + " value is out of range.");
    }

    public <T> T rejectValue(JSPropertyKey key, String value) {
        return context.rejectRangeError(
                "Value " + value + " out of range for " + service + " options property " + key.toPropertyString());
    }

    /** A string option; null when it is undefined or a read failed. */
    public String string(JSPropertyKey key) {
        JSValue value = read(key);
        if (value instanceof JSUndefined) {
            return null;
        }
        String text = JSTypeConversions.toJavaString(context, value);
        return context.hasPendingException() ? null : text;
    }

    String textWidth(JSPropertyKey key) {
        return choice(key, null, TEXT_WIDTHS);
    }

    /** An option with the form of a Unicode locale extension's type, such as a calendar. */
    String unicodeType(JSPropertyKey key) {
        String value = string(key);
        return value == null || IntlFormatOptions.UNICODE_TYPE_PATTERN.matcher(value).matches()
                ? value
                : context.rejectRangeError("Invalid " + key.toPropertyString() + " : " + value);
    }

    /**
     * CoerceOptionsToObject: undefined means no options, and any other value is converted to an object.
     *
     * @return the options; null with an exception pending
     */
    static IntlOptions coerce(JSContext context, JSValue options, String service) {
        if (options instanceof JSUndefined) {
            return new IntlOptions(context, emptyObject(context), service);
        }
        if (options.isNullOrUndefined()) {
            return context.rejectTypeError(service + " called on null or undefined");
        }
        JSObject object = JSTypeConversions.toObject(context, options);
        return object == null || context.hasPendingException() ? null : new IntlOptions(context, object, service);
    }

    /** An object without a prototype, so that nothing a script adds to {@code Object.prototype} is an option. */
    private static JSObject emptyObject(JSContext context) {
        JSObject empty = context.createJSObject();
        empty.setPrototype(null);
        return empty;
    }

    /**
     * GetOptionsObject: undefined means no options, and any other value must be an object.
     *
     * @return the options; null with an exception pending
     */
    public static IntlOptions require(JSContext context, JSValue options, String service) {
        if (options instanceof JSUndefined) {
            return new IntlOptions(context, emptyObject(context), service);
        }
        return options instanceof JSObject object
                ? new IntlOptions(context, object, service)
                : context.rejectTypeError("invalid_argument");
    }
}
