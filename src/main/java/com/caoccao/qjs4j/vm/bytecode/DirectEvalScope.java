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

import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;

/**
 * The local variables of a function that one of its direct {@code eval} calls can see, the counterpart of the scope
 * index QuickJS gives {@code OP_eval}, or that a function it creates can see when it looks them up by name.
 * <p>
 * A block's bindings keep their slots after the block ends, and two blocks may each declare the same name, so the slot
 * names alone cannot say what the eval code sees: only the nearest binding of each name in the scopes that enclose the
 * call is visible. Each visible binding also has a place relative to the eval's variable environment, which decides
 * what a {@code var} of the eval code does with it (ES2024 EvalDeclarationInstantiation): a binding between the call
 * and the variable environment is lexical, and the var is a SyntaxError; a binding of the variable environment is the
 * var's own; a binding beyond it, a parameter seen from the body of a function whose parameter list is not simple or a
 * named function expression's own name, is shadowed by the var from then on.
 */
public final class DirectEvalScope {
    /** No local at all. */
    public static final DirectEvalScope NONE = new DirectEvalScope(new int[0], null, null, null, null, false,
            EvalSurroundings.NONE);
    /**
     * For each visible simple catch parameter, the slot of the binding of its name in the variable environment, or -1
     * when it has none there; null when no catch parameter is visible.
     */
    private final Map<Integer, Integer> catchParameterVarLocalIndexes;
    private final BitSet constantLocalIndexes;
    private final boolean inParameterList;
    private final BitSet lexicalLocalIndexes;
    private final int[] localIndexes;
    private final BitSet outerLocalIndexes;
    private final EvalSurroundings surroundings;

    /**
     * @param localIndexes
     *            the slot of each visible binding, in ascending order
     * @param constantLocalIndexes
     *            the slots among them that hold {@code const} or {@code using} bindings, or null when none does
     * @param lexicalLocalIndexes
     *            the slots among them between the call and its variable environment, other than a simple catch
     *            parameter's (Annex B.3.4), or null when none is
     * @param outerLocalIndexes
     *            the slots among them beyond the variable environment, or null when none is
     * @param catchParameterVarLocalIndexes
     *            for each slot among them of a simple catch parameter, which a var of the eval code does not take over
     *            (Annex B.3.4), the slot of the binding the var is, in or beyond the variable environment, or -1 when
     *            the var is a new binding there; null when none is a catch parameter
     * @param inParameterList
     *            whether the call is in the parameter list of a function whose parameter list is not simple, whose
     *            variable environment its vars are not part of
     * @param surroundings
     *            what the eval code has to know of the code around the call when it is compiled
     */
    public DirectEvalScope(int[] localIndexes, BitSet constantLocalIndexes, BitSet lexicalLocalIndexes,
            BitSet outerLocalIndexes, Map<Integer, Integer> catchParameterVarLocalIndexes, boolean inParameterList,
            EvalSurroundings surroundings) {
        this.catchParameterVarLocalIndexes = catchParameterVarLocalIndexes;
        this.localIndexes = localIndexes;
        this.constantLocalIndexes = constantLocalIndexes;
        this.lexicalLocalIndexes = lexicalLocalIndexes;
        this.outerLocalIndexes = outerLocalIndexes;
        this.inParameterList = inParameterList;
        this.surroundings = surroundings;
    }

    /**
     * The binding a var of the eval code is when a simple catch parameter around the call has its name: the catch
     * parameter keeps its value, and the var is a binding of the variable environment (Annex B.3.4).
     *
     * @param localIndex
     *            the slot of a visible simple catch parameter
     * @return the slot of the var's binding, or -1 when it is a new binding of the variable environment
     */
    public int getCatchParameterVarLocalIndex(int localIndex) {
        return catchParameterVarLocalIndexes.get(localIndex);
    }

    /**
     * The slots of the visible bindings.
     *
     * @return the slots, in ascending order
     */
    public int[] getLocalIndexes() {
        return localIndexes;
    }

    /**
     * What the eval code has to know of the code around the call when it is compiled.
     *
     * @return the surroundings
     */
    public EvalSurroundings getSurroundings() {
        return surroundings;
    }

    /**
     * Whether a visible binding is a simple catch parameter, which a var of the eval code does not take over.
     *
     * @param localIndex
     *            the slot of the binding
     * @return true for a simple catch parameter
     */
    public boolean isCatchParameter(int localIndex) {
        return catchParameterVarLocalIndexes != null && catchParameterVarLocalIndexes.containsKey(localIndex);
    }

    /**
     * Whether a visible binding is immutable.
     *
     * @param localIndex
     *            the slot of the binding
     * @return true for a {@code const} or {@code using} binding
     */
    public boolean isConstant(int localIndex) {
        return constantLocalIndexes != null && constantLocalIndexes.get(localIndex);
    }

    /**
     * Whether the call is in the parameter list of a function whose parameter list is not simple.
     *
     * @return true when the eval's vars are not part of the body's variable environment
     */
    public boolean isInParameterList() {
        return inParameterList;
    }

    /**
     * Whether a visible binding stands between the call and its variable environment, so that a var of the same name in
     * the eval code is a SyntaxError.
     *
     * @param localIndex
     *            the slot of the binding
     * @return true for a lexical binding
     */
    public boolean isLexical(int localIndex) {
        return lexicalLocalIndexes != null && lexicalLocalIndexes.get(localIndex);
    }

    /**
     * Whether a visible binding is beyond the variable environment, so that a var of the same name in the eval code is
     * a new binding that shadows it.
     *
     * @param localIndex
     *            the slot of the binding
     * @return true for a parameter seen from the body of a function whose parameter list is not simple, and for a named
     *         function expression's own name
     */
    public boolean isOuter(int localIndex) {
        return outerLocalIndexes != null && outerLocalIndexes.get(localIndex);
    }

    /**
     * The scope of code compiled without a record of its eval calls: every local is visible, none is constant, and each
     * is a binding of the variable environment.
     *
     * @param localCount
     *            the number of local slots
     * @return the scope
     */
    public static DirectEvalScope allLocals(int localCount) {
        int[] localIndexes = new int[localCount];
        Arrays.setAll(localIndexes, index -> index);
        return new DirectEvalScope(localIndexes, null, null, null, null, false, EvalSurroundings.NONE);
    }
}
