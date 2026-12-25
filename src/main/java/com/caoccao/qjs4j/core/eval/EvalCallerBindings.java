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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;

import java.util.*;

/**
 * The locals and captures of a frame that a direct eval sees: those of its caller, or of the frames from there to the
 * one its variables are in. The objects of with statements are not among them: the eval code resolves names on them
 * itself.
 */
final class EvalCallerBindings {
    /** The length up to which a source is searched for the names to bind. */
    private static final int MAX_SEARCHED_LENGTH = 1000;
    private final StackFrame callerFrame;
    private final JSBytecodeFunction callerFunction;
    /** The caller's locals in scope at the eval call: a block's bindings outlive it in their slots. */
    private final DirectEvalScope directEvalScope;
    /** Every local of the caller in scope at the call, by name. */
    private final Map<String, Integer> visibleNameToIndex = new HashMap<>();

    /**
     * @param frame
     *            the frame of the code that calls eval
     */
    EvalCallerBindings(StackFrame frame) {
        callerFrame = frame;
        callerFunction = (JSBytecodeFunction) frame.getFunction();
        directEvalScope = callerFunction.getBytecode().getMetadata().getDirectEvalScope(frame.getProgramCounter());
        String[] localNames = callerFunction.getBytecode().getLocalVarNames();
        for (int localIndex : directEvalScope.getLocalIndexes()) {
            String name = localNames[localIndex];
            if (!name.startsWith("#")) {
                visibleNameToIndex.put(name, localIndex);
            }
        }
    }

    /**
     * ES2024 15.2.5: a default initializer runs in the parameter environment, whose outer environment holds the named
     * function expression's own binding. A {@code var}, lexical, class or function declaration of that name in the body
     * is a different binding, and it does not exist yet. Both are slots of one flattened frame and the name maps to the
     * body one, so while the frame is still initializing parameters the name denotes the function.
     */
    private void bindParameterFunction(JSEvalEnvironment environment) {
        int selfLocalIndex = callerFunction.getSelfLocalIndex();
        if (selfLocalIndex >= 0 && callerFunction.isOwnParameterScopeActive(callerFrame)) {
            JSValue function = callerFrame.getLocals()[selfLocalIndex];
            environment.bind(callerFunction.getParameterScopeFunctionName(),
                    new VarRef(function != null ? function : JSUndefined.INSTANCE), JSEvalBinding.Kind.FUNCTION_NAME);
        }
    }

    /**
     * Give the eval the bindings around the call: the caller's locals and captures, then the locals of the functions
     * that enclose the caller. The environment of the caller has those around an eval that created it.
     *
     * @param environment
     *            the eval's environment
     * @param source
     *            the source of the eval code. Only names that it can look up are bound.
     */
    void bindTo(JSEvalEnvironment environment, String source) {
        // Code that calls eval can name anything, and an escape can hide a name. Searching a long source for each name
        // takes longer than binding it.
        String searchedSource = source.length() <= MAX_SEARCHED_LENGTH && !source.contains(JSKeyword.EVAL)
                && source.indexOf('\\') < 0 ? source : null;
        bindLocals(environment, callerFrame, directEvalScope, searchedSource);
        VarRef[] captures = callerFunction.getVarRefs();
        if (captures != null) {
            EvalSurroundings surroundings = directEvalScope.getSurroundings();
            Set<String> functionNames = callerFunction.getInheritedParameterScopeFunctionNames();
            for (int captureSlot = 0; captureSlot < captures.length; captureSlot++) {
                String name = callerFunction.getCapturedVarName(captureSlot);
                if (isBindable(environment, name, searchedSource)) {
                    // A named function expression's own name is immutable; a function declaration's own name is a
                    // binding of the code around it like any other.
                    JSEvalBinding.Kind kind = functionNames.contains(name)
                            || surroundings.functionNameCaptures().contains(name)
                                    ? JSEvalBinding.Kind.FUNCTION_NAME
                                    : surroundings.constantCaptures().contains(name)
                                            ? JSEvalBinding.Kind.CONSTANT
                                            : JSEvalBinding.Kind.VARIABLE;
                    environment.bind(name, captures[captureSlot], kind);
                }
            }
        }
        // The frames that enclose the caller lexically, each with the bindings in scope where the code it encloses was
        // created. Callers that are not enclosing scopes are not walked: that would be dynamic scoping. The caller's
        // own environment has what is around the eval that code of an eval runs in.
        StackFrame frame = callerFrame;
        while (!((JSBytecodeFunction) frame.getFunction()).isDirectEvalCode()) {
            DirectEvalScope scope = frame.getLexicalParentScope();
            frame = frame.getLexicalParentFrame();
            if (frame == null) {
                break;
            }
            bindLocals(environment, frame, scope, searchedSource);
        }
        bindParameterFunction(environment);
    }

