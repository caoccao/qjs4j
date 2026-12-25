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

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSStackFrame;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.StackFrame;

import java.util.*;

/** The global eval function, including direct-eval caller scope and cross-realm execution. */
public final class GlobalEval {
    private GlobalEval() {
    }

    /**
     * Whether a var of the eval code would redeclare a lexical binding of one of the frames from the caller to the
     * variable environment's (ES2024 EvalDeclarationInstantiation step 3.d).
     */
    private static boolean conflictsWithVar(List<EvalCallerBindings> varPathBindings, String name) {
        for (EvalCallerBindings bindings : varPathBindings) {
            if (bindings.conflictsWithVar(name)) {
                return true;
            }
        }
        return false;
    }

    /** The {@code SyntaxError} of a declaration that clashes with a lexical binding. */
    private static JSException createRedeclarationException(JSContext context, String name) {
        return new JSException(
                context.throwError("SyntaxError", "Identifier '" + name + "' has already been declared"));
    }

    /**
     * Evaluate the argument of a call to {@code eval}.
     *
     * @param realmContext
     *            the realm of the eval function, which the code runs in
     * @param callerContext
     *            the realm of the caller, which gets the exception
     * @param args
     *            the arguments
     * @param direct
     *            whether this is a direct eval, which the VM only makes in the running code's own realm
     * @return the completion value, or the argument when it is not a string
     */
    public static JSValue evaluate(JSContext realmContext, JSContext callerContext, JSValue[] args, boolean direct) {
        JSValue x = JSValue.argumentOrUndefined(args, 0);
        // If x is not a string, return it unchanged
        if (!(x instanceof JSString source)) {
            return x;
        }
        String filename = "<eval>";
        JSStackFrame callerStackFrame = callerContext.getCurrentStackFrame();
        if (callerStackFrame != null && callerStackFrame.filename() != null && !callerStackFrame.filename().isEmpty()) {
            filename = callerStackFrame.filename();
        }
        EvalCode evalCode = realmContext.evalRunner().prepare(source.value(), filename, direct);
        return direct
                ? evaluateDirect(realmContext, evalCode)
                : evaluateIndirect(realmContext, callerContext, evalCode);
    }

