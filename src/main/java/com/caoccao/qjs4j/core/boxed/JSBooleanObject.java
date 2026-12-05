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

package com.caoccao.qjs4j.core.boxed;

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.proxy.JSProxy;

/**
 * Represents a JavaScript Boolean object (wrapper) as opposed to a boolean primitive.
 * <p>
 * In JavaScript, there's a distinction between: - Boolean primitives: {@code true}, {@code false} - Boolean objects:
 * {@code new Boolean(true)}, {@code new Boolean(false)}
 * <p>
 * This class represents the object form, which is necessary for use cases like {@link JSProxy Proxy}, since primitive
 * boolean values cannot be used as Proxy targets. A primitive boolean value is immutable and cannot have properties, so
 * it cannot be wrapped by a Proxy. JSBooleanObject provides an object wrapper that can be used with Proxy while
 * maintaining the boolean value.
 * <p>
 * The wrapped boolean value is stored in the {@code [[PrimitiveValue]]} internal slot, following the ECMAScript
 * specification pattern for Boolean wrapper objects.
 * <p>
 * Example usage:
 *
 * <pre>{@code
 * // Create a boolean object for use with Proxy
 * JSBooleanObject boolObj = new JSBooleanObject(true);
 * JSProxy proxy = new JSProxy(boolObj, handler, context);
 * }</pre>
 *
 * @see <a href="https://tc39.es/ecma262/#sec-boolean-objects">ECMAScript Boolean Objects</a>
 * @see JSProxy
 * @see JSBoolean
 */
public final class JSBooleanObject extends JSPrimitiveObject<JSBoolean> {
    public static final String NAME = "Boolean";

    /**
     * Create a Boolean object wrapping the given boolean value.
     *
     * @param value
     *            the primitive boolean value to wrap
     */
    public JSBooleanObject(JSContext context, boolean value) {
        this(context, JSBoolean.valueOf(value));
    }

    /**
     * Create a Boolean object wrapping the given JSBoolean value.
     *
     * @param value
     *            the JSBoolean value to wrap
     */
    public JSBooleanObject(JSContext context, JSBoolean value) {
        super(context, value);
    }

    /**
     * Get the JSBoolean value wrapped by this Boolean object.
     *
     * @return the JSBoolean value
     */
    public JSBoolean getValue() {
        return value;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    @Override
    public String toString() {
        return Boolean.toString(value.value());
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSValue value = JSValue.argumentOrUndefined(args, 0);
        JSBoolean boolValue = JSTypeConversions.toBoolean(value);
        JSObject jsObject = new JSBooleanObject(context, boolValue);
        context.transferPrototype(jsObject, NAME);
        return jsObject;
    }
}
