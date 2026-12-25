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

import com.caoccao.qjs4j.compilation.ast.ASTNode;
import com.caoccao.qjs4j.compilation.ast.Expression;
import com.caoccao.qjs4j.compilation.ast.FunctionNode;
import com.caoccao.qjs4j.compilation.ast.Pattern;
import com.caoccao.qjs4j.compilation.ast.PrivateIdentifier;
import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.ast.Statement;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;
import com.caoccao.qjs4j.vm.bytecode.ScopeObject;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.*;

/**
 * Shared mutable state for the bytecode compiler. Holds data fields and references to manager services. All scope,
 * loop, and with-object logic is delegated to dedicated managers.
 */
final class CompilerContext {
    /** {@link #objectPatternSource} of a parameter's pattern. */
    static final String PARAMETER_PATTERN_SOURCE = "%s";
    final Deque<TryStatementCompiler.FinallyHandler> activeFinallyHandlers;
    final Set<String> annexBFunctionNames;
    final Map<String, Integer> annexBFunctionScopeLocals;
    /**
     * V8's TypeError for the array pattern about to be compiled when its value is not iterable, named by the
     * initializer or right-hand side that gives it; null for a nested pattern, whose value no expression names.
     */
    String arrayPatternNotIterable;
    /** See {@link BytecodeCompiler#setBlockedAnnexBFunctionNames(Set)}; only the program's context reads it. */
    Set<String> blockedAnnexBFunctionNames = Set.of();
    final CaptureResolver captureResolver;
    /**
     * The {@link UnwindOrder} ordinals of the try blocks being compiled whose statement has a {@code catch} clause and
     * no {@code finally}, innermost first; each keeps its catch handler on the stack while it runs.
     */
    final Deque<Integer> catchHandlerOrdinals;
    /**
     * Whether the code is a static block or a static field's initializer, eval code in a class initializer or an arrow
     * function in one: {@code new.target} is undefined and an eval cannot name {@code arguments}. See also
     * {@link #inClassFieldInitializer}.
     */
    boolean classFieldEvalContext;
    String classInnerNameToCapture;
    JSContext context;
    /** See {@link Program#getDirectEvalCallOffsets()}. */
    int[] directEvalCallOffsets;
    boolean emitTailCalls;
    final BytecodeEmitter emitter;
    boolean evalMode;
    int evalReturnLocalIndex;
    /**
     * The {@link UnwindOrder} ordinals of the {@code finally} bodies being compiled, innermost first; each runs as a
     * subroutine above its completion value and return address.
     */
    final Deque<Integer> finallySubroutineOrdinals;
    /** Whether an instance field's initializer is being compiled, which is part of the constructor's code. */
    boolean inClassFieldInitializer;
    boolean inGlobalScope;
    /**
     * Whether a function's parameter list is being compiled. A closure created there in code that may call eval records
     * that, because the vars an eval in the body declares are not its to see.
     */
    boolean inParameterList;
    /** Emits what {@link #instanceInitializer} does in the constructor itself, where only its own code needs it. */
    Runnable instanceInitialization;
    /**
     * The local with the function that adds the class's fields and private methods to an instance, for a constructor
     * that does not have the code itself, and the arrow functions and the eval code in it. Null elsewhere.
     */
    String instanceInitializer;
    boolean isGlobalProgram;
    boolean isInArrowFunction;
    boolean isInAsyncFunction;
    boolean isInGeneratorFunction;
    boolean isLastInProgram;
    final LoopManager loopManager;
    /**
     * Whether the code being compiled may contain a sloppy direct {@code eval}, which can declare a binding that
     * shadows an assignment target while the right-hand side runs; such code keeps reference semantics for assignments.
     * A textual over-approximation: any {@code eval}, or any backslash-u escape that could spell one.
     */
    boolean mayContainDirectEval;
    /**
     * The script's top-level {@code var}, function and class names, which {@code delete} cannot remove. Only the
     * program context adds to the set, before or between its nested functions are compiled, and nested contexts only
     * read it, so every context of one compilation shares the program's set instead of copying it.
     */
    Set<String> nonDeletableGlobalBindings;
    /**
     * What gives the value of the object pattern about to be compiled, for V8's TypeError when the value is null or
     * undefined: the initializer or right-hand side, as {@link CallPrinter} names it; {@link #PARAMETER_PATTERN_SOURCE}
     * for a parameter, which V8 names by its value; null for a nested pattern, whose value no expression names.
     */
    String objectPatternSource;
    /**
     * The jumps to the end of the optional chain being compiled, or null outside one: QuickJS's
     * {@code optional_chaining_label}. Every {@code ?.} that finds a nullish value jumps there with {@code undefined}
     * as the value of the whole chain.
     */
    List<Integer> optionalChainJumps;
    /**
     * The member or call expression about to be compiled as the next link of the optional chain being compiled, or
     * null. Only that exact node joins the chain; any other optional chain met while it is set — in an argument, a
     * computed key — starts a chain of its own.
     */
    Expression optionalChainLink;
    /** {@link ScopeManager#withLevel} where the function is: how many scope objects are around it. */
    int outerWithLevel;
    /**
     * The named-function-expression bindings the code being compiled resolves through enclosing parameter environments.
     * Never null; empty when there are none.
     * <p>
     * Set while a default initializer of a function expression whose body redeclares its own name is being compiled,
     * and inherited by every function nested inside that initializer — everything lexically there is in the parameter
     * environment, whose outer environment holds the name. A closure created there must capture the bindings by name,
     * because a direct {@code eval} inside it resolves names at run time and the frame it runs on is the closure's, not
     * the one whose parameters were being initialized.
     * <p>
     * A set rather than one name, because the initializers nest: a named function expression inside another one's
     * default initializer is inside <em>both</em> parameter environments, and a single slot could only remember the
     * inner one. It held the inner one, so the outer binding silently disappeared from anything compiled there. A set
     * rather than a list because membership is the only question asked of it.
     *
     * @see JSBytecodeFunction#getInheritedParameterScopeFunctionNames()
     */
    Set<String> parameterScopeFunctionNames = Set.of();
    boolean predeclareProgramLexicalsAsLocals;
    Map<String, JSSymbol> privateSymbols;
    final ScopeManager scopeManager;
    /** The objects that names are resolved on before the bindings farther out. */
    final ScopeObjectManager scopeObjectManager;
    String sourceCode;
    private final Deque<CompilerStateFrame> stateStack;
    boolean strictMode;
    boolean suppressAnnexBVarStore;
    final Set<String> tdzLocals;
    /**
     * How many try blocks enclose the code being compiled. A call in a try block is not in tail position (ES2024
     * 15.10.2 HasCallInTailPosition): its frame must survive for the catch handler to run.
     */
    int tryBlockDepth;
    /** The order in which this function's unwind boundaries are entered. */
    final UnwindOrder unwindOrder;
    boolean useExistingBindingInParentScopes;
    /** See {@link BytecodeCompiler#setVariableObjectFunctionNames(Set)}; only the program's context reads it. */
    Set<String> variableObjectFunctionNames = Set.of();

