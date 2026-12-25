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

import com.caoccao.qjs4j.core.IJSModuleLoader;
import com.caoccao.qjs4j.core.JSArrayBuffer;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;

/**
 * Loads modules, caches them, and decides when each one's body may run.
 * <p>
 * It owns the realm's module cache and the {@code import.meta} objects that go with it, resolves a specifier against
 * its referrer, and reads the three kinds of payload the engine understands: JavaScript source, JSON, and the
 * {@code type: 'text'} / {@code type: 'bytes'} attributes, whose single {@code default} export it manufactures without
 * compiling anything.
 * <p>
 * The harder half is ordering. A module whose body contains a top-level {@code await} finishes asynchronously, and
 * everything that imports it has to wait — so a dependent registers itself on the modules it is waiting for, an
 * {@code asyncEvaluationOrder} is stamped on each one as it is deferred, and
 * {@link AsyncModuleEvaluation#triggerPendingDependents} runs the ones that become ready in that order. This is ES2024
 * 16.2.1.5.2's AsyncModuleExecutionFulfilled / GatherAvailableAncestors, and {@code import defer} adds
 * ReadyForSyncExecution on top of it.
 */
public final class ModuleLoader {
    final AsyncModuleEvaluation asyncEvaluation;

    private final JSContext context;
    private final Map<String, JSDynamicImportModule> dynamicImportModuleCache = new HashMap<>();
    private final Map<String, JSObject> importMetaCache = new HashMap<>();
    private final ModuleLinker linker;
    private final ModuleSourceTransformer transformer;
    public ModuleLoader(JSContext context, ModuleSourceTransformer transformer, ModuleLinker linker) {
        this.context = context;
        this.transformer = transformer;
        this.linker = linker;
        this.asyncEvaluation = new AsyncModuleEvaluation(context, this);
    }

    public void awaitModuleEvaluation(JSDynamicImportModule module, JSPromise promise) {
        module.setAsyncEvaluationOrder(asyncEvaluation.nextAsyncEvaluationOrder());
        asyncEvaluation.awaitCompletion(module, promise);
    }

    /**
     * The module record the dynamic-import cache holds for a key, or null.
     * <p>
     * Package-private so {@link ModuleLinker} can look a module up without owning the cache.
     *
     * @param moduleCacheKey
     *            the resolved specifier, possibly qualified by an import type
     * @return the cached record, or null when there is none
     */
    public JSDynamicImportModule cachedModule(String moduleCacheKey) {
        return dynamicImportModuleCache.get(moduleCacheKey);
    }

    /**
     * Put a module record in the cache.
     * <p>
     * Package-private so the eval pipeline can register the module it is about to evaluate, which is what lets a
     * self-import see the re-entrancy.
     *
     * @param moduleCacheKey
     *            the resolved specifier, possibly qualified by an import type
     * @param moduleRecord
     *            the record to cache
     */
    public void cacheModule(String moduleCacheKey, JSDynamicImportModule moduleRecord) {
        dynamicImportModuleCache.put(moduleCacheKey, moduleRecord);
    }

    /**
     * Clear the module cache.
     */
    public void clearModuleCache() {
        dynamicImportModuleCache.clear();
        importMetaCache.clear();
    }

    public JSObject createImportMetaObject(String filename) {
        String cacheKey = filename != null ? filename : "";
        JSObject importMetaObject = importMetaCache.get(cacheKey);
        if (importMetaObject == null) {
            importMetaObject = new JSObject(context);
            importMetaObject.setPrototype(null);
            if (filename != null && !filename.isEmpty() && !filename.startsWith("<")) {
                importMetaObject.set(JSPropertyKey.fromString("url"), new JSString(filename));
            }
            importMetaCache.put(cacheKey, importMetaObject);
        }
        return importMetaObject;
    }

    public JSImportNamespaceObject createModuleNamespaceObject() {
        return new JSImportNamespaceObject(context);
    }

    public JSValue evaluateDynamicImportModule(JSDynamicImportModule moduleRecord) {
        if (!moduleRecord.hasExportSyntax()) {
            linker.validateModuleScriptEarlyErrors(moduleRecord.rawSource());
        }
        return context.eval(moduleRecord.transformedSource(), moduleRecord.resolvedSpecifier(), true);
    }

