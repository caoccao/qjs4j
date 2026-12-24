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

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

import java.util.*;

/** Local slots, captures and with environments exposed by one direct eval. */
final class EvalCallerBindings {
    private static final String WITH_OBJECT_LOCAL_PREFIX = JSBytecodeFunction.WITH_OBJECT_LOCAL_PREFIX;
    private final String activeOwnParameterScopeFunctionName;
    private final JSBytecodeFunction callerBytecodeFunction;
    private final StackFrame callerFrame;
    private final Set<String> constantOverlayBindingNames = new HashSet<>();
    /** The caller's locals in scope at the eval call: a block's bindings outlive it in their slots. */
    private final DirectEvalScope directEvalScope;
    private final int functionNameLocalIndex;
    /** The local that says a var of eval code took over the named function expression's own name, or -1. */
    private final int functionNameVarLocalIndex;
    private final Set<String> inheritedParameterScopeFunctionNames;
    private final String[] localVarNames;
    private final Map<String, Integer> localVarNameToIndex = new HashMap<>();
    final EvalGlobalOverlay overlay;
    /** Every binding of the caller in scope at the call, by name, whether or not it is bound for the eval. */
    private final Map<String, Integer> visibleNameToIndex = new HashMap<>();

    EvalCallerBindings(JSObject global, StackFrame frame, JSBytecodeFunction function) {
        this(frame, function, new EvalGlobalOverlay(global));
    }

    /**
     * @param overlay
     *            the overlay the eval binds names on, which bindings of a frame the eval's caller is in share
     */
    EvalCallerBindings(StackFrame frame, JSBytecodeFunction function, EvalGlobalOverlay overlay) {
        this.overlay = overlay;
        this.callerFrame = frame;
        this.callerBytecodeFunction = function;
        localVarNames = function.getBytecode().getLocalVarNames();
        directEvalScope = function.getBytecode().getMetadata().getDirectEvalScope(frame.getProgramCounter());
        functionNameLocalIndex = function.getSelfLocalIndex();
        // A sloppy named function expression that may call eval declares it.
        functionNameVarLocalIndex = functionNameLocalIndex >= 0
                ? Arrays.asList(localVarNames).indexOf(
                        JSBytecodeFunction.FUNCTION_NAME_VAR_LOCAL_PREFIX + localVarNames[functionNameLocalIndex])
                : -1;
        inheritedParameterScopeFunctionNames = function.getInheritedParameterScopeFunctionNames();
        activeOwnParameterScopeFunctionName = function.getActiveParameterScopeFunctionName(frame);
        for (int localIndex : directEvalScope.getLocalIndexes()) {
            String name = localVarNames[localIndex];
            if (!name.startsWith("#")) {
                visibleNameToIndex.put(name, localIndex);
            }
        }
    }

    /**
     * Bind the properties of the with objects that enclosing functions hold and the caller captured, outermost first,
     * except the caller's own locals. They are bound before the caller's other captures, which take precedence: a
     * capture carries no record of whether its binding was declared inside or outside the with statement, and one
     * declared inside, in a function between, must not be hidden.
     */
    private void bindCapturedWithObjects(int captureCount) {
        List<WithObjectCandidate> withObjectCandidates = new ArrayList<>();
        for (int captureSlot = 0; captureSlot < captureCount; captureSlot++) {
            addWithObjectCandidate(withObjectCandidates, callerBytecodeFunction.getCapturedVarName(captureSlot),
                    callerFrame.getVarRef(captureSlot));
        }
        bindWithObjectProperties(withObjectCandidates, localVarNameToIndex.keySet());
    }

