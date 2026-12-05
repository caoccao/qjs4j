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

/** A stack owns its resources until it disposes them or moves them to a new stack. */
public abstract sealed class JSDisposableStackBase extends JSObject permits JSDisposableStack, JSAsyncDisposableStack {
    final DisposeCapability capability = new DisposeCapability();
    boolean disposed;

    JSDisposableStackBase(JSContext context) {
        super(context);
    }

    public final JSValue adopt(JSContext context, JSValue value, JSValue onDispose) {
        if (disposed) {
            return disposedError(context, "adopt");
        }
        if (!JSTypeChecking.isCallable(onDispose)) {
            return context.throwTypeError(JSCall.describeValue(onDispose) + " is not a function");
        }
        capability.add(new DisposableResource(JSUndefined.INSTANCE, onDispose, value, callbackKind()));
        return value;
    }

    private DisposableResource.Kind callbackKind() {
        return this instanceof JSAsyncDisposableStack ? DisposableResource.Kind.ASYNC : DisposableResource.Kind.SYNC;
    }

    public final JSValue defer(JSContext context, JSValue onDispose) {
        if (disposed) {
            return disposedError(context, "defer");
        }
        if (!JSTypeChecking.isCallable(onDispose)) {
            return context.throwTypeError(JSCall.describeValue(onDispose) + " is not a function");
        }
        capability.add(new DisposableResource(JSUndefined.INSTANCE, onDispose, null, callbackKind()));
        return JSUndefined.INSTANCE;
    }

    abstract JSValue disposedError(JSContext context, String operation);

    public final boolean isDisposed() {
        return disposed;
    }

    public abstract JSValue move(JSContext context);

    /** Move the resources to a stack just constructed, and mark this one disposed. */
    final void moveResourcesTo(JSDisposableStackBase target) {
        capability.moveTo(target.capability);
        disposed = true;
    }

    /**
     * Register a resource (DisposableStack.prototype.use, AsyncDisposableStack.prototype.use): its dispose method is
     * read once, now, as a {@code using} or {@code await using} declaration reads it.
     *
     * @param context
     *            the execution context
     * @param value
     *            the resource
     * @return the resource, or the error, pending
     */
    public final JSValue use(JSContext context, JSValue value) {
        if (disposed) {
            return disposedError(context, "use");
        }
        DisposableResource resource = DisposableResource.create(context, value, this instanceof JSAsyncDisposableStack);
        if (resource != null) {
            capability.add(resource);
        } else if (context.hasPendingException()) {
            return context.getPendingException();
        }
        return value;
    }
}