    /**
     * The module whose own generated source is about to be evaluated, rather than the text an author wrote.
     * <p>
     * A module with exports is evaluated by handing its rewritten source back to {@code eval} under the same file name,
     * and in that text the {@code export} declarations have already become ordinary assignments. Anything that reads it
     * as a module therefore sees a module that exports nothing.
     *
     * @param code
     *            the source about to be evaluated
     * @param filename
     *            the name it is being evaluated under
     * @return the module, or null when this is not a cached module's transformed source
     */
    public JSDynamicImportModule findTransformedModule(String code, String filename) {
        if (filename == null || filename.isEmpty() || filename.startsWith("<")) {
            return null;
        }
        String resolvedSpecifier;
        try {
            resolvedSpecifier = resolveDynamicImportSpecifier(filename, null, filename);
        } catch (JSException unresolvable) {
            context.clearPendingException();
            resolvedSpecifier = normalizeModuleSpecifier(filename);
        }
        JSDynamicImportModule moduleRecord = dynamicImportModuleCache.get(resolvedSpecifier);
        return moduleRecord != null && !Objects.equals(moduleRecord.rawSource(), code)
                && Objects.equals(moduleRecord.transformedSource(), code) ? moduleRecord : null;
    }

    public void finishLinkedModule(JSDynamicImportModule module) {
        linker.resolveDynamicImportReExports(module, new HashSet<>());
        module.namespace().finalizeNamespace();
        module.setStatus(JSDynamicImportModule.Status.EVALUATED);
    }

    void gatherDeferredAsyncDependencySpecifiers(String resolvedSpecifier, String sourceCode,
            Set<String> visitedSpecifiers, Set<String> asyncDependencySpecifiers) {
        if (!visitedSpecifiers.add(resolvedSpecifier)) {
            return;
        }
        String scanSourceCode = ModuleSourceScan.maskModuleComments(sourceCode);
        if (ModuleSourceTransformer.MODULE_TOP_LEVEL_AWAIT_PATTERN.matcher(scanSourceCode).find()) {
            asyncDependencySpecifiers.add(resolvedSpecifier);
            return;
        }
        Matcher matcher = ModuleSourceTransformer.MODULE_STATIC_IMPORT_PATTERN.matcher(scanSourceCode);
        while (matcher.find()) {
            String childSpecifier = ModuleSourceText.decodeModuleStringLiteralValue(matcher.group(1));
            String resolvedChildSpecifier = resolveDynamicImportSpecifier(childSpecifier, resolvedSpecifier,
                    childSpecifier);
            String childSourceCode;
            try {
                JSDynamicImportModule childRecord = dynamicImportModuleCache.get(resolvedChildSpecifier);
                if (childRecord != null && childRecord.rawSource() != null && !childRecord.rawSource().isEmpty()) {
                    childSourceCode = childRecord.rawSource();
                } else {
                    childSourceCode = readModuleText(resolvedChildSpecifier);
                }
            } catch (IOException ioException) {
                throw new JSException(context.throwTypeError("Cannot find module '" + childSpecifier + "'"));
            }
            gatherDeferredAsyncDependencySpecifiers(resolvedChildSpecifier, childSourceCode, visitedSpecifiers,
                    asyncDependencySpecifiers);
        }
    }

    String getDynamicImportCacheKey(String resolvedSpecifier, Map<String, String> importAttributes) {
        if (importAttributes != null) {
            for (Map.Entry<String, String> attribute : importAttributes.entrySet()) {
                if (!"type".equals(attribute.getKey())
                        || !Set.of("json", "text", "bytes").contains(attribute.getValue())) {
                    throw new JSException(context.throwTypeError("Import attribute \"" + attribute.getKey()
                            + "\" with value \"" + attribute.getValue() + "\" is not supported"));
                }
            }
        }
        if (importAttributes == null) {
            return resolvedSpecifier;
        }
        String importType = importAttributes.get("type");
        if ("text".equals(importType) || "bytes".equals(importType)) {
            return resolvedSpecifier + "\u0000type=" + importType;
        }
        return resolvedSpecifier;
    }

    public JSObject loadDynamicImportModule(String specifier, String referrerFilename) {
        return loadDynamicImportModule(specifier, referrerFilename, null);
    }

    public JSObject loadDynamicImportModule(String specifier, String referrerFilename,
            Map<String, String> importAttributes) {
        return loadDynamicImportModule(specifier, referrerFilename, importAttributes, null, null);
    }

