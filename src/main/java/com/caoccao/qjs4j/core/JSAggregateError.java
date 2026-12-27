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

import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.exceptions.JSErrorType;

/**
 * Represents a JavaScript AggregateError object. AggregateError represents an error when multiple errors need to be
 * wrapped in a single error.
 */
public final class JSAggregateError extends JSError {

    public static final String NAME = "AggregateError";

    /**
     * Create an AggregateError with a message.
     */
    public JSAggregateError(JSContext context, String message) {
        this(context, message, null);
    }

    public JSAggregateError(JSContext context, String message, SourceLocation sourceLocation) {
        super(context, NAME, message, sourceLocation);
    }

    /**
     * Get the errors array.
     */
    public JSArray getErrors() {
        return get("errors").asArray().orElseGet(() -> new JSArray(context));
    }

    public static JSValue create(JSContext context, JSValue... args) {
        JSAggregateError jsAggregateError = createWithMessage(context, args, 1, JSContext::createJSAggregateError);
        if (jsAggregateError == null) {
            return JSUndefined.INSTANCE;
        }

        // Step 4: InstallErrorCause(O, options)
        if (args.length > 2 && !JSError.installErrorCause(context, jsAggregateError, args[2])) {
            return JSUndefined.INSTANCE;
        }

        // Step 5: Let errorsList be ? IterableToList(errors).
        JSValue errorsArg = JSValue.argumentOrUndefined(args, 0);
        JSArray errorsList = JSIteratorHelper.iterableToList(context, errorsArg);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        jsAggregateError.defineProperty(JSPropertyKey.ERRORS, errorsList,
                JSPropertyDescriptor.DataState.ConfigurableWritable);

        JSError.captureStackTraceBelowNewTarget(context, jsAggregateError);
        return jsAggregateError;
    }

    /**
     * The error of {@code Promise.any} when every promise was rejected.
     *
     * @param context
     *            the context of the running code
     * @param reasons
     *            the reasons, in the order of the promises
     * @return the error
     */
    public static JSAggregateError createForRejections(JSContext context, JSArray reasons) {
        JSAggregateError error = context.createJSAggregateError("All promises were rejected");
        error.defineProperty(JSPropertyKey.ERRORS, reasons, JSPropertyDescriptor.DataState.ConfigurableWritable);
        return error;
    }

    public static JSObject createPrototype(JSContext context, JSValue... args) {
        return JSErrorType.AggregateError.createPrototype(context);
    }
}
