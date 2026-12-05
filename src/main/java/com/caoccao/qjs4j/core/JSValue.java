/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

import com.caoccao.qjs4j.core.boxed.JSBigIntObject;
import com.caoccao.qjs4j.core.boxed.JSBooleanObject;
import com.caoccao.qjs4j.core.boxed.JSNumberObject;
import com.caoccao.qjs4j.core.boxed.JSStringObject;
import com.caoccao.qjs4j.core.boxed.JSSymbolObject;
import com.caoccao.qjs4j.core.buffer.*;
import com.caoccao.qjs4j.core.collection.*;
import com.caoccao.qjs4j.core.error.JSError;
import com.caoccao.qjs4j.core.function.JSBoundFunction;
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.iterator.JSIterator;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.proxy.JSProxy;

import java.util.Optional;

/**
 * Base class of all JavaScript values. The hierarchy is sealed: the eight permitted classes are the language types, and
 * every object, including every function, is a {@link JSObject}. It is a class rather than an interface for the reason
 * given on {@link JSStackValue}.
 */
public abstract sealed class JSValue extends JSStackValue
        permits JSUndefined, JSNull, JSBoolean, JSNumber, JSString, JSObject, JSSymbol, JSBigInt {

    public static final JSValue[] NO_ARGS = new JSValue[0];

    private <T extends JSValue> Optional<T> as(Class<T> type) {
        return type.isInstance(this) ? Optional.of(type.cast(this)) : Optional.empty();
    }

    /**
     * Attempt to cast this value to JSArray.
     *
     * @return Optional containing the JSArray if this value is an array, empty otherwise
     */
    public Optional<JSArray> asArray() {
        return as(JSArray.class);
    }

    /**
     * Attempt to cast this value to JSArrayBuffer.
     *
     * @return Optional containing the JSArrayBuffer if this value is an ArrayBuffer, empty otherwise
     */
    public Optional<JSArrayBuffer> asArrayBuffer() {
        return as(JSArrayBuffer.class);
    }

    /**
     * Attempt to cast this value to JSBigInt.
     *
     * @return Optional containing the JSBigInt if this value is a BigInt, empty otherwise
     */
    public Optional<JSBigInt> asBigInt() {
        return as(JSBigInt.class);
    }

    /**
     * Attempt to cast this value to JSBigIntObject.
     *
     * @return Optional containing the JSBigIntObject if this value is a BigInt object, empty otherwise
     */
    public Optional<JSBigIntObject> asBigIntObject() {
        return as(JSBigIntObject.class);
    }

    /**
     * Attempt to extract JSBigInt from this value, whether it's a JSBigInt or JSBigIntObject.
     *
     * @return Optional containing the JSBigInt if this value is a BigInt or BigInt object, empty otherwise
     */
    public Optional<JSBigInt> asBigIntWithDownCast() {
        return this instanceof JSBigIntObject boxed ? Optional.of(boxed.getValue()) : as(JSBigInt.class);
    }

    /**
     * Attempt to cast this value to JSBoolean.
     *
     * @return Optional containing the JSBoolean if this value is a boolean, empty otherwise
     */
    public Optional<JSBoolean> asBoolean() {
        return as(JSBoolean.class);
    }

    /**
     * Attempt to extract JSBoolean from this value, whether it's a JSBoolean or JSBooleanObject.
     *
     * @return Optional containing the JSBoolean if this value is a boolean or Boolean object, empty otherwise
     */
    public Optional<JSBoolean> asBooleanWithDownCast() {
        return this instanceof JSBooleanObject boxed ? Optional.of(boxed.getValue()) : as(JSBoolean.class);
    }

    /**
     * Attempt to cast this value to JSBoundFunction.
     *
     * @return Optional containing the JSBoundFunction if this value is a bound function, empty otherwise
     */
    public Optional<JSBoundFunction> asBoundFunction() {
        return as(JSBoundFunction.class);
    }

    /**
     * Attempt to cast this value to JSFloat16Array.
     *
     * @return Optional containing the JSFloat16Array if this value is a Float16Array, empty otherwise
     */
    public Optional<JSFloat16Array> asFloat16Array() {
        return as(JSFloat16Array.class);
    }

    /**
     * Attempt to cast this value to JSFloat32Array.
     *
     * @return Optional containing the JSFloat32Array if this value is a Float32Array, empty otherwise
     */
    public Optional<JSFloat32Array> asFloat32Array() {
        return as(JSFloat32Array.class);
    }

    /**
     * Attempt to cast this value to JSFunction.
     *
     * @return Optional containing the JSFunction if this value is a function, empty otherwise
     */
    public Optional<JSFunction> asFunction() {
        return as(JSFunction.class);
    }

    /**
     * Attempt to cast this value to JSIterator.
     *
     * @return Optional containing the JSIterator if this value is an iterator, empty otherwise
     */
    public Optional<JSIterator> asIterator() {
        return as(JSIterator.class);
    }

    /**
     * Attempt to cast this value to JSMap.
     *
     * @return Optional containing the JSMap if this value is a Map, empty otherwise
     */
    public Optional<JSMap> asMap() {
        return as(JSMap.class);
    }

    /**
     * Attempt to cast this value to JSNumber.
     *
     * @return Optional containing the JSNumber if this value is a number, empty otherwise
     */
    public Optional<JSNumber> asNumber() {
        return as(JSNumber.class);
    }

    /**
     * Attempt to extract JSNumber from this value, whether it's a JSNumber or JSNumberObject.
     *
     * @return Optional containing the JSNumber if this value is a number or Number object, empty otherwise
     */
    public Optional<JSNumber> asNumberWithDownCast() {
        return this instanceof JSNumberObject boxed ? Optional.of(boxed.getValue()) : as(JSNumber.class);
    }

    /**
     * Attempt to cast this value to JSObject.
     *
     * @return Optional containing the JSObject if this value is an object, empty otherwise
     */
    public Optional<JSObject> asObject() {
        return as(JSObject.class);
    }

    /**
     * Attempt to cast this value to JSPromise.
     *
     * @return Optional containing the JSPromise if this value is a Promise, empty otherwise
     */
    public Optional<JSPromise> asPromise() {
        return as(JSPromise.class);
    }

    /**
     * Attempt to cast this value to JSString.
     *
     * @return Optional containing the JSString if this value is a string, empty otherwise
     */
    public Optional<JSString> asString() {
        return as(JSString.class);
    }

    /**
     * Attempt to extract JSString from this value, whether it's a JSString or JSStringObject.
     *
     * @return Optional containing the JSString if this value is a string or String object, empty otherwise
     */
    public Optional<JSString> asStringWithDownCast() {
        return this instanceof JSStringObject boxed ? Optional.of(boxed.getValue()) : as(JSString.class);
    }

    /**
     * Attempt to cast this value to JSSymbol.
     *
     * @return Optional containing the JSSymbol if this value is a symbol, empty otherwise
     */
    public Optional<JSSymbol> asSymbol() {
        return as(JSSymbol.class);
    }

    /**
     * Attempt to extract JSSymbol from this value, whether it's a JSSymbol or JSSymbolObject.
     *
     * @return Optional containing the JSSymbol if this value is a symbol or Symbol object, empty otherwise
     */
    public Optional<JSSymbol> asSymbolWithDownCast() {
        return this instanceof JSSymbolObject boxed ? Optional.of(boxed.getValue()) : as(JSSymbol.class);
    }

    /**
     * Check if this value is an array.
     *
     * @return true if this value is an array, false otherwise
     */
    public boolean isArray() {
        return this instanceof JSArray;
    }

    /**
     * Check if this value is a BigInt.
     *
     * @return true if this value is a BigInt, false otherwise
     */
    public boolean isBigInt() {
        return JSTypeChecking.isBigInt(this);
    }

    public boolean isBigIntObject() {
        return this instanceof JSBigIntObject;
    }

    /**
     * Check if this value is a boolean.
     *
     * @return true if this value is a boolean, false otherwise
     */
    public boolean isBoolean() {
        return JSTypeChecking.isBoolean(this);
    }

    /**
     * Check if this value is the boolean true.
     *
     * @return true if this value is the boolean true, false otherwise
     */
    public boolean isBooleanTrue() {
        return this == JSBoolean.TRUE;
    }

    /**
     * Check if this value is an Error.
     *
     * @return true if this value is an Error, false otherwise
     */
    public boolean isError() {
        return this instanceof JSError;
    }

    /**
     * Check if this value is a Float16Array.
     *
     * @return true if this value is a Float16Array, false otherwise
     */
    public boolean isFloat16Array() {
        return this instanceof JSFloat16Array;
    }

    /**
     * Check if this value is a Float32Array.
     *
     * @return true if this value is a Float32Array, false otherwise
     */
    public boolean isFloat32Array() {
        return this instanceof JSFloat32Array;
    }

    /**
     * Check if this value is a function.
     *
     * @return true if this value is a function, false otherwise
     */
    public boolean isFunction() {
        return this instanceof JSFunction;
    }

    /**
     * Check if this value is an iterator.
     *
     * @return true if this value is an iterator, false otherwise
     */
    public boolean isIterator() {
        return this instanceof JSIterator;
    }

    /**
     * Check if this value is null.
     *
     * @return true if this value is null, false otherwise
     */
    public boolean isNull() {
        return JSTypeChecking.isNull(this);
    }

    /**
     * Check if this value is null or undefined.
     *
     * @return true if this value is null or undefined, false otherwise
     */
    public boolean isNullOrUndefined() {
        return isNull() || isUndefined();
    }

    /**
     * Check if this value is a number.
     *
     * @return true if this value is a number, false otherwise
     */
    public boolean isNumber() {
        return JSTypeChecking.isNumber(this);
    }

    /**
     * Check if this value is a Number object.
     *
     * @return true if this value is a Number object, false otherwise
     */
    public boolean isNumberObject() {
        return this instanceof JSNumberObject;
    }

    /**
     * Check if this value is an object.
     *
     * @return true if this value is an object, false otherwise
     */
    public boolean isObject() {
        return JSTypeChecking.isObject(this);
    }

    /**
     * Check if this value is a Proxy.
     *
     * @return true if this value is a Proxy, false otherwise
     */
    public boolean isProxy() {
        return this instanceof JSProxy;
    }

    /**
     * Check if this value is a string.
     *
     * @return true if this value is a string, false otherwise
     */
    public boolean isString() {
        return JSTypeChecking.isString(this);
    }

    /**
     * Check if this value is a String object.
     *
     * @return true if this value is a String object, false otherwise
     */
    public boolean isStringObject() {
        return this instanceof JSStringObject;
    }

    /**
     * Check if this value is a symbol.
     *
     * @return true if this value is a symbol, false otherwise
     */
    public boolean isSymbol() {
        return JSTypeChecking.isSymbol(this);
    }

    /**
     * Check if this value is a Symbol object.
     *
     * @return true if this value is a Symbol object, false otherwise
     */
    public boolean isSymbolObject() {
        return this instanceof JSSymbolObject;
    }

    /**
     * Check if this value is a TypedArray.
     *
     * @return true if this value is a TypedArray, false otherwise
     */
    public boolean isTypedArray() {
        return this instanceof JSTypedArray;
    }

    /**
     * Check if this value is undefined.
     *
     * @return true if this value is undefined, false otherwise
     */
    public boolean isUndefined() {
        return JSTypeChecking.isUndefined(this);
    }

    /**
     * Convert to Java object representation.
     */
    public abstract Object toJavaObject();

    /**
     * Get the type of this value.
     */
    public abstract JSValueType type();

    /** Read a native function argument, treating an omitted argument as JavaScript undefined. */
    public static JSValue argumentOrUndefined(JSValue[] arguments, int index) {
        return index >= 0 && index < arguments.length ? arguments[index] : JSUndefined.INSTANCE;
    }
}