    /**
     * Load a dynamic import module. When importPromise and resolveState are provided (from a dynamic import()
     * expression), the method chains the import promise onto the module's async evaluation promise if the module has
     * TLA. Returns null when the import promise is handled internally.
     */
    public JSObject loadDynamicImportModule(String specifier, String referrerFilename,
            Map<String, String> importAttributes, JSPromise importPromise, JSPromise.ResolveState resolveState) {
        // Everything evaluated from here down is a module pulled in to satisfy an import,
        // not the module the host asked for. See getImportedModuleBodyEvaluationCount().
        boolean previouslyEvaluatingImportedModule = context.isEvaluatingImportedModule();
        context.setEvaluatingImportedModule(true);
        try {
            return loadDynamicImportModuleInternal(specifier, referrerFilename, importAttributes, importPromise,
                    resolveState);
        } finally {
            context.setEvaluatingImportedModule(previouslyEvaluatingImportedModule);
        }
    }

    public JSObject loadDynamicImportModuleDeferred(String specifier, String referrerFilename,
            Map<String, String> importAttributes) {
        return loadDynamicImportModuleDeferred(specifier, referrerFilename, importAttributes, null, null);
    }

    /**
     * Load a module in deferred mode. When importPromise and resolveState are provided (dynamic import.defer() case),
     * the method handles resolving the import promise internally — chaining it onto TLA evaluation promises if needed.
     * Returns null when the import promise is handled internally.
     */
    public JSObject loadDynamicImportModuleDeferred(String specifier, String referrerFilename,
            Map<String, String> importAttributes, JSPromise importPromise, JSPromise.ResolveState resolveState) {
        // Everything evaluated from here down is a module pulled in to satisfy an import,
        // not the module the host asked for. See getImportedModuleBodyEvaluationCount().
        boolean previouslyEvaluatingImportedModule = context.isEvaluatingImportedModule();
        context.setEvaluatingImportedModule(true);
        try {
            return loadDynamicImportModuleDeferredInternal(specifier, referrerFilename, importAttributes, importPromise,
                    resolveState);
        } finally {
            context.setEvaluatingImportedModule(previouslyEvaluatingImportedModule);
        }
    }

