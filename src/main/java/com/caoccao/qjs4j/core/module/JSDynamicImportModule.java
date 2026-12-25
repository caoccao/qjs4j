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

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSValue;

import java.util.*;

/**
 * Tracks the loading, evaluation, and export state of a dynamically imported module.
 */
public final class JSDynamicImportModule {
    private final Set<String> ambiguousExportNames;
    private int asyncEvaluationOrder;
    private JSPromise asyncEvaluationPromise;
    private JSDynamicImportModule cycleRoot;
    private String defaultExportFunctionName;
    private JSObject deferredNamespace;
    private boolean deferredPreload;
    private JSValue evaluationError;
    private final Set<String> explicitExportNames;
    private String exportBindingName;
    private final Map<String, String> exportOrigins;
    private boolean hasExportSyntax;
    private boolean hasTLA;
    private final List<HoistedFunctionExportBinding> hoistedFunctionExportBindings;
    private boolean hoistedFunctionExportBindingsInitialized;
    private final List<LocalExportBinding> localExportBindings;
    private final JSImportNamespaceObject namespace;
    private int pendingAsyncDependencyCount;
    private final List<JSDynamicImportModule> pendingDependents;
    private String rawSource;
    private final List<ReExportBinding> reExportBindings;
    private final String resolvedSpecifier;
    private Status status;
    private String transformedSource;

    public JSDynamicImportModule(String resolvedSpecifier, JSImportNamespaceObject namespace) {
        this.ambiguousExportNames = new HashSet<>();
        this.asyncEvaluationOrder = -1;
        this.explicitExportNames = new HashSet<>();
        this.exportOrigins = new HashMap<>();
        this.namespace = namespace;
        this.hoistedFunctionExportBindings = new ArrayList<>();
        this.localExportBindings = new ArrayList<>();
        this.pendingAsyncDependencyCount = 0;
        this.pendingDependents = new ArrayList<>();
        this.reExportBindings = new ArrayList<>();
        this.resolvedSpecifier = resolvedSpecifier;
        this.status = Status.LOADING;
        this.asyncEvaluationPromise = null;
        this.cycleRoot = null;
        this.deferredNamespace = null;
        this.deferredPreload = false;
        this.evaluationError = null;
        this.exportBindingName = null;
        this.hasExportSyntax = false;
        this.hoistedFunctionExportBindingsInitialized = false;
        this.hasTLA = false;
        this.rawSource = "";
        this.transformedSource = "";
    }

    Set<String> ambiguousExportNames() {
        return ambiguousExportNames;
    }

    int asyncEvaluationOrder() {
        return asyncEvaluationOrder;
    }

    JSPromise asyncEvaluationPromise() {
        return asyncEvaluationPromise;
    }

    JSDynamicImportModule cycleRoot() {
        return cycleRoot;
    }

    void decrementPendingAsyncDependencyCount() {
        this.pendingAsyncDependencyCount--;
    }

    /**
     * The generated name under which the transformed source declares the default export when that is an anonymous
     * function, or null.
     */
    public String defaultExportFunctionName() {
        return defaultExportFunctionName;
    }

    JSObject deferredNamespace() {
        return deferredNamespace;
    }

    boolean deferredPreload() {
        return deferredPreload;
    }

    public JSValue evaluationError() {
        return evaluationError;
    }

    Set<String> explicitExportNames() {
        return explicitExportNames;
    }

    public String exportBindingName() {
        return exportBindingName;
    }

    Map<String, String> exportOrigins() {
        return exportOrigins;
    }

    public void failEvaluation(JSValue evaluationError) {
        this.evaluationError = evaluationError;
        this.status = Status.EVALUATED_ERROR;
    }

    public boolean hasExportSyntax() {
        return hasExportSyntax;
    }

    public boolean hasTLA() {
        return hasTLA;
    }

    List<HoistedFunctionExportBinding> hoistedFunctionExportBindings() {
        return hoistedFunctionExportBindings;
    }

    boolean hoistedFunctionExportBindingsInitialized() {
        return hoistedFunctionExportBindingsInitialized;
    }

    List<LocalExportBinding> localExportBindings() {
        return localExportBindings;
    }

    public JSImportNamespaceObject namespace() {
        return namespace;
    }

    int pendingAsyncDependencyCount() {
        return pendingAsyncDependencyCount;
    }

    List<JSDynamicImportModule> pendingDependents() {
        return pendingDependents;
    }

    public String rawSource() {
        return rawSource;
    }

    List<ReExportBinding> reExportBindings() {
        return reExportBindings;
    }

    public String resolvedSpecifier() {
        return resolvedSpecifier;
    }

    void setAsyncEvaluationOrder(int order) {
        this.asyncEvaluationOrder = order;
    }

    void setAsyncEvaluationPromise(JSPromise promise) {
        this.asyncEvaluationPromise = promise;
    }

    void setCycleRoot(JSDynamicImportModule cycleRoot) {
        this.cycleRoot = cycleRoot;
    }

    void setDefaultExportFunctionName(String defaultExportFunctionName) {
        this.defaultExportFunctionName = defaultExportFunctionName;
    }

    void setDeferredNamespace(JSObject deferredNamespace) {
        this.deferredNamespace = deferredNamespace;
    }

    void setDeferredPreload(boolean deferredPreload) {
        this.deferredPreload = deferredPreload;
    }

    void setExportBindingName(String exportBindingName) {
        this.exportBindingName = exportBindingName;
    }

    void setHasExportSyntax(boolean hasExportSyntax) {
        this.hasExportSyntax = hasExportSyntax;
    }

    void setHasTLA(boolean hasTLA) {
        this.hasTLA = hasTLA;
    }

    void setHoistedFunctionExportBindingsInitialized(boolean hoistedFunctionExportBindingsInitialized) {
        this.hoistedFunctionExportBindingsInitialized = hoistedFunctionExportBindingsInitialized;
    }

    void setPendingAsyncDependencyCount(int count) {
        this.pendingAsyncDependencyCount = count;
    }

    public void setRawSource(String rawSource) {
        this.rawSource = rawSource;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    void setTransformedSource(String transformedSource) {
        this.transformedSource = transformedSource;
    }

    public Status status() {
        return status;
    }

    public String transformedSource() {
        return transformedSource;
    }

    record HoistedFunctionExportBinding(String localName, String exportedName, String functionDeclarationSource) {
    }

    record LocalExportBinding(String localName, String exportedName) {
    }

    record ReExportBinding(String sourceSpecifier, String importedName, String exportedName, boolean starExport) {
    }

    public enum Status {
        EVALUATED,
        EVALUATED_ERROR,
        EVALUATING,
        EVALUATING_ASYNC,
        LOADING
    }
}
