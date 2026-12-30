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

package com.caoccao.qjs4j.core.function;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * The generator behind the {@code Math.random} of a realm: xorshift128+, as in V8. A realm runs on one thread at a
 * time, so the generator needs no synchronization.
 * <p>
 * A caller that runs ahead of the script can {@linkplain #restore put the generator back} when the call does not happen
 * after all. It has to do so, because the script draws a number again then. If the first number has decided that the
 * call does not happen, a new one would change how often each outcome occurs.
 */
public final class RandomNumbers implements DoubleSupplier {
    private static final int UNUSED_BITS = Long.SIZE - 53;
    private long first;
    private long second;

    public RandomNumbers() {
        this(ThreadLocalRandom.current().nextLong(), ThreadLocalRandom.current().nextLong());
    }

    /** Continue where a generator with this state was. */
    public RandomNumbers(long first, long second) {
        restore(first, second);
        if (first == 0 && second == 0) {
            // The generator would never leave this state.
            this.second = 1;
        }
    }

    /** The next number from zero to less than one. */
    @Override
    public double getAsDouble() {
        long next = first;
        long last = second;
        first = last;
        next ^= next << 23;
        next ^= next >>> 17;
        next ^= last;
        next ^= last >>> 26;
        second = next;
        return (next + last >>> UNUSED_BITS) * 0x1p-53;
    }

    /** The first half of the state. */
    public long getFirst() {
        return first;
    }

    /** The second half of the state. */
    public long getSecond() {
        return second;
    }

    /** Go back to an earlier state. */
    public void restore(long first, long second) {
        this.first = first;
        this.second = second;
    }
}
