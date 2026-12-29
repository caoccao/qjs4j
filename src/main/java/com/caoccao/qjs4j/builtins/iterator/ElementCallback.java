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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.vm.loop.CallbackLoop;

/**
 * The callback of a built-in that steps an iterator and passes each element with its index. The number of elements is
 * unknown.
 */
public final class ElementCallback {
    private final JSValue callback;
    private final JSContext context;
    private final JSValue receiver;
    /** The iterator if its elements can be read ahead, or null. */
    private JSIterator source;
    private CallbackLoop.Traversal traversal;
    /** The elements of the last {@link #callAhead}. */
    private JSValue[] values;

    /**
     * @param context
     *            the execution context
     * @param callback
     *            the callable; its {@code this} is undefined
     */
    public ElementCallback(JSContext context, JSValue callback) {
        this(context, callback, JSUndefined.INSTANCE);
    }

    /**
     * @param receiver
     *            what the callback has as {@code this}
     */
    public ElementCallback(JSContext context, JSValue callback, JSValue receiver) {
        this.context = context;
        this.callback = callback;
        this.receiver = receiver;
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
        return JSCall.call(context, callback, receiver, element, JSNumber.of(index));
    }

    /**
     * Take the next elements from an iterator and call the callback for all of them, before the built-in does anything
     * with the first result. The callback has no effect that the built-in could notice, and none on what the iterator
     * gives. What the built-in does with a result must not run script.
     *
     * @param iterator
     *            the iterator, the same one for each call
     * @param index
     *            the index of the next element
     * @return the number of elements, which {@link #getElement} and {@link #getResult} give. If it is zero, the next
     *         element needs an ordinary step.
     */
    public int callAhead(JSIteratorHelper.IteratorRecord iterator, long index) {
        if (index == 0) {
            source = iterator.getPeekable();
            traversal = source == null ? null : CallbackLoop.startSteps(context, source, callback, receiver);
        }
        if (traversal == null) {
            return 0;
        }
        if (!traversal.isReady()) {
            traversal.step(index, CallbackLoop.Traversal.MAX_STEPS);
            return 0;
        }
        JSIterator.Ahead ahead = source.peek(CallbackLoop.Traversal.MAX_STEPS);
        values = ahead.values();
        return ahead.count() == 0 ? 0 : traversal.step(index, ahead.count());
    }

    public JSValue getElement(int position) {
        return values[position];
    }

    public JSValue getResult(int position) {
        return getResults().getDenseElement(position);
    }

    /** An array that begins with the results of the last {@link #callAhead}. */
    public JSArray getResults() {
        return traversal.getResults();
    }
}
