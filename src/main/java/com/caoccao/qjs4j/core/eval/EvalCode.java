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

import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.Arrays;
import java.util.Set;

/**
 * Source on its way to the function that runs it. The settings it parses and compiles with are fixed when this is
 * created; a direct eval takes them from the frame that calls eval.
 * <p>
 * One parse serves the names the source declares and its bytecode, and none is needed when the realm still has its
 * code. Two rare cases parse again: a source with an early error, to report it, and a source the realm has the code of
 * when the caller's bindings stand in the way of some of its functions.
 */
final class EvalCode {
    /** The frame a direct eval sees the bindings of, or null for any other code. */
    private final StackFrame callerFrame;
    private CompiledCode compiled;
    private final Compiler compiler;
    private final JSContext context;
    /** What the bindings the code sees depend on: the caller's locals in scope at the call; null without a caller. */
    private final DirectEvalScope creationScope;
    private final String filename;
    private final Compiler.CacheKey key;
    private final Kind kind;
    private final boolean module;
    private final boolean newTargetAllowed;
    private Program program;
    private final String source;
    private final boolean superCallAllowed;
    private final boolean superPropertyAllowed;

    /**
     * @param context
     *            the realm the code runs in
     * @param source
     *            the source
     * @param filename
     *            the name the code gives as its own
     * @param module
     *            whether the source is a module
     * @param kind
     *            what the code is evaluated as
     * @param inheritedStrictMode
     *            whether the caller of a direct eval is strict
     */
    EvalCode(JSContext context, String source, String filename, boolean module, Kind kind,
            boolean inheritedStrictMode) {
        this.context = context;
        this.source = source;
        this.filename = filename;
        this.module = module;
        this.kind = kind;
        compiler = new Compiler(source, filename).setContext(context);
        callerFrame = kind == Kind.DIRECT_EVAL ? context.getVirtualMachine().getCurrentFrame() : null;
        boolean newTarget = false;
        boolean superCall = false;
        boolean superProperty = false;
        if (kind == Kind.DIRECT_EVAL || kind == Kind.INDIRECT_EVAL) {
            // Per QuickJS, eval code has is_eval=true which prevents top-level return.
            compiler.setEval(true);
            // Eval code has a lexical environment of its own, whose bindings do not leak.
            compiler.setPredeclareProgramLexicalsAsLocals(true);
        } else if (kind == Kind.LOCAL_SCRIPT) {
            compiler.setPredeclareProgramLexicalsAsLocals(true);
        }
        DirectEvalScope scope = null;
        if (callerFrame != null) {
            JSBytecodeFunction caller = (JSBytecodeFunction) callerFrame.getFunction();
            boolean classInitializer = isInClassInitializer(caller.getBytecode(), callerFrame.getProgramCounter());
            newTarget = caller.isNewTargetAllowed();
            // Arrow functions inherit super binding from their enclosing method.
            // Following QuickJS: eval inherits super_allowed from the calling function
            // regardless of whether it is an arrow function or not.
            superProperty = caller.getHomeObject() != null;
            // Per QuickJS: direct eval inherits super_call_allowed from the calling function.
            // This is true for derived constructors, arrows inside derived constructors,
            // and nested eval that already has super call allowed. Eval in a class field initializer applies the
            // "outside constructor" rules (ES2024 19.2.1.1), so super() is a SyntaxError there.
            superCall = !classInitializer && (caller.isDerivedConstructor()
                    || caller.isArrow() && callerFrame.getDerivedThisRef() != null || caller.isEvalSuperCallAllowed());
            compiler.setEvalPrivateSymbols(EvalRunner.collectEvalPrivateSymbols(caller));
            inheritedStrictMode |= caller.isStrict() || context.isStrictMode();
            compiler.setClassFieldEval(classInitializer);
            scope = caller.getBytecode().getMetadata().getDirectEvalScope(callerFrame.getProgramCounter());
            compiler.setEvalSurroundings(scope.getSurroundings());
        }
        if (kind == Kind.DIRECT_EVAL) {
            compiler.setInheritedStrictMode(inheritedStrictMode);
            compiler.setEvalContextFlags(superProperty, newTarget, superCall);
        }
        creationScope = scope;
        newTargetAllowed = newTarget;
        superCallAllowed = superCall;
        superPropertyAllowed = superProperty;
        key = module ? null : compiler.getCacheKey(scope);
    }

    /**
     * The variable that a hidden local around the call of a direct eval is, which the caller has or has captured.
     *
     * @param name
     *            the name of the local
     * @return the variable
     */
    private VarRef captureVariable(String name) {
        JSBytecodeFunction caller = (JSBytecodeFunction) callerFrame.getFunction();
        String[] localNames = caller.getBytecode().getLocalVarNames();
        for (int local : creationScope.getLocalIndexes()) {
            if (name.equals(localNames[local])) {
                return callerFrame.getOrCreateLocalVarRef(local);
            }
        }
        return caller.getVarRefs()[Arrays.asList(caller.getCapturedVarNames()).indexOf(name)];
    }