    /** PerformEval for a direct eval, whose code sees the bindings of the running function. */
    private static JSValue evaluateDirect(JSContext context, EvalCode evalCode) {
        StackFrame callerFrame = evalCode.getCallerFrame();
        JSBytecodeFunction callerFunction = (JSBytecodeFunction) callerFrame.getFunction();
        // The frame whose variable environment a var of sloppy eval code is in: the caller's, or the one the caller's
        // own vars are in when the caller is sloppy eval code too (ES2024 PerformEval step 16). A script has the
        // global object for one, and so has the code of an indirect eval.
        StackFrame varFrame = callerFrame.getVariableEnvironmentFrame();
        boolean varsInFunction = !varFrame.isProgram();
        // Null when the source has an early error, which running the code reports.
        Program.GlobalDeclarations declarations = evalCode.getDeclarations();
        EvalCallerBindings bindings = new EvalCallerBindings(callerFrame);
        // This eval's lexical environment, nested in the caller's when eval code created the caller. The compiled eval
        // code and every function created inside it carry it.
        JSEvalEnvironment environment = new JSEvalEnvironment(callerFunction.getEvalEnvironment());
        bindings.bindTo(environment, evalCode.getSource());
        // Annex B, changes to EvalDeclarationInstantiation: a block-level function that a binding of the caller's
        // stands in the way of gets no var binding, where an explicit var is a SyntaxError.
        Set<String> blockedAnnexBFunctionNames = Set.of();
        // The functions among the vars that a simple catch parameter around the call hides from the eval code (Annex
        // B.3.4), which go in the eval's variable object.
        Set<String> variableObjectFunctionNames = Set.of();
        try {
            // The vars of strict eval code are its own. The condition is on the strictness of the *eval code*, not of
            // the caller: a direct eval in strict code is strict by inheritance.
            if (declarations != null && !evalCode.isStrict()) {
                Set<String> varNames = declarations.varDeclarations();
                // EvalDeclarationInstantiation: check if eval code in a parameter list declares "var arguments". Per
                // QuickJS add_arguments_arg(), a lexical "arguments" binding exists in the argument scope when the
                // parameter list is not simple (non-strict mode), preventing eval from redeclaring it. An eval in the
                // body declares a var of the body that shadows it.
                if (bindings.isInParameterList() && varNames.contains(JSKeyword.ARGUMENTS)
                        && !declarations.annexBFunctionDeclarations().contains(JSKeyword.ARGUMENTS)
                        && (!callerFunction.isArrow() || callerFunction.hasArgumentsParameterBinding())) {
                    throw createRedeclarationException(context, JSKeyword.ARGUMENTS);
                }
                // The bindings of the frames from the caller to the variable environment's: a var may not redeclare a
                // lexical binding of any, and takes no catch parameter's name over in any.
                List<EvalCallerBindings> varPathBindings = List.of(bindings);
                if (varFrame != callerFrame) {
                    varPathBindings = new ArrayList<>(varPathBindings);
                    StackFrame frame = callerFrame;
                    do {
                        frame = frame.getCaller();
                        varPathBindings.add(new EvalCallerBindings(frame));
                    } while (frame != varFrame);
                }
                blockedAnnexBFunctionNames = findBlockedAnnexBFunctions(context, declarations, varPathBindings,
                        varsInFunction, ((JSBytecodeFunction) varFrame.getFunction()).getScriptLexicalNames());
                if (!blockedAnnexBFunctionNames.isEmpty()) {
                    varNames = new LinkedHashSet<>(varNames);
                    varNames.removeAll(blockedAnnexBFunctionNames);
                }
                variableObjectFunctionNames = findVariableObjectFunctions(declarations, varNames, varPathBindings);
                if (varsInFunction) {
                    varPathBindings.get(varPathBindings.size() - 1).declareVariables(varNames);
                }
            }
            JSValue result = context.evalRunner().evalPrepared(evalCode, environment, blockedAnnexBFunctionNames,
                    variableObjectFunctionNames);
            JSObject variableObject = environment.peekVariableObject();
            if (variableObject != null) {
                initializeVariableObjectFunctions(context, variableObjectFunctionNames, variableObject,
                        varsInFunction ? varFrame : null);
            }
            return result == null || context.hasPendingException() ? JSUndefined.INSTANCE : result;
        } catch (JSException e) {
            // The caller's VM sees the exception on the context.
            context.setPendingException(e.getErrorValue());
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * Evaluate code for the host as a direct eval of the running function, or as an indirect one when none runs.
     *
     * @see JSContext#evalDirect(String, String, boolean)
     */
    public static JSValue evaluateDirect(JSContext context, String source, String filename,
            boolean inheritedStrictMode) {
        EvalCode evalCode = new EvalCode(context, source == null ? "" : source, filename, false,
                EvalCode.Kind.DIRECT_EVAL, inheritedStrictMode);
        JSValue result = evalCode.getCallerFrame() != null
                ? evaluateDirect(context, evalCode)
                : evaluateIndirect(context, context, evalCode);
        if (context.hasPendingException()) {
            throw new JSException(context.takePendingException());
        }
        return result;
    }

    /**
     * PerformEval for an indirect eval. Its code is global code of the realm: it sees nothing of the caller, and the
     * global object is its variable environment. No lexical environment of an eval is recorded with it, so the
     * functions it creates resolve their free names as those of a script do.
     */
    private static JSValue evaluateIndirect(JSContext context, JSContext callerContext, EvalCode evalCode) {
        try {
            JSValue result = context.evalRunner().evalPrepared(evalCode, null, Set.of(), Set.of());
            if (result == null || context.hasPendingException()) {
                callerContext.setPendingException(context.takePendingException());
                return JSUndefined.INSTANCE;
            }
            return result;
        } catch (JSException e) {
            // Propagate exception to the caller's context so the caller's VM sees it
            context.clearPendingException();
            callerContext.setPendingException(e.getErrorValue());
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * EvalDeclarationInstantiation step 3 for sloppy eval code: none of its vars may redeclare a lexical binding
     * between the call and the variable environment. {@link EvalRunner} checks the global ones, which are an error for
     * a block-level function too, as in V8, unless the script that calls eval declares them.
     *
     * @param varPathBindings
     *            the bindings of the frames from the caller to the variable environment's
     * @param varsInFunction
     *            whether the variable environment is a function's
     * @param scriptLexicalNames
     *            the lexical declarations of the script whose code this is in the end, when it is a script's
     * @return the names of block-level functions that such a binding stands in the way of
     */
    private static Set<String> findBlockedAnnexBFunctions(JSContext context, Program.GlobalDeclarations declarations,
            List<EvalCallerBindings> varPathBindings, boolean varsInFunction, Set<String> scriptLexicalNames) {
        Set<String> blockedNames = Set.of();
        for (String name : declarations.varDeclarations()) {
            boolean annexB = declarations.annexBFunctionDeclarations().contains(name);
            // In a parameter list that is not simple, the parameters themselves are lexical bindings.
            if (!(varsInFunction && JSKeyword.ARGUMENTS.equals(name)) && conflictsWithVar(varPathBindings, name)
                    || annexB && scriptLexicalNames.contains(name)) {
                if (!annexB) {
                    throw createRedeclarationException(context, name);
                }
                if (blockedNames.isEmpty()) {
                    blockedNames = new HashSet<>();
                }
                blockedNames.add(name);
            }
        }
        return blockedNames;
    }

    /** The functions among the vars that a simple catch parameter of one of the frames has the name of. */
    private static Set<String> findVariableObjectFunctions(Program.GlobalDeclarations declarations,
            Set<String> varNames, List<EvalCallerBindings> varPathBindings) {
        Set<String> functionNames = Set.of();
        for (String name : varNames) {
            if ((declarations.functionDeclarations().contains(name)
                    || declarations.annexBFunctionDeclarations().contains(name))
                    && isCatchParameter(varPathBindings, name)) {
                if (functionNames.isEmpty()) {
                    functionNames = new HashSet<>();
                }
                functionNames.add(name);
            }
        }
        return functionNames;
    }

    /**
     * Give the functions the eval code put in its variable object, as a simple catch parameter around the call hid
     * their var bindings from it, to those bindings, which the eval created in the variable environment.
     *
     * @param names
     *            the names of the functions
     * @param variableObject
     *            the eval's variable object
     * @param varFrame
     *            the frame whose variable environment the bindings are in, or null for global variables
     */
    private static void initializeVariableObjectFunctions(JSContext context, Set<String> names, JSObject variableObject,
            StackFrame varFrame) {
        for (String name : names) {
            JSPropertyKey key = JSPropertyKey.fromString(name);
            if (variableObject.getOwnPropertyDescriptor(key) == null) {
                continue;
            }
            if (varFrame != null) {
                varFrame.setDynamicVarBinding(name, variableObject.get(key));
            } else {
                context.getGlobalObject().set(key, variableObject.get(key));
            }
        }
    }

    /** Whether a simple catch parameter of one of the frames has a name (Annex B.3.4). */
    private static boolean isCatchParameter(List<EvalCallerBindings> varPathBindings, String name) {
        for (EvalCallerBindings bindings : varPathBindings) {
            if (bindings.isCatchParameter(name)) {
                return true;
            }
        }
        return false;
    }
}