    JSObject loadDynamicImportModuleDeferredInternal(String specifier, String referrerFilename,
            Map<String, String> importAttributes, JSPromise importPromise, JSPromise.ResolveState resolveState) {
        String resolvedSpecifier = resolveDynamicImportSpecifier(specifier, referrerFilename, specifier);
        String moduleCacheKey = getDynamicImportCacheKey(resolvedSpecifier, importAttributes);
        JSDynamicImportModule moduleRecord = dynamicImportModuleCache.get(moduleCacheKey);
        if (moduleRecord == null) {
            moduleRecord = new JSDynamicImportModule(resolvedSpecifier, createModuleNamespaceObject());
            moduleRecord.setStatus(JSDynamicImportModule.Status.LOADING);
            moduleRecord.setDeferredPreload(true);
            dynamicImportModuleCache.put(moduleCacheKey, moduleRecord);
            try {
                String sourceCode = loadModuleSource(moduleRecord, resolvedSpecifier, importAttributes);
                if (sourceCode == null) {
                    return moduleRecord.namespace();
                }
                transformer.parseDynamicImportModuleSource(moduleRecord);
                // Eagerly validate syntax of deferred modules per spec.
                // SyntaxErrors are not deferred — they must be detected at linking time.
                transformer.requireDependencyModuleSourceCompiles(sourceCode, resolvedSpecifier);
            } catch (IOException ioException) {
                dynamicImportModuleCache.remove(moduleCacheKey);
                throw new JSException(context.throwTypeError("Cannot find module '" + resolvedSpecifier + "'"));
            } catch (JSException jsException) {
                dynamicImportModuleCache.remove(moduleCacheKey);
                throw jsException;
            }
        }

        if (moduleRecord.status() == JSDynamicImportModule.Status.EVALUATED
                || moduleRecord.status() == JSDynamicImportModule.Status.EVALUATED_ERROR) {
            // Even for already-evaluated (or error) modules, return the deferred namespace wrapper.
            // Deferred namespaces are distinct objects from eager namespaces per spec.
            // For EVALUATED_ERROR, ensureEvaluated() will rethrow the cached error.
            if (moduleRecord.deferredNamespace() == null) {
                moduleRecord.setDeferredNamespace(new JSDeferredModuleNamespace(context, moduleRecord));
            }
            return moduleRecord.deferredNamespace();
        }

        LinkedHashSet<String> asyncDependencySpecifiers = new LinkedHashSet<>();
        gatherDeferredAsyncDependencySpecifiers(resolvedSpecifier, moduleRecord.rawSource(), new HashSet<>(),
                asyncDependencySpecifiers);
        List<JSPromise> tlaEvaluationPromises = new ArrayList<>();
        boolean prevSuppress = context.isSuppressingEvalMicrotasks();
        context.setSuppressingEvalMicrotasks(true);
        try {
            for (String asyncDependencySpecifier : asyncDependencySpecifiers) {
                if (asyncDependencySpecifier.equals(resolvedSpecifier)
                        && moduleRecord.status() == JSDynamicImportModule.Status.LOADING) {
                    // Self-module with TLA: set EVALUATING before eval so nested
                    // deferred imports of this module see the correct state.
                    moduleRecord.setStatus(JSDynamicImportModule.Status.EVALUATING);
                    JSValue evalResult = evaluateDynamicImportModule(moduleRecord);
                    if (moduleRecord.hasTLA() && evalResult instanceof JSPromise asyncPromise) {
                        asyncEvaluation.awaitCompletion(moduleRecord, asyncPromise);
                        tlaEvaluationPromises.add(asyncPromise);
                    } else {
                        finishLinkedModule(moduleRecord);
                    }
                } else {
                    JSDynamicImportModule depRecord = loadJSDynamicImportModule(asyncDependencySpecifier,
                            new HashSet<>(), importAttributes);
                    if (depRecord.status() == JSDynamicImportModule.Status.EVALUATING_ASYNC
                            && depRecord.asyncEvaluationPromise() != null) {
                        tlaEvaluationPromises.add(depRecord.asyncEvaluationPromise());
                    }
                }
            }
        } finally {
            context.setSuppressingEvalMicrotasks(prevSuppress);
        }

        if (moduleRecord.deferredNamespace() == null) {
            moduleRecord.setDeferredNamespace(new JSDeferredModuleNamespace(context, moduleRecord));
        }

        // When called from dynamic import.defer() (importPromise != null) and there are
        // pending TLA evaluation promises, chain the import promise resolution onto them
        // using a Promise.all-like counter. This avoids relying on context.processMicrotasks()
        // which is a no-op when called re-entrantly from within a microtask.
        if (importPromise != null && !tlaEvaluationPromises.isEmpty()) {
            asyncEvaluation.chainImportPromiseOntoAsyncDependencies(tlaEvaluationPromises,
                    moduleRecord.deferredNamespace(), importPromise, resolveState);
            return null; // Import promise will be resolved via TLA promise chain
        }

        // Static import defer case: drain microtasks to complete EVALUATING_ASYNC modules.
        // Only drain when not called from evaluateModuleImportsInOrder
        // (which has its own drain after all imports are processed).
        if (!context.isSuppressingEvalMicrotasks() && !asyncDependencySpecifiers.isEmpty()) {
            context.processMicrotasks();
        }

        return moduleRecord.deferredNamespace();
    }

    JSObject loadDynamicImportModuleInternal(String specifier, String referrerFilename,
            Map<String, String> importAttributes, JSPromise importPromise, JSPromise.ResolveState resolveState) {
        String resolvedSpecifier = resolveDynamicImportSpecifier(specifier, referrerFilename, specifier);
        String moduleCacheKey = getDynamicImportCacheKey(resolvedSpecifier, importAttributes);
        // Check if the module was pre-loaded (deferred) but not yet evaluated.
        JSDynamicImportModule preloaded = dynamicImportModuleCache.get(moduleCacheKey);
        if (preloaded != null && preloaded.status() == JSDynamicImportModule.Status.LOADING
                && preloaded.deferredPreload()) {
            try {
                evaluateDynamicImportModule(preloaded);
                finishLinkedModule(preloaded);
            } catch (JSException jsException) {
                preloaded.failEvaluation(jsException.getErrorValue());
                throw jsException;
            }
            return preloaded.namespace();
        }
        JSDynamicImportModule moduleRecord = loadJSDynamicImportModule(resolvedSpecifier, new HashSet<>(),
                importAttributes);
        // If the module is still completing async evaluation, chain the import promise
        // onto the module's async evaluation promise instead of resolving immediately.
        if (importPromise != null && resolveState != null
                && moduleRecord.status() == JSDynamicImportModule.Status.EVALUATING_ASYNC
                && moduleRecord.asyncEvaluationPromise() != null) {
            asyncEvaluation.chainImportPromiseOntoAsyncModule(moduleRecord, importPromise, resolveState);
            return null;
        }
        if (importPromise != null && resolveState != null
                && moduleRecord.status() != JSDynamicImportModule.Status.EVALUATED_ERROR) {
            List<JSPromise> asyncDependencyPromises = asyncEvaluation
                    .getEvaluatingAsyncDependencyPromises(moduleRecord);
            if (!asyncDependencyPromises.isEmpty()) {
                asyncEvaluation.chainImportPromiseOntoAsyncDependencies(asyncDependencyPromises,
                        moduleRecord.namespace(), importPromise, resolveState);
                return null;
            }
        }
        // If the module evaluation failed, throw so the import() promise gets rejected
        if (moduleRecord.status() == JSDynamicImportModule.Status.EVALUATED_ERROR) {
            throw new JSException(moduleRecord.evaluationError());
        }
        return moduleRecord.namespace();
    }

