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
import com.caoccao.qjs4j.core.function.JSNativeCallback;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;

/**
 * The dispose capability of a scope with {@code using} or {@code await using} declarations, as the scope's compiled
 * code holds it. {@code SPECIAL_OBJECT} creates one in a local; a declaration registers its resource with
 * {@value #USE_METHOD} or {@value #USE_ASYNC_METHOD}; the scope's exits dispose the resources with
 * {@value #DISPOSE_METHOD}, or, once the scope has an {@code await using} declaration, with
 * {@value #DISPOSE_ASYNC_METHOD} steps the code awaits between.
 * <p>
 * The methods live on a prototype of the realm's that no script can reach, and the capability never leaves its local,
 * so replacing {@code DisposableStack}, {@code SuppressedError} or their prototypes' methods changes nothing here, as
 * in V8.
 */
public final class JSDisposeCapability extends JSObject {
    /**
     * {@code disposeAsync()}, or {@code disposeAsync(error)}: one step of the disposal of a scope with an
     * {@code await using} declaration. The first call starts it, passing the error of a throw completion; a call after
     * an await that rejected passes the rejection. Returns the promise to await next, or the capability itself once
     * disposal is complete; throws the completion's error.
     */
    public static final String DISPOSE_ASYNC_METHOD = "disposeAsync";
    /**
     * {@code dispose()}, or {@code dispose(error)} for a throw completion: dispose a scope with no {@code await using}
     * declaration. Returns undefined; throws the completion's error.
     */
    public static final String DISPOSE_METHOD = "dispose";
    /** {@code useAsync(value)}: register an {@code await using} resource. Returns the value. */
    public static final String USE_ASYNC_METHOD = "useAsync";
    /** {@code use(value)}: register a {@code using} resource. Returns the value. */
    public static final String USE_METHOD = "use";

    private final DisposeCapability capability = new DisposeCapability();

    /**
     * Create a capability with no resources.
     *
     * @param context
     *            the realm's context
     * @param prototype
     *            the realm's capability prototype, from {@link #createPrototype}
     */
    public JSDisposeCapability(JSContext context, JSObject prototype) {
        super(context, prototype);
    }

    /**
     * A dispose capability adds nothing to how a property is read, and the methods its scope's code reads are on its
     * prototype.
     */
    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    private static JSValue add(JSContext context, JSValue thisArg, JSValue[] args, boolean async) {
        JSDisposeCapability scope = require(context, thisArg);
        if (scope == null) {
            return context.getPendingException();
        }
        JSValue value = JSValue.argumentOrUndefined(args, 0);
        DisposableResource resource = DisposableResource.create(context, value, async);
        if (resource != null) {
            scope.capability.add(resource);
        } else if (context.hasPendingException()) {
            return context.getPendingException();
        }
        return value;
    }

    private static JSValue complete(JSContext context, JSValue error, JSValue normalResult) {
        if (error == null) {
            return normalResult;
        }
        context.setPendingException(error);
        return error;
    }

    /**
     * Create the prototype of a realm's capabilities: an object with no prototype, holding the methods the compiled
     * code calls, that no script can reach.
     *
     * @param context
     *            the realm's context
     * @return the prototype
     */
    public static JSObject createPrototype(JSContext context) {
        JSObject prototype = new JSObject(context);
        defineMethod(prototype, DISPOSE_METHOD, JSDisposeCapability::dispose);
        defineMethod(prototype, DISPOSE_ASYNC_METHOD, JSDisposeCapability::disposeAsync);
        defineMethod(prototype, USE_METHOD, (child, thisArg, args) -> add(child, thisArg, args, false));
        defineMethod(prototype, USE_ASYNC_METHOD, (child, thisArg, args) -> add(child, thisArg, args, true));
        return prototype;
    }

    private static void defineMethod(JSObject prototype, String name, JSNativeCallback callback) {
        prototype.defineProperty(PropertyKey.fromString(name),
                new JSNativeFunction(prototype.getContext(), name, 1, callback),
                PropertyDescriptor.DataState.ConfigurableWritable);
    }

    private static JSValue dispose(JSContext context, JSValue thisArg, JSValue[] args) {
        JSDisposeCapability scope = require(context, thisArg);
        if (scope == null) {
            return context.getPendingException();
        }
        return complete(context, scope.capability.dispose(context, args.length > 0 ? args[0] : null),
                JSUndefined.INSTANCE);
    }

    private static JSValue disposeAsync(JSContext context, JSValue thisArg, JSValue[] args) {
        JSDisposeCapability scope = require(context, thisArg);
        if (scope == null) {
            return context.getPendingException();
        }
        DisposeCapability capability = scope.capability;
        if (!capability.isDisposing()) {
            capability.beginAsync(null);
        }
        if (args.length > 0) {
            capability.addError(context, args[0]);
        }
        JSValue awaited;
        while ((awaited = capability.nextAwait(context)) != null) {
            // As in V8, the value is resolved through the intrinsic Promise before the code awaits it, so a promise's
            // constructor is read here and again by the await; an error reading it is the await's.
            JSPromise promise = JSPromise.promiseResolve(context, awaited);
            if (promise != null) {
                return promise;
            }
            capability.addError(context, context.takePendingException());
        }
        return complete(context, capability.finishAsync(), scope);
    }

    private static JSDisposeCapability require(JSContext context, JSValue thisArg) {
        return thisArg instanceof JSDisposeCapability scope ? scope : context.rejectTypeError("Illegal invocation");
    }
}
