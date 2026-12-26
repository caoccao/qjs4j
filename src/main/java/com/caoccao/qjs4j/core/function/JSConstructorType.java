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

package com.caoccao.qjs4j.core.function;

import com.caoccao.qjs4j.core.JSAggregateError;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSArrayBuffer;
import com.caoccao.qjs4j.core.JSAsyncDisposableStack;
import com.caoccao.qjs4j.core.JSBigInt64Array;
import com.caoccao.qjs4j.core.JSBigIntObject;
import com.caoccao.qjs4j.core.JSBigUint64Array;
import com.caoccao.qjs4j.core.JSBooleanObject;
import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSDataView;
import com.caoccao.qjs4j.core.JSDate;
import com.caoccao.qjs4j.core.JSDisposableStack;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.core.JSEvalError;
import com.caoccao.qjs4j.core.JSFinalizationRegistry;
import com.caoccao.qjs4j.core.JSFloat16Array;
import com.caoccao.qjs4j.core.JSFloat32Array;
import com.caoccao.qjs4j.core.JSFloat64Array;
import com.caoccao.qjs4j.core.JSInt16Array;
import com.caoccao.qjs4j.core.JSInt32Array;
import com.caoccao.qjs4j.core.JSInt8Array;
import com.caoccao.qjs4j.core.JSMap;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumberObject;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSProxy;
import com.caoccao.qjs4j.core.JSRangeError;
import com.caoccao.qjs4j.core.JSReferenceError;
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSSet;
import com.caoccao.qjs4j.core.JSSharedArrayBuffer;
import com.caoccao.qjs4j.core.JSStringObject;
import com.caoccao.qjs4j.core.JSSuppressedError;
import com.caoccao.qjs4j.core.JSSymbolObject;
import com.caoccao.qjs4j.core.JSSyntaxError;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSTypeError;
import com.caoccao.qjs4j.core.JSURIError;
import com.caoccao.qjs4j.core.JSUint16Array;
import com.caoccao.qjs4j.core.JSUint32Array;
import com.caoccao.qjs4j.core.JSUint8Array;
import com.caoccao.qjs4j.core.JSUint8ClampedArray;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSWeakMap;
import com.caoccao.qjs4j.core.JSWeakRef;
import com.caoccao.qjs4j.core.JSWeakSet;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.function.Function;

/**
 * Enum representing internal constructor type markers. These correspond to [[Constructor]] internal slots in the
 * ECMAScript specification.
 * <p>
 * Some constructors have a {@linkplain #getPureConstructor() pure} form as well.
 */
public enum JSConstructorType {
    AGGREGATE_ERROR(JSAggregateError.NAME, JSAggregateError::create),
    ARRAY(JSArray.NAME, JSArray::create, ofPrimitives(JSArray::create)),
    ARRAY_BUFFER(JSArrayBuffer.NAME, JSArrayBuffer::create),
    ASYNC_DISPOSABLE_STACK(JSAsyncDisposableStack.NAME, JSAsyncDisposableStack::create),
    BIG_INT_OBJECT(JSBigIntObject.NAME, JSBigIntObject::create),
    BOOLEAN_OBJECT(JSBooleanObject.NAME, JSBooleanObject::create, ofPrimitives(JSBooleanObject::create)),
    DATA_VIEW(JSDataView.NAME, JSDataView::create),
    DATE(JSDate.NAME, JSDate::create, JSDate.Construction.DATE),
    DISPOSABLE_STACK(JSDisposableStack.NAME, JSDisposableStack::create),
    ERROR(JSError.NAME, JSError::create),
    EVAL_ERROR(JSEvalError.NAME, JSEvalError::create),
    FINALIZATION_REGISTRY(JSFinalizationRegistry.NAME, JSFinalizationRegistry::create),
    MAP(JSMap.NAME, JSMap::create, new Empty(JSContext::createJSMap)),
    NUMBER_OBJECT(JSNumberObject.NAME, JSNumberObject::create, ofPrimitives(JSNumberObject::create)),
    PROMISE(JSPromise.NAME, JSPromise::create),
    PROXY(JSObject.NAME, JSProxy::create),
    RANGE_ERROR(JSRangeError.NAME, JSRangeError::create),
    REFERENCE_ERROR(JSReferenceError.NAME, JSReferenceError::create),
    REGEXP(JSRegExp.NAME, JSRegExp::create, ofPrimitives(JSRegExp::create)),
    SET(JSSet.NAME, JSSet::create, new Empty(JSContext::createJSSet)),
    SHARED_ARRAY_BUFFER(JSSharedArrayBuffer.NAME, JSSharedArrayBuffer::create),
    STRING_OBJECT(JSStringObject.NAME, JSStringObject::create, ofPrimitives(JSStringObject::create)),
    SUPPRESSED_ERROR(JSSuppressedError.NAME, JSSuppressedError::create),
    SYMBOL_OBJECT(JSSymbolObject.NAME, JSSymbolObject::create),
    SYNTAX_ERROR(JSSyntaxError.NAME, JSSyntaxError::create),
    TYPE_ERROR(JSTypeError.NAME, JSTypeError::create),
    TYPED_ARRAY_BIGINT64(JSBigInt64Array.NAME, JSBigInt64Array::create),
    TYPED_ARRAY_BIGUINT64(JSBigUint64Array.NAME, JSBigUint64Array::create),
    TYPED_ARRAY_FLOAT16(JSFloat16Array.NAME, JSFloat16Array::create),
    TYPED_ARRAY_FLOAT32(JSFloat32Array.NAME, JSFloat32Array::create),
    TYPED_ARRAY_FLOAT64(JSFloat64Array.NAME, JSFloat64Array::create),
    TYPED_ARRAY_INT16(JSInt16Array.NAME, JSInt16Array::create),
    TYPED_ARRAY_INT32(JSInt32Array.NAME, JSInt32Array::create),
    TYPED_ARRAY_INT8(JSInt8Array.NAME, JSInt8Array::create),
    TYPED_ARRAY_UINT16(JSUint16Array.NAME, JSUint16Array::create),
    TYPED_ARRAY_UINT32(JSUint32Array.NAME, JSUint32Array::create),
    TYPED_ARRAY_UINT8(JSUint8Array.NAME, JSUint8Array::create),
    TYPED_ARRAY_UINT8_CLAMPED(JSUint8ClampedArray.NAME, JSUint8ClampedArray::create),
    URI_ERROR(JSURIError.NAME, JSURIError::create),
    WEAK_MAP(JSWeakMap.NAME, JSWeakMap::create, new Empty(JSContext::createJSWeakMap)),
    WEAK_REF(JSWeakRef.NAME, JSWeakRef::create),
    WEAK_SET(JSWeakSet.NAME, JSWeakSet::create, new Empty(JSContext::createJSWeakSet));

