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

package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;

/** The property operations of the specification that end with a TypeError when they fail. */
public final class PropertyOperations {
    private PropertyOperations() {
    }

    /**
     * DeletePropertyOrThrow (ES2024 7.3.10).
     *
     * @return true when the property is gone; false with an exception pending
     */
    public static boolean deleteOrThrow(JSContext context, JSObject object, JSPropertyKey key) {
        return object.delete(key, true) && !context.hasPendingException();
    }

    /**
     * Set(O, P, V, true) (ES2024 7.3.4). The object's own assignment reports the reason of a failure, a read-only
     * property for example, as it does for an assignment in strict code.
     *
     * @return true when the property is set; false with an exception pending
     */
    public static boolean setOrThrow(JSContext context, JSObject object, JSPropertyKey key, JSValue value) {
        // An assignment reports its failure in strict code only, whatever the code that calls the built-in is.
        boolean strict = context.isStrictMode();
        if (!strict) {
            context.enterStrictMode();
        }
        try {
            object.set(key, value);
        } finally {
            if (!strict) {
                context.exitStrictMode();
            }
        }
        return !context.hasPendingException();
    }
}
