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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.JSContext;

import java.util.HashMap;
import java.util.Map;

/**
 * The code a realm has compiled from strings, so that evaluating the same source again neither parses nor compiles it:
 * V8's compilation cache for scripts and evals. Scripts, direct and indirect evals and the {@code Function}
 * constructors use it. Modules do not, as each is evaluated once.
 * <p>
 * As in V8, compiling a source for the first time only records its hash, and the code is kept when the source comes
 * back. Most sources are evaluated once, and nothing of them stays.
 * <p>
 * The code is in two generations. A source that is used moves to the recent one. When that is full it becomes the
 * previous one, and what was not used since then is dropped.
 */
public final class CompilationCache {
    /** The longest source to keep, and the most characters in a generation. */
    static final int MAX_SOURCE_LENGTH = 64 * 1024;
    /** The most sources in a generation. */
    static final int MAX_SOURCES = 64;
    /** How many sources whose hashes select the same place are remembered at once. */
    private static final int SEEN_WAYS = 4;
    private Map<Compiler.CacheKey, CompiledCode> previous = new HashMap<>();
    private Map<Compiler.CacheKey, CompiledCode> recent = new HashMap<>();
    private int recentLength;
    /** The hashes of sources compiled lately, {@link #SEEN_WAYS} for each place. The length is a power of two. */
    private final int[] seen = new int[SEEN_WAYS * MAX_SOURCES];
    private int seenCount;

    /**
     * Record that a source was compiled. Its code is kept when this is not the first time.
     *
     * @param key
     *            what the code depends on, or null for code that cannot be used again
     * @param code
     *            the code
     */
    public void add(Compiler.CacheKey key, CompiledCode code) {
        if (isCacheable(key) && wasSeen(key.hashCode()) && code.share()) {
            put(key, code);
        }
    }

    /**
     * Find the code of a source.
     *
     * @param key
     *            what the code depends on, or null for code that cannot be used again
     * @return the code, or null when the source has to be compiled
     */
    public CompiledCode find(Compiler.CacheKey key) {
        if (!isCacheable(key)) {
            return null;
        }
        CompiledCode code = recent.get(key);
        if (code == null) {
            code = previous.remove(key);
            if (code != null) {
                put(key, code);
            }
        }
        return code;
    }

    private void put(Compiler.CacheKey key, CompiledCode code) {
        int length = key.source().length();
        if (recent.size() == MAX_SOURCES || recentLength + length > MAX_SOURCE_LENGTH) {
            previous = recent;
            recent = new HashMap<>();
            recentLength = 0;
        }
        recentLength += length;
        recent.put(key, code);
    }

    /** Drop everything. Called from {@link JSContext#close()}. */
    public void release() {
        previous = new HashMap<>();
        recent = new HashMap<>();
        recentLength = 0;
    }

    /**
     * Whether a hash was recorded lately; it is from now on. Another source can have the same hash, and its code is
     * then kept the first time, which is only early.
     */
    private boolean wasSeen(int hash) {
        int place = (hash ^ hash >>> 16) & seen.length - SEEN_WAYS;
        for (int i = place; i < place + SEEN_WAYS; i++) {
            if (seen[i] == hash) {
                return true;
            }
        }
        seen[place + (seenCount++ & SEEN_WAYS - 1)] = hash;
        return false;
    }

    private static boolean isCacheable(Compiler.CacheKey key) {
        return key != null && key.source().length() <= MAX_SOURCE_LENGTH;
    }
}