    private final IJSConstructor constructor;

    private final String defaultPrototypeName;

    private final JSNativeCallback.Pure pureConstructor;

    JSConstructorType(String defaultPrototypeName, IJSConstructor constructor) {
        this(defaultPrototypeName, constructor, null);
    }

    JSConstructorType(String defaultPrototypeName, IJSConstructor constructor, JSNativeCallback.Pure pureConstructor) {
        this.defaultPrototypeName = defaultPrototypeName;
        this.constructor = constructor;
        this.pureConstructor = pureConstructor;
    }

    public JSValue create(JSContext context, JSValue... args) {
        if (constructor == null) {
            throw new JSException(context.throwTypeError("Constructor for " + this.name() + " is not implemented"));
        }
        return constructor.construct(context, args);
    }

    /**
     * Whether {@link #create} gives the object the {@linkplain JSCall#newTargetPrototype prototype of new.target},
     * which the constructor reads neither before it converts its arguments nor after it has created the object.
     */
    public boolean createsWithPrototype() {
        return switch (this) {
            case ARRAY_BUFFER, MAP, PROMISE, SET, SHARED_ARRAY_BUFFER, WEAK_MAP, WEAK_SET -> true;
            default -> false;
        };
    }

    public String defaultPrototypeName() {
        return defaultPrototypeName;
    }

    /**
     * The constructor for arguments that it converts without running script. Creating the object has no other effect
     * then, so a caller can drop it and construct it again. The object has the prototype of this realm's intrinsic
     * constructor, which no script can replace, so it is only right for {@code new} with that constructor itself.
     *
     * @return the constructor, or null when it always does more. The error constructors, for instance, record the
     *         stack.
     */
    public JSNativeCallback.Pure getPureConstructor() {
        return pureConstructor;
    }

    /**
     * Whether the functions that the constructor calls, such as an executor or an iterator's methods, have no caller
     * for the legacy {@code caller} accessor. They see the script behind the other constructors, which V8 has
     * implemented in C++. See {@link JSNativeFunction#isCallerTransparent()} for functions that are called.
     */
    public boolean hidesCaller() {
        return switch (this) {
            case AGGREGATE_ERROR, ARRAY_BUFFER, ASYNC_DISPOSABLE_STACK, BIG_INT_OBJECT, DATA_VIEW, DATE,
                    DISPOSABLE_STACK, ERROR, EVAL_ERROR, RANGE_ERROR, REFERENCE_ERROR, SHARED_ARRAY_BUFFER,
                    SUPPRESSED_ERROR, SYMBOL_OBJECT, SYNTAX_ERROR, TYPE_ERROR, URI_ERROR ->
                false;
            default -> true;
        };
    }

    /**
     * Whether the constructor reads the prototype of new.target before it looks at its arguments: an array, an error,
     * and a typed array of the elements of an object. The other constructors read it once the object exists, unless
     * they {@linkplain #createsWithPrototype() do it themselves}.
     *
     * @param args
     *            the arguments of the constructor
     */
    public boolean readsPrototypeFirst(JSValue[] args) {
        return switch (this) {
            case AGGREGATE_ERROR, ARRAY, ERROR, EVAL_ERROR, RANGE_ERROR, REFERENCE_ERROR, SUPPRESSED_ERROR,
                    SYNTAX_ERROR, TYPE_ERROR, URI_ERROR ->
                true;
            case TYPED_ARRAY_BIGINT64, TYPED_ARRAY_BIGUINT64, TYPED_ARRAY_FLOAT16, TYPED_ARRAY_FLOAT32,
                    TYPED_ARRAY_FLOAT64, TYPED_ARRAY_INT16, TYPED_ARRAY_INT32, TYPED_ARRAY_INT8, TYPED_ARRAY_UINT16,
                    TYPED_ARRAY_UINT32, TYPED_ARRAY_UINT8, TYPED_ARRAY_UINT8_CLAMPED ->
                args.length > 0 && args[0] instanceof JSObject;
            default -> false;
        };
    }

    private static JSNativeCallback.Pure ofPrimitives(IJSConstructor constructor) {
        return new JSNativeCallback.Primitive(
                (context, receiver, arguments) -> constructor.construct(context, arguments), JSValue.class);
    }

    /** A collection without a source. Taking the elements of one can run script. */
    private record Empty(Function<JSContext, JSValue> constructor) implements JSNativeCallback.Pure {
        @Override
        public JSValue call(JSContext context, JSValue receiver, JSValue... arguments) {
            return constructor.apply(context);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return JSTypeChecking.isNullish(first) ? constructor.apply(context) : null;
        }
    }
}
