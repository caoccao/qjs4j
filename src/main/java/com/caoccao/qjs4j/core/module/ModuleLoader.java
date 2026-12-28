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
import com.caoccao.qjs4j.core.IJSModuleLoader;
import com.caoccao.qjs4j.core.JSArrayBuffer;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.PendingEvaluation;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.*;

/**
 * The modules of a realm: finds and reads them through the host's {@link IJSModuleLoader}, keeps each under its key so
 * that every import of it is of the same module, and takes a module with all that it names through the phases of ES2024
 * 16.2.1.5 — loading, linking by {@link ModuleLinker} and evaluation by {@link ModuleEvaluator}. A phase begins for a
 * graph once the one before is complete for all of its modules, so a module that cannot be loaded or linked keeps every
 * other from running.
 * <p>
 * Besides JavaScript, there are three kinds of payload whose default export the engine makes: JSON, and the
 * {@code type: 'text'} and {@code type: 'bytes'} attributes.
 */
public final class ModuleLoader {
    private static final String JSON_SUFFIX = ".json";
    private final JSContext context;
    private final ModuleEvaluator evaluator;
    /** The promise that the host got for the last module it evaluated that waited for a top-level await. */
    private JSPromise hostCompletion;
    /** By name, what the last module of that name has, or the next one will have. */
    private final Map<String, ImportMeta> importMetas = new HashMap<>();
    /** Modules whose code the host has ended. The jobs that are left can still complete one with a top-level await. */
    private final Set<SourceTextModule> interrupted = new HashSet<>();
    private final ModuleLinker linker;
    private final Map<ModuleKey, ModuleRecord> modules = new HashMap<>();
    /** The modules that cannot complete, as {@link #findUnfinished} has found when the last import began. */
    private Set<SourceTextModule> unfinished = Set.of();

    public ModuleLoader(JSContext context) {
        this.context = context;
        evaluator = new ModuleEvaluator(context, this);
        linker = new ModuleLinker(context, this);
    }

    /** Record modules that may never complete, as the host has ended code of theirs. */
    void addInterrupted(Collection<SourceTextModule> ended) {
        interrupted.addAll(ended);
    }

    /** Forget the modules, so that the next import of each loads and evaluates it anew. */
    public void clearModuleCache() {
        modules.values().forEach(ModuleLoader::detachEvaluation);
        interrupted.forEach(ModuleLoader::detachEvaluation);
        modules.clear();
        interrupted.clear();
        unfinished = Set.of();
        importMetas.clear();
        hostCompletion = null;
    }

    /** Compile a module that another names, whose errors are JavaScript errors in its own source. */
    private SourceTextModule compile(String key, String source) {
        try {
            return new SourceTextModule(context, key, key, source);
        } catch (JSCompilerException error) {
            throw createException(context.throwSyntaxError(error.getMessage(), error.getSourceLocation()));
        } catch (JSErrorException error) {
            // An early error, or a RangeError for a module nested too deeply to compile.
            throw createException(context.throwError(error));
        }
    }

    /** The exception for an error that has just been created, which the exception carries from here on. */
    JSException createException(JSError error) {
        context.clearPendingException();
        return new JSException(error);
    }

    /** The {@code import.meta} of a module that has just been compiled: what the host has prepared, or a new one. */
    ImportMeta createImportMeta(String filename) {
        ImportMeta importMeta = getImportMeta(filename);
        if (!importMeta.acquire()) {
            importMeta = new ImportMeta(context, filename);
            importMeta.acquire();
            importMetas.put(getImportMetaKey(filename), importMeta);
        }
        return importMeta;
    }

    /**
     * The {@code import.meta} object of the last module that was loaded under a name. Before there is one, the object
     * that the next module of the name will have, for the host to add properties to.
     *
     * @param filename
     *            the name of the module, or null for one without a name
     * @return the object
     */
    public JSObject createImportMetaObject(String filename) {
        return getImportMeta(filename).getObject();
    }

