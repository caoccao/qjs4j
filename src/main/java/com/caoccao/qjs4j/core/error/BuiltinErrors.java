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

package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSValue;

/**
 * The errors that many built-ins have in common, in V8's words ({@code message-template.h}). Each method throws, and
 * returns the error, as {@code context.throwTypeError(...)} does. Naming a value never runs script.
 */
public final class BuiltinErrors {
    private BuiltinErrors() {
    }

    /** The text of the TypeError for an operation on a detached buffer. */
    public static String describeDetached(String operation) {
        return "Cannot perform " + operation + " on a detached ArrayBuffer";
    }

    /** The text of the TypeError for writing to an immutable buffer, or transferring one. */
    public static String describeImmutable(String operation) {
        return "Cannot perform " + operation + " on an immutable ArrayBuffer";
    }

    /** The text of the TypeError for an operation on a view whose buffer is detached or too short for it now. */
    public static String describeInvalidView(String operation) {
        return "Cannot perform " + operation + " on a detached or out-of-bounds ArrayBuffer";
    }

    /**
     * A method was called on a value that is not of the method's type.
     *
     * @param context
     *            the context of the running code
     * @param method
     *            the method as V8 names it: {@code Map.prototype.get}, or {@code get Map.prototype.size} for an
     *            accessor
     * @param receiver
     *            the value it was called on
     * @return the TypeError
     */
    public static JSError incompatibleReceiver(JSContext context, String method, JSValue receiver) {
        return context.throwTypeError(
                "Method " + method + " called on incompatible receiver " + JSCall.describeValue(receiver));
    }

    /**
     * A view's buffer is detached, or has become too short for the view.
     *
     * @param operation
     *            the method as V8 names it, such as {@code DataView.prototype.getInt8}
     * @return the TypeError
     */
    public static JSError invalidView(JSContext context, String operation) {
        return context.throwTypeError(describeInvalidView(operation));
    }

    /**
     * {@link #incompatibleReceiver(JSContext, String, JSValue)} for a method that returns the receiver when it has the
     * right type.
     *
     * @return null
     */
    public static <T> T rejectReceiver(JSContext context, String method, JSValue receiver) {
        incompatibleReceiver(context, method, receiver);
        return null;
    }

    /**
     * A view was valid when the method started, but its arguments' conversion detached or shrank the buffer.
     *
     * @param view
     *            the view, which is out of bounds
     * @param operation
     *            the method as V8 names it
     * @return the TypeError
     */
    public static JSError viewBecameInvalid(JSContext context, JSTypedArray view, String operation) {
        return context.throwTypeError(view.getBuffer().isDetached()
                ? describeDetached(operation)
                : "Cannot perform " + operation + " out-of-bounds of the ArrayBuffer");
    }
}
