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

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.exceptions.JSTypeErrorException;

/**
 * Type checking utilities for JavaScript values. Based on QuickJS quickjs.c type checking macros.
 * <p>
 * Provides fast type checking predicates for all JavaScript value types.
 */
public final class JSTypeChecking {

    public static boolean canBeHeldWeakly(JSValue value) {
        return value instanceof JSObject || (value instanceof JSSymbol symbol && !symbol.isRegistered());
    }

    /**
     * Get the JavaScript type name of a value. Matches the behavior of JavaScript's typeof operator.
     */
    public static String getTypeName(JSValue value) {
        return typeName(value, false);
    }

    /**
     * ES2024 7.2.2 IsArray(argument). Unwraps Proxy chains to check the target, following QuickJS JS_IsArray. Throws
     * TypeError on revoked proxies via context.
     *
     * @return 1 if array, 0 if not, -1 if exception (revoked proxy)
     */
    public static int isArray(JSContext context, JSValue value) {
        JSValue target = value;
        // The target of a proxy exists before the proxy, so the chain ends.
        while (target instanceof JSProxy proxy) {
            if (proxy.isRevoked()) {
                context.throwTypeError("Cannot perform 'IsArray' on a proxy that has been revoked");
                return -1;
            }
            target = proxy.getTarget();
        }
        return target instanceof JSObject object && object.isArrayObject() ? 1 : 0;
    }

    /**
     * Check if value is an array. Simple version without context that cannot throw on revoked proxies.
     */
    public static boolean isArray(JSValue value) {
        JSValue target = value;
        while (target instanceof JSProxy proxy) {
            target = proxy.getTarget();
        }
        return target instanceof JSObject object && object.isArrayObject();
    }

    /**
     * Check if value is a BigInt.
     */
    public static boolean isBigInt(JSValue value) {
        return value instanceof JSBigInt;
    }

    /**
     * Check if value is a boolean.
     */
    public static boolean isBoolean(JSValue value) {
        return value instanceof JSBoolean;
    }

    /**
     * Check if value is callable (can be invoked as a function).
     */
    public static boolean isCallable(JSValue value) {
        return isFunction(value);
    }

    /**
     * Check if value is a constructor (can be used with new).
     */
    public static boolean isConstructor(JSValue value) {
        if (value instanceof JSBytecodeFunction bytecodeFunction) {
            return bytecodeFunction.isConstructor();
        }
        if (value instanceof JSNativeFunction nativeFunction) {
            return nativeFunction.isConstructor();
        }
        if (value instanceof JSBoundFunction boundFunction) {
            return boundFunction.isConstructor();
        }
        return value instanceof JSProxy proxy && proxy.isConstructor();
    }

    /**
     * Check if value is finite (not NaN, not Infinity).
     */
    public static boolean isFinite(JSValue value) {
        return value instanceof JSNumber number && Double.isFinite(number.value());
    }

    /**
     * Check if value is a function.
     */
    public static boolean isFunction(JSValue value) {
        return value instanceof JSFunction || value instanceof JSProxy proxy && proxy.isCallable();
    }

    /**
     * Check if value is an integer.
     */
    public static boolean isInteger(JSValue value) {
        if (!(value instanceof JSNumber number)) {
            return false;
        }
        double doubleValue = number.value();
        return Double.isFinite(doubleValue) && doubleValue == Math.floor(doubleValue);
    }

    /**
     * Check if value is NaN.
     */
    public static boolean isNaN(JSValue value) {
        return value instanceof JSNumber number && Double.isNaN(number.value());
    }

    /**
     * Check if value is null.
     */
    public static boolean isNull(JSValue value) {
        return value instanceof JSNull;
    }

    /**
     * Check if value is null or undefined (nullish).
     */
    public static boolean isNullish(JSValue value) {
        return value instanceof JSNull || value instanceof JSUndefined;
    }

    /**
     * Check if value is a number.
     */
    public static boolean isNumber(JSValue value) {
        return value instanceof JSNumber;
    }

    /**
     * Check if value is an object (including functions, arrays).
     */
    public static boolean isObject(JSValue value) {
        return value instanceof JSObject;
    }

