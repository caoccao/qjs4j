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

package com.caoccao.qjs4j.utils;

/**
 * The Java stack of the running thread. Its size is up to the host, and the JVM does not tell how much of it is left.
 * <p>
 * Code that the JVM may run for the first time needs some room on it: the JVM never tries again to initialize a class
 * or to link a string concatenation for which the stack has not been large enough, and no code can use them then.
 */
public final class JavaStack {
    /**
     * How many levels of recursion make enough room for code that may run for the first time: at least 36 KB, and up to
     * 100 KB before the JVM has compiled {@link #occupy}.
     */
    public static final int LEVELS = 512;
    private int reached;

    /**
     * Find out how much room there is. Where it is not enough, that costs a {@link StackOverflowError}, and most of the
     * time goes into the JVM raising it, however small the room is.
     *
     * @return the levels of recursion there is room for; no more than {@link #LEVELS}, which is enough
     */
    public int measure() {
        try {
            occupy(LEVELS, 1, 2, 3, 4);
            return LEVELS;
        } catch (StackOverflowError e) {
            return reached;
        }
    }

    /** The arguments are used after the call as well, so that a compiled frame has to keep them. */
    private long occupy(int levels, long first, long second, long third, long fourth) {
        reached = LEVELS - levels;
        return levels == 0
                ? first
                : occupy(levels - 1, second, third, fourth, first + levels) + first * 3 + second * 5 + third * 7
                        + fourth;
    }

    /** Fail with a {@link StackOverflowError} unless there is room for code that may run for the first time. */
    public static void reserve() {
        new JavaStack().occupy(LEVELS, 1, 2, 3, 4);
    }
}
