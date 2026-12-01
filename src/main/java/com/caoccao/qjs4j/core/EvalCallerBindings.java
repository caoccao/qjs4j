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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.vm.DirectEvalScope;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import java.util.*;

/** Local slots, captures and with environments exposed by one direct eval. */
final class EvalCallerBindings {
    /** The prefix of the local holding a with object, followed by its level in the function nesting. */
    private static final String WITH_OBJECT_LOCAL_PREFIX = "#withObject";
    private final String activeOwnParameterScopeFunctionName;
    private final JSBytecodeFunction callerBytecodeFunction;
    private final StackFrame callerFrame;
    private final Map<String, Integer> capturedVarOverlaySlots = new LinkedHashMap<>();
    private final Set<String> constantOverlayBindingNames = new HashSet<>();
    /** The caller's locals in scope at the eval call: a block's bindings outlive it in their slots. */
    private final DirectEvalScope directEvalScope;
    private final int functionNameLocalIndex;
    private final JSObject global;
    private final Set<String> inheritedParameterScopeFunctionNames;
    private final String[] localVarNames;
    private final Map<String, Integer> localVarNameToIndex = new HashMap<>();
    final EvalGlobalOverlay overlay;
    /** Whether a var of the eval code has taken over the named function expression's own name. */
    private boolean selfNameShadowed;
    /** Every binding of the caller in scope at the call, by name, whether or not it is bound for the eval. */
    private final Map<String, Integer> visibleNameToIndex = new HashMap<>();

