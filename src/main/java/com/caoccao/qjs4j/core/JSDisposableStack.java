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

import com.caoccao.qjs4j.core.disposable.JSDisposableStackBase;

/**
 * Represents a JavaScript DisposableStack object. Tracks disposable callbacks and runs them in LIFO order.
 */
public final class JSDisposableStack extends JSDisposableStackBase {
    public static final String NAME = "DisposableStack";

    public JSDisposableStack(JSContext context) {
        super(context);
    }

    /**
     * DisposableStack.prototype.dispose: dispose the resources, newest first, unless the stack is already disposed.
     *
     * @param context
     *            the execution context
     * @return undefined, or the error of the disposal, pending
     */
    public JSValue dispose(JSContext context) {
        if (disposed) {
            return JSUndefined.INSTANCE;
        }
        disposed = true;
        JSValue error = capability.dispose(context, null);
        if (error != null) {
            context.setPendingException(error);
            return error;
        }
        return JSUndefined.INSTANCE;
    }

    @Override
    protected JSValue disposedError(JSContext context, String operation) {
        return context.throwReferenceError(
                "Cannot call DisposableStack.prototype." + operation + " on an already-disposed DisposableStack");
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    @Override
    public JSValue move(JSContext context) {
        if (disposed) {
            return disposedError(context, "move");
        }
        JSDisposableStack newStack = context.createJSDisposableStack();
        moveResourcesTo(newStack);
        return newStack;
    }

    public static JSObject create(JSContext context, JSValue... args) {
        return context.createJSDisposableStack();
    }
}