    JSDynamicImportModule loadJSDynamicImportModule(String resolvedSpecifier, Set<String> importResolutionStack,
            Map<String, String> importAttributes) {
        String moduleCacheKey = getDynamicImportCacheKey(resolvedSpecifier, importAttributes);
        JSDynamicImportModule cachedRecord = dynamicImportModuleCache.get(moduleCacheKey);
        if (cachedRecord != null) {
            if (cachedRecord.status() == JSDynamicImportModule.Status.EVALUATED) {
                return cachedRecord;
            }
            if (cachedRecord.status() == JSDynamicImportModule.Status.EVALUATED_ERROR) {
                throw new JSException(cachedRecord.evaluationError());
            }
            if (cachedRecord.status() == JSDynamicImportModule.Status.LOADING
                    || cachedRecord.status() == JSDynamicImportModule.Status.EVALUATING
                    || cachedRecord.status() == JSDynamicImportModule.Status.EVALUATING_ASYNC) {
                return cachedRecord;
            }
        }

        JSDynamicImportModule moduleRecord = new JSDynamicImportModule(resolvedSpecifier,
                createModuleNamespaceObject());
        moduleRecord.setStatus(JSDynamicImportModule.Status.LOADING);
        dynamicImportModuleCache.put(moduleCacheKey, moduleRecord);

        try {
            String sourceCode = loadModuleSource(moduleRecord, resolvedSpecifier, importAttributes);
            if (sourceCode == null) {
                return moduleRecord;
            }
            // The dependency's own early errors, raised against the dependency's own text. Without
            // this they surfaced only once the file had become generated module code, so a
            // duplicate `__proto__` at offset 33 of a 53-character file was reported at offset 228.
            transformer.requireDependencyModuleSourceCompiles(sourceCode, resolvedSpecifier);
            transformer.parseDynamicImportModuleSource(moduleRecord);
            linker.resolveDynamicImportReExports(moduleRecord, importResolutionStack);
            // Pre-load all static imports so we can detect EVALUATING_ASYNC dependencies.
            // Without this, a module's deps aren't loaded until eval() → evaluateModuleImportsInOrder,
            // which is too late for the hasEvaluatingAsyncDependency check.
            if (context.isSuppressingEvalMicrotasks()) {
                preloadStaticImports(moduleRecord, importResolutionStack, importAttributes);
            }
            if (context.isSuppressingEvalMicrotasks() && asyncEvaluation.hasEvaluatingAsyncDependency(moduleRecord)) {
                // ES2024 16.2.1.5.2.1: Module depends on an EVALUATING_ASYNC module.
                // Don't evaluate yet; register as a pending dependent.
                // Set EVALUATING_ASYNC so transitive dependents also defer.
                moduleRecord.setAsyncEvaluationOrder(asyncEvaluation.nextAsyncEvaluationOrder());
                moduleRecord.setStatus(JSDynamicImportModule.Status.EVALUATING_ASYNC);
                asyncEvaluation.registerPendingDependent(moduleRecord);
                return moduleRecord;
            }
            if (moduleRecord.hasTLA()) {
                // Set EVALUATING before eval so nested deferred imports see correct state.
                moduleRecord.setStatus(JSDynamicImportModule.Status.EVALUATING);
                // Suppress microtasks during eval so we can register the completion
                // callback before the microtask drain.
                boolean prevSuppress = context.isSuppressingEvalMicrotasks();
                context.setSuppressingEvalMicrotasks(true);
                JSValue evalResult;
                try {
                    evalResult = evaluateDynamicImportModule(moduleRecord);
                } finally {
                    context.setSuppressingEvalMicrotasks(prevSuppress);
                }
                if (evalResult instanceof JSPromise asyncPromise) {
                    awaitModuleEvaluation(moduleRecord, asyncPromise);
                    if (!context.isSuppressingEvalMicrotasks()) {
                        // Not in a suppressed context — drain microtasks now to
                        // let the async module complete before returning.
                        context.processMicrotasks();
                    }
                    return moduleRecord;
                }
                // TLA module but eval didn't return a promise (e.g., no actual await hit).
                // Fall through to normal completion.
            } else {
                evaluateDynamicImportModule(moduleRecord);
            }
            moduleRecord.namespace().finalizeNamespace();
            moduleRecord.setStatus(JSDynamicImportModule.Status.EVALUATED);
            return moduleRecord;
        } catch (IOException ioException) {
            // The record was registered before the payload was read, and the read never happened —
            // so there is no module here, only a specifier that resolved to something unreadable, a
            // directory being the ordinary case. Leaving the record behind makes the next import of
            // the same specifier find it, see LOADING, and answer with a namespace nothing ever
            // populated, rather than failing the way the first one did. The deferred path above
            // already evicts for the same reason.
            dynamicImportModuleCache.remove(moduleCacheKey);
            throw new JSException(context.throwTypeError("Cannot find module '" + resolvedSpecifier + "'"));
        } catch (JSSyntaxErrorException syntaxErrorException) {
            JSValue error = context.throwSyntaxError(syntaxErrorException.getMessage(),
                    syntaxErrorException.getSourceLocation());
            moduleRecord.failEvaluation(error);
            throw new JSException(error);
        } catch (JSCompilerException compilerException) {
            JSValue error = context.throwSyntaxError(compilerException.getMessage(),
                    compilerException.getSourceLocation());
            moduleRecord.failEvaluation(error);
            throw new JSException(error);
        } catch (JSException jsException) {
            // Keep the module in cache with EVALUATED_ERROR status so that subsequent
            // deferred imports can rethrow the same error object (per spec).
            moduleRecord.failEvaluation(jsException.getErrorValue());
            throw jsException;
        } catch (RuntimeException exception) {
            dynamicImportModuleCache.remove(moduleCacheKey);
            // A script error carried by a VM or engine exception keeps its value; an engine defect is rethrown.
            throw new JSException(context.takeRejectionReason(exception));
        }
    }

