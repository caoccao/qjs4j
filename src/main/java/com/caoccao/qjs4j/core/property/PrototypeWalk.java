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
 * so the walk ends with a RangeError after a number of proxies, the same as V8's.
 */
public final class PrototypeWalk {
    private static final int MAX_PROXIES = 100 * 1024;
    private final JSContext context;
    private int proxies;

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
     *         the walk met too many proxies
     */
    public JSObject next(JSObject object) {
        if (object instanceof JSProxy && ++proxies > MAX_PROXIES) {
            return context.rejectRangeError("Maximum call stack size exceeded");
        }
        return object.getPrototype();
    }
}
