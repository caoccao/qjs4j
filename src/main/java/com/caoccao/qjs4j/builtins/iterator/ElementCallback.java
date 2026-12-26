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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.numeric.NumericCallback;

/**
 * The callback of a built-in that steps an iterator and passes each element with its index. The number of elements is
 * unknown. Wait for the first sample window only for callbacks that have not already supplied one.
 */
public final class ElementCallback {
    private final JSValue callback;
    private final JSContext context;
    private NumericCallback numeric;
    private final int warmup;

    /**
     * @param context
     *            the execution context
     * @param callback
     *            the callable; its {@code this} is undefined
     */
    public ElementCallback(JSContext context, JSValue callback) {
        this.context = context;
        this.callback = callback;
        warmup = NumericCallback.warmupCount(callback);
    }

    /**
     * Call the callback. As with {@link JSCall#call(JSContext, JSValue, JSValue, JSValue...)}, a script error is
     * pending in the context afterwards or leaves the call as a Java exception.
     *
     * @param element
     *            the element
     * @param index
     *            the element's index, one more than in the previous call and zero in the first
     * @return the result
     */
    public JSValue call(JSValue element, long index) {
        if (index == warmup) {
            numeric = NumericCallback.prepare(context, callback, JSUndefined.INSTANCE);
            if (numeric != null && warmup > 0) {
                NumericCallback.recordWarmup(callback);
            }
        }
        JSValue result = numeric == null ? null : numeric.tryCall(element, index);
        return result != null
                ? result
                : JSCall.call(context, callback, JSUndefined.INSTANCE, element, JSNumber.of(index));
    }
}