    /** Load source text for the parser, or complete a data module and return null. */
    private String loadModuleSource(JSDynamicImportModule moduleRecord, String resolvedSpecifier,
            Map<String, String> importAttributes) throws IOException {
        String type = importAttributes == null ? null : importAttributes.get("type");
        JSValue defaultExport;
        if ("bytes".equals(type)) {
            byte[] bytes = readModuleBytes(resolvedSpecifier);
            moduleRecord.setRawSource("");
            JSArrayBuffer buffer = new JSArrayBuffer(context, bytes);
            context.transferPrototype(buffer, JSArrayBuffer.NAME);
            buffer.setImmutable(true);
            defaultExport = context.createJSUint8Array(buffer, 0, bytes.length);
        } else {
            String source = readModuleText(resolvedSpecifier);
            if ("text".equals(type)) {
                // Text modules export the original content without parsing declaration-like text.
                moduleRecord.setRawSource(source);
                defaultExport = new JSString(source);
            } else {
                moduleRecord.setRawSource(transformer.normalizeModuleDeclarationLines(source));
                if (!resolvedSpecifier.endsWith(".json")) {
                    return source;
                }
                if (!"json".equals(type)) {
                    throw new JSException(context.throwTypeError("Import attribute type must be 'json'"));
                }
                defaultExport = parseJsonModuleSource(source);
            }
        }

        context.importBindingInstaller().defineDynamicImportNamespaceValue(moduleRecord, "default", defaultExport);
        moduleRecord.explicitExportNames().add("default");
        moduleRecord.exportOrigins().put("default", resolvedSpecifier);
        moduleRecord.namespace().finalizeNamespace();
        moduleRecord.setStatus(JSDynamicImportModule.Status.EVALUATED);
        return null;
    }

