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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.PendingEvaluation;

/** The reaction that resumes code after an await, such as the body of an async function. */
public abstract class AwaitReaction extends PromiseReaction {
    protected AwaitReaction(JSContext context) {
        super(context);
    }

    protected AwaitReaction(JSContext context, PendingEvaluation evaluation) {
        super(context, evaluation);
    }

    @Override
    protected final void react(boolean rejected, JSValue argument) {
        context.getVirtualMachine().checkExecutionInterrupt();
        try {
            resume(rejected, argument);
        } catch (RuntimeException e) {
            // Nobody waits for an error of a script here. An engine defect propagates.
            context.takeRejectionReason(e);
        }
        if (context.hasPendingException()) {
            context.clearPendingException();
        }
    }

    /**
     * Go on with the code. It hands its own errors to whoever waits for it.
     *
     * @param rejected
     *            whether the awaited promise is rejected
     * @param argument
     *            its result
     */
    protected abstract void resume(boolean rejected, JSValue argument);
}
