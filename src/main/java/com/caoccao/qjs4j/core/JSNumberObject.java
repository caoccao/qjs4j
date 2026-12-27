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

/**
 * Represents a JavaScript Number object (wrapper) as opposed to a number primitive.
 * <p>
 * In JavaScript, there's a distinction between: - Number primitives: {@code 42}, {@code 3.14}, {@code NaN},
 * {@code Infinity} - Number objects: {@code new Number(42)}, {@code new Number(3.14)}
 * <p>
 * This class represents the object form, which is necessary for use cases like {@link JSProxy Proxy}, since primitive
 * number values cannot be used as Proxy targets. A primitive number value is immutable and cannot have properties, so
 * it cannot be wrapped by a Proxy. JSNumberObject provides an object wrapper that can be used with Proxy while
 * maintaining the number value.
 * <p>
 * The wrapped number value is stored in the {@code [[PrimitiveValue]]} internal slot, following the ECMAScript
 * specification pattern for Number wrapper objects.
 * <p>
 * Example usage:
 *
 * <pre>{@code
 * // Create a number object for use with Proxy
 * JSNumberObject numObj = new JSNumberObject(42);
 * JSProxy proxy = new JSProxy(numObj, handler, context);
 * }</pre>
 *
 * @see <a href="https://tc39.es/ecma262/#sec-number-objects">ECMAScript Number Objects</a>
 * @see JSProxy
 * @see JSNumber
 */
public final class JSNumberObject extends JSPrimitiveObject<JSNumber> {
    public static final String NAME = "Number";

    /**
     * Create a Number object wrapping the given number value.
     *
     * @param value
     *            the primitive number value to wrap
     */
    public JSNumberObject(JSContext context, double value) {
        this(context, JSNumber.of(value));
    }

    /**
     * Create a Number object wrapping the given JSNumber value.
     *
     * @param value
     *            the JSNumber value to wrap
     */
    public JSNumberObject(JSContext context, JSNumber value) {
        super(context, value);
    }

    /**
     * Get the JSNumber value wrapped by this Number object.
     *
     * @return the JSNumber value
     */
    public JSNumber getValue() {
        return value;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    @Override
    public String toString() {
        return value.toString();
    }

    /**
     * What {@code Number} makes of its argument, whether it is called or constructed: a BigInt becomes the number next
     * to it, also one that an object is converted to.
     *
     * @param context
     *            the context
     * @param args
     *            the arguments
     * @return the number, or null after an error
     */
    public static JSNumber convertArgument(JSContext context, JSValue... args) {
        if (args.length == 0) {
            return JSNumber.of(0);
        }
        JSValue primitive = JSTypeConversions.toPrimitive(context, args[0], JSTypeConversions.PreferredType.NUMBER);
        if (context.hasPendingException()) {
            return null;
        }
        JSNumber number = primitive instanceof JSBigInt bigInt
                ? JSNumber.of(bigInt.value().doubleValue())
                : JSTypeConversions.toNumber(context, primitive);
        return context.hasPendingException() ? null : number;
    }

    public static JSValue create(JSContext context, JSValue... args) {
        JSNumber number = convertArgument(context, args);
        if (number == null) {
            return JSUndefined.INSTANCE;
        }
        JSObject jsObject = new JSNumberObject(context, number);
        context.transferPrototype(jsObject, NAME);
        return jsObject;
    }
}