    /**
     * How many modules the dynamic-import cache holds.
     * <p>
     * Read by {@link ModuleSourceTransformer} when it invents a name for a module's generated export binding, so two
     * modules transformed in one realm cannot collide on it.
     *
     * @return the number of cached module records
     */
    int moduleCacheSize() {
        return dynamicImportModuleCache.size();
    }

    public String normalizeModuleSpecifier(String specifier) {
        if (specifier == null || specifier.isEmpty()) {
            return "";
        }
        try {
            return Paths.get(specifier).normalize().toString();
        } catch (InvalidPathException invalidPathException) {
            return specifier;
        }
    }

    JSValue parseJsonModuleSource(String sourceCode) {
        // A JSON module is parsed by the realm's own %JSON.parse%, not by whatever JSON.parse holds now.
        JSFunction parseFunction = (JSFunction) context.getIntrinsicGlobal("JSON.parse");
        JSValue parsedValue = parseFunction.call(context, context.getIntrinsicGlobal("JSON"),
                new JSValue[]{new JSString(sourceCode)});
        if (context.hasPendingException()) {
            JSValue error = context.takePendingException();
            throw new JSException(error);
        }
        return parsedValue;
    }

    /**
     * Pre-load all static imports of a module so that EVALUATING_ASYNC dependencies are discovered before we decide
     * whether to defer or evaluate the module.
     */
    void preloadStaticImports(JSDynamicImportModule moduleRecord, Set<String> importResolutionStack,
            Map<String, String> importAttributes) {
        String scanSource = ModuleSourceScan.maskModuleComments(moduleRecord.rawSource());
        Matcher matcher = ModuleSourceTransformer.MODULE_STATIC_IMPORT_PATTERN.matcher(scanSource);
        while (matcher.find()) {
            // Skip import defer statements — deferred modules must not be eagerly evaluated
            String fullMatch = matcher.group(0).stripLeading();
            if (fullMatch.startsWith("import") && fullMatch.length() > 6) {
                String afterImport = fullMatch.substring(6).stripLeading();
                if (afterImport.startsWith("defer")) {
                    continue;
                }
            }
            String specifier = ModuleSourceText.decodeModuleStringLiteralValue(matcher.group(1));
            try {
                String resolved = resolveDynamicImportSpecifier(specifier, moduleRecord.resolvedSpecifier(), specifier);
                JSDynamicImportModule depRecord = dynamicImportModuleCache.get(resolved);
                if (depRecord != null) {
                    // ES2024 16.2.1.5.2.1 step 11.d: If the dependency is still on the
                    // evaluation stack (LOADING/EVALUATING), we're in a cycle. Set the
                    // current module's cycleRoot to the dependency's root (or the dependency
                    // itself if it has no cycle root).
                    if (depRecord.status() == JSDynamicImportModule.Status.LOADING
                            || depRecord.status() == JSDynamicImportModule.Status.EVALUATING) {
                        JSDynamicImportModule root = depRecord.cycleRoot() != null ? depRecord.cycleRoot() : depRecord;
                        moduleRecord.setCycleRoot(root);
                    }
                } else {
                    loadJSDynamicImportModule(resolved, new HashSet<>(importResolutionStack), importAttributes);
                }
            } catch (JSException ignored) {
                // Skip unresolvable specifiers. Clear the pending exception the matching
                // throwTypeError left behind, so the context does not stay in an exception state.
                context.clearPendingException();
            }
        }
    }

    /**
     * Read a module's payload through the host's module loader.
     *
     * @param resolvedSpecifier
     *            the module's key
     * @return the payload's bytes
     * @throws IOException
     *             when the module cannot be read, or no loader is installed
     */
    byte[] readModuleBytes(String resolvedSpecifier) throws IOException {
        return requireHostModuleLoader().load(resolvedSpecifier);
    }

    /**
     * Read a module's payload as UTF-8 text through the host's module loader.
     *
     * @param resolvedSpecifier
     *            the module's key
     * @return the payload's text
     * @throws IOException
     *             when the module cannot be read, or no loader is installed
     */
    String readModuleText(String resolvedSpecifier) throws IOException {
        return requireHostModuleLoader().loadText(resolvedSpecifier);
    }

