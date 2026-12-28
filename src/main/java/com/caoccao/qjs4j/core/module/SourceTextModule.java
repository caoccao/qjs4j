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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.compilation.ast.ModuleEntries;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSStackFrame;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.PendingEvaluation;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A module with source text (ES2024 16.2.1.7). As in QuickJS, its code is one function whose frame has the variables of
 * the module's top level, and which captures the imports from the frames of other modules.
 * <p>
 * The function runs in three steps, as its compiler ends each with an initial yield: it creates its variables,
 * instantiates its functions, which can have the variables of any module by then, and evaluates the statements.
 */
final class SourceTextModule extends ModuleRecord {
    /** The modules that wait for this one, as it or a module it waits for has a top-level await. */
    final List<SourceTextModule> asyncParents = new ArrayList<>();
    /** Settles when the module has been evaluated or has failed; null until asked for. */
    private JSPromise completion;
    /**
     * What the host gets for source it evaluates: the value of the last statement, or undefined for a module with an
     * export declaration.
     */
    private JSValue completionValue = JSUndefined.INSTANCE;
    /** The first module of the cycle to be evaluated, this one without a cycle; null until its evaluation has begun. */
    SourceTextModule cycleRoot;
    /** The modules that {@link #entries} names, by request; null until they are loaded. */
    Map<ModuleEntries.Request, ModuleRecord> dependencies;
    /** Where the module is in the depth-first evaluation, and the earliest module of its cycle; see ES2024 16.2.1.6. */
    int dfsAncestorIndex;
    int dfsIndex;
    /** The dynamic imports of this module by code of modules that have a top-level await and so can wait for it. */
    private final List<DynamicImport> dynamicImports = new ArrayList<>();
    final ModuleEntries entries;
    /** What the evaluation of the module or of one it names threw; null when it did not. */
    private JSValue error;
    /** What the code of a module with a top-level await, and the jobs that it leaves, belong to; null for others. */
    final Evaluation evaluation;
    /** The variables of the top level that other modules can have, by name. */
    private final Map<String, VarRef> exportedVariables = new HashMap<>();
    /** The exports with a name, by that. The others are of the form {@code export *}. */
    private final Map<String, ModuleEntries.Export> exportsByName = new HashMap<>();
    private JSBytecodeFunction function;
    final boolean hasTopLevelAwait;
    int pendingAsyncDependencies;
    /** Whether the host evaluates the module, rather than another module naming it. */
    boolean requestedByHost;
    final String source;
    /** Whether the statements have begun to run. */
    private boolean started;
    private JSGeneratorState state;
    Status status = Status.UNLINKED;
    /** The slots of the variables of the top level in the function's frame, by name. */
    private final Map<String, Integer> variables;
    /** The order in which modules began to wait for a top-level await, or -1 for one that does not wait. */
    long waitingOrder = -1;

    /**
     * Compile a module.
     *
     * @param specifier
     *            the key of the module
     * @param filename
     *            the name of the module for {@code import.meta} and stack traces
     */
    SourceTextModule(JSContext context, String specifier, String filename, String source) {
        super(context, specifier);
        this.source = source;
        Compiler.CompileResult result = new Compiler(source, filename).setContext(context).compile(true);
        entries = result.ast().getModuleEntries();
        entries.exports().forEach(export -> exportsByName.put(export.exportedName(), export));
        hasTopLevelAwait = result.ast().containsAwait();
        variables = result.moduleVariables();
        String[] imports = result.function().getCapturedVarNames();
        // Linking fills in the variables.
        function = result.function().copyProgram(imports == null ? null : new VarRef[imports.length]);
        function.initializePrototypeChain(context);
        function.setImportMetaFilename(filename);
        function.setImportMeta(context.moduleLoader().createImportMeta(filename));
        evaluation = hasTopLevelAwait ? new Evaluation(this) : null;
        function.setPendingEvaluation(evaluation);
    }

    /**
     * Record that code has imported this module, the root of its cycle, dynamically and gets a promise.
     *
     * @param importer
     *            the evaluation that the code belongs to
     */
    void addDynamicImport(PendingEvaluation importer, JSPromise promise) {
        if (!isEvaluated() && importer instanceof Evaluation importing) {
            dynamicImports.add(new DynamicImport(importing, promise));
        }
    }