    CompilerContext(boolean inheritedStrictMode, CaptureResolver parentCaptureResolver, JSContext context) {
        this.unwindOrder = new UnwindOrder();
        this.scopeManager = new ScopeManager(unwindOrder);
        this.scopeObjectManager = new ScopeObjectManager();

        this.activeFinallyHandlers = new ArrayDeque<>();
        this.annexBFunctionNames = new HashSet<>();
        this.annexBFunctionScopeLocals = new HashMap<>();
        this.captureResolver = new CaptureResolver(parentCaptureResolver, scopeManager);
        this.catchHandlerOrdinals = new ArrayDeque<>();
        this.context = context;
        this.emitter = new BytecodeEmitter();
        this.evalMode = false;
        this.evalReturnLocalIndex = -1;
        this.finallySubroutineOrdinals = new ArrayDeque<>();
        this.inGlobalScope = false;
        this.isGlobalProgram = false;
        this.isInArrowFunction = false;
        this.isInAsyncFunction = false;
        this.isLastInProgram = false;
        this.loopManager = new LoopManager(unwindOrder);
        this.nonDeletableGlobalBindings = new HashSet<>();
        this.optionalChainJumps = null;
        this.optionalChainLink = null;
        this.predeclareProgramLexicalsAsLocals = false;
        this.privateSymbols = Map.of();
        this.sourceCode = null;
        this.stateStack = new ArrayDeque<>();
        this.strictMode = inheritedStrictMode;
        this.tdzLocals = new HashSet<>();
        this.mayContainDirectEval = true;
    }

