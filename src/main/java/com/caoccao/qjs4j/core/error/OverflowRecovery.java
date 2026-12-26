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

package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.utils.JavaStack;

/**
 * Finds the caller that turns a {@link StackOverflowError} into an error of the script. Where the stack ends there is
 * no room to create one, so the overflow leaves some of the calls first. Each caller that catches it asks here, and
 * throws it again if the answer is no.
 * <p>
 * To look for room costs a new {@link StackOverflowError} when there is none. A look tells how much room there is
 * though, so from the second one on it is known how much of it each caller gives back, and those that cannot be enough
 * need not look.
 */
final class OverflowRecovery {
    private static final int MAX_SKIPS = 64;
    /** The callers since the last look. */
    private int callers;
    private StackOverflowError overflow;
    /** What the last look has found, or -1 before the first one. */
    private int room;
    private int skips;
    private final JavaStack stack = new JavaStack();

    /**
     * @param caught
     *            what the caller has caught
     * @param required
     *            whether the caller has to look, because it is the last chance for a handler of the script to catch the
     *            error
     * @return whether the caller creates the error
     */
    boolean hasRoom(StackOverflowError caught, boolean required) {
        if (caught != overflow) {
            overflow = caught;
            callers = 0;
            room = -1;
            skips = 0;
        }
        callers++;
        if (skips > 0 && !required) {
            skips--;
            return false;
        }
        int previous = room;
        room = stack.measure();
        if (room == JavaStack.LEVELS) {
            overflow = null;
            return true;
        }
        if (previous >= 0) {
            int gain = room - previous;
            // Callers differ in size. To expect a third more of the next ones keeps the error close to where it can be.
            skips = Math.min(MAX_SKIPS, gain > 0 ? (JavaStack.LEVELS - room) * callers * 3 / (gain * 4) : callers);
        }
        callers = 0;
        return false;
    }
}
