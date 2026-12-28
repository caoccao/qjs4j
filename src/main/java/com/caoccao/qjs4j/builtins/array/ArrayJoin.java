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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.builtins.text.JoinBuilder;
import com.caoccao.qjs4j.core.*;

/** Builds join and toLocaleString results from the length captured before coercing the separator. */
final class ArrayJoin {
    private ArrayJoin() {
    }

    static JSValue join(JSContext context, ArrayLikeElements elements, JSValue[] args, boolean localized) {
        JSString separator = localized || args.length == 0 || args[0] instanceof JSUndefined
                ? JoinBuilder.COMMA
                : JSTypeConversions.toString(context, args[0]);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        // A separator can call join on the same receiver. Only register it after coercion.
        ArrayJoinStack stack = ArrayJoinStack.of(context);
        ArrayJoinStack.Entry entry = stack.enter(elements.object);
        if (entry == null) {
            return JSString.EMPTY;
        }
        try {
            JoinBuilder result = new JoinBuilder(context);
            for (long i = 0; i < elements.length; i++) {
                context.checkExecutionInterrupt();
                if (i != 0 && !result.append(separator)) {
                    return context.getPendingException();
                }
                JSValue element = localized ? elements.getProperty(i) : elements.get(i);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
                if (!element.isNullOrUndefined()) {
                    if (localized) {
                        element = localize(context, element, args);
                        if (context.hasPendingException()) {
                            return context.getPendingException();
                        }
                    }
                    if (!result.appendElement(context, element)) {
                        return context.getPendingException();
                    }
                }
            }
            return result.finish();
        } finally {
            entry.running = false;
            stack.leave(entry);
        }
    }

    private static JSValue localize(JSContext context, JSValue element, JSValue[] args) {
        JSObject boxed = JSTypeConversions.toObject(context, element);
        if (boxed == null || context.hasPendingException()) {
            return context.getPendingException();
        }
        JSValue method = boxed.get(JSPropertyKey.fromString("toLocaleString"), element);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!JSTypeChecking.isCallable(method)) {
            return JSCall.throwNotFunction(context, method);
        }
        return JSCall.call(context, method, element, JSValue.argumentOrUndefined(args, 0),
                JSValue.argumentOrUndefined(args, 1));
    }
}
