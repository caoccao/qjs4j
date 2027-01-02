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

package com.caoccao.qjs4j.builtins.object;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code Object.entries}, {@code Object.keys} and {@code Object.values}: EnumerableOwnProperties (ES2024 7.3.23) of the
 * argument. For a plain object the shape has the list of the properties, so all three only read values, unless a getter
 * is among them.
 */
public enum OwnProperties implements JSNativeCallback.Pure {
    ENTRIES,
    KEYS,
    VALUES;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        JSObject object = ObjectConstructor.objectArgument(context, target);
        if (object == null) {
            return ObjectConstructor.objectArgumentError(context, target);
        }
        JSValue known = collect(context, object);
        return known != null ? known : enumerate(context, object);
    }

    /** What the storage of an object tells without running script, or null. */
    private JSArray collect(JSContext context, JSObject object) {
        if (this == ENTRIES) {
            JSValue[] members = object.enumerableStringEntriesFastPath();
            if (members == null) {
                return null;
            }
            JSValue[] entries = new JSValue[members.length / 2];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = context.createJSArray(new JSValue[]{members[2 * i], members[2 * i + 1]}, true);
            }
            return context.createJSArray(entries, true);
        }
        double[] numbers = this == VALUES ? object.enumerableNumbersFastPath() : null;
        if (numbers != null) {
            return context.createJSArray(numbers);
        }
        JSValue[] members = this == VALUES
                ? object.enumerableStringPropertyValuesFastPath()
                : object.getClass() == JSObject.class ? object.enumerableStringKeyValuesFastPath() : null;
        // An object of another class can keep the array.
        return members == null ? null : context.createJSArray(members, object.getClass() == JSObject.class);
    }

    /** The names never change with a store that only replaces a value. An element can be a new one. */
    @Override
    public Contract contract() {
        return this == KEYS ? Contract.LISTING : Contract.READING;
    }

    private JSValue enumerate(JSContext context, JSObject object) {
        List<JSPropertyKey> propertyKeys = object.getOwnPropertyKeys();
        boolean pairs = this == ENTRIES;
        if (!pairs && context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSArray entries = pairs ? context.createJSArray() : null;
        List<JSValue> values = pairs ? null : new ArrayList<>();
        for (JSPropertyKey key : propertyKeys) {
            if (key.isSymbol()) {
                continue;
            }
            boolean enumerable = object.isOwnPropertyEnumerable(key);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (enumerable) {
                JSValue value = this == KEYS ? new JSString(key.toPropertyString()) : object.get(key);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                if (entries != null) {
                    entries.push(
                            context.createJSArray(new JSValue[]{new JSString(key.toPropertyString()), value}, true));
                } else {
                    values.add(value);
                }
            }
        }
        return entries != null ? entries : context.createJSArray(values.toArray(JSValue.NO_ARGS), true);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return first instanceof JSObject object && object.getClass() == JSObject.class
                ? collect(context, object)
                : null;
    }

    @Override
    public JSValue sample(JSContext context, JSValue receiver, JSValue first, JSValue second) {
        return evaluate(context, receiver, 1, first, second);
    }
}
