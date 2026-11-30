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

import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.DirectEvalScope;

import java.util.*;

/**
 * Manages lexical scopes during compilation. Tracks scope depth, local variables, and provides scope traversal
 * operations.
 */
final class ScopeManager implements Iterable<CompilerScope> {
    private int maxLocalCount;
    private int scopeDepth;
    private final Deque<CompilerScope> scopes;
    private final UnwindOrder unwindOrder;

    ScopeManager(UnwindOrder unwindOrder) {
        this.unwindOrder = unwindOrder;
        this.scopes = new ArrayDeque<>();
        this.scopeDepth = 0;
        this.maxLocalCount = 0;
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
        scopes.push(new CompilerScope(baseIndex, scopeDepth, unwindOrder.take()));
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

    CaptureResolver.CaptureSource findBindingInScopes(String name) {
        for (CompilerScope scope : scopes) {
            Integer index = scope.getLocal(name);
            if (index != null) {
                return new CaptureResolver.CaptureSource(CaptureResolver.CaptureSourceType.LOCAL, index,
                        scope.isConstLocal(name), scope.isFunctionNameLocal(name));
            }
        }
        return null;
    }

    Integer findLocalInScopes(String name) {
        for (CompilerScope scope : scopes) {
            Integer index = scope.getLocal(name);
            if (index != null) {
                return index;
            }
        }
        return null;
    }

    String findLocalNameByIndex(int index) {
        return scopes.stream().map(scope -> scope.getLocalNamesByIndex().get(index)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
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

    boolean hasEnclosingBlockScopeLocal(String name) {
        // Per B.3.5, simple catch parameters do not block Annex B hoisting.
        // Only lexical bindings (let/const/block-scoped functions) are blockers.
        // Ignore current (innermost) and function-body (outermost) scopes, and the variable scope of a function whose
        // parameter list is not simple, which is no block either.
        return scopes.stream().skip(1).limit(Math.max(0L, scopes.size() - 2L))
                .anyMatch(scope -> !scope.isVarScope() && scope.hasLexicalLocal(name));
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
     * The scopes open now, innermost first.
     *
     * @return a copy of the scope chain
     */
    List<CompilerScope> openScopes() {
        return new ArrayList<>(scopes);
    }

    void updateMaxLocalCount(int localCount) {
        if (localCount > maxLocalCount) {
            maxLocalCount = localCount;
        }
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
     * @return the slots of those bindings, which of them are constant, and where each is relative to the variable
     *         environment
     */
    static DirectEvalScope resolveDirectEvalScope(List<CompilerScope> openScopes) {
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
        for (int depth = 0; depth < openScopes.size(); depth++) {
            CompilerScope scope = openScopes.get(depth);
            for (var local : scope.getLocals().entrySet()) {
                String name = local.getKey();
                if (isDeclaredInAny(openScopes, depth, name)) {
                    continue;
                }
                int localIndex = local.getValue();
                localIndexes[visibleCount++] = localIndex;
                if (scope.isConstLocal(name)) {
                    if (constantLocalIndexes == null) {
                        constantLocalIndexes = new BitSet();
                    }
                    constantLocalIndexes.set(localIndex);
                }
                if (varDepth < 0 || depth < varDepth
                        ? !scope.isSimpleCatchParam(name)
                        : depth == varDepth && scope.isLexicalLocal(name)) {
                    if (lexicalLocalIndexes == null) {
                        lexicalLocalIndexes = new BitSet();
                    }
                    lexicalLocalIndexes.set(localIndex);
                } else if (varDepth >= 0 && depth > varDepth) {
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
                constantLocalIndexes, lexicalLocalIndexes, outerLocalIndexes,
                varDepth < 0 && outermost.isParameterScope());
    }
}