    /**
     * Implements ReadyForSyncExecution(_module_, _seen_) from the import-defer spec. Returns true if the module and all
     * its transitive dependencies can be evaluated synchronously.
     */
    public boolean readyForSyncExecution(String resolvedSpecifier, Set<String> seen) {
        if (!seen.add(resolvedSpecifier)) {
            return true;
        }
        JSDynamicImportModule record = dynamicImportModuleCache.get(resolvedSpecifier);
        if (record != null) {
            if (record.status() == JSDynamicImportModule.Status.EVALUATED
                    || record.status() == JSDynamicImportModule.Status.EVALUATED_ERROR) {
                return true;
            }
            if (record.status() == JSDynamicImportModule.Status.EVALUATING
                    || record.status() == JSDynamicImportModule.Status.EVALUATING_ASYNC) {
                return false;
            }
        }
        // For LOADING status or no record, check the source for TLA and dependencies
        String sourceCode = null;
        if (record != null && record.rawSource() != null) {
            sourceCode = record.rawSource();
        } else {
            try {
                sourceCode = readModuleText(resolvedSpecifier);
            } catch (IOException ioException) {
                return true;
            }
        }
        String scanSourceCode = ModuleSourceScan.maskModuleComments(sourceCode);
        if (ModuleSourceTransformer.MODULE_TOP_LEVEL_AWAIT_PATTERN.matcher(scanSourceCode).find()) {
            return false;
        }
        Matcher matcher = ModuleSourceTransformer.MODULE_STATIC_IMPORT_PATTERN.matcher(scanSourceCode);
        while (matcher.find()) {
            String childSpecifier = ModuleSourceText.decodeModuleStringLiteralValue(matcher.group(1));
            String resolvedChildSpecifier;
            try {
                resolvedChildSpecifier = resolveDynamicImportSpecifier(childSpecifier, resolvedSpecifier,
                        childSpecifier);
            } catch (JSException jsException) {
                continue;
            }
            if (!readyForSyncExecution(resolvedChildSpecifier, seen)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Drop a module record from the cache.
     * <p>
     * Package-private so the eval pipeline can evict the record it registered when the evaluation it registered it for
     * did not complete.
     *
     * @param moduleCacheKey
     *            the resolved specifier, possibly qualified by an import type
     */
    public void removeCachedModule(String moduleCacheKey) {
        dynamicImportModuleCache.remove(moduleCacheKey);
    }

    private IJSModuleLoader requireHostModuleLoader() throws IOException {
        IJSModuleLoader moduleLoader = context.getRuntime().getOptions().getModuleLoader();
        if (moduleLoader == null) {
            throw new IOException("No module loader is installed");
        }
        return moduleLoader;
    }

    /**
     * Resolve a specifier to a module key through the host's module loader.
     * <p>
     * The engine does not resolve a specifier to a path and read it with {@link Files} itself: any script could then
     * read any file the process could — {@code import('/etc/hosts', { with: { type: 'text' } })} would return its
     * contents — and the embedder would have no way to intercept or refuse it.
     *
     * @param specifier
     *            the specifier as written
     * @param referrerFilename
     *            the importing module's key or file name, or null
     * @param errorSpecifier
     *            the specifier to name in the error
     * @return the module's key
     * @throws JSException
     *             a {@code TypeError} when the module cannot be found, or no loader is installed
     */
    public String resolveDynamicImportSpecifier(String specifier, String referrerFilename, String errorSpecifier) {
        String resolvedSpecifier = resolveOrNull(specifier, referrerFilename);
        if (resolvedSpecifier == null) {
            throw new JSException(context.throwTypeError("Cannot find module '" + errorSpecifier + "'"));
        }
        return resolvedSpecifier;
    }

    /**
     * The key the host's module loader resolves a specifier to, for a scan that looks ahead at imports and leaves a
     * specifier that resolves to nothing for the import itself to report. An exception from the host's loader is not a
     * script error and propagates.
     *
     * @param specifier
     *            the specifier as written
     * @param referrerFilename
     *            the importing module's key, or null
     * @return the key, or null when the loader resolves the specifier to no module or there is no loader
     */
    String resolveOrNull(String specifier, String referrerFilename) {
        IJSModuleLoader moduleLoader = context.getRuntime().getOptions().getModuleLoader();
        return moduleLoader != null ? moduleLoader.resolve(specifier, referrerFilename) : null;
    }

}
