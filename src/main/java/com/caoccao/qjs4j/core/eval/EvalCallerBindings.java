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
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;

import java.util.*;

/**
 * Local slots and captures exposed by one direct eval. The objects of with statements are not: the eval code resolves
 * names on them itself.
 */
final class EvalCallerBindings {
    /** The length up to which a source is searched for the names to bind. */
    private static final int MAX_SEARCHED_LENGTH = 1000;
    private final String activeOwnParameterScopeFunctionName;
    private final JSBytecodeFunction callerBytecodeFunction;
    private final StackFrame callerFrame;
    private final Set<String> constantOverlayBindingNames = new HashSet<>();
    /** The caller's locals in scope at the eval call: a block's bindings outlive it in their slots. */
    private final DirectEvalScope directEvalScope;
    private final int functionNameLocalIndex;
    private final Set<String> inheritedParameterScopeFunctionNames;
    private final String[] localVarNames;
    private final Map<String, Integer> localVarNameToIndex = new HashMap<>();
    /** Whether every name that the eval code can look up occurs in {@link #source}. */
    private final boolean namesOccurInSource;
    final EvalGlobalOverlay overlay;
    private final String source;
    /** Every binding of the caller in scope at the call, by name, whether or not it is bound for the eval. */
    private final Map<String, Integer> visibleNameToIndex = new HashMap<>();

    /**
     * @param source
     *            the source of the eval code, whose names get bound
     */
    EvalCallerBindings(JSObject global, StackFrame frame, JSBytecodeFunction function, String source) {
        this(frame, function, new EvalGlobalOverlay(global), source);
    }

    /**
     * @param overlay
     *            the overlay the eval binds names on, which bindings of a frame the eval's caller is in share
     */
    EvalCallerBindings(StackFrame frame, JSBytecodeFunction function, EvalGlobalOverlay overlay) {
        this(frame, function, overlay, "");
    }

    private EvalCallerBindings(StackFrame frame, JSBytecodeFunction function, EvalGlobalOverlay overlay,
            String source) {
        this.overlay = overlay;
        this.source = source;
        // Code that calls eval can name anything, and an escape can hide a name. Searching a long source for each name
        // takes longer than binding it.
        namesOccurInSource = source.length() <= MAX_SEARCHED_LENGTH && !source.contains(JSKeyword.EVAL)
                && source.indexOf('\\') < 0;
        this.callerFrame = frame;
        this.callerBytecodeFunction = function;
        localVarNames = function.getBytecode().getLocalVarNames();
        directEvalScope = function.getBytecode().getMetadata().getDirectEvalScope(frame.getProgramCounter());
        functionNameLocalIndex = function.getSelfLocalIndex();
        inheritedParameterScopeFunctionNames = function.getInheritedParameterScopeFunctionNames();
        activeOwnParameterScopeFunctionName = function.getActiveParameterScopeFunctionName(frame);
        for (int localIndex : directEvalScope.getLocalIndexes()) {
            String name = localVarNames[localIndex];
            if (!name.startsWith("#")) {
                visibleNameToIndex.put(name, localIndex);
            }
        }
    }

    /** Bind a name to a variable of the code around the call. */
    private void bind(String name, VarRef home, boolean constant) {
        overlay.bind(name, home);
        if (constant) {
            overlay.makeImmutable(name, home.get());
            constantOverlayBindingNames.add(name);
        } else {
            constantOverlayBindingNames.remove(name);
        }
    }

