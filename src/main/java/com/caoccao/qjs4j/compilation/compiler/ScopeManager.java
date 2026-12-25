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

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;

import java.util.*;

/**
 * Manages lexical scopes during compilation. Tracks scope depth, local variables, and provides scope traversal
 * operations.
 */
final class ScopeManager implements CaptureResolver.BindingLookup, Iterable<CompilerScope> {
    /** The depth of the innermost scope whose names the code being compiled does not see; 0 when it sees all. */
    private int hiddenDepth;
    private int maxLocalCount;
    private int scopeDepth;
    private final Deque<CompilerScope> scopes;
    private final UnwindOrder unwindOrder;
    /** The number of scope objects visible here, those of the enclosing functions included. */
    int withLevel;

    ScopeManager(UnwindOrder unwindOrder) {
        this.unwindOrder = unwindOrder;
        this.scopes = new ArrayDeque<>();
        this.scopeDepth = 0;
        this.maxLocalCount = 0;
    }

    @Override
    public void collectBindingLevels(Map<String, Integer> levels) {
        for (CompilerScope scope : scopes) {
            if (scope.withLevel > 0 && scope.getScopeDepth() > hiddenDepth) {
                for (String name : scope.getLocals().keySet()) {
                    levels.putIfAbsent(name, scope.withLevel);
                }
            }
        }
    }

    CompilerScope currentScope() {
        if (scopes.isEmpty()) {
            throw new JSCompilerException("No scope available");
        }
        return scopes.peek();
    }

    void enterScope() {
        scopeDepth++;
        int baseIndex = scopes.isEmpty() ? 0 : currentScope().getLocalCount();
        scopes.push(new CompilerScope(baseIndex, scopeDepth, unwindOrder.take(), withLevel));
    }

    void exitScope() {
        CompilerScope exitingScope = scopes.pop();

        // Track the maximum local count reached
        int localCount = exitingScope.getLocalCount();
        if (localCount > maxLocalCount) {
            maxLocalCount = localCount;
        }

        // Update parent scope's nextLocalIndex to reflect locals allocated in child scope
        if (!scopes.isEmpty()) {
            CompilerScope parentScope = currentScope();
            if (localCount > parentScope.getLocalCount()) {
                parentScope.setLocalCount(localCount);
            }
            for (var entry : exitingScope.getLocalNamesByIndex().entrySet()) {
                String localName = entry.getValue();
                if (localName != null) {
                    parentScope.registerLocalName(entry.getKey(), localName);
                }
            }
        }
        scopeDepth--;
    }

    @Override
    public CaptureResolver.CaptureSource findBinding(String name) {
        for (CompilerScope scope : scopes) {
            Integer index = getVisibleLocal(scope, name);
            if (index != null) {
                boolean functionName = scope.isFunctionNameLocal(name);
                return new CaptureResolver.CaptureSource(CaptureResolver.CaptureSourceType.LOCAL, index,
                        scope.isConstLocal(name), functionName, functionName
                                && scope.getLocal(JSBytecodeFunction.FUNCTION_NAME_VAR_LOCAL_PREFIX + name) != null);
            }
        }
        return null;
    }

    @Override
    public int findBindingWithLevel(String name) {
        for (CompilerScope scope : scopes) {
            if (getVisibleLocal(scope, name) != null) {
                return scope.withLevel;
            }
        }
        return -1;
    }

    Integer findLocalInScopes(String name) {
        for (CompilerScope scope : scopes) {
            Integer index = getVisibleLocal(scope, name);
            if (index != null) {
                return index;
            }
        }
        return null;
    }

    String[] getLocalVarNames() {
        String[] localVarNames;
        int localCount = currentScope().getLocalCount();
        if (localCount > 0) {
            localVarNames = new String[localCount];
            scopes.forEach(scope -> scope.fillLocalVarNames(localVarNames));
        } else {
            localVarNames = null;
        }
        return localVarNames;
    }

    int getMaxLocalCount() {
        return maxLocalCount;
    }

    int getScopeDepth() {
        return scopeDepth;
    }

