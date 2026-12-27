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

package com.caoccao.qjs4j.utils.regexp;

import com.caoccao.qjs4j.utils.JavaStack;

/**
 * A pattern as JVM bytecode, which {@link RegExpProgramCompiler} generates once the pattern has done enough work. The
 * JVM runs it in its interpreter at first, and compiles it when it has been called often enough. Until then,
 * {@link RegExpMatcher} takes most of the matches.
 */
abstract class CompiledRegExpProgram {
    /** The work of a match besides the characters that it reads. */
    private static final int MATCH_WORK = 200;
    /** Whether the host has turned out not to support generated classes. */
    private static volatile boolean unsupported;
    /** The work after which HotSpot has probably compiled the code with its first compiler: 256 short matches. */
    private static final int WARM = 256 * MATCH_WORK;
    /** One of so many matches runs here before. */
    private static final int WARMING_SHARE = 4;

    private int calls;
    private int work;

    /** Search for the first match, with the result and the budgets of {@link RegExpMatcher#find}. */
    abstract int[] find(String input, int start, long backtrackLimit, Runnable interruptProbe);

    /**
     * Whether the next match should run here. HotSpot counts both the calls and the jumps back.
     *
     * @param length
     *            the characters that the match can read
     */
    final boolean isReady(int length) {
        if (work >= WARM) {
            return true;
        }
        if (calls++ % WARMING_SHARE != 0) {
            return false;
        }
        work += MATCH_WORK + Math.min(length, WARM);
        return true;
    }

    /**
     * Match the pattern at one position, or the body of a lookaround. Only a program that keeps its state in a matcher
     * has such code.
     *
     * @param entry
     *            the number of the place to start at. The program starts at zero.
     * @param base
     *            the height of the stack below which choices belong to the caller
     */
    boolean match(RegExpMatcher matcher, String input, int entry, int position, int base) {
        throw new AssertionError(entry);
    }

    /**
     * Generate the code of a program. It is no error if a host cannot define classes. The matcher does the same without
     * the code.
     *
     * @param immediately
     *            whether all matches should run in the code from the start
     * @return null when the matcher has to do without generated code
     * @throws StackOverflowError
     *             if there is not enough room on the stack now
     * @throws OutOfMemoryError
     *             if there is not enough memory now
     */
    static CompiledRegExpProgram of(RegExpProgram program, boolean immediately) {
        if (unsupported) {
            return null;
        }
        CompiledRegExpProgram compiled;
        try {
            JavaStack.reserve();
            compiled = RegExpProgramCompiler.compile(program);
        } catch (StackOverflowError | OutOfMemoryError e) {
            throw e;
        } catch (IllegalAccessException | Error e) {
            // Tests have to notice a mistake in the compiler and code that the JVM rejects.
            assert !(e instanceof AssertionError || e instanceof ClassFormatError || e instanceof VerifyError) : e;
            unsupported = true;
            return null;
        }
        if (compiled != null && immediately) {
            compiled.work = WARM;
        }
        return compiled;
    }
}
