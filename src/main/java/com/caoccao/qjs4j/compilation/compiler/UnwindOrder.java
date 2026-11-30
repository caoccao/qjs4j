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

package com.caoccao.qjs4j.compilation.compiler;

/**
 * The order in which a function's unwind boundaries were entered: its block scopes, its loops, its {@code try}
 * statements with a {@code finally} and the {@code finally} bodies running as subroutines. Of two boundaries active at
 * once, the one entered later is nested in the other, and its values are above the other's on the operand stack.
 */
final class UnwindOrder {
    private int next;

    /**
     * @return the ordinal of the boundary being entered
     */
    int take() {
        return next++;
    }
}
