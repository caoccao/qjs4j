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
package com.caoccao.qjs4j.core.promise;

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/** The reaction of {@code then}: it calls the handler for the outcome, and settles another promise with the result. */
public class HandlerReaction extends PromiseReaction {
    private final JSObject onFulfilled;
    private final JSObject onRejected;
    private final JSPromise target;

    /**
     * @param context
     *            the context that runs the job
     * @param onFulfilled
     *            the handler to call, a function or a proxy of one, or null to pass the value on
     * @param onRejected
     *            the handler to call, a function or a proxy of one, or null to pass the reason on
     * @param target
     *            the promise to settle, or null for none
     */
    public HandlerReaction(JSContext context, JSObject onFulfilled, JSObject onRejected, JSPromise target) {
        super(context);
        this.onFulfilled = onFulfilled;
        this.onRejected = onRejected;
        this.target = target;
    }

    /** Fulfill the promise with the result of the handler, which is no thenable. */
    public final void fulfillTarget(JSValue value) {
        target.fulfill(value);
    }

    /**
     * What the job calls, if it does no more than that and settling a promise with the result.
     *
     * @return the handler, or null
     */
    public final JSObject getHandler() {
        return target == null || belongsToEvaluation() ? null : isRejected() ? onRejected : onFulfilled;
    }

    @Override
    protected final void react(boolean rejected, JSValue argument) {
        JSObject handler = rejected ? onRejected : onFulfilled;
        JSValue result = argument;
        boolean failed = rejected;
        if (handler != null) {
            try {
                result = JSCall.call(context, handler, JSUndefined.INSTANCE, argument);
                failed = context.hasPendingException();
                if (failed) {
                    result = context.takePendingException();
                }
            } catch (RuntimeException e) {
                // A handler that throws rejects the promise with what it throws. An engine defect propagates instead.
                result = context.takeRejectionReason(e);
                failed = true;
            }
        }
        if (failed) {
            rejectTarget(result);
        } else {
            resolveTarget(result);
        }
    }

    protected void rejectTarget(JSValue reason) {
        if (target != null) {
            target.reject(reason);
        }
    }

    protected void resolveTarget(JSValue value) {
        if (target != null) {
            target.resolve(context, value);
        }
    }
}