    /** The context of a program, which is eval code when anything is around it. */
    CompilerContext(EvalSurroundings surroundings) {
        this(false, new CaptureResolver(null, new EvalBindingLookup(surroundings)), null);
        instanceInitializer = surroundings.instanceInitializer();
        scopeObjectManager.inherit(surroundings.scopeObjects());
        scopeManager.withLevel = surroundings.scopeObjects().size();
        outerWithLevel = scopeManager.withLevel;
    }

    /** Capture the hidden locals around this function that a direct eval in it has to find in its frame. */
    void captureForDirectEval() {
        for (ScopeObject object : scopeObjectManager.getObjects()) {
            captureResolver.resolveCapturedBindingIndex(object.binding());
        }
        if (instanceInitializer != null) {
            captureResolver.resolveCapturedBindingIndex(instanceInitializer);
        }
    }

    void compileExpression(Expression node) {
        ExpressionCompiler.compile(this, node);
    }

    void compilePattern(Pattern node) {
        PatternCompiler.compile(this, node);
    }

    void compileStatement(Statement node) {
        StatementCompiler.compile(this, node);
    }

    /**
     * How many direct {@code eval} calls the source range of a location has.
     *
     * @return the number, or the largest one for a program whose calls are unknown
     */
    int countDirectEvalCalls(SourceLocation location) {
        if (directEvalCallOffsets == null) {
            return Integer.MAX_VALUE;
        }
        int count = 0;
        for (int offset : directEvalCallOffsets) {
            if (offset >= location.offset() && offset < location.endOffset()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Have the variables that sloppy eval code declares in this function be found before the bindings and the with
     * objects around the function, also by the functions and the eval code in it. The function's own bindings are
     * nearer still, or the same: a var of eval code named like a var of the function is that binding. Two are around
     * the variables, and hidden by them: the name of a function expression, and a parameter when the body has a
     * variable scope of its own.
     *
     * @param inParameterList
     *            whether this is for eval code in the parameter list of a function whose body has a variable scope of
     *            its own, whose variables the functions created in the parameter list do not see
     * @param hidesOwnBindings
     *            whether the function has bindings that the variables hide
     */
    void declareEvalVariables(boolean inParameterList, boolean hidesOwnBindings) {
        // The function has captured what eval code can name of the bindings around it. Without any, a body needs
        // nothing: the lookup of a global variable finds the variables of eval code itself.
        boolean aroundOthers = captureResolver.getCapturedBindingCount() > 0 || scopeManager.withLevel > outerWithLevel;
        if (!strictMode && (inParameterList || hidesOwnBindings || aroundOthers)) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT,
                    inParameterList
                            ? BytecodeOperands.SPECIAL_OBJECT_PARAMETER_EVAL_VARIABLES
                            : BytecodeOperands.SPECIAL_OBJECT_EVAL_VARIABLES);
            enterScopeObject(inParameterList ? ScopeObject.Kind.PARAMETER_VARIABLES : ScopeObject.Kind.VARIABLES,
                    false);
            scopeManager.currentScope().withLevel = scopeManager.withLevel;
        }
    }

    /**
     * Declare the variables of eval code in a function whose parameters are declared and not yet initialized. The
     * parameters come first, as their values arrive in the first locals. A body with a variable scope of its own has
     * its variables declared there.
     *
     * @param bindsOwnName
     *            whether the function binds the name of its function expression
     */
    void declareEvalVariables(FunctionNode function, ASTNode body, boolean bindsOwnName) {
        if (!mayContainDirectEval) {
            return;
        }
        if (function.getFunctionParams().contains(ASTNode::containsDirectEvalCall)) {
            declareEvalVariables(true, false);
        } else if (!function.getFunctionParams().hasNonSimpleParameters() && body.containsDirectEvalCall()) {
            declareEvalVariables(false, bindsOwnName);
        }
    }

    int declareTemporary(String prefix) {
        return scopeManager.currentScope().declareLocal(prefix + emitter.currentOffset());
    }

    /**
     * Emit the instruction that creates a closure of {@code function}. For a function that calls eval directly, or has
     * one in it that does, and in eval code, the scopes open here are recorded with the function: the closure looks
     * names up in this code's frame at run time, for its eval or while an eval is running, and sees the bindings in
     * scope where it is created, and no others.
     *
     * @param function
     *            the function template
     */
    void emitClosure(JSBytecodeFunction function) {
        if (evalMode || function.getBytecode().getMetadata().hasDirectEvalScopes()
                || mayContainDirectEval && (inParameterList || createsRecordedClosures(function))) {
            emitter.emitClosureScope(scopeManager, function);
        }
        emitter.emitOpcodeConstant(Opcode.FCLOSURE, function);
    }

    /**
     * Have the code that follows run in strict mode although its function is sloppy, or end that. The function's code
     * is strict only where this says so, and an exception that a handler of the function takes ends it too.
     * <p>
     * Stack: unchanged
     */
    void emitStrictCode(boolean begin) {
        emitter.emitIntOperand(Opcode.SPECIAL_OBJECT,
                begin ? BytecodeOperands.SPECIAL_OBJECT_STRICT_CODE : BytecodeOperands.SPECIAL_OBJECT_STRICT_CODE_END);
        emitter.emitOpcode(Opcode.DROP);
    }

    /**
     * Store a function declared at the top level of a script or eval code, or an Annex B function's var binding there,
     * under its name: in the eval's variable object for a name a simple catch parameter of the caller's hides.
     * <p>
     * Stack: function ->
     */
    void emitTopLevelFunctionStore(String name) {
        if (variableObjectFunctionNames.contains(name)) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_VAR_OBJECT);
            emitter.emitOpcode(Opcode.SWAP);
            emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, name);
            emitter.emitOpcode(Opcode.DROP);
        } else {
            emitter.emitOpcodeAtom(Opcode.PUT_VAR, name);
        }
    }

    void enterFunctionScope(boolean async, boolean generator) {
        scopeManager.enterScope();
        scopeManager.currentScope().markFunctionScope();
        inGlobalScope = false;
        isInAsyncFunction = async;
        isInGeneratorFunction = generator;
    }

    /**
     * Resolve the names in the code that follows on an object first, which a local of the current scope holds.
     * <p>
     * Stack: object ->
     *
     * @param kind
     *            what the object is
     * @param captured
     *            whether functions may still use the object that the local held before, as the same code can run in a
     *            loop
     */
    void enterScopeObject(ScopeObject.Kind kind, boolean captured) {
        // The level makes the name unique among the scope objects around the code, across the function nesting.
        String binding = ScopeObject.LOCAL_PREFIX + scopeManager.withLevel;
        int local = scopeManager.currentScope().declareLocal(binding);
        if (captured) {
            emitter.emitIntOperand(Opcode.CLOSE_LOC, local);
        }
        emitter.emitPutLocal(local);
        scopeObjectManager.push(new ScopeObject(binding, kind));
        scopeManager.withLevel++;
    }

    String extractSourceCode(SourceLocation location) {
        if (sourceCode == null || location == null) {
            return null;
        }

        int startOffset = location.offset();
        int endOffset = location.endOffset();

        if (startOffset < 0 || endOffset > sourceCode.length() || startOffset > endOffset) {
            return null;
        }

        return sourceCode.substring(startOffset, endOffset);
    }

    Bytecode finishFunctionScope() {
        int localCount = scopeManager.currentScope().getLocalCount();
        String[] localNames = scopeManager.getLocalVarNames();
        scopeManager.exitScope();
        return emitter.build(localCount, localNames);
    }

    /**
     * What a direct eval called here has to know of the code around it, apart from the levels of the bindings of this
     * function's scopes, which can get more until the function ends.
     */
    EvalSurroundings getEvalSurroundings() {
        Set<String> constants = captureResolver.getCapturedNames(CaptureResolver.CaptureSource::immutable);
        Set<String> functionNames = captureResolver.getCapturedNames(CaptureResolver.CaptureSource::functionName);
        if (scopeManager.withLevel == 0 && constants.isEmpty() && functionNames.isEmpty()
                && instanceInitializer == null) {
            return EvalSurroundings.NONE;
        }
        return new EvalSurroundings(List.copyOf(scopeObjectManager.getObjects()),
                scopeManager.withLevel == 0 ? Map.of() : captureResolver.collectOuterBindingLevels(), constants,
                functionNames, instanceInitializer);
    }

    /**
     * Whether calls in tail position may be compiled as tail calls: the runtime's
     * {@link JSRuntimeOptions#isProperTailCalls()}. Without a context there are no runtime options, and the default
     * applies: no proper tail calls. (Such a compilation then fails at the function itself; see
     * {@link #requireRealm(String, ASTNode)}.)
     */
    boolean isProperTailCallsEnabled() {
        return context != null && context.getRuntime().getOptions().isProperTailCalls();
    }

    /**
     * Whether the source range of {@code location} may contain a direct {@code eval} call: one of the parser's
     * {@link Program#getDirectEvalCallOffsets() direct eval call offsets} lies in it. An unknown range, or a program
     * whose calls are unknown, may.
     *
     * @param location
     *            the range, or null
     * @return false only when the range certainly contains no direct eval call
     */
    boolean mayContainDirectEvalCall(SourceLocation location) {
        if (directEvalCallOffsets == null || location == null) {
            return true;
        }
        int index = Arrays.binarySearch(directEvalCallOffsets, location.offset());
        if (index < 0) {
            index = -index - 1;
        }
        return index < directEvalCallOffsets.length && directEvalCallOffsets[index] < location.endOffset();
    }

    CompilerContext newFunctionContext(SourceLocation location) {
        CompilerContext child = newNestedContext(strictMode, privateSymbols);
        child.mayContainDirectEval = mayContainDirectEval && mayContainDirectEvalCall(location);
        FunctionCompiler.inheritScopeObjects(this, child);
        return child;
    }

    CompilerContext newNestedContext(boolean strict, Map<String, JSSymbol> symbols) {
        CompilerContext child = new CompilerContext(strict, captureResolver, context);
        child.sourceCode = sourceCode;
        child.directEvalCallOffsets = directEvalCallOffsets;
        child.mayContainDirectEval = mayContainDirectEval;
        child.nonDeletableGlobalBindings = nonDeletableGlobalBindings;
        child.privateSymbols = symbols;
        return child;
    }

    void popState() {
        CompilerStateFrame frame = stateStack.pop();
        strictMode = frame.strictMode();
        inGlobalScope = frame.inGlobalScope();
        inClassFieldInitializer = frame.inClassFieldInitializer();
        emitTailCalls = frame.emitTailCalls();
        privateSymbols = frame.privateSymbols();
    }

    /**
     * The symbol of a private name some enclosing class declares.
     *
     * @throws JSSyntaxErrorException
     *             V8's early error, when none does: the script does not run at all, whether the name is read, written,
     *             updated or tested with {@code in}
     */
    JSSymbol privateSymbol(PrivateIdentifier identifier) {
        JSSymbol symbol = Objects.requireNonNullElse(privateSymbols, Map.<String, JSSymbol>of())
                .get(identifier.getName());
        if (symbol == null) {
            throw new JSSyntaxErrorException(
                    "Private field '#" + identifier.getName() + "' must be declared in an enclosing class",
                    identifier.getLocation());
        }
        return symbol;
    }

    void pushState() {
        stateStack.push(new CompilerStateFrame(strictMode, inGlobalScope, inClassFieldInitializer, emitTailCalls,
                privateSymbols));
    }

    /**
     * The realm the compiled program's functions, classes, regular expressions and template objects are created in. A
     * program compiles without a context only while it creates none of them.
     *
     * @param construct
     *            what is being created, for the error message, such as "A function"
     * @param node
     *            the node that creates it
     * @return the context
     * @throws JSCompilerException
     *             when the compiler was given no context
     */
    JSContext requireRealm(String construct, ASTNode node) {
        if (context == null) {
            throw new JSCompilerException(
                    construct + " is created in a realm: give the compiler a JSContext before compiling it", node);
        }
        return context;
    }

    /** Save the operand at the top of the stack and return the local that holds it. */
    int storeTemporary(String prefix) {
        int local = declareTemporary(prefix);
        emitter.emitPutLocal(local);
        return local;
    }

    /** Whether the scopes around a closure that a function creates have been recorded. */
    private static boolean createsRecordedClosures(JSBytecodeFunction function) {
        for (JSValue constant : function.getBytecode().getConstants()) {
            if (constant instanceof JSBytecodeFunction closure
                    && closure.getTemplate().getCreationScope() != DirectEvalScope.NONE) {
                return true;
            }
        }
        return false;
    }
}
