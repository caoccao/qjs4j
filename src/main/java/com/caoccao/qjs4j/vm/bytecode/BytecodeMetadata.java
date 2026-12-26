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

package com.caoccao.qjs4j.vm.bytecode;

import java.util.Map;

/**
 * The local slot layout and compiler tables keyed by instruction position. Replacing constants leaves all positions and
 * their associated source locations, callee names and lexical scopes intact.
 */
public final class BytecodeMetadata {
    private static final int[] EMPTY_SOURCE_POSITIONS = new int[0];
    private DirectEvalScope allLocalsScope;
    private final Map<Integer, String> callDescriptions;
    private final Map<Integer, DirectEvalScope> directEvalScopes;
    private final int localCount;
    private final String[] localVarNames;
    private final int[] sourcePositions;

    BytecodeMetadata(int localCount, String[] localVarNames) {
        this(localCount, localVarNames, EMPTY_SOURCE_POSITIONS, null, null);
    }

    public BytecodeMetadata(int localCount, String[] localVarNames, int[] sourcePositions,
            Map<Integer, String> callDescriptions, Map<Integer, DirectEvalScope> directEvalScopes) {
        this.localCount = localCount;
        this.localVarNames = localVarNames;
        this.sourcePositions = sourcePositions;
        this.callDescriptions = callDescriptions == null ? Map.of() : Map.copyOf(callDescriptions);
        this.directEvalScopes = directEvalScopes == null ? Map.of() : Map.copyOf(directEvalScopes);
    }

    /**
     * How the call instruction at a program counter names its callee, as V8 does in {@code x is not a function}.
     *
     * @param pc
     *            the program counter of a call instruction
     * @return the name, or null when the callee is to be described by its value
     */
    public String getCallDescription(int pc) {
        return callDescriptions.get(pc);
    }

    /**
     * What a direct eval can see of this function's locals from a program counter.
     *
     * @param pc
     *            the program counter of an {@code EVAL} or {@code APPLY_EVAL} instruction
     * @return the scope recorded there; for any other instruction, every local, none of them constant
     */
    public DirectEvalScope getDirectEvalScope(int pc) {
        DirectEvalScope scope = directEvalScopes.get(pc);
        if (scope == null) {
            if (allLocalsScope == null) {
                allLocalsScope = DirectEvalScope.allLocals(localCount);
            }
            scope = allLocalsScope;
        }
        return scope;
    }

    int getLocalCount() {
        return localCount;
    }

    String[] getLocalVarNames() {
        return localVarNames;
    }

    /**
     * The source position of the instruction at a program counter: QuickJS's {@code find_line_num}.
     *
     * @param pc
     *            the program counter
     * @return {line, column}, both 1-based, or null when the function recorded no position at or before it
     */
    public int[] getSourcePosition(int pc) {
        int low = 0;
        int high = sourcePositions.length / 3 - 1;
        int found = -1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (sourcePositions[middle * 3] <= pc) {
                found = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        if (found < 0) {
            return null;
        }
        return new int[]{sourcePositions[found * 3 + 1], sourcePositions[found * 3 + 2]};
    }

    /**
     * The (pc, line, column) triples behind {@link #getSourcePosition(int)}.
     *
     * @return the table, in ascending pc order
     */
    public int[] getSourcePositions() {
        return sourcePositions;
    }

    public boolean hasDirectEvalScopes() {
        return !directEvalScopes.isEmpty();
    }
}