    /**
     * Whether a var of the eval code named {@code name} would redeclare a lexical binding of the caller that stands
     * between the call and the eval's variable environment (ES2024 EvalDeclarationInstantiation step 3.d), which a
     * simple catch parameter does not (Annex B.3.4).
     */
    boolean conflictsWithVar(String name) {
        Integer slot = visibleNameToIndex.get(name);
        return slot != null && directEvalScope.isLexical(slot);
    }

    /**
     * Create the bindings of the vars of sloppy eval code in this frame's variable environment (ES2024
     * EvalDeclarationInstantiation step 18).
     *
     * @param names
     *            the eval code's var names, functions included
     */
    void declareVariables(Set<String> names) {
        for (String name : names) {
            int slot = visibleNameToIndex.getOrDefault(name, -1);
            if (slot >= 0 && directEvalScope.isCatchParameter(slot)) {
                // Annex B.3.4: the catch parameter keeps the name for the eval code, and the var is the next binding
                // of the name outwards, in or beyond the variable environment, or a new one there.
                slot = directEvalScope.getCatchParameterVarLocalIndex(slot);
            }
            if (slot >= 0 && !directEvalScope.isOuter(slot)) {
                // The local is in the variable environment, so it is the var.
                callerFrame.setDynamicVarBindingAlias(name, slot);
            } else {
                // The var is a new binding of the variable environment. An enclosing binding of the name keeps its
                // value, as do a parameter seen from the body of a function whose parameter list is not simple and a
                // named function expression's own name.
                callerFrame.declareDynamicVar(name, directEvalScope.isInParameterList());
            }
        }
    }

    /**
     * Whether a simple catch parameter around the call has a name. A var of the eval code does not take the catch
     * parameter over (Annex B.3.4): the eval code sees the catch parameter, and the var is a binding of the variable
     * environment.
     */
    boolean isCatchParameter(String name) {
        Integer slot = visibleNameToIndex.get(name);
        return slot != null && directEvalScope.isCatchParameter(slot);
    }

    /**
     * Whether the call is in the parameter list of a function whose parameter list is not simple.
     *
     * @return true when the eval's vars are not part of the body's variable environment
     */
    boolean isInParameterList() {
        return directEvalScope.isInParameterList();
    }

    /** Bind the locals of a frame that are in scope and that no nearer binding hides. */
    private static void bindLocals(JSEvalEnvironment environment, StackFrame frame, DirectEvalScope scope,
            String searchedSource) {
        JSBytecodeFunction function = (JSBytecodeFunction) frame.getFunction();
        String[] names = function.getBytecode().getLocalVarNames();
        for (int slot : scope.getLocalIndexes()) {
            String name = names[slot];
            if (!isBindable(environment, name, searchedSource)) {
                continue;
            }
            if (slot == function.getSelfLocalIndex()) {
                environment.bind(name, new VarRef(frame.getLocals()[slot]), JSEvalBinding.Kind.FUNCTION_NAME);
            } else {
                environment.bind(name, frame.getOrCreateLocalVarRef(slot),
                        scope.isConstant(slot) ? JSEvalBinding.Kind.CONSTANT : JSEvalBinding.Kind.VARIABLE);
            }
        }
    }

    private static boolean containsIdentifierReference(String sourceCode, String identifierName) {
        int searchIndex = 0;
        while (searchIndex <= sourceCode.length() - identifierName.length()) {
            int matchIndex = sourceCode.indexOf(identifierName, searchIndex);
            if (matchIndex < 0) {
                return false;
            }
            int beforeIndex = matchIndex - 1;
            int afterIndex = matchIndex + identifierName.length();
            boolean hasIdentifierCharBefore = beforeIndex >= 0 && isIdentifierPartAscii(sourceCode.charAt(beforeIndex));
            boolean hasIdentifierCharAfter = afterIndex < sourceCode.length()
                    && isIdentifierPartAscii(sourceCode.charAt(afterIndex));
            if (!hasIdentifierCharBefore && !hasIdentifierCharAfter) {
                return true;
            }
            searchIndex = matchIndex + identifierName.length();
        }
        return false;
    }

    /**
     * Whether a local or capture is the nearest binding of its name, and the eval code can name it.
     *
     * @param searchedSource
     *            the source in which every name occurs that the eval code can look up, or null when it can look up any
     */
    private static boolean isBindable(JSEvalEnvironment environment, String name, String searchedSource) {
        return name != null && !name.startsWith("#") && !environment.isBound(name)
                && (searchedSource == null || containsIdentifierReference(searchedSource, name));
    }

    private static boolean isIdentifierPartAscii(char character) {
        if (character >= 'a' && character <= 'z') {
            return true;
        }
        if (character >= 'A' && character <= 'Z') {
            return true;
        }
        if (character >= '0' && character <= '9') {
            return true;
        }
        return character == '_' || character == '$';
    }
}