    /**
     * Evaluate the source of a module that the host has. An import can name the module, by the name that it is given
     * here. One that has exports is evaluated once: when the module of the name has the same source and has not failed,
     * this returns undefined. One without is there for what it does, as a script is, so it is evaluated each time.
     *
     * @param source
     *            the source
     * @param filename
     *            the name of the module, which specifiers in it are relative to
     * @param runJobs
     *            runs the jobs that the evaluation leaves, when no other code is running
     * @return the value of the last statement, or undefined for a module with an export declaration; when the module or
     *         one that it names still waits for a top-level await, a promise of that
     * @throws JSException
     *             when the module, or one that it names, cannot be loaded or linked, or has thrown
     */
    public JSValue evaluate(String source, String filename, Runnable runJobs) {
        if (!interrupted.isEmpty()) {
            runJobs.run();
        }
        findUnfinished();
        boolean named = filename != null && !filename.isEmpty() && !filename.startsWith("<");
        String key = named ? resolveHostName(filename) : filename;
        ModuleKey moduleKey = ModuleKey.ofJavaScript(key);
        ModuleRecord previous = find(moduleKey);
        SourceTextModule module = previous instanceof SourceTextModule known && known.source.equals(source)
                && known.entries.hasExportDeclaration() && known.getRoot().getError() == null
                        ? known
                        : new SourceTextModule(context, key, filename, source);
        if (module.isEvaluated() || module.status == SourceTextModule.Status.EVALUATING) {
            runJobs.run();
            return JSUndefined.INSTANCE;
        }
        module.requestedByHost = true;
        if (named) {
            modules.put(moduleKey, module);
        }
        try {
            load(module);
            linker.link(module);
            evaluator.evaluate(module);
            runJobs.run();
        } finally {
            boolean failed = module.status == SourceTextModule.Status.UNLINKED || module.getRoot().getError() != null;
            if (failed && modules.remove(moduleKey, module) && previous != null && previous != module) {
                modules.put(moduleKey, previous);
            }
        }
        if (module.getRoot().getError() != null) {
            throw new JSException(module.getRoot().getError());
        }
        if (module.getRoot().isEvaluated()) {
            return module.getCompletionValue();
        }
        hostCompletion = module.getCompletion();
        return hostCompletion;
    }

    /** Evaluate a module whose deferred namespace is used. */
    void evaluateNow(SourceTextModule module) {
        evaluator.evaluateNow(module);
    }

    /**
     * The module of a key that an import can be of, or null. One that cannot complete is not: the import loads it anew.
     */
    private ModuleRecord find(ModuleKey key) {
        ModuleRecord module = modules.get(key);
        return module instanceof SourceTextModule sourceModule
                && (unfinished.contains(sourceModule) || unfinished.contains(sourceModule.getRoot())) ? null : module;
    }

    /**
     * Find the modules that cannot complete, as the host has ended code of theirs or of modules that they wait for, or
     * would if they were evaluated.
     */
    private void findUnfinished() {
        if (interrupted.isEmpty()) {
            unfinished = Set.of();
            return;
        }
        Map<SourceTextModule, List<SourceTextModule>> dependents = new HashMap<>();
        for (ModuleRecord module : modules.values()) {
            if (module instanceof SourceTextModule dependent && !dependent.hasBegun()
                    && dependent.dependencies != null) {
                for (ModuleRecord dependency : dependent.dependencies.values()) {
                    if (dependency instanceof SourceTextModule sourceModule) {
                        dependents.computeIfAbsent(sourceModule.getRoot(), key -> new ArrayList<>()).add(dependent);
                    }
                }
            }
        }
        unfinished = new HashSet<>();
        Deque<SourceTextModule> remaining = new ArrayDeque<>(interrupted);
        while (!remaining.isEmpty()) {
            SourceTextModule module = remaining.pop();
            if (!module.isEvaluated() && unfinished.add(module)) {
                remaining.addAll(module.getWaitingModules());
                remaining.addAll(dependents.getOrDefault(module, List.of()));
            }
        }
        if (modules.keySet().stream().allMatch(key -> modules.get(key) == find(key))) {
            // The modules have completed, or imports have replaced them.
            unfinished.forEach(ModuleLoader::detachEvaluation);
            interrupted.clear();
            unfinished = Set.of();
        }
    }

