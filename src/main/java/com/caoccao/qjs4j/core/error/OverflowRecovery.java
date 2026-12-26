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
 * To look for room costs a new {@link StackOverflowError} when there is none, so only every second caller looks after
 * the second failure, every fourth one after the third, and so on up to a limit.
 */
final class OverflowRecovery {
    private static final int MAX_INTERVAL = 64;
    private int interval;
    private StackOverflowError overflow;
    private int skips;

    /**
     * @param caught
     *            what the caller has caught
     * @param required
     *            whether the caller has to look, because the script has a handler there
     * @return whether the caller creates the error
     */
    boolean hasRoom(StackOverflowError caught, boolean required) {
        if (caught != overflow) {
            overflow = caught;
            interval = 1;
            skips = 0;
        }
        if (skips > 0 && !required) {
            skips--;
            return false;
        }
        if (JavaStack.hasRoom()) {
            overflow = null;
            return true;
        }
        skips = interval - 1;
        interval = Math.min(interval * 2, MAX_INTERVAL);
        return false;
    }
}