    void bindEnclosingScopes() {
        IdentityHashMap<StackFrame, Boolean> visitedLexicalFrames = new IdentityHashMap<>();
        if (callerBytecodeFunction.isEvalDynamicScopeLookupEnabled()
                && callerBytecodeFunction.getEvalDynamicScopeFrame() != null) {
            // The frames that enclose the caller lexically, each with the bindings in scope where the code it encloses
            // was created or, for an eval's caller, where it called eval. Callers that are not enclosing scopes are
            // not walked: that would be dynamic scoping.
            StackFrame evalScopeFrame = callerBytecodeFunction.getEvalDynamicScopeFrame();
            DirectEvalScope evalScope = callerBytecodeFunction.getEvalDynamicScope();
            while (evalScopeFrame != null && visitedLexicalFrames.put(evalScopeFrame, Boolean.TRUE) == null) {
                if (evalScopeFrame != callerFrame) {
                    overlay.bindFrameLocals(evalScopeFrame, evalScope, localVarNameToIndex.keySet());
                    overlay.bindDynamicVariables(evalScopeFrame, overlay.boundNames());
                }
                evalScope = evalScopeFrame.getLexicalParentScope();
                evalScopeFrame = evalScopeFrame.getLexicalParentFrame();
            }
        }
        VarRef[] callerVarRefs = callerBytecodeFunction.getVarRefs();
        if (callerVarRefs != null) {
            bindCapturedWithObjects(callerVarRefs.length);
            for (int captureSlot = 0; captureSlot < callerVarRefs.length; captureSlot++) {
                String capturedVarName = callerBytecodeFunction.getCapturedVarName(captureSlot);
                if (capturedVarName == null || capturedVarName.startsWith("#")) {
                    continue;
                }
                if (localVarNameToIndex.keySet().contains(capturedVarName)) {
                    continue;
                }
                // A named function expression's own name, from an enclosing parameter list, is immutable; a function
                // declaration's own name is a binding of the code around it like any other.
                if (inheritedParameterScopeFunctionNames.contains(capturedVarName)) {
                    JSValue capturedValue = callerFrame.getVarRef(captureSlot);
                    overlay.bind(capturedVarName, capturedValue);
                    overlay.makeImmutable(capturedVarName, capturedValue);
                } else {
                    overlay.bind(capturedVarName, callerVarRefs[captureSlot]);
                }
            }
        }
        // ES2024 15.2.5: a default initializer runs in the parameter environment, whose
        // outer environment holds the named function expression's own binding. A `var`,
        // lexical, class or function declaration of that name in the body is a
        // different binding, and it does not exist yet. Both are slots of one flattened
        // frame and the name maps to the body one, so while the frame is still
        // initializing parameters the name has to be pointed back at the function.
        overlay.bindParameterFunction(callerFrame, callerBytecodeFunction);
        overlay.bindDynamicVariables(callerFrame, localVarNameToIndex.keySet());
        bindWithObjects();
    }

    void bindLocals(JSContext callerContext, String code, boolean shouldOverlayTopLevelLexicals) {
        visitLocals((i, name, value) -> {
            if (shouldOverlayTopLevelLexicals && !callerContext.hasGlobalLexDeclaration(name)) {
                boolean localBindingIsUndefined = JSTypeChecking.isUndefinedOrMissing(value);
                boolean evalSourceMentionsBinding = containsIdentifierReference(code, name);
                if (localBindingIsUndefined || !evalSourceMentionsBinding) {
                    return;
                }
            }
            localVarNameToIndex.putIfAbsent(name, i);
            if (i == functionNameLocalIndex && !callerFrame.hasDynamicVarBindingAlias(name)) {
                // A named function expression's own name is immutable, unless an earlier eval took it over: the
                // overlay property is non-writable, so PUT_VAR throws a TypeError in strict mode and silently fails in
                // sloppy mode.
                overlay.bind(name, value);
                overlay.makeImmutable(name, value);
                return;
            }
            overlay.bind(name, localVarRef(i));
            if (directEvalScope.isConstant(i)) {
                overlay.makeImmutable(name, value);
                constantOverlayBindingNames.add(name);
            }
        });
    }

    private void bindWithObjectProperties(List<WithObjectCandidate> withObjectCandidates, Set<String> excludedNames) {
        withObjectCandidates.sort(Comparator.comparingInt(WithObjectCandidate::depth));
        for (WithObjectCandidate withObjectCandidate : withObjectCandidates) {
            JSObject withObject = withObjectCandidate.object();
            for (JSPropertyKey propertyKey : withObject.ownPropertyKeys()) {
                if (!propertyKey.isString()) {
                    continue;
                }
                String keyName = propertyKey.asString();
                if (!excludedNames.contains(keyName)) {
                    overlay.bind(keyName, withObject.get(propertyKey));
                }
            }
        }
    }