    private ImportMeta getImportMeta(String filename) {
        return importMetas.computeIfAbsent(getImportMetaKey(filename), key -> new ImportMeta(context, filename));
    }

    /**
     * The promises of the modules that wait for a top-level await.
     *
     * @throws JSException
     *             when one of the modules has thrown
     */
    private List<JSPromise> getPendingCompletions(Set<SourceTextModule> evaluated) {
        List<JSPromise> pending = new ArrayList<>();
        for (SourceTextModule module : evaluated) {
            SourceTextModule root = module.getRoot();
            if (root.getError() != null) {
                throw new JSException(root.getError());
            }
            if (!root.isEvaluated()) {
                pending.add(root.getCompletion());
            }
        }
        return pending;
    }

    /**
     * Import a module as a dynamic import does.
     *
     * @param specifier
     *            the specifier
     * @param referrer
     *            the name of the script or module of the import, or null
     * @param attributes
     *            the import attributes, or null
     * @param deferred
     *            whether the namespace evaluates the module when it is first used
     * @param promise
     *            the promise of the namespace, which this settles when the module still waits for a top-level await; or
     *            null for the host, which gets the namespace when the jobs have run. When code is running, they run
     *            only for a module that waits
     * @return the namespace, or null when it settles the promise
     * @throws JSException
     *             when the module, or one that it names, cannot be loaded or linked, or has thrown
     */
    public JSObject importModule(String specifier, String referrer, Map<String, String> attributes, boolean deferred,
            JSPromise promise) {
        context.requireOpen();
        Map<String, String> knownAttributes = attributes == null ? Map.of() : attributes;
        linker.requireSupportedAttributes(knownAttributes);
        String key = resolve(specifier, referrer);
        if (key == null) {
            throw createException(context.throwTypeError("Cannot find module '" + specifier + "'"));
        }
        if (promise == null && !interrupted.isEmpty() && (context.getVirtualMachine().getCurrentFrame() == null
                || isWaiting(modules.get(ModuleKey.ofJavaScript(key))))) {
            // The jobs that are left can complete a module that the host has interrupted.
            context.processMicrotasks();
        }
        findUnfinished();
        ModuleRecord module = load(key, knownAttributes);
        List<JSPromise> pending = List.of();
        if (module instanceof SourceTextModule sourceModule) {
            try {
                load(sourceModule);
                linker.link(sourceModule);
            } catch (StackOverflowError overflow) {
                // Each module of a chain is loaded and linked inside the one that names it.
                throw createException(context.throwRangeError("Maximum call stack size exceeded"));
            }
            // A deferred module is evaluated when its namespace is used, except for what has a top-level await.
            Set<SourceTextModule> evaluated = new LinkedHashSet<>();
            if (deferred) {
                evaluator.gatherAwaitingDependencies(sourceModule, evaluated, new HashSet<>());
            } else {
                evaluated.add(sourceModule);
            }
            evaluated.forEach(evaluator::evaluate);
            if (promise == null && (context.getVirtualMachine().getCurrentFrame() == null
                    || evaluated.stream().anyMatch(waiting -> !waiting.getRoot().isEvaluated()))) {
                context.processMicrotasks();
            }
            pending = getPendingCompletions(evaluated);
            PendingEvaluation importer = context.getRuntime().getPendingEvaluation();
            if (promise != null && importer != null) {
                evaluated.forEach(waiting -> waiting.getRoot().addDynamicImport(importer, promise));
            }
        }
        JSObject namespace = deferred ? module.getDeferredNamespace() : module.getNamespace();
        if (promise == null || pending.isEmpty()) {
            return namespace;
        }
        settleWhenComplete(promise, pending, namespace);
        return null;
    }

    /**
     * Whether what {@link #evaluate} has returned last is the promise of a module that waits for a top-level await. The
     * value of a module's last statement can be a promise as well, which says nothing about the module.
     *
     * @param result
     *            the result of the evaluation
     * @return true when the promise settles with the module
     */
    public boolean isCompletion(JSValue result) {
        return result != null && result == hostCompletion;
    }

