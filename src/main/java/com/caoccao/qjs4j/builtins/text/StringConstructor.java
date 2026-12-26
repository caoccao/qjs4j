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

import com.caoccao.qjs4j.core.*;

/**
 * Implementation of String constructor. Based on ES2020 String specification.
 */
public final class StringConstructor {

    /**
     * String(value) ES2020 21.1.1.1 Converts the argument to a string primitive value. When called as a function (not
     * with new), returns a string primitive. When called with new, creates a String object wrapper.
     */
    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        // ES2020: If no argument is passed, return empty string
        if (args.length == 0) {
            return JSString.EMPTY;
        }

        // Get the value to convert to string
        JSValue value = args[0];

        // ES2020 21.1.1.1: When called as a function and the argument is a Symbol,
        // return SymbolDescriptiveString(sym) instead of calling ToString (which would throw)
        if (value instanceof JSSymbol sym) {
            String desc = sym.getDescription();
            if (desc == null) {
                return new JSString("Symbol()");
            }
            return new JSString("Symbol(" + desc + ")");
        }

        // Convert to string using ToString
        JSString strValue = JSTypeConversions.toString(context, value);

        // When called as a function (not via new), return primitive string
        // The VM will handle the "new" case separately in handleCallConstructor
        return strValue;
    }

    /**
     * String.fromCharCode(...codeUnits) ES2020 21.1.2.1 Returns a string created from a sequence of UTF-16 code units.
     */
    public static JSValue fromCharCode(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSString.EMPTY;
        }

        StringBuilder result = new StringBuilder();
        for (JSValue arg : args) {
            // Convert to uint16
            int codeUnit = JSTypeConversions.toUint16(context, arg);
            result.append((char) codeUnit);
        }

        return new JSString(result.toString());
    }

    /**
     * String.fromCodePoint(...codePoints) ES2020 21.1.2.2 Returns a string created from a sequence of Unicode code
     * points.
     */
    public static JSValue fromCodePoint(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSString.EMPTY;
        }

        StringBuilder result = new StringBuilder();
        for (JSValue arg : args) {
            // Convert to number
            double value = JSTypeConversions.toDouble(context, arg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            // Check if it's an integer
            if (!Double.isFinite(value) || value != Math.floor(value)) {
                return context.throwRangeError("Invalid code point " + value);
            }

            // Convert to integer
            int codePoint = (int) value;

            // Check if code point is in valid range [0, 0x10FFFF]
            if (codePoint < 0 || codePoint > 0x10FFFF) {
                return context.throwRangeError("Invalid code point " + codePoint);
            }

            // Append the code point (Java handles surrogate pairs automatically)
            result.appendCodePoint(codePoint);
        }

        return new JSString(result.toString());
    }

    /**
     * String.raw(template, ...substitutions) ES2020 21.1.2.4 Returns a string created from a raw template string. This
     * is used as a tag function for template literals.
     */
    public static JSValue raw(JSContext context, JSValue thisArg, JSValue[] args) {
        // If called without arguments or with undefined/null, throw TypeError
        if (args.length == 0) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        JSValue template = args[0];

        // Coerce template to object
        JSObject cooked;
        if (template instanceof JSObject) {
            cooked = (JSObject) template;
        } else if (JSTypeChecking.isNullish(template)) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        } else {
            // For primitives, we need to convert to object
            // This is a simplified handling - in practice this would use ToObject
            return context.throwTypeError("String.raw called on non-object");
        }

        // Get the raw array
        JSValue rawValue = cooked.get(JSPropertyKey.fromString("raw"));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (JSTypeChecking.isNullish(rawValue)) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        // Coerce raw to object
        JSObject raw;
        if (rawValue instanceof JSObject) {
            raw = (JSObject) rawValue;
        } else {
            return context.throwTypeError("String.raw requires template.raw to be an object");
        }

        // Get length of raw array
        JSValue lengthValue = raw.get(JSPropertyKey.LENGTH);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        long literalSegments = JSTypeConversions.toLength(context, lengthValue);

        // If length is 0, return empty string
        if (literalSegments <= 0) {
            return JSString.EMPTY;
        }

        StringBuilder result = new StringBuilder();

        // Process each segment
        for (long i = 0; i < literalSegments; i++) {
            // Get the raw string at index i
            JSValue nextVal = raw.get(JSPropertyKey.fromIndex((int) i));
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            String nextSeg = JSTypeConversions.toJavaString(context, nextVal);
            result.append(nextSeg);

            // Add substitution if available (substitutions start from args[1])
            if (i + 1 < literalSegments) {
                int subIndex = (int) i + 1;
                if (subIndex < args.length) {
                    JSValue sub = args[subIndex];
                    String subStr = JSTypeConversions.toJavaString(context, sub);
                    result.append(subStr);
                }
            }
        }

        return new JSString(result.toString());
    }

    /** The functions that make a string of one primitive. */
    public enum Conversion implements JSNativeCallback.Pure {
        /** {@code String.fromCharCode} */
        CODE_UNIT {
            @Override
            public JSValue call(JSContext context, JSValue receiver, JSValue... args) {
                return fromCharCode(context, receiver, args);
            }

            @Override
            public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
                return arity == 1 ? JSString.of((char) JSTypeConversions.toInt32(first)) : null;
            }

            @Override
            public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
                return arity == 1 && first instanceof JSNumber number
                        ? JSString.of((char) JSTypeConversions.toInt32(number.value()))
                        : null;
            }
        },
        /** {@code String} without {@code new} */
        STRING {
            @Override
            public JSValue call(JSContext context, JSValue receiver, JSValue... args) {
                return StringConstructor.call(context, receiver, args);
            }

            @Override
            public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
                return arity > 0 ? JSString.ofNumber(first) : JSString.EMPTY;
            }

            @Override
            public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
                if (arity == 0) {
                    return JSString.EMPTY;
                }
                // Text that the host supplies as a BigInteger can reenter the VM.
                return first instanceof JSObject || first instanceof JSBigInt
                        ? null
                        : StringConstructor.call(context, receiver, new JSValue[]{first});
            }
        }
    }
}
