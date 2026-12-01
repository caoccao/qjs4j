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

package com.caoccao.qjs4j.vm;

import java.util.Arrays;
import java.util.BitSet;

/**
 * The local variables of a function that one of its direct {@code eval} calls can see, the counterpart of the scope
 * index QuickJS gives {@code OP_eval}, or that a function it creates can see when it looks them up by name.
 * <p>
 * A block's bindings keep their slots after the block ends, and two blocks may each declare the same name, so the slot
 * names alone cannot say what the eval code sees: only the nearest binding of each name in the scopes that enclose the
 * call is visible. Each visible binding also has a place relative to the eval's variable environment, which decides
 * what a {@code var} of the eval code does with it (ES2024 EvalDeclarationInstantiation): a binding between the call
 * and the variable environment is lexical, and the var is a SyntaxError; a binding of the variable environment is the
 * var's own; a binding beyond it, a parameter seen from the body of a function whose parameter list is not simple, is
 * shadowed by the var from then on.
 */
public final class DirectEvalScope {
    /** No local at all. */
    public static final DirectEvalScope NONE = new DirectEvalScope(new int[0], null, null, null, false);
    private final BitSet constantLocalIndexes;
    private final boolean inParameterList;
    private final BitSet lexicalLocalIndexes;
    private final int[] localIndexes;
    private final BitSet outerLocalIndexes;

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
     * @param inParameterList
     *            whether the call is in the parameter list of a function whose parameter list is not simple, whose
     *            variable environment its vars are not part of
     */
    public DirectEvalScope(int[] localIndexes, BitSet constantLocalIndexes, BitSet lexicalLocalIndexes,
            BitSet outerLocalIndexes, boolean inParameterList) {
        this.localIndexes = localIndexes;
        this.constantLocalIndexes = constantLocalIndexes;
        this.lexicalLocalIndexes = lexicalLocalIndexes;
        this.outerLocalIndexes = outerLocalIndexes;
        this.inParameterList = inParameterList;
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
     * @return true for a parameter seen from the body of a function whose parameter list is not simple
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
    static DirectEvalScope allLocals(int localCount) {
        int[] localIndexes = new int[localCount];
        Arrays.setAll(localIndexes, index -> index);
        return new DirectEvalScope(localIndexes, null, null, null, false);
    }
}