    private void bindWithObjects() {
        List<WithObjectCandidate> withObjectCandidates = new ArrayList<>();
        JSValue[] callerLocals = callerFrame.getLocals();
        for (int i : directEvalScope.getLocalIndexes()) {
            addWithObjectCandidate(withObjectCandidates, localVarNames[i], callerLocals[i]);
        }
        bindWithObjectProperties(withObjectCandidates, Collections.emptySet());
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
     * Make a local of the caller the binding of a var of the eval code.
     *
     * @param visible
     *            whether the eval code sees the local under the name, which it does not past a catch parameter
     */
    private void declareLocalVar(String name, int slot, boolean visible) {
        if ((slot == functionNameLocalIndex || directEvalScope.isOuter(slot))
                && !callerFrame.hasDynamicVarBindingAlias(name)) {
            // A binding beyond the variable environment, a named function expression's own name or a parameter seen
            // from the body of a function whose parameter list is not simple: the var is a new binding of the variable
            // environment, which starts undefined. The body reads it from now on, and so do the functions it created,
            // which share the local; those the parameter list created keep the binding they captured, unless the eval
            // is in the parameter list too, whose variable environment encloses them. An eval that declared it before
            // made it the var.
            boolean inParameterList = directEvalScope.isInParameterList();
            shadowLocal(slot, JSUndefined.INSTANCE, inParameterList);
            if (visible) {
                overlay.bind(name, localVarRef(slot));
            }
            if (slot == functionNameLocalIndex) {
                // Writes to the name store from now on. The function is sloppy and calls eval, so it has the local.
                shadowLocal(functionNameVarLocalIndex, JSBoolean.TRUE, inParameterList);
            }
        }
        callerFrame.setDynamicVarBindingAlias(name, slot);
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
            boolean visible = !hiddenNames.contains(name);
            Integer slot = visibleNameToIndex.get(name);
            if (slot != null) {
                if (strict) {
                    // The var is the eval code's own, a new binding the caller's local does not see.
                    overlay.bind(name, JSUndefined.INSTANCE);
                } else {
                    if (directEvalScope.isCatchParameter(slot)) {
                        // Annex B.3.4: the catch parameter keeps the name for the eval code, and the var is the next
                        // binding of the name outwards, in or beyond the variable environment, or a new one there.
                        int varSlot = directEvalScope.getCatchParameterVarLocalIndex(slot);
                        if (varSlot >= 0) {
                            declareLocalVar(name, varSlot, false);
                        } else if (!callerFrame.hasDynamicVarBinding(name)) {
                            callerFrame.setDynamicVarBinding(name, JSUndefined.INSTANCE);
                        }
                    } else {
                        declareLocalVar(name, slot, visible);
                    }
                }
                continue;
            }
            JSValue existing = callerFrame.getDynamicVarBinding(name);
            JSValue initial = existing == null ? JSUndefined.INSTANCE : existing;
            if (visible) {
                overlay.bind(name, initial);
            }
            if (!strict) {
                // The declaration is a new binding of the caller's variable environment, which the caller reads from
                // now on; an enclosing binding of the same name, bound for the eval, keeps its value.
                callerFrame.setDynamicVarBinding(name, initial);
            }
        }
    }

    boolean hasLocal(String name) {
        return localVarNameToIndex.containsKey(name);
    }

    /** Whether a local of the frame named {@code name} is in scope at the call, bound for the eval or not. */
    boolean hasVisibleLocal(String name) {
        return visibleNameToIndex.containsKey(name);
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
     * The caller's binding in a local, which the functions that capture it share. A call in a parameter list that is
     * not simple shares the parameter list's.
     */
    private VarRef localVarRef(int slot) {
        return directEvalScope.isInParameterList()
                ? callerFrame.getOrCreateParameterVarRef(slot)
                : callerFrame.getOrCreateLocalVarRef(slot);
    }

    /**
     * Install the overlay, and give the eval's environment the caller's bindings the overlay shares, which the
     * functions the eval code creates keep reading and writing after it returns.
     */
    void push(JSEvalEnvironment environment) {
        constantOverlayBindingNames.remove(activeOwnParameterScopeFunctionName);
        environment.setCallerBindings(overlay.homes(), constantOverlayBindingNames);
        overlay.push(environment, constantOverlayBindingNames);
    }

    /**
     * Give a local of the caller a new value that the parameter list's functions do not see, unless the eval is in the
     * parameter list.
     */
    private void shadowLocal(int slot, JSValue value, boolean inParameterList) {
        if (!inParameterList) {
            callerFrame.detachParameterVarRef(slot);
        }
        callerFrame.getLocals()[slot] = value;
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

    /** Add a with object's binding: a slot of that name holding an object, which it does once the statement ran. */
    private static void addWithObjectCandidate(List<WithObjectCandidate> withObjectCandidates, String name,
            JSValue value) {
        if (name != null && name.startsWith(WITH_OBJECT_LOCAL_PREFIX) && value instanceof JSObject withObject) {
            withObjectCandidates.add(new WithObjectCandidate(parseWithDepth(name), withObject));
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

    private static int parseWithDepth(String localName) {
        int depth = 0;
        int index = WITH_OBJECT_LOCAL_PREFIX.length();
        while (index < localName.length()) {
            char current = localName.charAt(index);
            if (current < '0' || current > '9') {
                return depth;
            }
            depth = depth * 10 + (current - '0');
            index++;
        }
        return depth;
    }

    @FunctionalInterface
    private interface LocalVisitor {
        void visit(int slot, String name, JSValue value);
    }

    private record WithObjectCandidate(int depth, JSObject object) {
    }
}
