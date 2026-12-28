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

import com.caoccao.qjs4j.core.boxed.JSPrimitiveObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Represents a JavaScript String object (wrapper) as opposed to a string primitive.
 * <p>
 * In JavaScript, there's a distinction between: - String primitives: {@code "hello"}, {@code 'world'},
 * {@code `template`} - String objects: {@code new String("hello")}, {@code new String('world')}
 * <p>
 * This class represents the object form, which is necessary for use cases like {@link JSProxy Proxy}, since primitive
 * string values cannot be used as Proxy targets. A primitive string value is immutable and cannot have properties, so
 * it cannot be wrapped by a Proxy. JSStringObject provides an object wrapper that can be used with Proxy while
 * maintaining the string value.
 * <p>
 * The wrapped string value is stored in the {@code [[PrimitiveValue]]} internal slot, following the ECMAScript
 * specification pattern for String wrapper objects.
 * <p>
 * Example usage:
 *
 * <pre>{@code
 * // Create a string object for use with Proxy
 * JSStringObject strObj = new JSStringObject("hello");
 * JSProxy proxy = new JSProxy(strObj, handler, context);
 * }</pre>
 *
 * @see <a href="https://tc39.es/ecma262/#sec-string-objects">ECMAScript String Objects</a>
 * @see JSProxy
 * @see JSString
 */
public final class JSStringObject extends JSPrimitiveObject<JSString> {
    public static final String NAME = "String";

    public JSStringObject(JSContext context) {
        this(context, JSString.EMPTY);
    }

    /**
     * Create a String object wrapping the given JSString value.
     *
     * @param value
     *            the JSString value to wrap
     */
    public JSStringObject(JSContext context, JSString value) {
        super(context, value);
        // String objects have a non-writable, non-enumerable, non-configurable length property
        defineProperty(JSPropertyKey.LENGTH,
                JSPropertyDescriptor.dataDescriptor(JSNumber.of(value.length()), JSPropertyDescriptor.DataState.None));
    }

    /**
     * Create a String object wrapping the given string value.
     *
     * @param value
     *            the primitive string value to wrap
     */
    public JSStringObject(JSContext context, String value) {
        this(context, new JSString(value));
    }

    /**
     * The property of a character is not stored, and cannot change either: a definition of one that
     * {@link #defineProperty(JSPropertyKey, JSPropertyDescriptor)} accepts, as when the object is sealed or frozen,
     * says what the property is already.
     */
    @Override
    protected void definePropertyInternal(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if (!isCharacterIndex(key)) {
            super.definePropertyInternal(key, descriptor);
        }
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        if (isCharacterIndex(key)) {
            if (throwOnFailure) {
                context.getRunningContext().throwTypeError("Cannot delete property '" + key.toPropertyString() + "' of "
                        + getObjectDescriptionForDelete());
            }
            return false;
        }
        return super.delete(key, throwOnFailure);
    }

    /**
     * Override enumerableKeys to include character index properties for for-in enumeration. String exotic objects have
     * enumerable index properties for each character.
     */
    @Override
    public JSPropertyKey[] enumerableKeys() {
        int length = value.value().length();
        JSPropertyKey[] superKeys = super.enumerableKeys();
        List<JSPropertyKey> keys = new ArrayList<>(length + superKeys.length);
        for (int i = 0; i < length; i++) {
            keys.add(JSPropertyKey.fromString(String.valueOf(i)));
        }
        Collections.addAll(keys, superKeys);
        return keys.toArray(new JSPropertyKey[0]);
    }

    /**
     * Override get to support indexed character access. String objects are array-like and support accessing characters
     * by index.
     *
     * @param index
     *            the numeric index
     * @return the character at the index (as JSString) or undefined
     */
    @Override
    public JSValue get(int index) {
        if (index >= 0 && index < value.value().length()) {
            return JSString.of(value.value().charAt(index));
        }
        return super.get(index);
    }

    /**
     * Override get to support indexed character access. String objects are array-like and support accessing characters
     * by index.
     *
     * @param propertyName
     *            the property name (can be a numeric string)
     * @return the character at the index (as JSString) or the property value
     */
    @Override
    public JSValue get(String propertyName) {
        int index = JSPropertyKey.fromString(propertyName).toIndex();
        if (index >= 0 && index < value.value().length()) {
            return JSString.of(value.value().charAt(index));
        }
        return super.get(propertyName);
    }

    private String getObjectDescriptionForDelete() {
        return "[object String]";
    }

    /**
     * Override getOwnPropertyDescriptor to support special String object semantics. Per ES spec, String exotic objects
     * have indexed properties for each character with {writable: false, enumerable: true, configurable: false}.
     *
     * @param key
     *            the property key
     * @return the property descriptor
     */
    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        int charIndex = key.toIndex();
        if (charIndex >= 0 && charIndex < value.value().length()) {
            JSValue charValue = JSString.of(value.value().charAt(charIndex));
            return JSPropertyDescriptor.dataDescriptor(charValue, JSPropertyDescriptor.DataState.Enumerable);
        }

        // For non-indexed properties, use default behavior
        return super.getOwnPropertyDescriptorRaw(key);
    }

    /**
     * Override getOwnPropertyKeys for String exotic [[OwnPropertyKeys]] (ES2024 10.4.3.2). Character indices
     * 0..length-1 are listed first in ascending order, followed by any other own property keys from the parent.
     */
    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        int length = value.value().length();
        List<JSPropertyKey> superKeys = super.getOwnPropertyKeys();
        List<JSPropertyKey> keys = new ArrayList<>(length + superKeys.size());
        for (int i = 0; i < length; i++) {
            keys.add(JSPropertyKey.fromString(String.valueOf(i)));
        }
        keys.addAll(superKeys);
        return keys;
    }

    /**
     * Get the JSString value wrapped by this String object.
     *
     * @return the JSString value
     */
    public JSString getValue() {
        return value;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Override hasOwnProperty for String exotic [[HasProperty]] semantics. Character indices within the string bounds
     * are own properties.
     */
    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        return isCharacterIndex(key) || super.hasOwnProperty(key);
    }

    /**
     * Whether a key is the index of a character of the string: an own property that cannot change, which
     * {@link JSObject} takes into account when it assigns one here or on an object that inherits from this one.
     */
    boolean isCharacterIndex(JSPropertyKey key) {
        int index = key.toIndex();
        return index >= 0 && index < value.length();
    }

    @Override
    public String toString() {
        return value.value();
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSString stringValue;
        if (args.length == 0) {
            stringValue = JSString.EMPTY;
        } else {
            stringValue = JSTypeConversions.toString(context, args[0]);
        }
        JSObject jsObject = new JSStringObject(context, stringValue);
        context.transferPrototype(jsObject, NAME);
        return jsObject;
    }
}
