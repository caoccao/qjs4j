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

import com.caoccao.qjs4j.vm.VarRef;

/**
 * Represents the arguments object available in functions. Based on QuickJS JS_CLASS_ARGUMENTS implementation.
 * <p>
 * The arguments object is an array-like object accessible inside functions that contains the values of the arguments
 * passed to that function.
 * <p>
 * Key characteristics: - Array-like: Has indexed access and a length property - Available in non-arrow functions - In
 * strict mode, has no callee property (throws TypeError if accessed) - Has Symbol.iterator for iteration support
 * <p>
 * In a sloppy function with a simple parameter list, an element is the parameter at its position (ES2024 10.4.4): the
 * parameter has the value, and what this object's own storage has for the element is meaningless until the element is
 * unmapped, by deleting it, making it an accessor or making it read-only. The property itself is in the storage.
 * <p>
 * ECMAScript Specification: 10.2.11 FunctionDeclarationInstantiation
 */
public final class JSArguments extends JSObject {
    public static final String NAME = "arguments";
    private final int argumentCount;
    private final boolean isStrict;
    /** The parameter that each element is, null for an element that is none; null when no element is. */
    private VarRef[] parameterVarRefs;

    /**
     * Create an arguments object.
     *
     * @param context
     *            The execution context
     * @param args
     *            The argument values
     * @param isStrict
     *            Whether the function is in strict mode
     */
    public JSArguments(JSContext context, JSValue[] args, boolean isStrict) {
        this(context, args, isStrict, null, null);
    }

    /**
     * Create an arguments object with function reference.
     *
     * @param context
     *            The execution context
     * @param args
     *            The argument values
     * @param isStrict
     *            Whether the function is in strict mode
     * @param callee
     *            The function being called (for non-strict mode)
     */
    public JSArguments(JSContext context, JSValue[] args, boolean isStrict, JSFunction callee) {
        this(context, args, isStrict, callee, null);
    }