    void bindEnclosingScopes() {
        VarRef[] callerVarRefs = callerBytecodeFunction.getVarRefs();
        if (callerVarRefs != null) {
            EvalSurroundings surroundings = directEvalScope.getSurroundings();
            for (int captureSlot = 0; captureSlot < callerVarRefs.length; captureSlot++) {
                String capturedVarName = callerBytecodeFunction.getCapturedVarName(captureSlot);
                if (capturedVarName == null || capturedVarName.startsWith("#")) {
                    continue;
                }
                if (localVarNameToIndex.containsKey(capturedVarName) || !canName(capturedVarName)) {
                    continue;
                }
                // A named function expression's own name is immutable; a function declaration's own name is a binding
                // of the code around it like any other.
                if (inheritedParameterScopeFunctionNames.contains(capturedVarName)
                        || surroundings.functionNameCaptures().contains(capturedVarName)) {
                    overlay.bindImmutable(capturedVarName, callerFrame.getVarRef(captureSlot));
                } else {
                    bind(capturedVarName, callerVarRefs[captureSlot],
                            surroundings.constantCaptures().contains(capturedVarName));
                }
            }
        }
        IdentityHashMap<StackFrame, Boolean> visitedLexicalFrames = new IdentityHashMap<>();
        // The overlay of an eval whose code calls eval has the bindings around its own call.
        if (!callerBytecodeFunction.isDirectEvalCode() && callerBytecodeFunction.isEvalDynamicScopeLookupEnabled()
                && callerBytecodeFunction.getEvalDynamicScopeFrame() != null) {
            // The frames that enclose the caller lexically, each with the bindings in scope where the code it encloses
            // was created or, for an eval's caller, where it called eval. Callers that are not enclosing scopes are
            // not walked: that would be dynamic scoping.
            StackFrame evalScopeFrame = callerBytecodeFunction.getEvalDynamicScopeFrame();
            DirectEvalScope evalScope = callerBytecodeFunction.getEvalDynamicScope();
            while (evalScopeFrame != null && visitedLexicalFrames.put(evalScopeFrame, Boolean.TRUE) == null) {
                if (evalScopeFrame != callerFrame) {
                    bindFrameLocals(evalScopeFrame, evalScope);
                    overlay.bindDynamicVariables(evalScopeFrame, evalScope.isInParameterList(),
                            name -> !overlay.isBound(name) && canName(name));
                }
                if (evalScopeFrame.getFunction() instanceof JSBytecodeFunction code && code.isDirectEvalCode()) {
                    JSEvalEnvironment environment = code.getEvalEnvironment();
                    if (callerFrame.virtualMachine.context.isEvalRunning(environment)) {
                        // The overlay of that eval has the bindings around its call.
                        break;
                    }
                    // Those that the eval exposed, which can be another iteration's than the locals of its caller are.
                    environment.forEachCallerBinding((name, home, constant) -> {
                        if (!isBound(name) && canName(name)) {
                            bind(name, home, constant);
                        }
                    });
                }
                evalScope = evalScopeFrame.getLexicalParentScope();
                evalScopeFrame = evalScopeFrame.getLexicalParentFrame();
            }
        }
        // ES2024 15.2.5: a default initializer runs in the parameter environment, whose
        // outer environment holds the named function expression's own binding. A `var`,
        // lexical, class or function declaration of that name in the body is a
        // different binding, and it does not exist yet. Both are slots of one flattened
        // frame and the name maps to the body one, so while the frame is still
        // initializing parameters the name has to be pointed back at the function.
        overlay.bindParameterFunction(callerFrame, callerBytecodeFunction);
        overlay.bindDynamicVariables(callerFrame, isInParameterList(),
                name -> !localVarNameToIndex.containsKey(name) && canName(name));
    }

    /**
     * Bind the locals of an enclosing frame that no nearer binding hides.
     *
     * @param frame
     *            the frame
     * @param scope
     *            its locals that are in scope
     */
    private void bindFrameLocals(StackFrame frame, DirectEvalScope scope) {
        JSBytecodeFunction function = (JSBytecodeFunction) frame.getFunction();
        String[] names = function.getBytecode().getLocalVarNames();
        if (names == null) {
            return;
        }
        for (int slot : scope.getLocalIndexes()) {
            String name = names[slot];
            JSValue value = frame.getLocals()[slot];
            if (name == null || name.startsWith("#") || isBound(name) || VirtualMachine.isUninitializedMarker(value)
                    || !canName(name)) {
                continue;
            }
            if (slot == function.getSelfLocalIndex()) {
                overlay.bindImmutable(name, value);
            } else {
                bind(name, frame.getOrCreateLocalVarRef(slot), scope.isConstant(slot));
            }
        }
    }

    void bindLocals(JSContext callerContext, boolean shouldOverlayTopLevelLexicals) {
        visitLocals((i, name, value) -> {
            if (shouldOverlayTopLevelLexicals && !callerContext.hasGlobalLexDeclaration(name)) {
                boolean localBindingIsUndefined = JSTypeChecking.isUndefinedOrMissing(value);
                boolean evalSourceMentionsBinding = containsIdentifierReference(source, name);
                if (localBindingIsUndefined || !evalSourceMentionsBinding) {
                    return;
                }
            } else if (!canName(name)) {
                return;
            }
            localVarNameToIndex.putIfAbsent(name, i);
            if (i == functionNameLocalIndex) {
                // A named function expression's own name is immutable: the overlay property is non-writable, so PUT_VAR
                // throws a TypeError in strict mode and silently fails in sloppy mode.
                overlay.bindImmutable(name, value);
            } else {
                bind(name, callerFrame.getOrCreateLocalVarRef(i), directEvalScope.isConstant(i));
            }
        });
    }

    /** Whether the eval code, or a function it creates, can look a name up, so that it has to be bound. */
    private boolean canName(String name) {
        return !namesOccurInSource || containsIdentifierReference(source, name);
    }

