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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.eval.JSEvalEnvironment;
import com.caoccao.qjs4j.core.module.ImportMeta;
import com.caoccao.qjs4j.core.property.JSShape;

/**
 * Abstract base class for JavaScript function types. In JavaScript, functions are objects, so JSFunction extends
 * JSObject.
 */
public abstract sealed class JSFunction extends JSObject implements JSNativeCallback
        permits JSBytecodeFunction, JSNativeFunction, JSBoundFunction {
    public static final String NAME = "Function";
    private JSContext homeContext;
    private JSObject homeObject;
    /** Where the code of the function comes from, which the functions it creates share. */
    private Origin origin;

    protected JSFunction(JSContext context) {
        super(context);
        origin = Origin.UNKNOWN;
    }

    /**
     * Create a function with its first own properties.
     *
     * @param homeContext
     *            the realm the function runs in
     */
    JSFunction(JSContext context, JSContext homeContext, JSObject prototype, JSShape shape, JSValue[] propertyValues) {
        super(context, prototype, shape, propertyValues);
        origin = Origin.UNKNOWN;
        this.homeContext = homeContext;
    }

    /** A closure has the model's realm, home object and origin, and its own property storage. */
    JSFunction(JSFunction model, JSShape shape, JSValue[] properties) {
        super(model.context, model.prototype, shape, properties);
        homeContext = model.homeContext;
        homeObject = model.homeObject;
        origin = model.origin;
    }

    /** Take the evaluation that the running code belongs to, if any, for one that waits for calls of this function. */
    final void belongToRunningEvaluation() {
        PendingEvaluation evaluation = getRealmContext().getRuntime().getPendingEvaluation();
        if (evaluation != null && evaluation != origin.pendingEvaluation) {
            setPendingEvaluation(evaluation);
        }
    }

    /**
     * Call this function with the given context, this value, and arguments.
     */
    @Override
    public abstract JSValue call(JSContext context, JSValue thisArg, JSValue... args);

    /** The direct eval whose lexical environment this function belongs to; null outside eval code. */
    public JSEvalEnvironment getEvalEnvironment() {
        return origin.evalEnvironment;
    }

    /**
     * For code that came from {@code eval}, where it was evaluated, in V8's stack-trace form:
     * {@code eval at outer (file.js:1:27)}. Null for code that did not come from eval.
     */
    public String getEvalOrigin() {
        return origin.evalOrigin;
    }

    public JSContext getHomeContext() {
        return homeContext;
    }

    public JSObject getHomeObject() {
        return homeObject;
    }

    /** The {@code import.meta} of the module whose code this function belongs to; null outside modules. */
    public ImportMeta getImportMeta() {
        return origin.importMeta;
    }

    public String getImportMetaFilename() {
        return origin.importMetaFilename;
    }

    /**
     * Get the number of formal parameters.
     */
    public abstract int getLength();

    /**
     * Get the function name.
     */
    public abstract String getName();

    /** The evaluation whose code has created this function, or null when there is none, or it is complete. */
    public PendingEvaluation getPendingEvaluation() {
        PendingEvaluation evaluation = origin.pendingEvaluation;
        return evaluation != null && evaluation.isPending() ? evaluation : null;
    }

    public JSContext getRealmContext() {
        return homeContext != null ? homeContext : getContext();
    }

    /** Installs the initial own properties, in ECMAScript order, on a newly allocated function. */
    final void initializeNameAndLength(JSString functionName, JSNumber functionLength) {
        // The function has no property yet.
        addOwnDataProperty(JSPropertyKey.LENGTH, functionLength, JSShape.CONFIGURABLE);
        addOwnDataProperty(JSPropertyKey.NAME, functionName, JSShape.CONFIGURABLE);
    }

    /**
     * Initialize the function's prototype chain to inherit from Function.prototype. This should be called after
     * creation when the context is available.
     * <p>
     * For generator functions, also sets up the function's own "prototype" property to inherit from
     * Generator.prototype, matching QuickJS js_closure2 behavior.
     */
    public void initializePrototypeChain(JSContext context) {
        if (homeContext == null) {
            homeContext = context;
        }
        if (this instanceof JSBytecodeFunction bytecodeFunction) {
            // For async generator functions, use AsyncGeneratorFunction.prototype
            if (bytecodeFunction.isGenerator() && bytecodeFunction.isAsync()) {
                JSObject asyncGeneratorFunctionPrototype = context.getAsyncGeneratorFunctionPrototype();
                if (asyncGeneratorFunctionPrototype != null) {
                    this.setPrototype(asyncGeneratorFunctionPrototype);
                    // Set up the function's own "prototype" property:
                    // Each async generator function gets a prototype object
                    // that inherits from AsyncGenerator.prototype (writable, not configurable)
                    JSValue asyncGeneratorPrototype = asyncGeneratorFunctionPrototype.get(JSPropertyKey.PROTOTYPE);
                    if (asyncGeneratorPrototype instanceof JSObject asyncGeneratorPrototypeObject) {
                        JSObject functionPrototype = new JSObject(context);
                        functionPrototype.setPrototype(asyncGeneratorPrototypeObject);
                        this.defineProperty(JSPropertyKey.PROTOTYPE, functionPrototype,
                                JSPropertyDescriptor.DataState.Writable);
                    }
                    return;
                }
            }
            // For sync generator functions, use GeneratorFunction.prototype
            if (bytecodeFunction.isGenerator() && !bytecodeFunction.isAsync()) {
                JSObject generatorFunctionPrototype = context.getGeneratorFunctionPrototype();
                if (generatorFunctionPrototype != null) {
                    this.setPrototype(generatorFunctionPrototype);
                    // Set up the function's own "prototype" property:
                    // In QuickJS, each generator function gets a prototype object
                    // that inherits from Generator.prototype (writable, not configurable)
                    JSValue generatorPrototype = generatorFunctionPrototype.get(JSPropertyKey.PROTOTYPE);
                    if (generatorPrototype instanceof JSObject generatorPrototypeObject) {
                        JSObject functionPrototype = new JSObject(context);
                        functionPrototype.setPrototype(generatorPrototypeObject);
                        this.defineProperty(JSPropertyKey.PROTOTYPE, functionPrototype,
                                JSPropertyDescriptor.DataState.Writable);
                    }
                    return;
                }
            }
            // For async (non-generator) functions, use AsyncFunction.prototype if available
            if (bytecodeFunction.isAsync()) {
                if (context.transferPrototype(this, context.getAsyncFunctionConstructor())) {
                    return;
                }
            }
        }
        context.transferPrototype(this, NAME);
        // Also initialize the function's .prototype property's [[Prototype]] to Object.prototype.
        // JSBytecodeFunction creates .prototype with new JSObject() which has [[Prototype]] = null,
        // because the context is not available at construction time.
        if (this instanceof JSBytecodeFunction) {
            JSValue prototypeValue = this.get(JSPropertyKey.PROTOTYPE);
            if (prototypeValue instanceof JSObject prototypeObject && prototypeObject.getPrototype() == null) {
                context.transferPrototype(prototypeObject, JSObject.NAME);
            }
        }
    }

    /** Take the code of this function to come from where the code of another one does, which has created it. */
    final void setCreator(JSFunction creator) {
        origin = creator.origin;
        belongToRunningEvaluation();
    }

    public void setEvalEnvironment(JSEvalEnvironment evalEnvironment) {
        origin = new Origin(evalEnvironment, origin.evalOrigin, origin.importMetaFilename, origin.importMeta,
                origin.pendingEvaluation);
    }

    public void setEvalOrigin(String evalOrigin) {
        origin = new Origin(origin.evalEnvironment, evalOrigin, origin.importMetaFilename, origin.importMeta,
                origin.pendingEvaluation);
    }

    public void setHomeObject(JSObject homeObject) {
        this.homeObject = homeObject;
    }

    public void setImportMeta(ImportMeta importMeta) {
        origin = new Origin(origin.evalEnvironment, origin.evalOrigin, origin.importMetaFilename, importMeta,
                origin.pendingEvaluation);
    }

    public void setImportMetaFilename(String importMetaFilename) {
        origin = new Origin(origin.evalEnvironment, origin.evalOrigin, importMetaFilename, origin.importMeta,
                origin.pendingEvaluation);
    }

    public void setPendingEvaluation(PendingEvaluation pendingEvaluation) {
        origin = new Origin(origin.evalEnvironment, origin.evalOrigin, origin.importMetaFilename, origin.importMeta,
                pendingEvaluation);
    }

    @Override
    public Object toJavaObject() {
        return null;
    }

    /**
     * Where code comes from. Code that a function creates comes from the same place, so nearly all functions of a
     * script share one of these.
     */
    private record Origin(JSEvalEnvironment evalEnvironment, String evalOrigin, String importMetaFilename,
            ImportMeta importMeta, PendingEvaluation pendingEvaluation) {
        static final Origin UNKNOWN = new Origin(null, null, null, null, null);
    }
}
