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

package com.caoccao.qjs4j.core.collection;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSCall;

/** Ordered strong collections visit live entries, including insertions made by a callback. */
public abstract sealed class JSKeyedCollection extends JSObject permits JSMap, JSSet {
    final OrderedHashTable<JSValue> data = new OrderedHashTable<>();

    JSKeyedCollection(JSContext context) {
        super(context);
    }

    public final JSValue forEach(JSContext context, JSValue[] args) {
        if (args.length == 0 || !JSTypeChecking.isCallable(args[0])) {
            String name = this instanceof JSMap ? JSMap.NAME : JSSet.NAME;
            return context.throwTypeError(name + ".prototype.forEach requires a function");
        }
        JSValue callback = args[0];
        JSValue receiver = JSValue.argumentOrUndefined(args, 1);
        var cursor = data.cursor();
        while (true) {
            context.checkExecutionInterrupt();
            var entry = cursor.nextEntry();
            if (entry == null) {
                return JSUndefined.INSTANCE;
            }
            JSCall.call(context, callback, receiver, new JSValue[]{entry.value(), entry.key(), this});
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
    }

    public final int size() {
        return data.size();
    }
}
