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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;

/** Property writes and extensibility are fixed for both eager and deferred module namespaces. */
public abstract sealed class JSModuleNamespace extends JSObject
        permits JSImportNamespaceObject, JSDeferredModuleNamespace {

    JSModuleNamespace(JSContext context) {
        super(context);
    }

    @Override
    public final boolean isExtensible() {
        return false;
    }

    @Override
    public final void set(JSPropertyKey key, JSValue value) {
        setWithReceiverAndException(key, value, this);
    }

    // ES2024 10.4.6.1 [[SetPrototypeOf]]: the prototype is null and stays so.
    @Override
    public final SetPrototypeResult setPrototypeChecked(JSObject prototype) {
        return prototype == null ? SetPrototypeResult.SUCCESS : SetPrototypeResult.NOT_EXTENSIBLE;
    }

    @Override
    public final boolean setWithReceiverAndException(JSPropertyKey key, JSValue value, JSObject receiver) {
        JSContext running = context.getRunningContext();
        if (running.isStrictMode()) {
            running.throwTypeError("Cannot assign to property '" + key.toPropertyString() + "' of [object Module]");
        }
        return false;
    }

    @Override
    public final boolean setWithResult(JSPropertyKey key, JSValue value) {
        return false;
    }

    @Override
    public final boolean setWithResult(JSPropertyKey key, JSValue value, JSObject receiver) {
        return false;
    }

    /** V8 words this alike for a property that does not exist. */
    @Override
    public final JSValue throwDefinePropertyFailure(JSContext context, JSPropertyKey key) {
        return context.throwTypeError("Cannot redefine property: " + key.toPropertyString());
    }
}
