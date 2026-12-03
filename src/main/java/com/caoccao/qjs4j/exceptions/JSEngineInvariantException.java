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

package com.caoccao.qjs4j.exceptions;

import com.caoccao.qjs4j.core.JSContext;

/**
 * An invariant of the engine itself does not hold: the operand stack underflowed, a slot held an internal marker where
 * a value belongs, or bytecode reached an opcode in a shape the compiler never emits. This is a defect in qjs4j, never
 * a script error.
 * <p>
 * It is deliberately not one of the exceptions that carry a JavaScript completion
 * ({@link JSContext#isJavaScriptCompletion(Throwable)}), so no {@code catch}, promise reaction or rejection path turns
 * it into a value a script can see. The interpreter reports it to the host as a {@link JSTerminationException} whose
 * cause is this exception.
 */
public final class JSEngineInvariantException extends RuntimeException {
    /**
     * Create an invariant failure.
     *
     * @param message
     *            which invariant failed, and where
     */
    public JSEngineInvariantException(String message) {
        super(message);
    }
}
