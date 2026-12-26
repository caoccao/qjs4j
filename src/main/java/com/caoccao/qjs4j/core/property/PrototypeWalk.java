/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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
import com.caoccao.qjs4j.core.JSProxy;

/**
 * A walk along a prototype chain. A proxy can make the chain endless, as one that names itself as its prototype does,
 * so the walk ends with a RangeError after a number of proxies, the same as V8's. A chain of ordinary objects can be as
 * long as it likes, but the host can close it to a cycle with {@link JSObject#setPrototype}.
 */
public final class PrototypeWalk {
    private static final int MAX_PROXIES = 100 * 1024;
    private final JSContext context;
    /**
     * The ordinary object that the walk met last at a number of steps that is a power of two. It meets the object again
     * if there is a cycle without a proxy (Brent's algorithm).
     */
    private JSObject landmark;
    private int proxies;
    private int steps;

    /**
     * @param context
     *            the context of the running code, which gets the RangeError
     */
    public PrototypeWalk(JSContext context) {
        this.context = context;
    }

    /**
     * The next object of the chain.
     *
     * @param object
     *            the object the walk has reached
     * @return its prototype; null at the end of the chain, and with an exception pending when a proxy's trap threw or
     *         the walk is endless
     */
    public JSObject next(JSObject object) {
        if (object instanceof JSProxy) {
            if (++proxies > MAX_PROXIES) {
                context.throwStackOverflow();
                return null;
            }
            // What comes next is up to the proxy, each time.
            landmark = null;
        } else if (object == landmark) {
            return context.rejectRangeError("Cyclic prototype chain");
        } else if ((++steps & steps - 1) == 0) {
            landmark = object;
        }
        return object.getPrototype();
    }
}