    /**
     * The names among the eval code's vars, functions included, that a simple catch parameter around the call has. The
     * var does not take the catch parameter over (Annex B.3.4): the eval code sees the catch parameter, and the var is
     * a binding of the variable environment.
     *
     * @param declarations
     *            the eval code's var names
     * @return the names
     */
    Set<String> catchParameterVarNames(Set<String> declarations) {
        Set<String> names = null;
        for (String name : declarations) {
            Integer slot = visibleNameToIndex.get(name);
            if (slot != null && directEvalScope.isCatchParameter(slot)) {
                if (names == null) {
                    names = new HashSet<>();
                }
                names.add(name);
            }
        }
        return names != null ? names : Set.of();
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
     * Create the binding of a var of sloppy eval code in this frame's variable environment.
     *
     * @param slot
     *            the caller's local of the name that the variable environment sees, or -1 when it sees none
     * @param visible
     *            whether the eval code sees the var under the name, which it does not past a catch parameter
     */
    private void declareVar(String name, int slot, boolean visible) {
        if (slot >= 0 && !directEvalScope.isOuter(slot)) {
            // The local is in the variable environment, so it is the var.
            callerFrame.setDynamicVarBindingAlias(name, slot);
            return;
        }
        // The var is a new binding of the variable environment, which the caller reads from now on. An enclosing
        // binding of the name, bound for the eval, keeps its value, as do a parameter seen from the body of a function
        // whose parameter list is not simple and a named function expression's own name.
        JSValue value = callerFrame.declareDynamicVar(name, directEvalScope.isInParameterList());
        if (visible) {
            overlay.bind(name, value);
        }
    }

    /**
     * Create the bindings of the eval code's vars in this frame's variable environment (ES2024
     * EvalDeclarationInstantiation step 18), or, for strict eval code, give them to the overlay only.
     *
     * @param declarations
     *            the eval code's var names, functions included
     * @param strict
     *            whether the eval code is strict, its vars its own
     * @param hiddenNames
     *            the names whose vars a simple catch parameter of eval code between the call and this frame hides from
     *            the eval code, which the overlay keeps binding to the catch parameter
     */
    void declareVariables(Set<String> declarations, boolean strict, Set<String> hiddenNames) {
        for (String name : declarations) {
            if (strict) {
                // The var is the eval code's own, a new binding the caller's local does not see.
                overlay.bind(name, JSUndefined.INSTANCE);
                continue;
            }
            Integer slot = visibleNameToIndex.get(name);
            if (slot == null) {
                declareVar(name, -1, !hiddenNames.contains(name));
            } else if (directEvalScope.isCatchParameter(slot)) {
                // Annex B.3.4: the catch parameter keeps the name for the eval code, and the var is the next binding
                // of the name outwards, in or beyond the variable environment, or a new one there.
                declareVar(name, directEvalScope.getCatchParameterVarLocalIndex(slot), false);
            } else {
                declareVar(name, slot, !hiddenNames.contains(name));
            }
        }
    }

    boolean hasLocal(String name) {
        return localVarNameToIndex.containsKey(name);
    }

    /** Whether the caller has a local of the name, or a nearer binding of it is bound already. */
    private boolean isBound(String name) {
        return localVarNameToIndex.containsKey(name) || overlay.isBound(name);
    }

    /**
     * Whether the call is in the parameter list of a function whose parameter list is not simple.
     *
     * @return true when the eval's vars are not part of the body's variable environment
     */
    boolean isInParameterList() {
        return directEvalScope.isInParameterList();
    }

    /**
     * Install the overlay, and give the eval's environment the caller's bindings the overlay shares, which the
     * functions the eval code creates keep reading and writing after it returns.
     */
    void push(JSEvalEnvironment environment) {
        constantOverlayBindingNames.remove(activeOwnParameterScopeFunctionName);
        overlay.push(environment, constantOverlayBindingNames);
    }

    private void visitLocals(LocalVisitor visitor) {
        JSValue[] locals = callerFrame.getLocals();
        for (int i : directEvalScope.getLocalIndexes()) {
            String name = localVarNames[i];
            if (name != null && !name.startsWith("#")) {
                visitor.visit(i, name, locals[i]);
            }
        }
    }

    private static boolean containsIdentifierReference(String sourceCode, String identifierName) {
        if (sourceCode == null || sourceCode.isEmpty() || identifierName == null || identifierName.isEmpty()) {
            return false;
        }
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

    @FunctionalInterface
    private interface LocalVisitor {
        void visit(int slot, String name, JSValue value);
    }
}
