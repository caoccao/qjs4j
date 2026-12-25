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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.compilation.ast.ModuleEntries;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.*;

/**
 * Evaluates linked modules, each once and after those it names (ES2024 16.2.1.6.1.3). A module that has a top-level
 * await, or names one that does, completes in a later job, and those that name it wait for that. The methods follow the
 * abstract operations of the specification, whose names they give, and of the proposal for {@code import defer}.
 */
final class ModuleEvaluator {
    private final JSContext context;
    private final ModuleLoader loader;
    private long waitingOrder;

    ModuleEvaluator(JSContext context, ModuleLoader loader) {
        this.context = context;
        this.loader = loader;
    }

    /** AsyncModuleExecutionFulfilled: a module that others wait for has completed. */
    private void completeAsync(SourceTextModule module) {
        if (!module.isEvaluated()) {
            module.succeed();
            evaluateReady(releaseParents(module));
        }
    }

    /**
     * Evaluate a module and those it names that have not been. When this returns, the module has been evaluated, with
     * an error or without, or waits for a top-level await; {@link SourceTextModule#getCompletion} has the promise then.
     */
    void evaluate(SourceTextModule module) {
        evaluate(module, new Pass(false));
    }

    private void evaluate(SourceTextModule module, Pass pass) {
        if (module.status != SourceTextModule.Status.LINKED) {
            return;
        }
        boolean finished = false;
        try {
            JSValue error;
            try {
                error = evaluateInner(module, pass);
            } catch (StackOverflowError overflow) {
                error = context.throwRangeError("Maximum call stack size exceeded");
                context.clearPendingException();
            }
            for (SourceTextModule failed : pass.stack) {
                failed.fail(error);
            }
            finished = true;
        } finally {
            if (!finished) {
                // The host has ended the evaluation. A job can still complete a module of a cycle, but not the cycle,
                // so
                // these all depend on the module that never completes.
                pass.stack.forEach(ended -> ended.cycleRoot = module);
                loader.addInterrupted(pass.stack);
            }
        }
    }

    /**
     * InnerModuleEvaluation.
     *
     * @return what the module or one that it names threw, or null
     */
    private JSValue evaluateInner(SourceTextModule module, Pass pass) {
        if (module.status != SourceTextModule.Status.LINKED) {
            return module.getError();
        }
        module.status = SourceTextModule.Status.EVALUATING;
        module.dfsIndex = pass.index;
        module.dfsAncestorIndex = pass.index++;
        pass.stack.push(module);
        for (ModuleRecord dependency : getEvaluatedDependencies(module)) {
            if (!(dependency instanceof SourceTextModule required)) {
                continue;
            }
            JSValue error = evaluateInner(required, pass);
            if (error != null) {
                return error;
            }
            if (required.status == SourceTextModule.Status.EVALUATING) {
                module.dfsAncestorIndex = Math.min(module.dfsAncestorIndex, required.dfsAncestorIndex);
            } else {
                required = required.cycleRoot;
                if (required.getError() != null) {
                    return required.getError();
                }
            }
            if (!pass.synchronous && required.waitingOrder >= 0 && !required.isEvaluated()) {
                module.pendingAsyncDependencies++;
                required.asyncParents.add(module);
            }
        }
        if (module.pendingAsyncDependencies > 0 || module.hasTopLevelAwait) {
            module.waitingOrder = waitingOrder++;
            if (module.pendingAsyncDependencies == 0) {
                executeAsync(module);
            }
        } else {
            JSValue error = execute(module);
            if (error != null) {
                return error;
            }
        }
        if (module.dfsAncestorIndex == module.dfsIndex) {
            List<SourceTextModule> ready = new ArrayList<>();
            SourceTextModule member;
            do {
                member = pass.stack.pop();
                member.cycleRoot = module;
                if (member.waitingOrder < 0) {
                    member.succeed();
                } else if (!member.isEvaluated()) {
                    member.status = SourceTextModule.Status.EVALUATING_ASYNC;
                    if (member.pendingAsyncDependencies == 0 && !member.isStarted()) {
                        ready.add(member);
                    }
                }
            } while (member != module);
            evaluateReady(ready);
        }
        return null;
    }

    /** EvaluateModuleSync: evaluate the module of a deferred namespace that is used, or throw what it threw. */
    void evaluateNow(SourceTextModule module) {
        if (module.status == SourceTextModule.Status.EVALUATING
                || module.status == SourceTextModule.Status.EVALUATING_ASYNC) {
            throw loader.createException(context
                    .throwTypeError("Cannot access deferred namespace of a module that is currently being evaluated"));
        }
        if (!module.isEvaluated() && !isReadyForSyncExecution(module, new HashSet<>())) {
            throw loader.createException(context.throwTypeError(
                    "Cannot synchronously evaluate deferred module because it or one of its dependencies is not ready"));
        }
        // A module that the module names can have completed in a cycle that has not, whose promise says nothing here.
        evaluate(module, new Pass(true));
        if (module.getRoot().getError() != null) {
            throw new JSException(module.getRoot().getError());
        }
    }