    EvalCallerBindings(JSObject global, StackFrame frame, JSBytecodeFunction function) {
        this.global = global;
        this.overlay = new EvalGlobalOverlay(global);
        this.callerFrame = frame;
        this.callerBytecodeFunction = function;
        localVarNames = function.getBytecode().getLocalVarNames();
        directEvalScope = function.getBytecode().getDirectEvalScope(frame.getProgramCounter());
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
                    overlay.bindDynamicVariables(evalScopeFrame);
                }
                evalScope = evalScopeFrame.getLexicalParentScope();
                evalScopeFrame = evalScopeFrame.getLexicalParentFrame();
            }
        }
        VarRef[] callerVarRefs = callerBytecodeFunction.getVarRefs();
        if (callerVarRefs != null) {
            bindCapturedWithObjects(callerVarRefs.length);
            int selfCaptureIndex = callerBytecodeFunction.getSelfCaptureIndex();
            for (int captureSlot = 0; captureSlot < callerVarRefs.length; captureSlot++) {
                String capturedVarName = callerBytecodeFunction.getCapturedVarName(captureSlot);
                if (capturedVarName == null || capturedVarName.startsWith("#")) {
                    continue;
                }
                if (localVarNameToIndex.keySet().contains(capturedVarName)) {
                    continue;
                }
                JSValue capturedValue = callerFrame.getVarRef(captureSlot);
                overlay.bind(capturedVarName, capturedValue);
                capturedVarOverlaySlots.put(capturedVarName, captureSlot);
                // Both captures represent immutable function-expression bindings.
                if (inheritedParameterScopeFunctionNames.contains(capturedVarName)
                        || selfCaptureIndex >= 0 && captureSlot == selfCaptureIndex) {
                    overlay.makeImmutable(capturedVarName, capturedValue);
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
        overlay.bindDynamicVariables(callerFrame);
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
            overlay.bind(name, value);
            // Function name bindings are immutable: make the overlay property
            // non-writable so PUT_VAR throws TypeError in strict mode and
            // silently fails in sloppy mode.
            boolean isFunctionNameBinding = i == functionNameLocalIndex;
            boolean isConstLexicalBinding = directEvalScope.isConstant(i);
            if (isFunctionNameBinding || isConstLexicalBinding) {
                overlay.makeImmutable(name, value);
                if (isConstLexicalBinding && !isFunctionNameBinding) {
                    constantOverlayBindingNames.add(name);
                }
            }
        });
    }

    private void bindWithObjectProperties(List<WithObjectCandidate> withObjectCandidates, Set<String> excludedNames) {
        withObjectCandidates.sort(Comparator.comparingInt(WithObjectCandidate::depth));
        for (WithObjectCandidate withObjectCandidate : withObjectCandidates) {
            JSObject withObject = withObjectCandidate.object();
            for (PropertyKey propertyKey : withObject.ownPropertyKeys()) {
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
     * Whether a var of the eval code named {@code name} would redeclare a lexical binding of the caller that stands
     * between the call and the eval's variable environment (ES2024 EvalDeclarationInstantiation step 3.d), which a
     * simple catch parameter does not (Annex B.3.4).
     */
    boolean conflictsWithVar(String name) {
        Integer slot = visibleNameToIndex.get(name);
        return slot != null && directEvalScope.isLexical(slot);
    }

    void declareVariables(Set<String> declarations, boolean strict) {
        for (String name : declarations) {
            Integer slot = localVarNameToIndex.get(name);
            if (slot != null) {
                if (!strict) {
                    if ((slot == functionNameLocalIndex || directEvalScope.isOuter(slot))
                            && !callerFrame.hasDynamicVarBindingAlias(name)) {
                        // A binding beyond the variable environment, a named function expression's own name or a
                        // parameter seen from the body of a function whose parameter list is not simple: the var is a
                        // new binding of the variable environment, which starts undefined. The body reads it from now
                        // on, and so do the functions it created, which share the local; those the parameter list
                        // created keep the binding they captured. An eval that declared it before made it the var.
                        callerFrame.detachParameterVarRef(slot);
                        callerFrame.getLocals()[slot] = JSUndefined.INSTANCE;
                        overlay.bind(name, JSUndefined.INSTANCE);
                        selfNameShadowed |= slot == functionNameLocalIndex;
                    }
                    callerFrame.setDynamicVarBindingAlias(name, slot);
                }
                continue;
            }
            JSValue existing = callerFrame.getDynamicVarBinding(name);
            JSValue initial = existing == null ? JSUndefined.INSTANCE : existing;
            overlay.bind(name, initial);
            if (!strict) {
                callerFrame.setDynamicVarBinding(name, initial);
                // The declaration is a new binding of the caller's variable environment, which the caller reads
                // from now on; an enclosing binding of the same name, captured for the eval, keeps its value.
                capturedVarOverlaySlots.remove(name);
            }
        }
    }

    boolean hasLocal(String name) {
        return localVarNameToIndex.containsKey(name);
    }

    /**
     * Whether the call is in the parameter list of a function whose parameter list is not simple.
     *
     * @return true when the eval's vars are not part of the body's variable environment
     */
    boolean isInParameterList() {
        return directEvalScope.isInParameterList();
    }

    private JSValue modifiedValue(String name, Set<String> strictDeclarations) {
        if (strictDeclarations != null && strictDeclarations.contains(name)) {
            return null;
        }
        PropertyKey key = PropertyKey.fromString(name);
        return global.has(key) ? global.get(key) : null;
    }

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

    void writeBack(Set<String> strictDeclarations) {
        JSValue[] locals = callerFrame.getLocals();
        visitLocals((slot, name, value) -> {
            // A nearer local shadows an inherited parameter-scope function. Only this frame's own name is immutable
            // here.
            if ((slot != functionNameLocalIndex || selfNameShadowed)
                    && !name.equals(activeOwnParameterScopeFunctionName)) {
                JSValue binding = modifiedValue(name, strictDeclarations);
                if (binding != null) {
                    locals[slot] = binding;
                }
            }
        });
        int selfCapture = callerBytecodeFunction.getSelfCaptureIndex();
        for (var capture : capturedVarOverlaySlots.entrySet()) {
            String name = capture.getKey();
            int slot = capture.getValue();
            if (slot != selfCapture && !inheritedParameterScopeFunctionNames.contains(name)) {
                JSValue binding = modifiedValue(name, strictDeclarations);
                if (binding != null) {
                    callerFrame.setVarRef(slot, binding);
                }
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
