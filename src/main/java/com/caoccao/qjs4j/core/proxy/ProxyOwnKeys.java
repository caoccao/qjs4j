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

package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Convert an ownKeys trap result in order, then verify it against the target's own properties. */
public final class ProxyOwnKeys {
    private ProxyOwnKeys() {
    }

    public static List<JSPropertyKey> read(JSContext context, JSObject target, JSValue result) {
        if (!(result instanceof JSObject object)) {
            return reject(context, "CreateListFromArrayLike called on non-object");
        }
        long length = JSTypeConversions.toLength(context, object.get(JSPropertyKey.LENGTH));
        if (context.hasPendingException()) {
            return new ArrayList<>();
        }
        if (length > Integer.MAX_VALUE) {
            context.throwRangeError("Invalid array length");
            return new ArrayList<>();
        }
        List<JSPropertyKey> keys = new ArrayList<>((int) length);
        for (int i = 0; i < length; i++) {
            JSValue value = object.get(JSPropertyKey.fromIndex(i));
            if (context.hasPendingException()) {
                return new ArrayList<>();
            }
            if (value instanceof JSString string) {
                keys.add(JSPropertyKey.fromString(string.value()));
            } else if (value instanceof JSSymbol symbol) {
                keys.add(JSPropertyKey.fromSymbol(symbol));
            } else {
                return reject(context, JSCall.describeValue(value) + " is not a valid property name");
            }
        }

        // Duplicate detection follows all indexed Gets, including any getters after a repeated key.
        Set<JSPropertyKey> remaining = new HashSet<>(keys);
        if (remaining.size() != keys.size()) {
            return reject(context, "'ownKeys' on proxy: trap returned duplicate entries");
        }

        boolean extensible = target.isExtensible();
        if (context.hasPendingException()) {
            return new ArrayList<>();
        }
        List<JSPropertyKey> targetKeys = target.getOwnPropertyKeys();
        if (context.hasPendingException()) {
            return new ArrayList<>();
        }
        JSPropertyKey missingRequired = null;
        JSPropertyKey missingConfigurable = null;
        for (JSPropertyKey key : targetKeys) {
            JSPropertyDescriptor descriptor = target.getOwnPropertyDescriptor(key);
            if (context.hasPendingException()) {
                return new ArrayList<>();
            }
            if (remaining.remove(key)) {
                continue;
            }
            if (descriptor != null && !descriptor.isConfigurable()) {
                if (missingRequired == null) {
                    missingRequired = key;
                }
            } else if (!extensible && missingConfigurable == null) {
                missingConfigurable = key;
            }
        }
        JSPropertyKey missing = missingRequired == null ? missingConfigurable : missingRequired;
        if (missing != null) {
            return reject(context,
                    "'ownKeys' on proxy: trap result did not include '" + missing.toPropertyString() + "'");
        }
        if (!extensible && !remaining.isEmpty()) {
            return reject(context, "'ownKeys' on proxy: trap returned extra keys but proxy target is non-extensible");
        }
        return keys;
    }

    private static List<JSPropertyKey> reject(JSContext context, String message) {
        context.throwTypeError(message);
        return new ArrayList<>();
    }
}
