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

package com.caoccao.qjs4j.builtins.object;

import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import java.util.function.Consumer;

/**
 * ShadowRealm.prototype methods. Implements spec behavior needed by test262 for evaluate() and importValue().
 */
public final class ShadowRealmPrototype {
    private ShadowRealmPrototype() {
    }

    private static void clearPendingExceptions(JSContext callerContext, JSContext targetContext) {
        if (callerContext.hasPendingException()) {
            callerContext.clearPendingException();
        }
        if (targetContext.hasPendingException()) {
            targetContext.clearPendingException();
        }
    }

    private static void copyNameAndLength(JSContext callerContext, JSContext targetContext, JSValue targetCallable,
            JSNativeFunction wrappedFunction) {
        if (!(targetCallable instanceof JSObject targetObject)) {
            throw new JSException(callerContext.throwTypeError("Wrapped target is not an object"));
        }

        double wrappedLength = 0;
        try {
            if (targetObject.hasOwnProperty(JSPropertyKey.LENGTH)) {
                if (callerContext.hasPendingException() || targetContext.hasPendingException()) {
                    clearPendingExceptions(callerContext, targetContext);
                    throw new JSException(callerContext.throwTypeError("Cannot wrap callable"));
                }
                JSValue targetLength = targetObject.get(JSPropertyKey.LENGTH);
                if (callerContext.hasPendingException() || targetContext.hasPendingException()) {
                    clearPendingExceptions(callerContext, targetContext);
                    throw new JSException(callerContext.throwTypeError("Cannot wrap callable"));
                }
                if (targetLength instanceof JSNumber targetLengthNumber) {
                    double numericLength = targetLengthNumber.value();
                    if (Double.isInfinite(numericLength)) {
                        if (numericLength > 0) {
                            wrappedLength = Double.POSITIVE_INFINITY;
                        } else {
                            wrappedLength = 0;
                        }
                    } else if (Double.isNaN(numericLength)) {
                        wrappedLength = 0;
                    } else {
                        double truncatedLength = numericLength < 0
                                ? Math.ceil(numericLength)
                                : Math.floor(numericLength);
                        wrappedLength = Math.max(truncatedLength, 0);
                    }
                }
            }

            JSValue targetName = targetObject.get(JSPropertyKey.NAME);
            if (callerContext.hasPendingException() || targetContext.hasPendingException()) {
                clearPendingExceptions(callerContext, targetContext);
                throw new JSException(callerContext.throwTypeError("Cannot wrap callable"));
            }
            String wrappedName = targetName instanceof JSString targetNameString ? targetNameString.value() : "";

            wrappedFunction.defineProperty(JSPropertyKey.LENGTH, JSNumber.of(wrappedLength),
                    JSPropertyDescriptor.DataState.Configurable);
            wrappedFunction.defineProperty(JSPropertyKey.NAME, new JSString(wrappedName),
                    JSPropertyDescriptor.DataState.Configurable);
        } catch (JSException e) {
            if (callerContext.hasPendingException()) {
                throw e;
            }
            throw new JSException(callerContext.throwTypeError("Cannot wrap callable"));
        } catch (RuntimeException e) {
            throw new JSException(callerContext.throwTypeError("Cannot wrap callable"));
        }
    }

    private static JSNativeFunction createReaction(JSContext context, Consumer<JSValue> reaction) {
        JSNativeFunction function = new JSNativeFunction(context, "", 1, (childContext, thisArg, args) -> {
            reaction.accept(JSValue.argumentOrUndefined(args, 0));
            return JSUndefined.INSTANCE;
        });
        function.initializePrototypeChain(context);
        return function;
    }

    private static JSNativeFunction createWrappedFunction(JSContext callerContext, JSContext targetContext,
            JSValue targetCallable) {
        JSNativeFunction wrappedFunction = new JSNativeFunction(callerContext, "", 0,
                (callbackContext, thisArg, args) -> {
                    JSValue[] wrappedArguments = new JSValue[args.length];
                    for (int i = 0; i < args.length; i++) {
                        JSValue wrappedArgument = getWrappedValue(targetContext, callerContext, args[i]);
                        if (targetContext.hasPendingException()) {
                            JSValue ignored = targetContext.takePendingException();
                            return callerContext.throwTypeError("Cross-realm argument is not wrappable");
                        }
                        wrappedArguments[i] = wrappedArgument;
                    }

                    try {
                        JSValue callResult;
                        if (targetCallable instanceof JSProxy targetProxy) {
                            callResult = targetProxy.apply(targetContext, JSUndefined.INSTANCE, wrappedArguments);
                        } else if (targetCallable instanceof JSFunction targetFunction) {
                            callResult = targetFunction.call(targetContext, JSUndefined.INSTANCE, wrappedArguments);
                        } else {
                            return callerContext.throwTypeError("Wrapped target is not callable");
                        }

                        if (targetContext.hasPendingException()) {
                            targetContext.clearPendingException();
                            return callerContext.throwTypeError("Wrapped function threw");
                        }
                        return getWrappedValue(callerContext, targetContext, callResult);
                    } catch (JSException e) {
                        if (targetContext.hasPendingException()) {
                            targetContext.clearPendingException();
                        }
                        return callerContext.throwTypeError("Wrapped function threw");
                    } catch (JSVirtualMachineException e) {
                        if (targetContext.hasPendingException()) {
                            targetContext.clearPendingException();
                        }
                        return callerContext.throwTypeError("Wrapped function threw");
                    } catch (RuntimeException e) {
                        return callerContext.throwTypeError("Wrapped function threw");
                    }
                });

        copyNameAndLength(callerContext, targetContext, targetCallable, wrappedFunction);
        wrappedFunction.initializePrototypeChain(callerContext);
        return wrappedFunction;
    }

