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

package com.caoccao.qjs4j.core.regexp;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.utils.regexp.RegExpBytecode;
import com.caoccao.qjs4j.utils.regexp.RegExpCompiler;
import com.caoccao.qjs4j.utils.regexp.RegExpEngine;

import java.util.Arrays;

/**
 * The patterns a realm has compiled lately. A regular expression literal makes a new object each time it is evaluated,
 * so without a cache a function with a literal in it would compile the pattern on every call. V8 has one for the same
 * reason: {@code CompilationCacheRegExp} in {@code src/codegen/compilation-cache.h}.
 * <p>
 * No object can change what it shares with others here. Setting {@code lastIndex} or calling {@code compile} affects
 * only the object itself. Each pattern has one slot, and the last pattern to use a slot stays in it.
 */
public final class RegExpCompilationCache {
    /** The longest source and the longest bytecode to keep. The largest classes of Unicode characters fit. */
    private static final int MAX_LENGTH = 16 * 1024;
    /** A power of two. */
    private static final int SLOTS = 64;
    private final JSContext context;
    private final Entry[] entries = new Entry[SLOTS];

    public RegExpCompilationCache(JSContext context) {
        this.context = context;
    }

    /**
     * Compile a pattern, or find it compiled.
     *
     * @param pattern
     *            the pattern source
     * @param flags
     *            the flags in any order
     * @return the compiled pattern
     * @throws RegExpCompiler.RegExpSyntaxException
     *             if the pattern is invalid
     */
    public Entry compile(String pattern, String flags) {
        int hash = pattern.hashCode() * 31 + flags.hashCode();
        int slot = (hash ^ hash >>> 16) & SLOTS - 1;
        long backtrackLimit = context.getRuntime().getOptions().getRegExpBacktrackLimit();
        Entry entry = entries[slot];
        if (entry != null && entry.pattern.equals(pattern) && entry.sourceFlags.equals(flags)
                && entry.backtrackLimit == backtrackLimit) {
            return entry;
        }
        RegExpBytecode bytecode = new RegExpCompiler(context.getUnicodePropertyResolver()).compile(pattern, flags);
        entry = new Entry(pattern, flags, backtrackLimit, bytecode,
                new RegExpEngine(bytecode, backtrackLimit, context.getVirtualMachine().loopCompilationThreshold),
                bytecode.flagsToString());
        if (pattern.length() <= MAX_LENGTH && bytecode.instructions().length <= MAX_LENGTH) {
            entries[slot] = entry;
        }
        return entry;
    }

    /** Drop every pattern. Called from {@link JSContext#close()}. */
    public void release() {
        Arrays.fill(entries, null);
    }

    /**
     * A compiled pattern.
     *
     * @param pattern
     *            the pattern source
     * @param sourceFlags
     *            the flags as they were given
     * @param backtrackLimit
     *            the limit the engine was made with
     * @param bytecode
     *            the bytecode
     * @param engine
     *            the engine that runs it
     * @param flags
     *            the flags in the order of {@code RegExp.prototype.flags}
     */
    public record Entry(String pattern, String sourceFlags, long backtrackLimit, RegExpBytecode bytecode,
            RegExpEngine engine, String flags) {
    }
}
