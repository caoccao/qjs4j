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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.ast.Statement;
import com.caoccao.qjs4j.compilation.ast.VariableDeclaration;
import com.caoccao.qjs4j.compilation.ast.VariableKind;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.parser.Parser;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Main compiler interface that integrates the entire compilation pipeline.
 * <p>
 * Pipeline: JavaScript Source → Lexer → Tokens → Parser → AST → BytecodeCompiler → Bytecode
 */
public final class Compiler {
    private static final String MAXIMUM_CALL_STACK_SIZE_EXCEEDED = "Maximum call stack size exceeded";
    private Set<String> blockedAnnexBFunctionNames;
    private boolean classFieldEval;
    private JSContext context;
    private String defaultExportFunctionName;
    private boolean evalAllowNewTarget;
    private boolean evalAllowSuperCall;
    private boolean evalAllowSuperProperty;
    private Map<String, JSSymbol> evalPrivateSymbols;
    private EvalSurroundings evalSurroundings;
    private final String fileName;
    private boolean inheritedStrictMode;
    private boolean isEval; // true if compiling eval code
    private boolean predeclareProgramLexicalsAsLocals;
    private final String source;
    private Set<String> variableObjectFunctionNames;

    public Compiler(String source, String fileName) {
        if (source == null) {
            throw new JSCompilerException("Source code cannot be null");
        }
        this.source = source;
        this.fileName = fileName;
        this.evalAllowNewTarget = false;
        this.evalAllowSuperCall = false;
        this.evalAllowSuperProperty = false;
        this.inheritedStrictMode = false;
        this.isEval = false;
        this.evalPrivateSymbols = Map.of();
        this.evalSurroundings = EvalSurroundings.NONE;
        this.predeclareProgramLexicalsAsLocals = false;
        this.blockedAnnexBFunctionNames = Set.of();
        this.variableObjectFunctionNames = Set.of();
    }

    /**
     * Compile JavaScript source code into executable bytecode.
     *
     * @param isModule
     *            true to compile as ES6 module (always strict), false for script
     * @return A CompileResult containing the bytecode function and parsed AST
     * @throws JSCompilerException
     *             if compilation fails
     */
    public CompileResult compile(boolean isModule) {
        Program ast;
        try {
            ast = parse(isModule);
        } catch (JSCompilerException | JSErrorException e) {
            throw e;
        } catch (Exception e) {
            throw createUnexpectedException(e, null);
        }
        return compile(ast);
    }

    /**
     * Compile what {@link #parse(boolean)} of this compiler returned, for a caller that needs to know what the source
     * declares before it can say how to compile it.
     *
     * @param ast
     *            the program
     * @return the bytecode function and the program
     * @throws JSCompilerException
     *             if compilation fails
     */
    public CompileResult compile(Program ast) {
        boolean isModule = ast.isModule();
        try {
            validateTopLevelUsingDeclarations(ast, isModule);
            BytecodeCompiler compiler = new BytecodeCompiler(evalSurroundings);
            compiler.setContext(context);
            compiler.setSourceCode(source);
            compiler.setDefaultExportFunctionName(defaultExportFunctionName);
            compiler.setPredeclareProgramLexicalsAsLocals(predeclareProgramLexicalsAsLocals);
            if (isEval) {
                compiler.setEvalMode(true);
            }
            if (!evalPrivateSymbols.isEmpty()) {
                compiler.setPrivateSymbols(evalPrivateSymbols);
            }
            if (classFieldEval) {
                compiler.setClassFieldEvalContext(true);
            }
            compiler.setBlockedAnnexBFunctionNames(blockedAnnexBFunctionNames);
            compiler.setVariableObjectFunctionNames(variableObjectFunctionNames);
            Bytecode bytecode = compiler.compile(ast);
            String name = fileName != null ? fileName : (isModule ? "<module>" : "<script>");
            boolean strict = isModule || ast.isStrict();
            JSBytecodeFunction func = new JSBytecodeFunction(context, bytecode, name, 0, JSValue.NO_ARGS, null, true,
                    false, false, false, strict, null);
            compiler.initializeCaptures(func);
            func.setProgram(true);
            if (!isModule && !isEval) {
                func.setScriptLexicalNames(ast.getGlobalDeclarations().lexicalDeclarations());
            }
            return new CompileResult(func, ast);
        } catch (JSCompilerException | JSErrorException e) {
            throw e;
        } catch (StackOverflowError e) {
            throw createStackOverflowException();
        } catch (Exception e) {
            throw createUnexpectedException(e, ast);
        }
    }