    /**
     * Evaluate modules whose dependencies have completed, and those that wait only for these, in the order in which
     * they began to wait. That is the order of the specification, which gathers all of them first: a module began to
     * wait later than those it waits for.
     */
    private void evaluateReady(List<SourceTextModule> modules) {
        Queue<SourceTextModule> ready = new PriorityQueue<>(Comparator.comparingLong(module -> module.waitingOrder));
        ready.addAll(modules);
        SourceTextModule module = null;
        try {
            while ((module = ready.poll()) != null) {
                if (module.hasTopLevelAwait) {
                    executeAsync(module);
                    continue;
                }
                JSValue error = execute(module);
                if (error != null) {
                    failAsync(module, error);
                } else {
                    module.succeed();
                    ready.addAll(releaseParents(module));
                }
            }
        } finally {
            if (module != null) {
                // The host has ended the code of this module, and no other job evaluates the rest.
                ready.add(module);
                loader.addInterrupted(ready);
            }
        }
    }

    /**
     * Run the statements of a module without a top-level await.
     *
     * @return what they threw, or null
     */
    private JSValue execute(SourceTextModule module) {
        context.recordModuleBodyEvaluation(!module.requestedByHost);
        try {
            module.evaluateBody();
            return null;
        } catch (RuntimeException exception) {
            context.recordFailedModuleBodyEvaluation();
            return context.takeRejectionReason(exception);
        }
    }

    /** ExecuteAsyncModule. */
    private void executeAsync(SourceTextModule module) {
        context.recordModuleBodyEvaluation(!module.requestedByHost);
        // The last jobs call no function, so an interrupt that comes too late for the statements does not end them.
        module.evaluation.run(context.getRuntime(),
                () -> module.evaluateBodyAsync(
                        () -> context.enqueueMicrotask(module.evaluation, () -> completeAsync(module)),
                        error -> context.enqueueMicrotask(module.evaluation, () -> {
                            context.recordFailedModuleBodyEvaluation();
                            failAsync(module, error);
                        })));
    }

    /** AsyncModuleExecutionRejected: a module that others wait for has thrown, and so do they. */
    private void failAsync(SourceTextModule module, JSValue error) {
        if (module.isEvaluated()) {
            return;
        }
        module.fail(error);
        module.asyncParents.forEach(parent -> failAsync(parent, error));
    }

    /**
     * GatherAsynchronousTransitiveDependencies: the modules with a top-level await that must be evaluated before a
     * deferred module can be evaluated when it is used.
     */
    void gatherAwaitingDependencies(ModuleRecord module, Set<SourceTextModule> awaiting, Set<ModuleRecord> visited) {
        if (!(module instanceof SourceTextModule sourceModule) || !visited.add(module)
                || sourceModule.status == SourceTextModule.Status.EVALUATING || sourceModule.isEvaluated()) {
            return;
        }
        if (sourceModule.hasTopLevelAwait) {
            awaiting.add(sourceModule);
        } else {
            sourceModule.dependencies.values()
                    .forEach(dependency -> gatherAwaitingDependencies(dependency, awaiting, visited));
        }
    }

    /** The modules to evaluate before a module: those it names, or those that a deferred one has to wait for. */
    private Collection<ModuleRecord> getEvaluatedDependencies(SourceTextModule module) {
        List<ModuleEntries.Request> requests = module.entries.requests();
        if (requests.stream().noneMatch(ModuleEntries.Request::deferred)) {
            return module.dependencies.values();
        }
        Set<ModuleRecord> modules = new LinkedHashSet<>();
        for (ModuleEntries.Request request : requests) {
            ModuleRecord dependency = module.dependencies.get(request);
            if (request.deferred()) {
                Set<SourceTextModule> awaiting = new LinkedHashSet<>();
                gatherAwaitingDependencies(dependency, awaiting, new HashSet<>());
                modules.addAll(awaiting);
            } else {
                modules.add(dependency);
            }
        }
        return modules;
    }

    /** ReadyForSyncExecution: whether evaluating a module now would not wait for a top-level await. */
    private boolean isReadyForSyncExecution(ModuleRecord module, Set<ModuleRecord> visited) {
        if (!(module instanceof SourceTextModule sourceModule) || !visited.add(module) || sourceModule.isEvaluated()) {
            return true;
        }
        return sourceModule.status == SourceTextModule.Status.LINKED && !sourceModule.hasTopLevelAwait
                && sourceModule.dependencies.values().stream()
                        .allMatch(dependency -> isReadyForSyncExecution(dependency, visited));
    }

    /**
     * GatherAvailableAncestors: the modules that waited for a module, which has completed, and wait for no other. The
     * host can run jobs while a graph is being evaluated. A module that the evaluation has not left then goes on in it.
     */
    private List<SourceTextModule> releaseParents(SourceTextModule module) {
        List<SourceTextModule> released = new ArrayList<>();
        for (SourceTextModule parent : module.asyncParents) {
            if (--parent.pendingAsyncDependencies == 0 && parent.status == SourceTextModule.Status.EVALUATING_ASYNC
                    && parent.getRoot().getError() == null) {
                released.add(parent);
            }
        }
        return released;
    }

    /** One depth-first evaluation of a graph. */
    private static final class Pass {
        /** The number of modules that the evaluation has reached. */
        int index;
        /** The modules whose cycles are not complete. */
        final Deque<SourceTextModule> stack = new ArrayDeque<>();
        /** Whether the modules are evaluated at once, as none of them has a top-level await. */
        final boolean synchronous;

        private Pass(boolean synchronous) {
            this.synchronous = synchronous;
        }
    }
}
