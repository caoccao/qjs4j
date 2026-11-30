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

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.error.JSStackFrame;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.StackFrame;

import java.util.*;

/** The global eval function, including direct-eval caller scope and cross-realm execution. */
final class GlobalEval {
    private GlobalEval() {
    }

    static JSValue evaluate(JSContext realmContext, JSContext callerContext, JSValue[] args,
            boolean forceDirectEvalCall) {
        JSValue x = JSValue.argumentOrUndefined(args, 0);

        // If x is not a string, return it unchanged
        if (!(x instanceof JSString)) {
            return x;
        }

        String code = ((JSString) x).value();
        boolean isDirectEvalCall = forceDirectEvalCall;
        boolean isSameRealm = (realmContext == callerContext);
        boolean shouldUseCallerFrameSemantics = isDirectEvalCall && isSameRealm;

        // Scope overlay: capture enclosing function's local variables onto the global
        // object so that eval code's GET_VAR/PUT_VAR can access them.
        StackFrame callerFrame = callerContext.getVirtualMachine().getCurrentFrame();
        boolean hasSameRealmCallerFrame = isSameRealm && callerFrame != null;
        // Eval is "inside a function" only if same-realm and the callerFrame is NOT the top-level program.
        boolean isEvalInFunction = shouldUseCallerFrameSemantics && hasSameRealmCallerFrame
                && callerFrame.getFunction() instanceof JSBytecodeFunction && callerFrame.getCaller() != null;
        boolean shouldOverlayLocals = isEvalInFunction;
        boolean shouldOverlayTopLevelLexicals = shouldUseCallerFrameSemantics && hasSameRealmCallerFrame
                && !isEvalInFunction && callerFrame.getFunction() instanceof JSBytecodeFunction;
        boolean inheritedStrictMode = shouldUseCallerFrameSemantics && callerFrame != null
                && callerFrame.getFunction() instanceof JSBytecodeFunction bytecodeFunction
                && bytecodeFunction.isStrict();
        EvalCallerBindings bindings = null;
        Set<String> evalVarDeclarations = null;
        Set<String> evalLexDeclarations = null;
        Set<String> evalFunctionDeclarations = null;
        Set<String> evalAnnexBFunctionDeclarations = Set.of();
        // Annex B, changes to EvalDeclarationInstantiation: a block-level function that a binding of the caller's
        // stands in the way of gets no var binding, where an explicit var is a SyntaxError.
        Set<String> blockedAnnexBFunctionNames = Set.of();
        boolean parsedEvalDeclarations = false;
        boolean evalCodeStrict = inheritedStrictMode;
        boolean overlayStatePushed = false;
        JSObject global = realmContext.getGlobalObject();
        JSBytecodeFunction callerBytecodeFunction = callerFrame != null
                && callerFrame.getFunction() instanceof JSBytecodeFunction bytecodeFunction ? bytecodeFunction : null;
        // When eval runs inside a function, snapshot global property names so we can
        // clean up var/function bindings that should be function-scoped (not global).
        Set<String> globalKeysBefore = null;
        if (hasSameRealmCallerFrame) {
            globalKeysBefore = new HashSet<>();
            for (PropertyKey propertyKey : global.ownPropertyKeys()) {
                if (propertyKey.isString()) {
                    globalKeysBefore.add(propertyKey.asString());
                }
            }
        }
        if ((shouldOverlayLocals || shouldOverlayTopLevelLexicals) && callerBytecodeFunction != null
                && callerBytecodeFunction.getBytecode().getLocalVarNames() != null) {
            bindings = new EvalCallerBindings(global, callerFrame, callerBytecodeFunction);
            bindings.bindLocals(callerContext, code, shouldOverlayTopLevelLexicals);
            if (shouldOverlayLocals) {
                bindings.bindEnclosingScopes();
            }
        }
        // A call in the parameter list of a function whose parameter list is not simple, whose vars are not the body's.
        boolean evalInParameterList = bindings != null && bindings.isInParameterList();

        // This eval's lexical environment, nested in the caller's when the caller is itself eval code. The
        // compiled eval code and every function created inside it carry it; only they may consult the overlay.
        JSEvalEnvironment evalEnvironment = new JSEvalEnvironment(
                callerFrame != null && callerFrame.getFunction() != null
                        ? callerFrame.getFunction().getEvalEnvironment()
                        : null);
        realmContext.setPendingDirectEvalEnvironment(evalEnvironment);
        if (bindings != null) {
            bindings.push(evalEnvironment);
            overlayStatePushed = true;
        }

        try {
            if (hasSameRealmCallerFrame) {
                try {
                    Compiler evalCompiler = new Compiler(code, "<eval>").setContext(realmContext);
                    Program evalAst = evalCompiler.parse(false);
                    Program.GlobalDeclarations globalDeclarations = evalAst.getGlobalDeclarations();
                    evalVarDeclarations = globalDeclarations.varDeclarations();
                    evalLexDeclarations = globalDeclarations.lexicalDeclarations();
                    evalFunctionDeclarations = globalDeclarations.functionDeclarations();
                    evalAnnexBFunctionDeclarations = globalDeclarations.annexBFunctionDeclarations();
                    parsedEvalDeclarations = true;
                    evalCodeStrict = evalCodeStrict || evalAst.isStrict();
                } catch (JSCompilerException | JSErrorException ignored) {
                    // Parse error in eval code - let the normal eval path report it.
                }
            }

            // EvalDeclarationInstantiation: check if eval code in a parameter list declares "var arguments". Per
            // QuickJS
            // add_arguments_arg(), a lexical "arguments" binding exists in the argument scope when the parameter list
            // is not simple (non-strict mode), preventing eval from redeclaring it. An eval in the body declares a var
            // of the body that shadows it.
            if (evalInParameterList && !evalCodeStrict && parsedEvalDeclarations
                    && evalVarDeclarations.contains("arguments")) {
                if (!callerBytecodeFunction.isArrow() || callerBytecodeFunction.hasArgumentsParameterBinding()) {
                    throw new JSException(
                            realmContext.throwError("SyntaxError", "Identifier 'arguments' has already been declared"));
                }
            }
            // EvalDeclarationInstantiation step 5 is conditioned on the strictness of the
            // *eval code*, not of the caller. A direct eval in a strict function is strict by
            // inheritance and is already excluded by !evalCodeStrict; an indirect eval is
            // never strict by inheritance, so testing the caller's strictness here silently
            // dropped the global-lexical collision check for `(0,eval)('var x')` written
            // inside a strict script.
            if (hasSameRealmCallerFrame && !evalCodeStrict && parsedEvalDeclarations && evalVarDeclarations != null) {
                for (String declarationName : evalVarDeclarations) {
                    if (isEvalInFunction && JSKeyword.ARGUMENTS.equals(declarationName)
                            && callerBytecodeFunction != null) {
                        continue;
                    }
                    if (callerBytecodeFunction != null && callerBytecodeFunction.isArrow()
                            && JSKeyword.ARGUMENTS.equals(declarationName)
                            && !callerBytecodeFunction.hasArgumentsParameterBinding()) {
                        continue;
                    }
                    // An indirect eval's variable environment is the global environment
                    // wherever the call appears, so the global-lexical collision check applies
                    // even when the calling frame is a function. Only a direct eval has to be
                    // at top level for that to be true.
                    if (callerFrame != null && (!isDirectEvalCall || callerFrame.getCaller() == null)
                            && callerContext.hasGlobalLexDeclaration(declarationName)) {
                        throw new JSException(realmContext.throwError("SyntaxError",
                                "Identifier '" + declarationName + "' has already been declared"));
                    }
                    // A lexical binding of the caller's between the call and the eval's variable environment: in a
                    // parameter list that is not simple, the parameters themselves.
                    if (bindings != null && bindings.conflictsWithVar(declarationName)) {
                        if (evalAnnexBFunctionDeclarations.contains(declarationName)) {
                            if (blockedAnnexBFunctionNames.isEmpty()) {
                                blockedAnnexBFunctionNames = new HashSet<>();
                            }
                            blockedAnnexBFunctionNames.add(declarationName);
                            continue;
                        }
                        throw new JSException(realmContext.throwError("SyntaxError",
                                "Identifier '" + declarationName + "' has already been declared"));
                    }
                }
            }

            if (isEvalInFunction && parsedEvalDeclarations && evalVarDeclarations != null && bindings != null) {
                Set<String> declaredVarNames = evalVarDeclarations;
                if (!blockedAnnexBFunctionNames.isEmpty()) {
                    declaredVarNames = new LinkedHashSet<>(evalVarDeclarations);
                    declaredVarNames.removeAll(blockedAnnexBFunctionNames);
                }
                bindings.declareVariables(declaredVarNames, evalCodeStrict);
            }

            if (!isDirectEvalCall && !evalCodeStrict && parsedEvalDeclarations) {
                if (evalFunctionDeclarations != null) {
                    Map<String, PropertyDescriptor> existingFunctionDescriptors = new HashMap<>();
                    for (String functionDeclarationName : evalFunctionDeclarations) {
                        existingFunctionDescriptors.put(functionDeclarationName,
                                GlobalFunctionBindings.checkFunction(global, functionDeclarationName));
                    }
                    for (String functionDeclarationName : evalFunctionDeclarations) {
                        GlobalFunctionBindings.prepareEvalFunction(global, functionDeclarationName,
                                existingFunctionDescriptors.get(functionDeclarationName));
                    }
                }
                if (evalVarDeclarations != null) {
                    GlobalFunctionBindings.checkEvalVars(global, evalVarDeclarations, evalFunctionDeclarations);
                }
            }

            JSGlobalObject.EvalOverlaySnapshot suspendedOverlaySnapshot = null;
            if (!isDirectEvalCall) {
                suspendedOverlaySnapshot = realmContext.suspendEvalOverlays();
                realmContext.pushEvalOverlayLookupSuppression();
            }
            String evalFilename = "<eval>";
            JSStackFrame callerStackFrame = callerContext.getCurrentStackFrame();
            if (callerStackFrame != null && callerStackFrame.filename() != null
                    && !callerStackFrame.filename().isEmpty()) {
                evalFilename = callerStackFrame.filename();
            }
            JSValue result = isDirectEvalCall
                    ? realmContext.evalDirectInternal(code, evalFilename, inheritedStrictMode,
                            blockedAnnexBFunctionNames)
                    : realmContext.evalIndirectInternal(code, evalFilename);
            if (!isDirectEvalCall) {
                realmContext.popEvalOverlayLookupSuppression();
            }
            if (suspendedOverlaySnapshot != null) {
                realmContext.resumeEvalOverlays(suspendedOverlaySnapshot);
            }
            if (result == null) {
                JSValue error = realmContext.getPendingException();
                if (error != null) {
                    realmContext.clearPendingException();
                    callerContext.setPendingException(error);
                }
                return JSUndefined.INSTANCE;
            }

            if (bindings != null) {
                bindings.writeBack(evalCodeStrict ? evalVarDeclarations : null);
            }
            if (isEvalInFunction && !evalCodeStrict && parsedEvalDeclarations && evalVarDeclarations != null
                    && callerFrame != null) {
                for (String declarationName : evalVarDeclarations) {
                    if (bindings != null && bindings.hasLocal(declarationName)) {
                        continue;
                    }
                    PropertyKey key = PropertyKey.fromString(declarationName);
                    if (global.has(key)) {
                        callerFrame.setDynamicVarBinding(declarationName, global.get(key));
                    }
                }
            }

            if (!isDirectEvalCall && !evalCodeStrict && evalFunctionDeclarations != null) {
                GlobalFunctionBindings.finish(global, evalFunctionDeclarations, true);
            }

            return result;
        } catch (JSException e) {
            // Propagate exception to the caller's context so the caller's VM sees it
            callerContext.setPendingException(e.getErrorValue());
            return JSUndefined.INSTANCE;
        } finally {
            if (bindings != null) {
                boolean keepGlobalVars = callerFrame != null && callerFrame.getCaller() == null && !evalCodeStrict
                        && parsedEvalDeclarations;
                bindings.overlay.restore(keepGlobalVars ? evalVarDeclarations : null, callerContext);
            }
            // Clean up eval-created bindings that should be function-scoped (not global).
            // Per ES2024 B.3.3.3, var/function declarations in eval inside a function
            // go to the function's variable environment, not the global.
            if (hasSameRealmCallerFrame && globalKeysBefore != null && parsedEvalDeclarations
                    && evalVarDeclarations != null && (isEvalInFunction || evalCodeStrict)) {
                for (String declarationName : evalVarDeclarations) {
                    if (globalKeysBefore.contains(declarationName)) {
                        continue;
                    }
                    if (bindings != null && bindings.hasLocal(declarationName)) {
                        continue;
                    }
                    global.delete(PropertyKey.fromString(declarationName));
                }
            }
            if (globalKeysBefore != null && parsedEvalDeclarations && evalLexDeclarations != null) {
                for (String declarationName : evalLexDeclarations) {
                    if (globalKeysBefore.contains(declarationName)) {
                        continue;
                    }
                    global.delete(PropertyKey.fromString(declarationName));
                }
            }
            if (overlayStatePushed) {
                realmContext.popEvalOverlay();
            }
            // For an eval in a parameter list, eval-created vars need to persist on the global object so closures
            // created in parameter defaults can see them. Per spec, these vars go into the parameter scope's var
            // environment, which closures in defaults close over. An eval in the body declares vars of the body, which
            // those closures do not see.
            if (evalInParameterList && !evalCodeStrict && parsedEvalDeclarations) {
                for (String declarationName : evalVarDeclarations) {
                    if (bindings.hasLocal(declarationName)) {
                        continue;
                    }
                    JSValue dynValue = callerFrame.getDynamicVarBinding(declarationName);
                    if (dynValue != null) {
                        global.set(PropertyKey.fromString(declarationName), dynValue);
                    }
                }
            }
        }
    }

}
