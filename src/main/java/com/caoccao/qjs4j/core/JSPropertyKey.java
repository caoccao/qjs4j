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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;

import java.util.Objects;

/**
 * Represents a property key (can be string, symbol, or integer index). Based on ECMAScript property keys and QuickJS
 * atom system.
 * <p>
 * In JavaScript, property keys can be: - Strings (most common) - Symbols (for unique properties) - Integer indices (for
 * array-like objects)
 */
public final class JSPropertyKey {
    private static final long ARRAY_INDEX_NOT_COMPUTED = Long.MIN_VALUE;
    public static final JSPropertyKey ASYNC = fromString(JSKeyword.ASYNC);
    public static final JSPropertyKey CALENDAR = fromString("calendar");
    public static final JSPropertyKey CALLEE = fromString("callee");
    public static final JSPropertyKey CASE_FIRST = fromString("caseFirst");
    public static final JSPropertyKey CAUSE = fromString("cause");
    public static final JSPropertyKey COLLATION = fromString("collation");
    public static final JSPropertyKey COMPACT_DISPLAY = fromString("compactDisplay");
    public static final JSPropertyKey CONFIGURABLE = fromString("configurable");
    public static final JSPropertyKey CONSTRUCTOR = fromString(JSKeyword.CONSTRUCTOR);
    public static final JSPropertyKey CURRENCY = fromString("currency");
    public static final JSPropertyKey CURRENCY_DISPLAY = fromString("currencyDisplay");
    public static final JSPropertyKey CURRENCY_SIGN = fromString("currencySign");
    public static final JSPropertyKey DATE_STYLE = fromString("dateStyle");
    public static final JSPropertyKey DAY = fromString("day");
    public static final JSPropertyKey DAY_PERIOD = fromString("dayPeriod");
    public static final JSPropertyKey DIRECTION = fromString("direction");
    public static final JSPropertyKey DONE = fromString("done");
    public static final JSPropertyKey ENUMERABLE = fromString("enumerable");
    public static final JSPropertyKey ERA = fromString("era");
    public static final JSPropertyKey ERA_YEAR = fromString("eraYear");
    public static final JSPropertyKey ERROR = fromString("error");
    public static final JSPropertyKey ERRORS = fromString("errors");
    public static final JSPropertyKey EXEC = fromString("exec");
    public static final JSPropertyKey FALLBACK = fromString("fallback");
    public static final JSPropertyKey FIRST_DAY = fromString("firstDay");
    public static final JSPropertyKey FIRST_DAY_OF_WEEK = fromString("firstDayOfWeek");
    public static final JSPropertyKey FORMAT_MATCHER = fromString("formatMatcher");
    public static final JSPropertyKey FRACTIONAL_DIGITS = fromString("fractionalDigits");
    public static final JSPropertyKey FRACTIONAL_SECOND_DIGITS = fromString("fractionalSecondDigits");
    public static final JSPropertyKey GET = fromString(JSKeyword.GET);
    public static final JSPropertyKey GRANULARITY = fromString("granularity");
    public static final JSPropertyKey GROUPS = fromString("groups");
    public static final JSPropertyKey HAS = fromString("has");
    public static final JSPropertyKey HOUR = fromString("hour");
    public static final JSPropertyKey HOUR_CYCLE = fromString("hourCycle");
    public static final JSPropertyKey HOUR12 = fromString("hour12");
    public static final JSPropertyKey IGNORE_PUNCTUATION = fromString("ignorePunctuation");
    public static final JSPropertyKey INDEX = fromString("index");
    private static final int INDEX_CACHE_SIZE = 1024;
    private static final int INDEX_NOT_COMPUTED = Integer.MIN_VALUE;
    private static final JSPropertyKey[] INDEX_PROPERTY_KEYS = createIndexPropertyKeys();
    public static final JSPropertyKey INDICES = fromString("indices");
    public static final JSPropertyKey INPUT = fromString("input");
    public static final JSPropertyKey ITERATOR = fromString("iterator");
    public static final JSPropertyKey KEYS = fromString("keys");
    public static final JSPropertyKey LANGUAGE = fromString("language");
    public static final JSPropertyKey LANGUAGE_DISPLAY = fromString("languageDisplay");
    public static final JSPropertyKey LAST_INDEX = fromString("lastIndex");
    public static final JSPropertyKey LENGTH = fromString("length");
    public static final JSPropertyKey LOCALE = fromString("locale");
    public static final JSPropertyKey LOCALE_MATCHER = fromString("localeMatcher");
    /**
     * The largest array index, 2^32 - 2.
     */
    public static final long MAX_ARRAY_INDEX = 0xFFFF_FFFEL;
    /**
     * Decimal digits in the largest array index, 4294967294: a longer canonical numeric string is not an index.
     */
    private static final int MAX_ARRAY_INDEX_DIGITS = 10;
    public static final JSPropertyKey MESSAGE = fromString("message");
    public static final JSPropertyKey MICROSECOND = fromString("microsecond");
    public static final JSPropertyKey MILLISECOND = fromString("millisecond");
    public static final JSPropertyKey MINIMUM_INTEGER_DIGITS = fromString("minimumIntegerDigits");
    public static final JSPropertyKey MINUTE = fromString("minute");
    public static final JSPropertyKey MONTH = fromString("month");
    public static final JSPropertyKey MONTH_CODE = fromString("monthCode");
    public static final JSPropertyKey NAME = fromString("name");
    public static final JSPropertyKey NANOSECOND = fromString("nanosecond");
    public static final JSPropertyKey NEXT = fromString("next");
    public static final JSPropertyKey NOTATION = fromString("notation");
    public static final JSPropertyKey NUMBERING_SYSTEM = fromString("numberingSystem");
    public static final JSPropertyKey NUMERIC = fromString("numeric");
    public static final JSPropertyKey OFFSET = fromString("offset");
    public static final JSPropertyKey ONE = fromString("1");
    public static final JSPropertyKey PLURAL_CATEGORIES = fromString("pluralCategories");
    public static final JSPropertyKey PROMISE = fromString("promise");
    public static final JSPropertyKey PROTO = fromString("__proto__");
    public static final JSPropertyKey PROTOTYPE = fromString(JSKeyword.PROTOTYPE);
    public static final JSPropertyKey REASON = fromString("reason");
    public static final JSPropertyKey REGION = fromString("region");
    public static final JSPropertyKey REJECT = fromString("reject");
    public static final JSPropertyKey RESOLVE = fromString("resolve");
    public static final JSPropertyKey RETURN = fromString(JSKeyword.RETURN);
    public static final JSPropertyKey ROUNDING_INCREMENT = fromString("roundingIncrement");
    public static final JSPropertyKey ROUNDING_MODE = fromString("roundingMode");
    public static final JSPropertyKey ROUNDING_PRIORITY = fromString("roundingPriority");
    public static final JSPropertyKey SCRIPT = fromString("script");
    public static final JSPropertyKey SECOND = fromString("second");
    public static final JSPropertyKey SENSITIVITY = fromString("sensitivity");
    public static final JSPropertyKey SET = fromString(JSKeyword.SET);
    public static final JSPropertyKey SIGN_DISPLAY = fromString("signDisplay");
    public static final JSPropertyKey SIZE = fromString("size");
    public static final JSPropertyKey SOURCE = fromString("source");
    public static final JSPropertyKey STACK = fromString("stack");
    public static final JSPropertyKey STATUS = fromString("status");
    public static final JSPropertyKey STYLE = fromString("style");
    public static final JSPropertyKey SUPPRESSED = fromString("suppressed");
    public static final JSPropertyKey SYMBOL = fromString("Symbol");
    public static final JSPropertyKey SYMBOL_ASYNC_DISPOSE = fromSymbol(JSSymbol.ASYNC_DISPOSE);
    public static final JSPropertyKey SYMBOL_ASYNC_ITERATOR = fromSymbol(JSSymbol.ASYNC_ITERATOR);
    public static final JSPropertyKey SYMBOL_DISPOSE = fromSymbol(JSSymbol.DISPOSE);
    public static final JSPropertyKey SYMBOL_HAS_INSTANCE = fromSymbol(JSSymbol.HAS_INSTANCE);
    public static final JSPropertyKey SYMBOL_IS_CONCAT_SPREADABLE = fromSymbol(JSSymbol.IS_CONCAT_SPREADABLE);
    public static final JSPropertyKey SYMBOL_ITERATOR = fromSymbol(JSSymbol.ITERATOR);
    public static final JSPropertyKey SYMBOL_MATCH = fromSymbol(JSSymbol.MATCH);
    public static final JSPropertyKey SYMBOL_MATCH_ALL = fromSymbol(JSSymbol.MATCH_ALL);
    public static final JSPropertyKey SYMBOL_REPLACE = fromSymbol(JSSymbol.REPLACE);
    public static final JSPropertyKey SYMBOL_SEARCH = fromSymbol(JSSymbol.SEARCH);
    public static final JSPropertyKey SYMBOL_SPECIES = fromSymbol(JSSymbol.SPECIES);
    public static final JSPropertyKey SYMBOL_SPLIT = fromSymbol(JSSymbol.SPLIT);
    public static final JSPropertyKey SYMBOL_TO_PRIMITIVE = fromSymbol(JSSymbol.TO_PRIMITIVE);
    public static final JSPropertyKey SYMBOL_TO_STRING_TAG = fromSymbol(JSSymbol.TO_STRING_TAG);
    public static final JSPropertyKey SYMBOL_UNSCOPABLES = fromSymbol(JSSymbol.UNSCOPABLES);
    public static final JSPropertyKey THEN = fromString("then");
    public static final JSPropertyKey THROW = fromString(JSKeyword.THROW);
    public static final JSPropertyKey TIME_STYLE = fromString("timeStyle");
    public static final JSPropertyKey TIME_ZONE = fromString("timeZone");
    public static final JSPropertyKey TIME_ZONE_NAME = fromString("timeZoneName");
    public static final JSPropertyKey TO_ISO_STRING = fromString("toISOString");
    public static final JSPropertyKey TO_STRING = fromString("toString");
    public static final JSPropertyKey TRAILING_ZERO_DISPLAY = fromString("trailingZeroDisplay");
    public static final JSPropertyKey TYPE = fromString("type");
    public static final JSPropertyKey UNIT = fromString("unit");
    public static final JSPropertyKey UNIT_DISPLAY = fromString("unitDisplay");
    public static final JSPropertyKey USAGE = fromString("usage");
    public static final JSPropertyKey USE_GROUPING = fromString("useGrouping");
    public static final JSPropertyKey VALUE = fromString("value");
    public static final JSPropertyKey VALUE_OF = fromString("valueOf");
    public static final JSPropertyKey VALUES = fromString("values");
    public static final JSPropertyKey VARIANTS = fromString("variants");
    public static final JSPropertyKey WEEKDAY = fromString("weekday");
    public static final JSPropertyKey WEEKEND = fromString("weekend");
    public static final JSPropertyKey WRITABLE = fromString("writable");
    public static final JSPropertyKey YEAR = fromString("year");
    public static final JSPropertyKey ZERO = fromString("0");
    private long cachedArrayIndex;
    private int cachedIndex;
    private String cachedPropertyString;
    private final Object value; // String, Integer, or JSSymbol