    /** The local that a name in the code being compiled finds in a scope. Hidden locals are never in the way. */
    private Integer getVisibleLocal(CompilerScope scope, String name) {
        return scope.getScopeDepth() > hiddenDepth || name.startsWith("#") ? scope.getLocal(name) : null;
    }

    boolean hasEnclosingBlockScopeLocal(String name) {
        // Per B.3.5, simple catch parameters do not block Annex B hoisting.
        // Only lexical bindings (let/const/block-scoped functions) are blockers.
        // Ignore current (innermost) and function-body (outermost) scopes, and the variable scope of a function whose
        // parameter list is not simple, which is no block either.
        return scopes.stream().skip(1).limit(Math.max(0L, scopes.size() - 2L))
                .anyMatch(scope -> !scope.isVarScope() && scope.hasLexicalLocal(name));
    }

    /**
     * Hide the names of the open scopes from the code that is compiled next: a field's initializer is part of a
     * constructor's instructions, and does not see the constructor's parameters and variables.
     *
     * @return what {@link #showScopes(int)} needs to end this
     */
    int hideOpenScopes() {
        int previousDepth = hiddenDepth;
        hiddenDepth = scopeDepth;
        return previousDepth;
    }

    boolean isEmpty() {
        return scopes.isEmpty();
    }

    boolean isLocalBindingFunctionName(String name) {
        return scopes.stream().filter(scope -> scope.getLocal(name) != null)
                .map(scope -> scope.isFunctionNameLocal(name)).findFirst().orElse(false);
    }

    @Override
    public Iterator<CompilerScope> iterator() {
        return scopes.iterator();
    }

    /**
     * The scopes open now that the code being compiled sees, innermost first.
     *
     * @return a copy of the scope chain
     */
    List<CompilerScope> openScopes() {
        List<CompilerScope> openScopes = new ArrayList<>(scopes);
        openScopes.removeIf(scope -> scope.getScopeDepth() <= hiddenDepth);
        return openScopes;
    }

    void showScopes(int previousDepth) {
        hiddenDepth = previousDepth;
    }

    void updateMaxLocalCount(int localCount) {
        if (localCount > maxLocalCount) {
            maxLocalCount = localCount;
        }
    }

    /**
     * The binding a var of eval code named like a simple catch parameter is (Annex B.3.4): the next binding of the name
     * outwards, in or beyond the variable environment, past other simple catch parameters.
     *
     * @return the depth of its scope, -1 when there is none, so the var is a new binding of the variable environment,
     *         or -2 when a lexical binding of the name stands in the way, which makes the var a SyntaxError
     */
    private static int findCatchParameterVarDepth(List<CompilerScope> openScopes, int catchDepth, int varDepth,
            String name) {
        for (int depth = catchDepth + 1; depth < openScopes.size(); depth++) {
            CompilerScope scope = openScopes.get(depth);
            if (scope.getLocal(name) != null) {
                if (varDepth >= 0 && depth >= varDepth) {
                    return depth == varDepth && scope.isLexicalLocal(name) ? -2 : depth;
                }
                if (!scope.isSimpleCatchParam(name)) {
                    return -2;
                }
            }
        }
        return -1;
    }

