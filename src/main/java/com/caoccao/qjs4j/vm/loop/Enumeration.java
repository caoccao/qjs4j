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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.iterator.JSForInEnumerator;
import com.caoccao.qjs4j.core.property.EnumerableProperties;
import com.caoccao.qjs4j.core.property.JSShape;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * What a {@code for...in} loop in a plan does with its object. The shape of the object has a list of the names, which
 * all objects with this shape share. No step of a plan changes the shape of an object that exists, so the loop finds
 * each name of the list, and the property is where the shape says. V8 reads the properties in such a loop by their
 * position in the enum cache for the same reason.
 */
public enum Enumeration implements JSNativeCallback.Pure {
    /**
     * An array with the names of the properties, which no script ever sees, or null for an object that needs the
     * interpreter.
     */
    NAMES,
    /**
     * The property whose name has a position in the list, or null if a getter computes it. It is for an object without
     * elements, because a store can add one and change the positions.
     */
    VALUE;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0),
                JSValue.argumentOrUndefined(args, 1));
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        return this == NAMES ? findNames(context, receiver) : readValue(receiver, (int) first);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return evaluate(context, receiver, arity, first instanceof JSNumber index ? index.value() : -1, 0);
    }

    private static JSValue findNames(JSContext context, JSValue receiver) {
        if (!(receiver instanceof JSObject object) || !JSForInEnumerator.hasOnlyOwnNames(object)) {
            return null;
        }
        return object.getNameList(context);
    }

    private static JSValue readValue(JSValue receiver, int index) {
        JSObject object = (JSObject) receiver;
        JSShape shape = object.getPlainShape();
        EnumerableProperties properties = shape == null ? null : shape.getEnumerableProperties();
        return properties == null || properties.hasAccessors() || index < 0 || index >= properties.getNameCount()
                ? null
                : PROPERTY_LAYOUT.read(object, properties.getOffsets()[index]);
    }
}
