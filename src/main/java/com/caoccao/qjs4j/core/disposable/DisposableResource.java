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

package com.caoccao.qjs4j.core.disposable;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSCall;
import com.caoccao.qjs4j.core.property.PropertyKey;

/**
 * A DisposableResource Record (ES2026 explicit resource management): the call disposal makes for one resource of a
 * {@code using} declaration or a stack's {@code use}, {@code adopt} or {@code defer}.
 *
 * @param thisArg
 *            the call's receiver: the resource, or undefined for a callback
 * @param method
 *            the method to call; null for the null or undefined resource of an {@code await using} declaration or an
 *            {@code AsyncDisposableStack}, which has none
 * @param argument
 *            the call's one argument, the value an {@code adopt} callback receives; null for a call with none
 * @param kind
 *            what disposal does with the call's result
 * @param realm
 *            for {@link Kind#ASYNC_FROM_SYNC}, the realm that registered the resource, whose {@code Promise} wraps the
 *            call; null for the other kinds
 */
record DisposableResource(JSValue thisArg, JSValue method, JSValue argument, Kind kind, JSContext realm) {
    /**
     * The null or undefined resource of an {@code await using} declaration or an {@code AsyncDisposableStack}: nothing
     * to call, but disposal still awaits once.
     */
    static final DisposableResource ASYNC_EMPTY = new DisposableResource(JSUndefined.INSTANCE, null, null,
            Kind.ASYNC_EMPTY);

    /**
     * Create the record of a resource of any kind but {@link Kind#ASYNC_FROM_SYNC}.
     *
     * @param thisArg
     *            the call's receiver
     * @param method
     *            the method to call, or null
     * @param argument
     *            the call's one argument, or null
     * @param kind
     *            what disposal does with the call's result
     */
    DisposableResource(JSValue thisArg, JSValue method, JSValue argument, Kind kind) {
        this(thisArg, method, argument, kind, null);
    }

    /**
     * Call the method.
     *
     * @param context
     *            the execution context
     * @return the method's result, or null with the method's error pending
     */
    JSValue call(JSContext context) {
        try {
            JSValue result = argument == null
                    ? JSCall.call(context, method, thisArg)
                    : JSCall.call(context, method, thisArg, argument);
            return context.hasPendingException() ? null : result;
        } catch (RuntimeException exception) {
            // A script error from a bytecode method can arrive as a Java exception; an engine defect is rethrown.
            context.setPendingException(context.takeRejectionReason(exception));
            return null;
        }
    }

    /**
     * CreateDisposableResource(V, hint), with GetDisposeMethod: read the resource's dispose method once. An async hint
     * reads {@code Symbol.asyncDispose} first and falls back to {@code Symbol.dispose} when it is null or undefined.
     * The errors are V8's.
     *
     * @param context
     *            the realm of the code that registers the resource
     * @param value
     *            the resource
     * @param async
     *            true for hint async-dispose ({@code await using}, {@code AsyncDisposableStack.prototype.use}), false
     *            for sync-dispose
     * @return the resource record; null with no exception pending for a null or undefined resource under the sync hint,
     *         which records nothing; null with an exception pending when the resource is not an object, reading its
     *         method threw, or the method is not callable
     */
    static DisposableResource create(JSContext context, JSValue value, boolean async) {
        if (value.isNullOrUndefined()) {
            return async ? ASYNC_EMPTY : null;
        }
        if (!(value instanceof JSObject object)) {
            return context.rejectTypeError("An object is expected with `using` declarations");
        }
        try {
            if (async) {
                JSValue method = object.get(PropertyKey.SYMBOL_ASYNC_DISPOSE);
                if (context.hasPendingException()) {
                    return null;
                }
                if (!method.isNullOrUndefined()) {
                    return JSTypeChecking.isCallable(method)
                            ? new DisposableResource(object, method, null, Kind.ASYNC)
                            : context.rejectTypeError("Symbol(Symbol.asyncDispose) is not a function");
                }
            }
            JSValue method = object.get(PropertyKey.SYMBOL_DISPOSE);
            if (context.hasPendingException()) {
                return null;
            }
            if (!JSTypeChecking.isCallable(method)) {
                return context.rejectTypeError("Symbol(Symbol.dispose) is not a function");
            }
            return async
                    ? new DisposableResource(object, method, null, Kind.ASYNC_FROM_SYNC, context)
                    : new DisposableResource(object, method, null, Kind.SYNC);
        } catch (RuntimeException exception) {
            // A script error from a getter can arrive as a Java exception; an engine defect is rethrown.
            context.setPendingException(context.takeRejectionReason(exception));
            return null;
        }
    }

    /** What disposal does with a resource's call. */
    enum Kind {
        /**
         * Hint async-dispose: the call's result is awaited.
         */
        ASYNC,
        /**
         * Hint async-dispose with no method to call: disposal awaits once if nothing else awaited.
         */
        ASYNC_EMPTY,
        /**
         * Hint async-dispose with the {@code Symbol.dispose} method: its result is ignored, and disposal awaits the
         * promise the specification wraps the call in, a promise of the realm that registered the resource, fulfilled
         * with undefined or rejected with the method's error.
         */
        ASYNC_FROM_SYNC,
        /**
         * Hint sync-dispose: the call's result is ignored.
         */
        SYNC
    }
}