    /**
     * The code, compiled or found.
     *
     * @param blockedAnnexBFunctionNames
     *            the names of block-level functions that get no {@code var} binding, as a binding of the caller's is in
     *            the way
     * @param variableObjectFunctionNames
     *            the names of functions that go in the eval's variable object, as a simple catch parameter of the
     *            caller's hides their var bindings
     * @return the code
     */
    CompiledCode compile(Set<String> blockedAnnexBFunctionNames, Set<String> variableObjectFunctionNames) {
        // The names depend on the bindings the caller has during this call.
        boolean reusable = blockedAnnexBFunctionNames.isEmpty() && variableObjectFunctionNames.isEmpty();
        if (reusable) {
            find();
            if (compiled != null) {
                return compiled;
            }
        }
        compiler.setBlockedAnnexBFunctionNames(blockedAnnexBFunctionNames);
        compiler.setVariableObjectFunctionNames(variableObjectFunctionNames);
        Compiler.CompileResult result = program == null ? compiler.compile(module) : compiler.compile(program);
        program = result.ast();
        CompiledCode code = new CompiledCode(result);
        if (creationScope != null) {
            // The caller's bindings the code sees, which the functions it creates keep seeing after it returns.
            code.setCreationScope(creationScope);
        }
        if (reusable) {
            context.getCompilationCache().add(key, code);
        }
        return code;
    }

    /** Whether a module, which {@link #compile(Set, Set)} has compiled, has a top-level await. */
    boolean containsAwait() {
        return program.containsAwait();
    }

    /**
     * The function that runs the code once.
     *
     * @param code
     *            what {@link #compile(Set, Set)} returned
     * @return the function, with the variables around the call that the code captures
     */
    JSBytecodeFunction createFunction(CompiledCode code) {
        String[] captures = code.getCapturedNames();
        if (captures == null) {
            return code.createFunction();
        }
        VarRef[] variables = new VarRef[captures.length];
        Arrays.setAll(variables, i -> captureVariable(captures[i]));
        return code.createFunction(variables);
    }

    private void find() {
        if (compiled == null && program == null) {
            compiled = context.getCompilationCache().find(key);
        }
    }

    StackFrame getCallerFrame() {
        return callerFrame;
    }

    /**
     * The names the code declares at its top level.
     *
     * @return the names, or null when the source has an early error, which {@link #compile(Set, Set)} reports
     */
    Program.GlobalDeclarations getDeclarations() {
        find();
        if (compiled != null) {
            return compiled.getDeclarations();
        }
        if (program == null) {
            try {
                program = compiler.parse(module);
            } catch (JSCompilerException | JSErrorException ignored) {
                return null;
            }
        }
        return program.getGlobalDeclarations();
    }

    String getFilename() {
        return filename;
    }

    Kind getKind() {
        return kind;
    }

    String getSource() {
        return source;
    }

    boolean isNewTargetAllowed() {
        return newTargetAllowed;
    }

    /** Whether the code is strict, by its own directive or its caller's. {@link #getDeclarations()} has found it. */
    boolean isStrict() {
        return compiled != null ? compiled.isStrict() : program.isStrict();
    }

    boolean isSuperCallAllowed() {
        return superCallAllowed;
    }

    boolean isSuperPropertyAllowed() {
        return superPropertyAllowed;
    }

    /** Set the name that the code declares an anonymous default export function under, or null for none. */
    void setDefaultExportFunctionName(String name) {
        compiler.setDefaultExportFunctionName(name);
    }

    /** Whether the call of a direct eval is in a class field initializer or a static block, as its instruction says. */
    private static boolean isInClassInitializer(Bytecode code, int pc) {
        int flags = switch (Opcode.decode(code.getInstructions()[pc])) {
            case APPLY_EVAL -> code.readU16(pc + 1);
            case EVAL -> code.readU16(pc + 3);
            default -> 0;
        };
        return (flags & BytecodeOperands.EVAL_FLAG_CLASS_FIELD_INITIALIZER) != 0;
    }

    /** What a source is evaluated as. */
    enum Kind {
        /** An eval that sees the bindings of the running function. */
        DIRECT_EVAL,
        /** An eval that sees the global scope only. */
        INDIRECT_EVAL,
        /** A script whose top-level lexical bindings are its own. */
        LOCAL_SCRIPT,
        /** Any other script, or a module. */
        PROGRAM
    }
}
