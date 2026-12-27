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

package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.core.error.BuiltinErrors;

import com.caoccao.qjs4j.core.*;

/**
 * FinalizationRegistry.prototype methods. Based on QuickJS js_finrec_register and js_finrec_unregister.
 */
public final class FinalizationRegistryPrototype {
    private FinalizationRegistryPrototype() {
    }

    /**
     * CanBeHeldWeakly check per ES spec / QuickJS js_weakref_is_target. Objects and non-registered symbols can be held
     * weakly. Registered symbols (Symbol.for()) cannot.
     */
    static boolean canBeHeldWeakly(JSValue value) {
        return JSTypeChecking.canBeHeldWeakly(value);
    }

    /**
     * FinalizationRegistry.prototype.register(target, heldValue [, unregisterToken])
     */
    public static JSValue register(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSFinalizationRegistry registry)) {
            return BuiltinErrors.incompatibleReceiver(context, "FinalizationRegistry.prototype.register", thisArg);
        }
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        JSValue heldValue = JSValue.argumentOrUndefined(args, 1);
        JSValue token = JSValue.argumentOrUndefined(args, 2);

        if (!canBeHeldWeakly(target)) {
            return context.throwTypeError("FinalizationRegistry.prototype.register: invalid target");
        }
        if (target == heldValue) {
            return context
                    .throwTypeError("FinalizationRegistry.prototype.register: target and holdings must not be same");
        }
        if (!(token instanceof JSUndefined) && !canBeHeldWeakly(token)) {
            return context.throwTypeError("Invalid unregisterToken ('" + JSCall.describeValue(token) + "')");
        }

        JSValue tokenToStore = token instanceof JSUndefined ? null : token;
        registry.register(target, heldValue, tokenToStore);
        return JSUndefined.INSTANCE;
    }

    /**
     * FinalizationRegistry.prototype.unregister(unregisterToken)
     */
    public static JSValue unregister(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSFinalizationRegistry registry)) {
            return BuiltinErrors.incompatibleReceiver(context, "FinalizationRegistry.prototype.unregister", thisArg);
        }
        JSValue token = JSValue.argumentOrUndefined(args, 0);
        if (!canBeHeldWeakly(token)) {
            return context.throwTypeError("Invalid unregisterToken ('" + JSCall.describeValue(token) + "')");
        }
        return JSBoolean.valueOf(registry.unregister(token));
    }
}
