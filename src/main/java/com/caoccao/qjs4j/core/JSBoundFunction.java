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

/**
 * Represents a bound JavaScript function (created via Function.prototype.bind). Its target can be a bound function too,
 * and so on: nothing here may follow such a chain by recursion, or cost more the longer it is.
 */
public final class JSBoundFunction extends JSFunction {
    public static final String NAME = JSFunction.NAME;
    private final JSValue[] boundArgs;
    private final JSValue boundThis;
    private final double computedLength;
    /** Whether {@code new} works, which is settled when the function is created. */
    private final boolean constructor;
    /** A rope over the name of the target. */
    private final JSString name;
    private final JSObject target;

    public JSBoundFunction(JSContext context, JSFunction target, JSValue boundThis, JSValue[] boundArgs) {
        this(context, target, boundThis, boundArgs,
                Math.max(0, target.getLength() - (boundArgs != null ? boundArgs.length : 0)),
                "bound " + (target.getName() != null ? target.getName() : ""));
    }

    private JSBoundFunction(JSContext context, JSObject target, JSValue boundThis, JSValue[] boundArgs,
            double computedLength, JSString name) {
        super(context); // Initialize as JSObject
        this.target = target;
        this.boundThis = boundThis;
        this.boundArgs = boundArgs != null ? boundArgs.clone() : JSValue.NO_ARGS;
        this.computedLength = computedLength;
        this.constructor = JSTypeChecking.isConstructor(target);
        this.name = name;

        // Length can be Infinity or a large double, use JSNumber for full range
        JSNumber lengthValue;
        if (Double.isInfinite(this.computedLength) || this.computedLength > Integer.MAX_VALUE) {
            lengthValue = JSNumber.of(this.computedLength);
        } else {
            lengthValue = JSNumber.of((int) this.computedLength);
        }
        initializeNameAndLength(name, lengthValue);
    }

    public JSBoundFunction(JSContext context, JSObject target, JSValue boundThis, JSValue[] boundArgs,
            double computedLength, String computedName) {
        this(context, target, boundThis, boundArgs, computedLength,
                new JSString(computedName != null ? computedName : "bound "));
    }

    public JSBoundFunction(JSFunction target, JSValue boundThis, JSValue[] boundArgs) {
        this(target.getContext(), target, boundThis, boundArgs);
    }

    public JSBoundFunction(JSObject target, JSValue boundThis, JSValue[] boundArgs, double computedLength,
            String computedName) {
        this(target.getContext(), target, boundThis, boundArgs, computedLength, computedName);
    }

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return JSCall.callThroughTargets(context, this, thisArg, args);
    }

    /** An argument that comes before those of the call. */
    public JSValue getBoundArgument(int index) {
        return boundArgs[index];
    }

    public int getBoundArgumentCount() {
        return boundArgs.length;
    }

    public JSValue getBoundThis() {
        return boundThis;
    }

    @Override
    public int getLength() {
        if (Double.isInfinite(computedLength) || computedLength > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) computedLength;
    }

    @Override
    public String getName() {
        return name.value();
    }

    /** The function that a call of this one calls, or another callable object, such as a proxy of a function. */
    public JSObject getTarget() {
        return target;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    boolean isConstructor() {
        return constructor;
    }

    public JSValue[] prependBoundArgs(JSValue[] args) {
        if (boundArgs.length == 0) {
            return args;
        }
        JSValue[] mergedArgs = new JSValue[boundArgs.length + args.length];
        System.arraycopy(boundArgs, 0, mergedArgs, 0, boundArgs.length);
        System.arraycopy(args, 0, mergedArgs, boundArgs.length, args.length);
        return mergedArgs;
    }

    @Override
    public String toString() {
        return "function () { [native code] }";
    }

    @Override
    public JSValueType type() {
        return JSValueType.FUNCTION;
    }

    /**
     * Whether binding a function runs no script and gives the same name and length each time. That is so as long as it
     * has both of its own, no getter computes them, and no assignment can change them.
     */
    public static boolean canBind(JSBytecodeFunction target) {
        JSPropertyDescriptor name = target.getOwnPropertyDescriptor(JSPropertyKey.NAME);
        JSPropertyDescriptor length = target.getOwnPropertyDescriptor(JSPropertyKey.LENGTH);
        return name != null && name.isDataDescriptor() && !name.isWritable() && length != null
                && length.isDataDescriptor() && !length.isWritable();
    }

    /**
     * Create a bound function with its name as a rope, which takes next to no memory.
     *
     * @param target
     *            the function to call, or another callable object, whose realm the bound function belongs to
     * @param boundThis
     *            the {@code this} of the calls
     * @param boundArgs
     *            the arguments that come first
     * @param length
     *            the value of the {@code length} property
     * @param name
     *            the value of the {@code name} property
     * @return the function
     */
    public static JSBoundFunction create(JSObject target, JSValue boundThis, JSValue[] boundArgs, double length,
            JSString name) {
        return new JSBoundFunction(target.getContext(), target, boundThis, boundArgs, length, name);
    }
}