    /**
     * Load the modules that a module names, and those that they do.
     *
     * @throws JSException
     *             when one cannot be found, read or compiled
     */
    private void load(SourceTextModule root) {
        List<SourceTextModule> loading = new ArrayList<>();
        boolean loaded = false;
        try {
            loadDependencies(root, root, loading);
            loaded = true;
        } finally {
            if (!loaded) {
                // The next import of any of these tries again.
                loading.forEach(module -> module.dependencies = null);
            }
        }
    }

    /**
     * Load a module that no declaration names.
     *
     * @param key
     *            the key of the module
     */
    private ModuleRecord load(String key, Map<String, String> attributes) {
        try {
            return read(key, attributes);
        } catch (UnreadableModuleException unreadable) {
            throw createException(context.throwTypeError(unreadable.getMessage()));
        }
    }

    private void loadDependencies(SourceTextModule root, SourceTextModule module, List<SourceTextModule> loading) {
        if (module.dependencies != null) {
            return;
        }
        module.dependencies = new LinkedHashMap<>();
        loading.add(module);
        for (ModuleEntries.Request request : module.entries.requests()) {
            ModuleRecord dependency = loadDependency(root, module, request);
            module.dependencies.put(request, dependency);
            if (dependency instanceof SourceTextModule sourceModule) {
                loadDependencies(root, sourceModule, loading);
            }
        }
    }

    private ModuleRecord loadDependency(SourceTextModule root, SourceTextModule module, ModuleEntries.Request request) {
        String key = resolve(request.specifier(), module.specifier);
        if (key == null) {
            throw linker.createError("Cannot find module '" + request.specifier() + "'", root, module,
                    request.location(), true);
        }
        try {
            return read(key, request.attributes());
        } catch (UnreadableModuleException unreadable) {
            throw linker.createError(unreadable.getMessage(), root, module, request.location(), true);
        }
    }

    private JSValue parseJson(String source) {
        // A JSON module is parsed by the realm's own %JSON.parse%, not by whatever JSON.parse holds now.
        JSFunction parse = (JSFunction) context.getIntrinsicGlobal("JSON.parse");
        JSValue value = parse.call(context, context.getIntrinsicGlobal("JSON"), new JSValue[]{new JSString(source)});
        if (context.hasPendingException()) {
            throw new JSException(context.takePendingException());
        }
        return value;
    }

    /**
     * The module of a key: the one there is, or one read through the host's module loader.
     *
     * @throws UnreadableModuleException
     *             when the module cannot be read, or is JSON and not imported as such
     */
    private ModuleRecord read(String key, Map<String, String> attributes) throws UnreadableModuleException {
        Payload payload = Payload.of(attributes.get("type"));
        if (payload == Payload.JAVASCRIPT && key.endsWith(JSON_SUFFIX)) {
            throw new UnreadableModuleException("Import attribute type must be 'json'");
        }
        ModuleKey moduleKey = new ModuleKey(key, payload);
        ModuleRecord module = find(moduleKey);
        if (module == null) {
            module = switch (payload) {
                case BYTES -> {
                    byte[] bytes = readBytes(key);
                    JSArrayBuffer buffer = new JSArrayBuffer(context, bytes);
                    context.transferPrototype(buffer, JSArrayBuffer.NAME);
                    buffer.setImmutable(true);
                    yield new SyntheticModule(context, key, "Bytes",
                            context.createJSUint8Array(buffer, 0, bytes.length));
                }
                case JAVASCRIPT -> compile(key, readText(key));
                case JSON -> new SyntheticModule(context, key, "JSON", parseJson(readText(key)));
                case TEXT -> new SyntheticModule(context, key, "Text", new JSString(readText(key)));
            };
            modules.put(moduleKey, module);
        }
        return module;
    }

    private byte[] readBytes(String key) throws UnreadableModuleException {
        try {
            return requireHostModuleLoader().load(key);
        } catch (IOException | RuntimeException unreadable) {
            throw new UnreadableModuleException("Cannot find module '" + key + "'");
        }
    }