    /**
     * What the code of this script or eval depends on, as the key of a cache that keeps compiled code: the source and
     * every setting that changes how it parses or compiles. The caller adds what it knows of the place the code is for.
     *
     * @param site
     *            the place, compared by {@code equals}, or null when the code does not depend on any
     * @return the key, or null when the code depends on private names of the class a direct eval is in, which each
     *         evaluation of the class creates anew
     */
    public CacheKey getCacheKey(Object site) {
        if (!evalPrivateSymbols.isEmpty()) {
            return null;
        }
        JSRuntimeOptions options = context.getRuntime().getOptions();
        int settings = (isEval ? 1 : 0) | (classFieldEval ? 1 << 1 : 0) | (evalAllowNewTarget ? 1 << 2 : 0)
                | (evalAllowSuperCall ? 1 << 3 : 0) | (evalAllowSuperProperty ? 1 << 4 : 0)
                | (inheritedStrictMode ? 1 << 5 : 0) | (predeclareProgramLexicalsAsLocals ? 1 << 6 : 0)
                | (options.isDecoratorsEnabled() ? 1 << 7 : 0) | (options.isProperTailCalls() ? 1 << 8 : 0);
        return new CacheKey(source, fileName, settings, site);
    }

    /**
     * Parse JavaScript source code into an AST (without bytecode compilation). Useful for static analysis, code
     * transformation, etc.
     *
     * @param isModule
     *            the is module
     * @return The parsed AST Program node
     * @throws JSCompilerException
     *             if parsing fails
     */
    public Program parse(boolean isModule) {
        Lexer lexer = new Lexer(source);
        Parser parser = new Parser(lexer, isModule, isEval, inheritedStrictMode, evalAllowSuperProperty,
                evalAllowNewTarget, evalAllowSuperCall,
                evalPrivateSymbols.isEmpty() ? Set.of() : evalPrivateSymbols.keySet());
        if (classFieldEval) {
            parser.setClassFieldEval(true);
        }
        if (context != null && context.getRuntime().getOptions().isDecoratorsEnabled()) {
            parser.setDecoratorsEnabled(true);
        }
        try {
            return parser.parse();
        } catch (StackOverflowError e) {
            throw createStackOverflowException();
        }
    }

    /**
     * Set the names of eval code's block-level functions that get no {@code var} binding because a binding of the
     * caller's stands in the way (Annex B, changes to EvalDeclarationInstantiation).
     *
     * @param blockedAnnexBFunctionNames
     *            the names, or null for none
     * @return this compiler for chaining
     */
    public Compiler setBlockedAnnexBFunctionNames(Set<String> blockedAnnexBFunctionNames) {
        this.blockedAnnexBFunctionNames = blockedAnnexBFunctionNames != null ? blockedAnnexBFunctionNames : Set.of();
        return this;
    }

    public Compiler setClassFieldEval(boolean classFieldEval) {
        this.classFieldEval = classFieldEval;
        return this;
    }

    public Compiler setContext(JSContext context) {
        this.context = context;
        return this;
    }

    /**
     * Set the generated name that a module's source declares its default export under when that is an anonymous
     * function. The function's name is {@code default}, and its source text does not have the generated one.
     *
     * @param defaultExportFunctionName
     *            the name, or null for none
     * @return this compiler for chaining
     */
    public Compiler setDefaultExportFunctionName(String defaultExportFunctionName) {
        this.defaultExportFunctionName = defaultExportFunctionName;
        return this;
    }

