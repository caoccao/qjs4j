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

import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

import java.util.function.BiFunction;

/**
 * Represents a JavaScript Error object. Base class for all JavaScript error types.
 * <p>
 * <strong>Identity, not value.</strong> This class deliberately does not override {@code equals} or {@code hashCode}.
 * Overriding them over its own guest-visible {@code name} and {@code message} properties would break three things at
 * once: two distinct errors with the same message would collapse into one entry in any Java collection holding
 * {@link JSObject}s, an error's hash would change when a script assigned to {@code message}, and computing that hash
 * would invoke whatever accessor the script had installed. ECMAScript objects compare by identity; every
 * {@code JSObject} subclass must leave {@code equals} and {@code hashCode} alone.
 */
public sealed class JSError extends JSObject permits JSAggregateError, JSRangeError, JSReferenceError, JSSyntaxError,
        JSTypeError, JSEvalError, JSURIError, JSSuppressedError {
    /** V8's default {@code Error.stackTraceLimit}. */
    public static final int DEFAULT_STACK_TRACE_LIMIT = 10;
    public static final String NAME = "Error";
    public static final JSPropertyKey STACK_TRACE_LIMIT = JSPropertyKey.fromString("stackTraceLimit");
    private final String errorName;
    private final SourceLocation sourceLocation;
    /**
     * The name of the source {@link #getSourceLocation()} indexes into, when it is not the source the embedder handed
     * to {@code eval}.
     * <p>
     * Set after construction rather than taken as a constructor parameter because every error class in this hierarchy
     * would otherwise need another constructor, and only module linking — which is the one place that reports a
     * position in a file the caller never passed in — has anything to put here.
     */
    private String sourceName;
    private JSStackTrace stackTrace;
    private String vmMessage;

    /**
     * Create an Error with a message.
     */
    public JSError(JSContext context, String message) {
        this(context, message, null);
    }

    /**
     * Create an Error with a message and source location.
     */
    public JSError(JSContext context, String message, SourceLocation sourceLocation) {
        this(context, NAME, message, sourceLocation);
    }

    JSError(JSContext context, String errorName, String message, SourceLocation sourceLocation) {
        super(context);
        this.errorName = errorName;
        this.sourceLocation = sourceLocation;
        // Every error starts with the same accessor, so that no property has to be defined.
        boolean hasMessage = message != null && !message.isEmpty();
        initializeProperties(context.getErrorShape(hasMessage),
                hasMessage
                        ? new JSValue[]{JSUndefined.INSTANCE, new JSString(message)}
                        : new JSValue[]{JSUndefined.INSTANCE});
        initializeAccessor(0, context.getStackGetter(), context.getStackSetter());
    }

    public String getErrorName() {
        return errorName;
    }

    /**
     * Get the error message.
     */
    public JSString getMessage() {
        JSValue messageValue = get(JSPropertyKey.MESSAGE);
        if (messageValue.isUndefined()) {
            return JSString.EMPTY;
        }
        return JSTypeConversions.toString(context, messageValue);
    }

    /**
     * Get the error name.
     */
    public JSString getName() {
        JSValue nameValue = get(JSPropertyKey.NAME);
        if (nameValue.isUndefined()) {
            return new JSString(getErrorName());
        }
        return JSTypeConversions.toString(context, nameValue);
    }

    /**
     * Get the source location associated with this error.
     *
     * @return the source location, or {@code null} when it is unavailable
     */
    public SourceLocation getSourceLocation() {
        return sourceLocation;
    }

    /**
     * The name of the source {@link #getSourceLocation()} indexes into.
     *
     * @return the source name, or null when the location belongs to the source the embedder supplied, or when there is
     *         no location
     */
    public String getSourceName() {
        return sourceName;
    }

    /**
     * The stack trace captured when this error was created.
     *
     * @return the trace, or null when none was captured
     */
    public JSStackTrace getStackTrace() {
        return stackTrace;
    }

    public String getVmMessage() {
        return vmMessage;
    }

    @Override
    protected final boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Record which source this error's location indexes into.
     *
     * @param sourceName
     *            the source name
     */
    public void setSourceName(String sourceName) {
        this.sourceName = sourceName;
    }

    public void setStackTrace(JSStackTrace stackTrace) {
        this.stackTrace = stackTrace;
    }

    public void setVmMessage(String vmMessage) {
        this.vmMessage = vmMessage;
    }

    @Override
    public String toString() {
        String name = getName().value();
        String message = getMessage().value();
        if (message == null || message.isEmpty()) {
            return name;
        }
        return name + ": " + message;
    }

    /**
     * {@code Error.captureStackTrace(targetObject[, constructorOpt])}, the V8 extension Node and most error-wrapping
     * libraries rely on: gives {@code targetObject} a {@code stack} accessor holding the current stack, leaving out the
     * frames above and including the most recent call of {@code constructorOpt}.
     *
     * @param context
     *            the realm
     * @param thisArg
     *            unused
     * @param args
     *            the target object and the optional function to start below
     * @return {@code undefined}
     */
    public static JSValue captureStackTrace(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0 || !(args[0] instanceof JSObject targetObject) || targetObject instanceof JSProxy) {
            // V8's message, verbatim.
            return context.throwTypeError("invalid_argument");
        }
        JSObject skipFunction = args.length > 1 && args[1] instanceof JSFunction function ? function : null;
        if (!context.captureStackTrace(targetObject, skipFunction)) {
            return context.throwTypeError("Cannot define property stack, object is not extensible");
        }
        return JSUndefined.INSTANCE;
    }

    /**
     * Leave the frames of a subclass's own constructors out of the stack of an error it constructs, as V8 does: when
     * {@code new MyError()} reaches an error constructor through {@code super()}, the frames above and including
     * {@code MyError}'s are not part of the trace.
     *
     * @param context
     *            the realm
     * @param error
     *            the error just constructed
     */
    static void captureStackTraceBelowNewTarget(JSContext context, JSError error) {
        if (context.getNativeConstructorNewTarget() instanceof JSBytecodeFunction newTarget) {
            context.captureStackTraceOfNewError(error, newTarget);
        }
    }

    public static JSValue create(JSContext context, JSValue... args) {
        return createNativeError(context, args, JSContext::createJSError);
    }

    static JSValue createNativeError(JSContext context, JSValue[] args,
            BiFunction<JSContext, String, JSError> factory) {
        return createNativeError(context, args, factory, null);
    }

    static JSValue createNativeError(JSContext context, JSValue[] args, BiFunction<JSContext, String, JSError> factory,
            String prototypeToRefresh) {
        JSError jsError = createWithMessage(context, args, 0, factory);
        if (jsError == null) {
            return JSUndefined.INSTANCE;
        }
        if (prototypeToRefresh != null) {
            context.transferPrototype(jsError, prototypeToRefresh);
        }
        if (args.length > 1 && !installErrorCause(context, jsError, args[1])) {
            return JSUndefined.INSTANCE;
        }
        captureStackTraceBelowNewTarget(context, jsError);
        return jsError;
    }

    public static JSObject createNativeErrorPrototype(JSContext context, String name, int length,
            JSNativeCallback constructor) {
        JSObject errorPrototype = new JSObject(context);
        context.transferPrototype(errorPrototype, NAME);
        JSNativeFunction errorConstructor = new JSNativeFunction(context, name, length, constructor, true);
        linkConstructor(errorConstructor, errorPrototype, name);
        return errorConstructor;
    }

    public static JSObject createPrototype(JSContext context, JSValue... args) {
        // Standard Error(message, options) — length = 1
        JSNativeFunction errorConstructor = new JSNativeFunction(context, NAME, 1,
                (childContext, thisObject, childArgs) -> create(childContext, childArgs), true);
        JSObject errorPrototype = new JSObject(context);
        context.transferPrototype(errorPrototype, JSObject.NAME);
        linkConstructor(errorConstructor, errorPrototype, NAME);
        defineTransparentMethod(errorPrototype, "toString", 0, JSError::toString);

        // V8 extensions: Error.captureStackTrace and Error.stackTraceLimit
        defineTransparentMethod(errorConstructor, "captureStackTrace", 2, JSError::captureStackTrace);
        // Error.isError static method (ES2024)
        defineTransparentMethod(errorConstructor, "isError", 1, JSError::isError);
        errorConstructor.createDataProperty(STACK_TRACE_LIMIT, JSNumber.of(DEFAULT_STACK_TRACE_LIMIT));

        return errorConstructor;
    }

    /** Preserve the distinction between an omitted message and an own empty-string message. */
    static <T extends JSError> T createWithMessage(JSContext context, JSValue[] args, int index,
            BiFunction<JSContext, String, T> factory) {
        String message = readMessage(context, args, index);
        if (context.hasPendingException()) {
            return null;
        }
        T error = factory.apply(context, message == null ? "" : message);
        if (message != null && message.isEmpty()) {
            error.defineProperty(JSPropertyKey.MESSAGE, JSString.EMPTY,
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
        }
        return error;
    }

    /** Define a method that is {@linkplain JSNativeFunction#isCallerTransparent() transparent}. */
    private static void defineTransparentMethod(JSObject target, String name, int length, JSNativeCallback callback) {
        JSNativeFunction function = new JSNativeFunction(target.getContext(), name, length, callback);
        function.markCallerTransparent();
        target.defineProperty(JSPropertyKey.fromString(name), function,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
    }

    /**
     * InstallErrorCause ( O, options ) ES2022: If options is an object with a "cause" property, install it as a
     * non-enumerable, writable, configurable own property on the error object. Returns true on normal completion, false
     * on abrupt completion (exception pending in context).
     */
    public static boolean installErrorCause(JSContext context, JSObject object, JSValue options) {
        if (options instanceof JSObject optionsObject) {
            boolean hasCause = optionsObject.has("cause");
            if (context.hasPendingException()) {
                return false;
            }
            if (hasCause) {
                JSValue cause = optionsObject.get(JSPropertyKey.CAUSE);
                if (context.hasPendingException()) {
                    return false;
                }
                object.defineProperty(JSPropertyKey.CAUSE, cause, JSPropertyDescriptor.DataState.ConfigurableWritable);
            }
        }
        return true;
    }

    /**
     * Error.isError(arg) — ES2024. Returns true if arg is an error object (has [[ErrorData]] internal slot). Following
     * QuickJS js_error_isError which checks class_id == JS_CLASS_ERROR.
     */
    public static JSValue isError(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue arg = JSValue.argumentOrUndefined(args, 0);
        return JSBoolean.valueOf(arg instanceof JSError);
    }

    /** Link a constructor and its prototype, and give the prototype the properties that all errors inherit. */
    private static void linkConstructor(JSObject errorConstructor, JSObject errorPrototype, String name) {
        errorConstructor.defineProperty(JSPropertyKey.PROTOTYPE, errorPrototype, JSPropertyDescriptor.DataState.None);
        errorPrototype.defineProperty(JSPropertyKey.CONSTRUCTOR, errorConstructor,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        errorPrototype.defineProperty(JSPropertyKey.NAME, new JSString(name),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        errorPrototype.defineProperty(JSPropertyKey.MESSAGE, JSString.EMPTY,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
    }

    static String readMessage(JSContext context, JSValue[] args, int index) {
        JSValue value = JSValue.argumentOrUndefined(args, index);
        return value instanceof JSUndefined
                ? null
                : JSTypeConversions.toJavaString(context,
                        JSTypeConversions.toPrimitiveNatively(context, value, JSTypeConversions.PreferredType.STRING));
    }

    /**
     * Error.prototype.toString() — ES2024 20.5.3.4 Following QuickJS js_error_toString.
     */
    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject error)) {
            return BuiltinErrors.incompatibleReceiver(context, "Error.prototype.toString", thisArg);
        }

        JSValue nameValue = error.get(JSPropertyKey.NAME);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String name;
        if (nameValue instanceof JSUndefined) {
            name = NAME;
        } else {
            name = JSTypeConversions.toJavaString(context, nameValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        JSValue messageValue = error.get(JSPropertyKey.MESSAGE);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String message;
        if (messageValue instanceof JSUndefined) {
            message = "";
        } else {
            message = JSTypeConversions.toJavaString(context, messageValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        if (name.isEmpty()) {
            return new JSString(message);
        }
        if (message.isEmpty()) {
            return new JSString(name);
        }
        return new JSString(name + ": " + message);
    }
}