    private String readText(String key) throws UnreadableModuleException {
        try {
            return requireHostModuleLoader().loadText(key);
        } catch (IOException | RuntimeException unreadable) {
            throw new UnreadableModuleException("Cannot find module '" + key + "'");
        }
    }

    private IJSModuleLoader requireHostModuleLoader() throws IOException {
        IJSModuleLoader moduleLoader = context.getRuntime().getOptions().getModuleLoader();
        if (moduleLoader == null) {
            throw new IOException("No module loader is installed");
        }
        return moduleLoader;
    }

    /**
     * The key that the host's module loader resolves a specifier to. The engine reads nothing that the host has not
     * resolved: a script could name any file otherwise.
     *
     * @return the key, or null when there is no such module or no loader
     */
    private String resolve(String specifier, String referrer) {
        IJSModuleLoader moduleLoader = context.getRuntime().getOptions().getModuleLoader();
        return moduleLoader != null ? moduleLoader.resolve(specifier, referrer) : null;
    }

    /** The key of source that the host evaluates under a name, by which imports find it. */
    private String resolveHostName(String filename) {
        if (modules.containsKey(ModuleKey.ofJavaScript(filename))) {
            // Keys are opaque: a virtual one can have forward slashes on Windows, or not be a path at all.
            return filename;
        }
        String key = resolve(filename, null);
        if (key != null) {
            return key;
        }
        try {
            return Paths.get(filename).normalize().toString();
        } catch (InvalidPathException notAPath) {
            return filename;
        }
    }

    /** Settle the promise of a dynamic import when all of the modules it waits for are complete. */
    private void settleWhenComplete(JSPromise promise, List<JSPromise> pending, JSObject namespace) {
        int[] remaining = {pending.size()};
        JSPromise.ResolveState settled = new JSPromise.ResolveState();
        JSNativeFunction onFulfilled = new JSNativeFunction(context, "", 0, (childContext, thisArg, args) -> {
            if (--remaining[0] == 0 && !settled.alreadyResolved) {
                settled.alreadyResolved = true;
                promise.resolve(childContext, namespace);
            }
            return JSUndefined.INSTANCE;
        });
        onFulfilled.initializePrototypeChain(context);
        JSNativeFunction onRejected = new JSNativeFunction(context, "", 1, (childContext, thisArg, args) -> {
            if (!settled.alreadyResolved) {
                settled.alreadyResolved = true;
                promise.reject(JSValue.argumentOrUndefined(args, 0));
            }
            return JSUndefined.INSTANCE;
        });
        onRejected.initializePrototypeChain(context);
        pending.forEach(completion -> completion.observe(context, onFulfilled, onRejected));
    }

    private static void detachEvaluation(ModuleRecord module) {
        if (module instanceof SourceTextModule sourceModule) {
            sourceModule.detachEvaluation();
        }
    }

    private static String getImportMetaKey(String filename) {
        return filename == null ? "" : filename;
    }

    private static boolean isWaiting(ModuleRecord module) {
        return module instanceof SourceTextModule sourceModule && sourceModule.hasBegun()
                && !sourceModule.getRoot().isEvaluated();
    }

    /**
     * What a module is found by. The same file can be imported as several kinds of payload, and the name is one that
     * the host has chosen, so it can be any string.
     */
    private record ModuleKey(String name, Payload payload) {
        static ModuleKey ofJavaScript(String name) {
            return new ModuleKey(name, Payload.JAVASCRIPT);
        }
    }

    /** What the text or the bytes of a module are. */
    private enum Payload {
        BYTES,
        JAVASCRIPT,
        JSON,
        TEXT;

        static Payload of(String type) {
            if (type == null) {
                return JAVASCRIPT;
            }
            return switch (type) {
                case "bytes" -> BYTES;
                case "json" -> JSON;
                case "text" -> TEXT;
                default -> JAVASCRIPT;
            };
        }
    }

    /** A module cannot be read, for a reason that the message tells. */
    private static final class UnreadableModuleException extends Exception {
        private UnreadableModuleException(String message) {
            super(message);
        }
    }
}