    /**
     * Check if value is a primitive (not an object).
     */
    public static boolean isPrimitive(JSValue value) {
        return value instanceof JSUndefined || value instanceof JSNull || value instanceof JSBoolean
                || value instanceof JSNumber || value instanceof JSString || value instanceof JSSymbol
                || value instanceof JSBigInt;
    }

    /** ECMAScript IsRegExp, returning -1 if reading Symbol.match throws. */
    public static int isRegExp(JSContext context, JSValue value) {
        if (!(value instanceof JSObject object)) {
            return 0;
        }
        JSValue matcher = object.get(JSPropertyKey.SYMBOL_MATCH);
        if (context.hasPendingException()) {
            return -1;
        }
        if (!(matcher instanceof JSUndefined)) {
            return JSTypeChecking.isTruthy(matcher) ? 1 : 0;
        }
        return value instanceof JSRegExp ? 1 : 0;
    }

    /**
     * Check if value is a safe integer (-(2^53 - 1) to 2^53 - 1).
     */
    public static boolean isSafeInteger(JSValue value) {
        if (!(value instanceof JSNumber jsNumber)) {
            return false;
        }
        double number = jsNumber.value();
        return Double.isFinite(number) && number == Math.floor(number)
                && Math.abs(number) <= NumberPrototype.MAX_SAFE_INTEGER;
    }

    /**
     * Check if value is a string.
     */
    public static boolean isString(JSValue value) {
        return value instanceof JSString;
    }

    /**
     * Check if value is a symbol.
     */
    public static boolean isSymbol(JSValue value) {
        return value instanceof JSSymbol;
    }

    /**
     * Check if value is truthy (converts to true in boolean context).
     */
    public static boolean isTruthy(JSValue value) {
        if (value instanceof JSBoolean booleanValue) {
            return booleanValue.value();
        }
        if (value instanceof JSNumber number) {
            double doubleValue = number.value();
            return doubleValue != 0 && !Double.isNaN(doubleValue);
        }
        if (value instanceof JSString string) {
            return string.length() != 0;
        }
        if (value instanceof JSBigInt bigInt) {
            return bigInt.value().signum() != 0;
        }
        return !(value instanceof JSUndefined || value instanceof JSNull
                || value instanceof JSObject object && object.isHTMLDDA());
    }

    /**
     * Check if value is undefined.
     */
    public static boolean isUndefined(JSValue value) {
        return value instanceof JSUndefined;
    }

    /** Native option and conversion APIs use Java null for a missing value. */
    public static boolean isUndefinedOrMissing(JSValue value) {
        return value == null || value instanceof JSUndefined;
    }

    /**
     * Require that value is a function.
     */
    public static JSFunction requireFunction(JSValue value) {
        return requireType(value, JSFunction.class, "Expected function");
    }

    /**
     * Require that value is an object.
     */
    public static JSObject requireObject(JSValue value) {
        return requireType(value, JSObject.class, "Expected object");
    }

    /**
     * Require that value is of a specific type. Throws if value is not of the expected type.
     */
    public static <T extends JSValue> T requireType(JSValue value, Class<T> expectedType, String message) {
        if (!expectedType.isInstance(value)) {
            String text = message != null
                    ? message
                    : "Expected " + expectedType.getSimpleName() + " but got " + getTypeName(value);
            throw new JSTypeErrorException(text);
        }
        return expectedType.cast(value);
    }

    private static String typeName(JSValue value, boolean typeofOperator) {
        if (value instanceof JSUndefined) {
            return "undefined";
        }
        if (value instanceof JSNull) {
            return "object"; // typeof null === "object" (historical quirk)
        }
        if (value instanceof JSBoolean) {
            return "boolean";
        }
        if (value instanceof JSNumber) {
            return "number";
        }
        if (value instanceof JSString) {
            return "string";
        }
        if (value instanceof JSSymbol) {
            return "symbol";
        }
        if (value instanceof JSBigInt) {
            return "bigint";
        }
        if (value instanceof JSObject object) {
            if (typeofOperator && object.isHTMLDDA()) {
                return "undefined";
            }
            if (isFunction(value)) {
                return "function";
            }
            return "object";
        }
        return typeofOperator ? "undefined" : "unknown";
    }

    /**
     * Get the typeof string for a value. ES2020 13.5.3
     */
    public static String typeof(JSValue value) {
        return typeName(value, true);
    }
}