    /**
     * Create an arguments object with optional mapped parameter references.
     *
     * @param context
     *            The execution context
     * @param args
     *            The argument values
     * @param isStrict
     *            Whether the function is in strict mode
     * @param callee
     *            The function being called (for non-strict mode)
     * @param mappedVarRefs
     *            Optional per-index references for mapped arguments object
     */
    public JSArguments(JSContext context, JSValue[] args, boolean isStrict, JSFunction callee, VarRef[] mappedVarRefs) {
        super(context);
        JSValue[] argumentValues = args != null ? args : JSValue.NO_ARGS;
        argumentCount = argumentValues.length;
        this.isStrict = isStrict;
        parameterVarRefs = mappedVarRefs;
        initializeElements(argumentValues);

        JSValue length = JSNumber.of(argumentCount);
        // CreateMappedArgumentsObject / CreateUnmappedArgumentsObject: @@iterator is %Array.prototype.values%,
        // the intrinsic, not whatever Array.prototype[Symbol.iterator] or the global Symbol hold now.
        JSObject arrayValues = context.getArrayPrototypeValuesIntrinsic();
        // In strict mode, callee is an accessor property that throws a TypeError. Its getter and setter are the shared
        // %ThrowTypeError% intrinsic, like those of Function.prototype.caller.
        JSNativeFunction thrower = isStrict ? context.getThrowTypeErrorIntrinsic() : null;
        if (arrayValues != null && (isStrict ? thrower != null : callee != null)) {
            initializeProperties(context.getArgumentsShape(isStrict),
                    new JSValue[]{length, isStrict ? JSUndefined.INSTANCE : callee, arrayValues});
            if (isStrict) {
                initializeAccessor(1, thrower, thrower);
            }
            return;
        }

        // Without a function or during the creation of the realm, some of the properties are missing.
        defineProperty(JSPropertyKey.LENGTH, length, JSPropertyDescriptor.DataState.ConfigurableWritable);
        if (isStrict) {
            if (thrower == null) {
                // Fallback if intrinsic not yet initialized
                thrower = new JSNativeFunction(context, "ThrowTypeError", 0,
                        (childContext, thisArg, argsArray) -> childContext.throwTypeError(
                                "'caller', 'callee', and 'arguments' properties may not be accessed on strict mode functions or the arguments objects for calls to them"));
            }
            defineProperty(JSPropertyKey.CALLEE,
                    JSPropertyDescriptor.accessorDescriptor(thrower, thrower, JSPropertyDescriptor.AccessorState.None));
        } else if (callee != null) {
            defineProperty(JSPropertyKey.CALLEE, callee, JSPropertyDescriptor.DataState.ConfigurableWritable);
        }
        if (arrayValues != null) {
            defineProperty(JSPropertyKey.SYMBOL_ITERATOR, arrayValues,
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
        }
    }

    /** {@code [[DefineOwnProperty]]} per ES2024 10.4.4.2. */
    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        VarRef parameter = getParameter(key);
        if (parameter == null) {
            return super.defineProperty(key, descriptor);
        }
        // Without a value in the descriptor, the element's storage gets the parameter's, which it has if it is
        // unmapped.
        if (!super.defineProperty(key, descriptor)) {
            return false;
        }
        if (descriptor.isAccessorDescriptor()) {
            unmap(key);
        } else {
            if (descriptor.hasValue()) {
                storeParameter(key, descriptor.getValue());
            }
            if (descriptor.hasWritable() && !descriptor.isWritable()) {
                unmap(key);
            }
        }
        return true;
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        boolean deleted = super.delete(key, throwOnFailure);
        if (deleted) {
            unmap(key);
        }
        return deleted;
    }

    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        JSPropertyDescriptor descriptor = super.getOwnPropertyDescriptorRaw(key);
        VarRef parameter = getParameter(key);
        if (parameter != null) {
            descriptor.setValue(parameter.get());
        }
        return descriptor;
    }

    /** The parameter that an element is, or null when there is no such element. */
    private VarRef getParameter(int index) {
        VarRef[] parameters = parameterVarRefs;
        return parameters != null && index >= 0 && index < parameters.length ? parameters[index] : null;
    }

    private VarRef getParameter(JSPropertyKey key) {
        return parameterVarRefs == null ? null : getParameter(key.toIndex());
    }

    /** The value of the parameter that an element is, or null if it is none. */
    JSValue getParameterValue(int index) {
        VarRef parameter = getParameter(index);
        return parameter == null ? null : parameter.get();
    }

    /**
     * Check if this is a strict mode arguments object.
     */
    public boolean isStrict() {
        return isStrict;
    }

    /**
     * The values that an iteration of the object gives, if that runs no script.
     *
     * @param caller
     *            the realm of the running code
     * @return null when the object has to be iterated
     */
    public JSValue[] listValues(JSContext caller) {
        // With its first shape, the object has its length and its iterator method in these slots.
        return shape == context.getArgumentsShape(isStrict) && propertyValues[0] instanceof JSNumber length
                && propertyValues[2] == context.getArrayPrototypeValuesIntrinsic() && context == caller
                && context.isArrayIterationIntact() && length.value() >= 0 && length.value() == (int) length.value()
                        ? copyElements(0, (int) length.value())
                        : null;
    }

    @Override
    protected JSValue lookupOwnForGet(JSPropertyKey key, JSValue receiver) {
        VarRef parameter = getParameter(key);
        return parameter != null ? parameter.get() : super.lookupOwnForGet(key, receiver);
    }

    /** Give the parameter that an element is, if it is one, the value that the element has been given. */
    void storeParameter(JSPropertyKey key, JSValue value) {
        VarRef parameter = getParameter(key);
        if (parameter != null) {
            parameter.set(value);
        }
    }

    /**
     * Convert to string for display.
     */
    @Override
    public String toJavaObject() {
        return "[Arguments(" + argumentCount + ")]";
    }

    @Override
    public String toString() {
        return "[object Arguments]";
    }

    /** Make an element independent of the parameter that it is, if it is one. */
    private void unmap(JSPropertyKey key) {
        if (getParameter(key) != null) {
            parameterVarRefs[key.toIndex()] = null;
        }
    }
}
