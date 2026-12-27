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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.ASTNode;
import com.caoccao.qjs4j.compilation.ast.ModuleEntries;
import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;

import java.util.Map;
import java.util.Set;

/**
 * Compiles AST into bytecode.
 * <p>
 * This is the public facade that delegates to specialized compiler classes: {@link ExpressionCompiler},
 * {@link StatementCompiler}, {@link FunctionDeclarationCompiler}, {@link ClassElementCompiler},
 * {@link PatternCompiler}, {@link BytecodeEmitter}, and {@link CompilerAnalysis}. Shared compilation state is held in
 * {@link CompilerContext}.
 * <p>
 * Functions, classes, regular expressions and tagged-template strings arrays are engine objects created in a realm, and
 * the compiler creates them as it compiles, so a program that has any of them needs a context:
 * {@link #setContext(JSContext)}, whose runtime also supplies the options compilation follows, such as
 * {@link JSRuntimeOptions#isProperTailCalls()}. Without one, a program compiles only while it creates none of them, and
 * the first construct that would is a {@link JSCompilerException} naming it.
 */
public final class BytecodeCompiler {
    private final CompilerContext compilerContext;

    public BytecodeCompiler() {
        this(EvalSurroundings.NONE);
    }

    /**
     * @param surroundings
     *            what is around the call of the direct eval whose code this compiles
     */
    BytecodeCompiler(EvalSurroundings surroundings) {
        compilerContext = new CompilerContext(surroundings);
    }

    /**
     * @param moduleEntries
     *            what the module that this compiles imports
     */
    BytecodeCompiler(ModuleEntries moduleEntries) {
        compilerContext = new CompilerContext(moduleEntries);
    }

    /**
     * Compile an AST into bytecode.
     *
     * @param ast
     *            the AST to compile (must be a Program node)
     * @return the compiled bytecode
     */
    public Bytecode compile(ASTNode ast) {
        if (ast instanceof Program program) {
            compilerContext.directEvalCallOffsets = program.getDirectEvalCallOffsets();
            compilerContext.mayContainDirectEval = compilerContext.directEvalCallOffsets == null
                    || compilerContext.directEvalCallOffsets.length > 0;
            if (compilerContext.mayContainDirectEval) {
                compilerContext.captureForDirectEval();
                // Eval code can name any import, which the functions around it capture from the module's.
                program.getModuleEntries().imports().forEach(
                        binding -> compilerContext.captureResolver.resolveCapturedBindingIndex(binding.localName()));
            }
            if (!compilerContext.evalMode && !program.isModule()) {
                compilerContext.scriptConstants = program.getGlobalDeclarations().constDeclarations();
            }
            ProgramCompiler.compile(compilerContext, program);
        } else {
            throw new JSCompilerException("Expected Program node", ast);
        }

        int localCount;
        if (compilerContext.scopeManager.isEmpty()) {
            localCount = compilerContext.scopeManager.getMaxLocalCount();
        } else {
            localCount = compilerContext.scopeManager.currentScope().getLocalCount();
        }
        String[] localVarNames = compilerContext.scopeManager.getLocalVarNames();
        return compilerContext.emitter.build(localCount, localVarNames);
    }

    /** The slots of the variables of a module's top level, by name, or null when this compiled no module. */
    Map<String, Integer> getModuleVariables() {
        return compilerContext.moduleVariables;
    }

    /**
     * Give the function of eval code the hidden locals of its caller that the code captures, and the function of a
     * module the imports that it does.
     *
     * @param function
     *            the function made of the bytecode that {@link #compile(ASTNode)} returned
     */
    void initializeCaptures(JSBytecodeFunction function) {
        compilerContext.captureResolver.initializeTemplate(function);
    }

    /**
     * Set the names of the block-level functions that get no Annex B {@code var} binding, whatever the program
     * declares: in eval code, those a binding of the caller's stands in the way of.
     *
     * @param blockedAnnexBFunctionNames
     *            the names, or null for none
     */
    public void setBlockedAnnexBFunctionNames(Set<String> blockedAnnexBFunctionNames) {
        compilerContext.blockedAnnexBFunctionNames = blockedAnnexBFunctionNames != null
                ? blockedAnnexBFunctionNames
                : Set.of();
    }

    public void setClassFieldEvalContext(boolean classFieldEvalContext) {
        compilerContext.classFieldEvalContext = classFieldEvalContext;
    }

    public void setContext(JSContext context) {
        compilerContext.context = context;
    }

    public void setEvalMode(boolean evalMode) {
        compilerContext.evalMode = evalMode;
    }

    public void setPredeclareProgramLexicalsAsLocals(boolean predeclareProgramLexicalsAsLocals) {
        compilerContext.predeclareProgramLexicalsAsLocals = predeclareProgramLexicalsAsLocals;
    }

    public void setPrivateSymbols(Map<String, JSSymbol> privateSymbols) {
        compilerContext.privateSymbols = privateSymbols != null ? privateSymbols : Map.of();
    }

    /**
     * Set the original source code (used for extracting function source in toString()).
     */
    public void setSourceCode(String sourceCode) {
        compilerContext.sourceCode = sourceCode;
    }

    /**
     * Set the names of the eval code's functions whose declarations put them in the eval's variable object rather than
     * in a binding found by name.
     *
     * @param variableObjectFunctionNames
     *            the names
     * @see Compiler#setVariableObjectFunctionNames(Set)
     */
    public void setVariableObjectFunctionNames(Set<String> variableObjectFunctionNames) {
        compilerContext.variableObjectFunctionNames = variableObjectFunctionNames;
    }
}