    public static JSValue evaluate(JSContext callerContext, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSShadowRealm shadowRealm)) {
            return callerContext.throwTypeError("ShadowRealm.prototype.evaluate requires a ShadowRealm receiver");
        }
        if (args.length == 0 || !(args[0] instanceof JSString sourceTextValue)) {
            return callerContext.throwTypeError("ShadowRealm.prototype.evaluate requires a string");
        }

        String sourceText = sourceTextValue.value();
        try {
            Compiler compilerCheck = new Compiler(sourceText, "<shadowrealm>").setContext(callerContext);
            compilerCheck.setPredeclareProgramLexicalsAsLocals(true);
            compilerCheck.compile(false);
        } catch (JSCompilerException e) {
            return callerContext.throwSyntaxError(e.getMessage(), e.getSourceLocation());
        } catch (JSErrorException e) {
            return callerContext.throwSyntaxError(e.getMessage(), e.getSourceLocation());
        }

        JSContext shadowContext = shadowRealm.getShadowContext();
        try {
            JSValue result = shadowContext.evalWithProgramLexicalsAsLocals(sourceText, "<shadowrealm>", false);
            return getWrappedValue(callerContext, shadowContext, result);
        } catch (JSException e) {
            if (shadowContext.hasPendingException()) {
                shadowContext.clearPendingException();
            }
            return callerContext.throwTypeError("ShadowRealm evaluation failed");
        } catch (JSVirtualMachineException e) {
            if (shadowContext.hasPendingException()) {
                shadowContext.clearPendingException();
            }
            return callerContext.throwTypeError("ShadowRealm evaluation failed");
        }
    }

    private static JSValue getWrappedValue(JSContext callerContext, JSContext targetContext, JSValue value) {
        if (JSTypeChecking.isPrimitive(value)) {
            return value;
        }
        if (JSTypeChecking.isCallable(value)) {
            try {
                return createWrappedFunction(callerContext, targetContext, value);
            } catch (JSException e) {
                if (callerContext.hasPendingException()) {
                    return callerContext.getPendingException();
                }
                return callerContext.throwTypeError("Cannot wrap callable");
            }
        }
        return callerContext.throwTypeError("Cross-realm value is not wrappable");
    }

    public static JSValue importValue(JSContext callerContext, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSShadowRealm shadowRealm)) {
            return callerContext.throwTypeError("ShadowRealm.prototype.importValue requires a ShadowRealm receiver");
        }
        JSString specifierString = JSTypeConversions.toString(callerContext, JSValue.argumentOrUndefined(args, 0));
        if (callerContext.hasPendingException()) {
            return callerContext.getPendingException();
        }
        if (args.length < 2 || !(args[1] instanceof JSString exportNameValue)) {
            return callerContext.throwTypeError("ShadowRealm.prototype.importValue requires a string exportName");
        }

        JSPromise promise = callerContext.createJSPromise();
        JSContext shadowContext = shadowRealm.getShadowContext();
        JSPropertyKey exportName = JSPropertyKey.fromString(exportNameValue.value());
        // The import is the shadow realm's, which has modules and jobs of its own.
        JSPromise imported = shadowContext.createJSPromise();
        try {
            JSObject namespace = shadowContext.moduleLoader().importModule(specifierString.value(),
                    callerContext.getActiveFilename(), null, false, imported);
            if (namespace != null) {
                settleImportedValue(callerContext, shadowContext, promise, namespace, exportName);
            } else {
                imported.observe(shadowContext,
                        createReaction(shadowContext,
                                value -> settleImportedValue(callerContext, shadowContext, promise, value, exportName)),
                        createReaction(shadowContext, error -> rejectImport(callerContext, promise)));
            }
        } catch (RuntimeException e) {
            shadowContext.takeRejectionReason(e);
            rejectImport(callerContext, promise);
        }
        shadowContext.processMicrotasks();
        return promise;
    }

    private static void rejectImport(JSContext callerContext, JSPromise promise) {
        rejectWithCallerTypeError(callerContext, promise, "ShadowRealm import failed");
    }

    private static void rejectWithCallerTypeError(JSContext callerContext, JSPromise promise, String message) {
        JSValue errorValue = callerContext.throwTypeError(message);
        callerContext.clearPendingException();
        promise.reject(errorValue);
    }

    /** Settle the promise of {@code importValue} with an export of the module that the shadow realm has imported. */
    private static void settleImportedValue(JSContext callerContext, JSContext shadowContext, JSPromise promise,
            JSValue imported, JSPropertyKey exportName) {
        if (!(imported instanceof JSObject namespace) || !namespace.hasOwnProperty(exportName)) {
            shadowContext.clearPendingException();
            rejectWithCallerTypeError(callerContext, promise, "Requested export does not exist");
            return;
        }
        JSValue wrapped = getWrappedValue(callerContext, shadowContext, namespace.get(exportName));
        if (callerContext.hasPendingException()) {
            promise.reject(callerContext.takePendingException());
        } else {
            promise.resolve(callerContext, wrapped);
        }
    }
}
