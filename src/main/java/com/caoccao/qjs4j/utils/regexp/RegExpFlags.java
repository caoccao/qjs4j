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

/** Internal flag predicates shared by compiled regular expressions and their JavaScript objects. */
public interface RegExpFlags {
    int flags();

    /**
     * Check if hasIndices flag is set.
     */
    default boolean hasIndices() {
        return (flags() & RegExpBytecode.FLAG_INDICES) != 0;
    }

    /**
     * Check if dotAll flag is set.
     */
    default boolean isDotAll() {
        return (flags() & RegExpBytecode.FLAG_DOTALL) != 0;
    }

    /**
     * Check if global flag is set.
     */
    default boolean isGlobal() {
        return (flags() & RegExpBytecode.FLAG_GLOBAL) != 0;
    }

    /**
     * Check if ignoreCase flag is set.
     */
    default boolean isIgnoreCase() {
        return (flags() & RegExpBytecode.FLAG_IGNORECASE) != 0;
    }

    /**
     * Check if multiline flag is set.
     */
    default boolean isMultiline() {
        return (flags() & RegExpBytecode.FLAG_MULTILINE) != 0;
    }

    /**
     * Check if sticky flag is set.
     */
    default boolean isSticky() {
        return (flags() & RegExpBytecode.FLAG_STICKY) != 0;
    }

    /**
     * Check if unicode flag is set.
     */
    default boolean isUnicode() {
        return (flags() & RegExpBytecode.FLAG_UNICODE) != 0;
    }
}