    private JSPropertyKey(Object value) {
        this.value = value;
        if (value instanceof Integer integerValue) {
            cachedIndex = integerValue;
            cachedArrayIndex = integerValue >= 0 ? Integer.toUnsignedLong(integerValue) : -1;
            // Built by toPropertyString when first asked: most index keys are used for lookup only.
            cachedPropertyString = null;
        } else if (value instanceof String) {
            cachedIndex = INDEX_NOT_COMPUTED;
            cachedArrayIndex = ARRAY_INDEX_NOT_COMPUTED;
            cachedPropertyString = (String) value;
        } else {
            cachedIndex = -1;
            cachedArrayIndex = -1;
            cachedPropertyString = null;
        }
    }

    /**
     * Get the integer value (if this is an index key).
     */
    public int asIndex() {
        return value instanceof Integer index ? index : -1;
    }

    /**
     * Get the string value (if this is a string key).
     */
    public String asString() {
        return value instanceof String string ? string : null;
    }

    /**
     * Get the symbol value (if this is a symbol key).
     */
    public JSSymbol asSymbol() {
        return value instanceof JSSymbol symbol ? symbol : null;
    }

    /**
     * Two keys are equal when they name the same JavaScript property.
     * <p>
     * A canonical array index has two internal encodings — {@link #fromIndex(int)} stores an {@link Integer} while
     * {@link #fromString(String)} stores a {@link String} — yet {@code fromIndex(0)} and {@code fromString("0")} name
     * the same property. Comparing the raw {@code value} objects would report them unequal (and hash them differently),
     * which silently breaks every {@code HashSet<JSPropertyKey>} and {@code HashMap<JSPropertyKey, ?>} in the engine.
     * The canonical property string is therefore the identity for string and index keys.
     * <p>
     * Symbols are compared by identity, and never equal a string key, because a symbol's property string
     * ({@code "Symbol(x)"}) is not a property name.
     */
    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof JSPropertyKey other)) {
            return false;
        }
        if (value instanceof JSSymbol || other.value instanceof JSSymbol) {
            return value == other.value;
        }
        if (value instanceof Integer && other.value instanceof Integer) {
            return value.equals(other.value);
        }
        return toPropertyString().equals(other.toPropertyString());
    }

    public Object getValue() {
        return value;
    }

    /**
     * Hashes the canonical property string so index and string encodings of the same property agree.
     */
    @Override
    public int hashCode() {
        if (value instanceof JSSymbol) {
            return Objects.hashCode(value);
        }
        // String.hashCode is cached by the JVM, and an index key builds its property string once,
        // so this stays a field read plus a cached hash on the hot paths.
        return toPropertyString().hashCode();
    }

    /**
     * Check if this key is an integer index.
     */
    public boolean isIndex() {
        return value instanceof Integer;
    }

    /**
     * Check if this key is a string.
     */
    public boolean isString() {
        return value instanceof String;
    }

    /**
     * Check if this key is a symbol.
     */
    public boolean isSymbol() {
        return value instanceof JSSymbol;
    }

    /**
     * Convert this key to a canonical array index (0..2^32-2) if possible. Returns -1 when this key is not a canonical
     * array index.
     */
    public long toArrayIndex() {
        if (cachedArrayIndex != ARRAY_INDEX_NOT_COMPUTED) {
            return cachedArrayIndex;
        }

        String propertyName = (String) value;
        if (propertyName.isEmpty()) {
            cachedArrayIndex = -1;
            return -1;
        }
        if ("0".equals(propertyName)) {
            cachedArrayIndex = 0;
            return 0;
        }
        if (propertyName.charAt(0) == '0') {
            cachedArrayIndex = -1;
            return -1;
        }
        if (propertyName.length() > MAX_ARRAY_INDEX_DIGITS) {
            cachedArrayIndex = -1;
            return -1;
        }

        long parsedValue = 0;
        for (int characterIndex = 0; characterIndex < propertyName.length(); characterIndex++) {
            char character = propertyName.charAt(characterIndex);
            if (character < '0' || character > '9') {
                cachedArrayIndex = -1;
                return -1;
            }
            parsedValue = parsedValue * 10 + (character - '0');
            if (parsedValue > MAX_ARRAY_INDEX) {
                cachedArrayIndex = -1;
                return -1;
            }
        }

        cachedArrayIndex = parsedValue;
        return parsedValue;
    }

    /**
     * Convert this key to an integer index if possible. Returns -1 when this key does not represent a non-negative int
     * index.
     */
    public int toIndex() {
        if (cachedIndex != INDEX_NOT_COMPUTED) {
            return cachedIndex;
        }

        String propertyName = (String) value;
        if (propertyName.isEmpty()) {
            cachedIndex = -1;
            return -1;
        }
        if (propertyName.length() > 1 && propertyName.charAt(0) == '0') {
            cachedIndex = -1;
            return -1;
        }

        int parsedValue = 0;
        for (int characterIndex = 0; characterIndex < propertyName.length(); characterIndex++) {
            char character = propertyName.charAt(characterIndex);
            if (character < '0' || character > '9') {
                cachedIndex = -1;
                return -1;
            }
            int digit = character - '0';
            if (parsedValue > (Integer.MAX_VALUE - digit) / 10) {
                cachedIndex = -1;
                return -1;
            }
            parsedValue = parsedValue * 10 + digit;
        }

        cachedIndex = parsedValue;
        return parsedValue;
    }

    /**
     * Convert to a string representation.
     */
    public String toPropertyString() {
        if (cachedPropertyString == null) {
            if (value instanceof JSSymbol symbolValue) {
                cachedPropertyString = symbolValue.toJavaObject();
            } else {
                cachedPropertyString = value.toString();
            }
        }
        return cachedPropertyString;
    }

    @Override
    public String toString() {
        return "JSPropertyKey{" + toPropertyString() + "}";
    }

    private static JSPropertyKey[] createIndexPropertyKeys() {
        JSPropertyKey[] cachedPropertyKeys = new JSPropertyKey[INDEX_CACHE_SIZE];
        for (int index = 0; index < INDEX_CACHE_SIZE; index++) {
            cachedPropertyKeys[index] = new JSPropertyKey(index);
        }
        return cachedPropertyKeys;
    }

    public static JSPropertyKey fromIndex(int index) {
        if (index >= 0 && index < INDEX_CACHE_SIZE) {
            return INDEX_PROPERTY_KEYS[index];
        }
        return new JSPropertyKey(index);
    }

    /** A canonical index without narrowing a large TypedArray index to int. */
    public static JSPropertyKey fromIndex(long index) {
        return index >= 0 && index <= Integer.MAX_VALUE ? fromIndex((int) index) : fromString(Long.toString(index));
    }

    /** Decimal property name for algorithms that use ToString(index), including indices beyond uint32. */
    public static JSPropertyKey fromIndexString(long index) {
        if (index >= 0 && index < INDEX_CACHE_SIZE) {
            return IndexStrings.KEYS[(int) index];
        }
        return fromString(Long.toString(index));
    }

    /**
     * Create a property key from a string.
     */
    public static JSPropertyKey fromString(String string) {
        return new JSPropertyKey(string);
    }

    /**
     * Create a property key from a symbol.
     */
    public static JSPropertyKey fromSymbol(JSSymbol symbol) {
        return new JSPropertyKey(symbol);
    }

    /**
     * Create a property key from a JSValue. Converts the value to an appropriate key.
     */
    public static JSPropertyKey fromValue(JSContext context, JSValue value) {
        if (value instanceof JSString string) {
            return fromString(string.value());
        }
        if (value instanceof JSSymbol symbol) {
            return fromSymbol(symbol);
        }
        if (value instanceof JSNumber number) {
            // Check if it's an array index
            double doubleValue = number.value();
            if (doubleValue >= 0 && doubleValue <= Integer.MAX_VALUE && doubleValue == Math.floor(doubleValue)) {
                return fromIndex((int) doubleValue);
            }
        }
        // ES2024 ToPropertyKey: step 1 - ToPrimitive(argument, string)
        // If result is a symbol, use it directly as property key
        if (value instanceof JSObject) {
            JSValue primitive = JSTypeConversions.toPrimitive(context, value, JSTypeConversions.PreferredType.STRING);
            if (primitive instanceof JSSymbol symbol) {
                return fromSymbol(symbol);
            }
            if (primitive instanceof JSString string) {
                return fromString(string.value());
            }
            // Continue with toString for other primitive results
            JSString string = JSTypeConversions.toString(context, primitive);
            return fromString(string.value());
        }
        // Convert to string for other types
        JSString string = JSTypeConversions.toString(context, value);
        return fromString(string.value());
    }

    /**
     * The index that a value is as a property key, if it is an integer or its decimal digits.
     *
     * @return -1 for any other key and for an index from 2^31 on
     */
    public static int toIndex(JSValue key) {
        if (key instanceof JSNumber number) {
            int index = (int) number.value();
            return index == number.value() && index >= 0 ? index : -1;
        }
        return key instanceof JSString string ? toIndex(string.value()) : -1;
    }

    private static int toIndex(String name) {
        int length = name.length();
        if (length == 0 || length > MAX_ARRAY_INDEX_DIGITS || length > 1 && name.charAt(0) == '0') {
            return -1;
        }
        long index = 0;
        for (int i = 0; i < length; i++) {
            char digit = name.charAt(i);
            if (digit < '0' || digit > '9') {
                return -1;
            }
            index = index * 10 + digit - '0';
        }
        return index <= Integer.MAX_VALUE ? (int) index : -1;
    }

    private static final class IndexStrings {
        private static final JSPropertyKey[] KEYS = createKeys();

        private static JSPropertyKey[] createKeys() {
            JSPropertyKey[] keys = new JSPropertyKey[INDEX_CACHE_SIZE];
            for (int i = 0; i < keys.length; i++) {
                JSPropertyKey key = fromString(Integer.toString(i));
                key.cachedIndex = i;
                key.cachedArrayIndex = i;
                keys[i] = key;
            }
            return keys;
        }
    }
}
