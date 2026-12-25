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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Represents a lexical scope for tracking local variables.
 */
final class CompilerScope {
    private final Set<String> constLocals = new HashSet<>();
    /** The name of the function whose scope this is, when it is a named function expression, or null. */
    private String functionName;
    /** The number of scope objects around the binding of {@link #functionName}. */
    private int functionNameWithLevel;
    /** Whether this is a function's outermost scope, which holds its parameters. */
    private boolean functionScope;
    /**
     * The let, const and class names declared at the top level of a function body that is this scope; null until the
     * first, as most scopes are blocks.
     */
    private Set<String> lexicalLocals;
    private final Map<Integer, String> localNamesByIndex = new HashMap<>();
    private final Map<String, Integer> locals = new HashMap<>();
    private int nextLocalIndex;
    /** Whether this function scope holds only the parameters, its body's vars being in a scope of their own. */
    private boolean parameterScope;
    private final int scopeDepth;
    private final Set<String> simpleCatchParams = new HashSet<>();
    /**
     * Where the scope's own unwind boundary is among the function's; see {@link UnwindOrder}. It is the scope's entry,
     * or later for a loop scope whose resources are per iteration, inside the loop.
     */
    private int unwindOrdinal;
    private int usingCatchJumpPosition = -1;
    /**
     * Whether an {@code await using} declaration of the scope has been compiled: the scope's exits compiled after it
     * dispose its resources with awaits. An exit compiled before it runs before the declaration can have registered
     * anything, so it disposes without.
     */
    private boolean usingStackAsync;
    private Integer usingStackLocalIndex;
    /**
     * Whether this is the variable environment of a function whose parameter list is not simple: a scope of its own
     * inside the parameters' (ES2024 FunctionDeclarationInstantiation step 28), not a block.
     */
    private boolean varScope;

    /** The number of scope objects around the scope, those of the enclosing functions included. */
    int withLevel;

    CompilerScope(int baseIndex, int scopeDepth, int unwindOrdinal, int withLevel) {
        this.nextLocalIndex = baseIndex;
        this.scopeDepth = scopeDepth;
        this.unwindOrdinal = unwindOrdinal;
        this.withLevel = withLevel;
        this.usingStackAsync = false;
        this.usingStackLocalIndex = null;
    }

    private int allocateLocal(String name) {
        int index = nextLocalIndex++;
        locals.put(name, index);
        localNamesByIndex.put(index, name);
        return index;
    }

    int declareConstLocal(String name) {
        int index = declareLocal(name);
        constLocals.add(name);
        return index;
    }

    int declareLocal(String name) {
        Integer existing = locals.get(name);
        return existing == null ? allocateLocal(name) : existing;
    }

    /**
     * Declare a function parameter. Unlike declareLocal, always allocates a new local slot even for duplicate names
     * (allowed in sloppy mode). The name mapping points to the last occurrence, matching QuickJS semantics where each
     * formal parameter occupies its own slot.
     */
    int declareParameter(String name) {
        return allocateLocal(name);
    }

    void fillLocalVarNames(String[] names) {
        final int localCount = names.length;
        if (localCount > 0) {
            for (var entry : localNamesByIndex.entrySet()) {
                int index = entry.getKey();
                String name = entry.getValue();
                if (index >= 0 && index < localCount) {
                    names[index] = name;
                }
            }
        }
    }

    /** The number of scope objects around the binding of one of the locals. */
    int getBindingWithLevel(String name) {
        return isFunctionNameLocal(name) ? functionNameWithLevel : withLevel;
    }

    Integer getLocal(String name) {
        return locals.get(name);
    }

    int getLocalCount() {
        return nextLocalIndex;
    }

    Map<Integer, String> getLocalNamesByIndex() {
        return localNamesByIndex;
    }

    Map<String, Integer> getLocals() {
        return locals;
    }

    int getScopeDepth() {
        return scopeDepth;
    }

    int getUnwindOrdinal() {
        return unwindOrdinal;
    }

    int getUsingCatchJumpPosition() {
        return usingCatchJumpPosition;
    }

    Integer getUsingStackLocalIndex() {
        return usingStackLocalIndex;
    }

    boolean hasLexicalLocal(String name) {
        return locals.containsKey(name) && !simpleCatchParams.contains(name);
    }

    boolean isConstLocal(String name) {
        return constLocals.contains(name);
    }

    /** Whether a local is a sloppy named function expression's own name, which is bound outside the function. */
    boolean isFunctionNameLocal(String name) {
        return name.equals(functionName);
    }

    boolean isFunctionScope() {
        return functionScope;
    }

    boolean isLexicalLocal(String name) {
        return lexicalLocals != null && lexicalLocals.contains(name);
    }

    boolean isParameterScope() {
        return parameterScope;
    }

    boolean isSimpleCatchParam(String name) {
        return simpleCatchParams.contains(name);
    }

    boolean isUsingStackAsync() {
        return usingStackAsync;
    }

    boolean isVarScope() {
        return varScope;
    }

    void markConstLocal(String name) {
        if (locals.containsKey(name)) {
            constLocals.add(name);
        }
    }

    void markFunctionNameLocal(String name, int withLevel) {
        functionName = name;
        functionNameWithLevel = withLevel;
    }

    void markFunctionScope() {
        functionScope = true;
    }

    void markLexicalLocal(String name) {
        if (lexicalLocals == null) {
            lexicalLocals = new HashSet<>();
        }
        lexicalLocals.add(name);
    }

    void markParameterScope() {
        parameterScope = true;
    }

    void markSimpleCatchParam(String name) {
        simpleCatchParams.add(name);
    }

    void markUsingStackAsync() {
        this.usingStackAsync = true;
    }

    void markVarScope() {
        varScope = true;
    }

    void registerLocalName(int index, String name) {
        if (!localNamesByIndex.containsKey(index)) {
            localNamesByIndex.put(index, name);
        }
    }

    void setLocalCount(int count) {
        this.nextLocalIndex = count;
    }

    void setUnwindOrdinal(int unwindOrdinal) {
        this.unwindOrdinal = unwindOrdinal;
    }

    void setUsingCatchJumpPosition(int position) {
        this.usingCatchJumpPosition = position;
    }

    void setUsingStackLocal(int usingStackLocalIndex, boolean usingStackAsync) {
        this.usingStackLocalIndex = usingStackLocalIndex;
        this.usingStackAsync = usingStackAsync;
    }

    /**
     * Rebind {@code name} to a brand new slot, hiding the slot it named until now.
     * <p>
     * This models one environment shadowing another inside a single compiled scope: code emitted before the call keeps
     * referring to the old slot by index, while everything compiled afterwards resolves the name to the new slot. The
     * old slot is renamed to {@code hiddenName}, which by convention starts with {@code #} so no source identifier and
     * no name-driven lookup (direct {@code eval} overlays, capture resolution) can reach it again.
     *
     * @param name
     *            the binding to rebind
     * @param hiddenName
     *            the name the previous slot keeps for debugging
     * @return the index of the new slot
     */
    int shadowLocalWithFreshSlot(String name, String hiddenName) {
        Integer previousIndex = locals.get(name);
        if (previousIndex != null) {
            localNamesByIndex.put(previousIndex, hiddenName);
        }
        // The shadowing declaration is an ordinary mutable binding, whatever the hidden one was.
        constLocals.remove(name);
        if (name.equals(functionName)) {
            functionName = null;
        }
        int index = nextLocalIndex++;
        locals.put(name, index);
        localNamesByIndex.put(index, name);
        return index;
    }
}