    @Override
    void collectExportedNames(Set<String> names, Set<ModuleRecord> visited) {
        if (!visited.add(this)) {
            return;
        }
        for (ModuleEntries.Export export : entries.exports()) {
            if (export.exportedName() != null) {
                names.add(export.exportedName());
            } else {
                dependencies.get(export.request()).collectExportedNames(names, visited);
            }
        }
    }

    private void complete(JSValue value) {
        if (!entries.hasExportDeclaration()) {
            completionValue = value;
        }
        release();
    }

    /** Create the variables of the module, which closures of other modules can then have. */
    void createVariables() {
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, JSValue.NO_ARGS, 0, null,
                JSUndefined.INSTANCE, 0);
        state = new JSGeneratorState(function, JSUndefined.INSTANCE, JSValue.NO_ARGS);
        state.suspendAtStart(frame);
        resume();
        for (ModuleEntries.Export export : entries.exports()) {
            String name = export.localName();
            if (name != null) {
                exportedVariables.put(name, frame.getOrCreateLocalVarRef(variables.get(name)));
            }
        }
    }

    /** Have functions and jobs let go of the module, as nothing depends any more on whether it completes. */
    void detachEvaluation() {
        if (evaluation != null) {
            evaluation.module = null;
        }
    }

    /** End the evaluation, after which nothing waits for it. */
    private void end() {
        status = Status.EVALUATED;
        dynamicImports.clear();
        detachEvaluation();
    }

    /** Evaluate the statements of a module without a top-level await. */
    void evaluateBody() {
        started = true;
        complete(run(this::resume));
    }

    /**
     * Evaluate the statements of a module with a top-level await.
     *
     * @param onCompleted
     *            runs when they have completed
     * @param onFailed
     *            takes what they have thrown
     */
    void evaluateBodyAsync(Runnable onCompleted, Consumer<JSValue> onFailed) {
        started = true;
        run(() -> {
            function.callAsyncBody(state, value -> {
                complete(value);
                onCompleted.run();
            }, onFailed);
            return null;
        });
    }

    /** End the evaluation of the module with what it, or a module it names, has thrown. */
    void fail(JSValue error) {
        this.error = error;
        end();
        release();
        if (completion != null) {
            completion.reject(error);
        }
    }

    /** The promise that settles when a module whose evaluation has begun, and those in its cycle, complete. */
    JSPromise getCompletion() {
        SourceTextModule root = getRoot();
        if (root.completion == null) {
            root.completion = context.createJSPromise();
        }
        return root.completion;
    }

    JSValue getCompletionValue() {
        return completionValue;
    }

    JSValue getError() {
        return error;
    }

    /** The module whose evaluation completes this one's: the modules of a cycle are complete, or fail, together. */
    SourceTextModule getRoot() {
        return cycleRoot != null ? cycleRoot : this;
    }

    @Override
    VarRef getVariable(String name) {
        return exportedVariables.get(name);
    }

    /** The modules that cannot complete before this one does. */
    List<SourceTextModule> getWaitingModules() {
        List<SourceTextModule> waiting = new ArrayList<>(asyncParents);
        for (DynamicImport dynamicImport : dynamicImports) {
            // Nobody waits for a promise that has no reaction.
            if (dynamicImport.promise.isHandled() && dynamicImport.importer.module != null) {
                waiting.add(dynamicImport.importer.module);
            }
        }
        return waiting;
    }

    /** Whether the evaluation of the module has begun. */
    boolean hasBegun() {
        return status != Status.UNLINKED && status != Status.LINKED;
    }

    /** Give the module's function the variables of other modules that it captures. */
    void importVariables() {
        VarRef[] captures = function.getVarRefs();
        if (captures == null) {
            return;
        }
        Map<String, ModuleEntries.Import> imports = new HashMap<>();
        entries.imports().forEach(binding -> imports.put(binding.localName(), binding));
        for (int i = 0; i < captures.length; i++) {
            ModuleEntries.Import binding = imports.get(function.getCapturedVarName(i));
            captures[i] = resolve(binding.request(), binding.importedName(), new HashSet<>()).getVariable();
        }
    }

    /** Create the functions that the module declares, which exist before any module of the graph is evaluated. */
    void instantiateFunctions() {
        run(this::resume);
        status = Status.LINKED;
    }

    boolean isEvaluated() {
        return status == Status.EVALUATED;
    }

    boolean isStarted() {
        return started;
    }

    /** Forget the code once it has run. The variables stay with those who have them. */
    private void release() {
        function = null;
        state = null;
    }

    /**
     * Find what a declaration names in another module.
     *
     * @param importedName
     *            the name, or null for the namespace of the module
     * @see #resolveExport(String, Set)
     */
    ResolvedBinding resolve(ModuleEntries.Request request, String importedName, Set<ResolvedBinding> resolveSet) {
        ModuleRecord module = dependencies.get(request);
        return importedName == null
                ? new ResolvedBinding(module,
                        request.deferred() ? ResolvedBinding.DEFERRED_NAMESPACE : ResolvedBinding.NAMESPACE)
                : module.resolveExport(importedName, resolveSet);
    }

    @Override
    ResolvedBinding resolveExport(String name, Set<ResolvedBinding> resolveSet) {
        if (!resolveSet.add(new ResolvedBinding(this, name))) {
            return null;
        }
        ModuleEntries.Export named = exportsByName.get(name);
        if (named != null) {
            return named.localName() != null
                    ? new ResolvedBinding(this, named.localName())
                    : resolve(named.request(), named.importedName(), resolveSet);
        }
        if (JSKeyword.DEFAULT.equals(name)) {
            // No export * provides the default export of another module.
            return null;
        }
        ResolvedBinding found = null;
        for (ModuleEntries.Export export : entries.exports()) {
            if (export.exportedName() == null) {
                ResolvedBinding candidate = dependencies.get(export.request()).resolveExport(name, resolveSet);
                if (candidate == ResolvedBinding.AMBIGUOUS
                        || found != null && candidate != null && !found.equals(candidate)) {
                    return ResolvedBinding.AMBIGUOUS;
                }
                found = found == null ? candidate : found;
            }
        }
        return found;
    }

    /** Run the next step of the function. */
    private JSValue resume() {
        state.setPendingResumeRecord(JSGeneratorState.ResumeKind.NEXT, JSUndefined.INSTANCE);
        return context.getVirtualMachine().executeGenerator(state);
    }

    /** Run code of the module as the active module. */
    private <T> T run(Supplier<T> code) {
        if (!context.pushStackFrame(new JSStackFrame("<eval>", specifier, 1))) {
            throw context.moduleLoader().createException(context.throwRangeError("Maximum call stack size exceeded"));
        }
        try {
            T result = code.get();
            if (context.hasPendingException()) {
                throw new JSException(context.takePendingException());
            }
            return result;
        } finally {
            context.popStackFrame();
        }
    }

    /** End the evaluation of the module, and of those it names. */
    void succeed() {
        end();
        if (completion != null) {
            completion.fulfill(completionValue);
        }
    }

    private record DynamicImport(Evaluation importer, JSPromise promise) {
    }

    /**
     * The evaluation of a module with a top-level await. Functions and jobs have it for as long as they exist, and it
     * has the module only as long as {@link #detachEvaluation} permits.
     */
    static final class Evaluation extends PendingEvaluation {
        private SourceTextModule module;

        private Evaluation(SourceTextModule module) {
            this.module = module;
        }

        @Override
        public boolean isPending() {
            return module != null;
        }

        @Override
        protected void onInterrupted() {
            module.context.moduleLoader().addInterrupted(List.of(module));
        }
    }

    enum Status {
        /** The module or a module it names has thrown, or both have completed. */
        EVALUATED,
        /** The statements of the module or of a module it names are running. */
        EVALUATING,
        /** The module or a module it names waits for a top-level await. */
        EVALUATING_ASYNC,
        LINKED,
        UNLINKED
    }
}