    /**
     * Set whether this is compiling eval code. Per QuickJS, return statements at top level of eval code throw
     * SyntaxError.
     *
     * @param isEval
     *            true if compiling eval code
     * @return this compiler for chaining
     */
    public Compiler setEval(boolean isEval) {
        this.isEval = isEval;
        return this;
    }

    public Compiler setEvalContextFlags(boolean allowSuperProperty, boolean allowNewTarget, boolean allowSuperCall) {
        this.evalAllowSuperProperty = allowSuperProperty;
        this.evalAllowNewTarget = allowNewTarget;
        this.evalAllowSuperCall = allowSuperCall;
        return this;
    }

    public Compiler setEvalPrivateSymbols(Map<String, JSSymbol> evalPrivateSymbols) {
        this.evalPrivateSymbols = evalPrivateSymbols != null ? evalPrivateSymbols : Map.of();
        return this;
    }

    /**
     * Set what is around the call of the direct eval whose code this compiles.
     *
     * @param evalSurroundings
     *            the surroundings
     * @return this compiler for chaining
     */
    public Compiler setEvalSurroundings(EvalSurroundings evalSurroundings) {
        this.evalSurroundings = evalSurroundings;
        return this;
    }

    public Compiler setInheritedStrictMode(boolean inheritedStrictMode) {
        this.inheritedStrictMode = inheritedStrictMode;
        return this;
    }

    public Compiler setPredeclareProgramLexicalsAsLocals(boolean predeclareProgramLexicalsAsLocals) {
        this.predeclareProgramLexicalsAsLocals = predeclareProgramLexicalsAsLocals;
        return this;
    }

    /**
     * Set the names of eval code's functions whose var bindings a simple catch parameter of the caller's hides from the
     * code (Annex B.3.4): their declarations put them in the eval's variable object, whose properties become the
     * bindings' values once the code has run.
     *
     * @param variableObjectFunctionNames
     *            the names
     * @return this compiler for chaining
     */
    public Compiler setVariableObjectFunctionNames(Set<String> variableObjectFunctionNames) {
        this.variableObjectFunctionNames = variableObjectFunctionNames;
        return this;
    }

    private void validateTopLevelUsingDeclarations(Program ast, boolean isModule) {
        if (isModule) {
            return;
        }
        for (Statement statement : ast.getBody()) {
            if (statement instanceof VariableDeclaration variableDeclaration) {
                VariableKind kind = variableDeclaration.getKind();
                if (kind == VariableKind.USING || kind == VariableKind.AWAIT_USING) {
                    throw new JSSyntaxErrorException("using declarations are not allowed at the top level of scripts",
                            variableDeclaration.getLocation());
                }
            }
        }
    }

    /**
     * The parser and the bytecode compiler are recursive descent, so source nested deeper than the Java stack allows
     * (thousands of parentheses, ternaries or {@code if} statements) overflows it. V8 reports the same input as a
     * {@code RangeError: Maximum call stack size exceeded} at parse time; a raw {@link StackOverflowError} is not an
     * {@link Exception}, so left alone it would escape every engine catch and terminate the embedder's thread.
     */
    private static JSRangeErrorException createStackOverflowException() {
        return new JSRangeErrorException(MAXIMUM_CALL_STACK_SIZE_EXCEEDED);
    }

    private static JSCompilerException createUnexpectedException(Exception cause, Program ast) {
        return new JSCompilerException("Unexpected compilation error: " + cause.getMessage(), cause, ast);
    }

    /**
     * What compiled code depends on; see {@link #getCacheKey(Object)}. Code compiled for equal keys is interchangeable.
     *
     * @param source
     *            the source
     * @param fileName
     *            the name the code gives as its own
     * @param settings
     *            the settings of the compiler and the runtime, a bit each
     * @param site
     *            the place the code is for, or null
     */
    public record CacheKey(String source, String fileName, int settings, Object site) {
        /** The file name rarely tells two keys apart. */
        @Override
        public int hashCode() {
            return (source.hashCode() * 31 + settings) * 31 + Objects.hashCode(site);
        }
    }

    public record CompileResult(JSBytecodeFunction function, Program ast) {
    }
}
