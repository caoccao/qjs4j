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

package com.caoccao.qjs4j.core.collection;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.loop.CallbackLoop;

/** Ordered strong collections visit live entries, including insertions made by a callback. */
public abstract class JSKeyedCollection extends JSObject {
    protected final OrderedHashTable<JSValue> data = new OrderedHashTable<>();

    protected JSKeyedCollection(JSContext context) {
        super(context);
    }

    public final JSValue forEach(JSContext context, JSValue[] args) {
        if (args.length == 0 || !JSTypeChecking.isCallable(args[0])) {
            return JSCall.throwNotFunction(context, JSValue.argumentOrUndefined(args, 0));
        }
        JSValue callback = args[0];
        JSValue receiver = JSValue.argumentOrUndefined(args, 1);
        JSIterator entries = this instanceof JSMap map
                ? JSIterator.mapEntriesIterator(context, map)
                : JSIterator.setEntriesIterator(context, (JSSet) this);
        CallbackLoop.Traversal traversal = CallbackLoop.startEntries(context, this, entries, callback, receiver);
        while (true) {
            context.checkExecutionInterrupt();
            if (traversal != null) {
                while (traversal.step(0, CallbackLoop.Traversal.MAX_STEPS) > 0) {
                    // The plan continues after each interval.
                }
            }
            JSIterator.Ahead entry = entries.peek(1);
            if (entry.count() == 0) {
                return JSUndefined.INSTANCE;
            }
            entries.skip(1);
            JSCall.call(context, callback, receiver, new JSValue[]{entry.seconds()[0], entry.values()[0], this});
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
    }

    public final int size() {
        return data.size();
    }
}