    /** Whether one of the first {@code count} scopes, the innermost ones, declares the name. */
    private static boolean isDeclaredInAny(List<CompilerScope> scopes, int count, String name) {
        for (int i = 0; i < count; i++) {
            if (scopes.get(i).getLocal(name) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * The bindings a direct eval call sees: the nearest binding of each name in the scopes open at the call. The scopes
     * are read once they are complete, so a declaration compiled after the call in one of them counts too, as it does
     * in QuickJS, whose eval sees every variable of the scopes enclosing the call.
     * <p>
     * The eval's variable environment is a function's: its body's variable scope when its parameter list is not simple,
     * or else its outermost scope, unless the call is in that function's parameter list. Code that is no function's, a
     * script or eval code, has its variable environment outside its frame.
     *
     * @param openScopes
     *            the scopes open at the call, innermost first
     * @param surroundings
     *            what the eval code has to know of the code around the call, without the levels of these scopes'
     *            bindings
     * @return the slots of those bindings, which of them are constant, and where each is relative to the variable
     *         environment, with the surroundings
     */
    static DirectEvalScope resolveDirectEvalScope(List<CompilerScope> openScopes, EvalSurroundings surroundings) {
        if (openScopes.isEmpty()) {
            return new DirectEvalScope(new int[0], null, null, null, null, false, surroundings);
        }
        int localCount = 0;
        int varDepth = -1;
        for (int depth = 0; depth < openScopes.size(); depth++) {
            CompilerScope scope = openScopes.get(depth);
            localCount += scope.getLocals().size();
            if (varDepth < 0 && (scope.isVarScope() || scope.isFunctionScope() && !scope.isParameterScope())) {
                varDepth = depth;
            }
        }
        int[] localIndexes = new int[localCount];
        int visibleCount = 0;
        BitSet constantLocalIndexes = null;
        BitSet lexicalLocalIndexes = null;
        BitSet outerLocalIndexes = null;
        Map<Integer, Integer> catchParameterVarLocalIndexes = null;
        Map<String, Integer> bindingLevels = null;
        for (int depth = 0; depth < openScopes.size(); depth++) {
            CompilerScope scope = openScopes.get(depth);
            for (var local : scope.getLocals().entrySet()) {
                String name = local.getKey();
                if (isDeclaredInAny(openScopes, depth, name)) {
                    continue;
                }
                int localIndex = local.getValue();
                localIndexes[visibleCount++] = localIndex;
                if (scope.withLevel > 0 && surroundings != EvalSurroundings.NONE) {
                    if (bindingLevels == null) {
                        bindingLevels = new HashMap<>(surroundings.bindingLevels());
                    }
                    bindingLevels.put(name, scope.withLevel);
                }
                if (scope.isConstLocal(name)) {
                    if (constantLocalIndexes == null) {
                        constantLocalIndexes = new BitSet();
                    }
                    constantLocalIndexes.set(localIndex);
                }
                // A named function expression's own name is in an environment of its own around the function's
                // (ES2024 15.2.5), beyond the variable environment of a call in the parameter list too.
                boolean functionName = scope.isFunctionNameLocal(name);
                boolean catchParameter = false;
                if ((varDepth < 0 || depth < varDepth) && scope.isSimpleCatchParam(name)) {
                    int varBindingDepth = findCatchParameterVarDepth(openScopes, depth, varDepth, name);
                    if (varBindingDepth >= -1) {
                        int varLocalIndex = -1;
                        if (varBindingDepth >= 0) {
                            CompilerScope varBindingScope = openScopes.get(varBindingDepth);
                            varLocalIndex = varBindingScope.getLocal(name);
                            if (varBindingDepth > varDepth) {
                                // Hidden from the eval code, but beyond the variable environment all the same.
                                if (outerLocalIndexes == null) {
                                    outerLocalIndexes = new BitSet();
                                }
                                outerLocalIndexes.set(varLocalIndex);
                            }
                        }
                        if (catchParameterVarLocalIndexes == null) {
                            catchParameterVarLocalIndexes = new HashMap<>();
                        }
                        catchParameterVarLocalIndexes.put(localIndex, varLocalIndex);
                        catchParameter = true;
                    }
                }
                if (varDepth < 0 || depth < varDepth
                        ? !catchParameter && !functionName
                        : depth == varDepth && scope.isLexicalLocal(name)) {
                    if (lexicalLocalIndexes == null) {
                        lexicalLocalIndexes = new BitSet();
                    }
                    lexicalLocalIndexes.set(localIndex);
                } else if (varDepth >= 0 && depth > varDepth || functionName) {
                    if (outerLocalIndexes == null) {
                        outerLocalIndexes = new BitSet();
                    }
                    outerLocalIndexes.set(localIndex);
                }
            }
        }
        Arrays.sort(localIndexes, 0, visibleCount);
        CompilerScope outermost = openScopes.get(openScopes.size() - 1);
        return new DirectEvalScope(
                visibleCount == localCount ? localIndexes : Arrays.copyOf(localIndexes, visibleCount),
                constantLocalIndexes, lexicalLocalIndexes, outerLocalIndexes, catchParameterVarLocalIndexes,
                varDepth < 0 && outermost.isParameterScope(),
                bindingLevels == null ? surroundings : surroundings.withBindingLevels(bindingLevels));
    }
}
