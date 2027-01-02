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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.IterationGuard;

/**
 * What array literals and array patterns do, in the form of a pure callback, so that a {@link ValueLoop} runs it as it
 * runs a call of a built-in.
 */
public enum ArrayOperation implements JSNativeCallback.Pure {
    /** An array that the intrinsic iterator goes through. */
    CHECK,
    /** An array that has an element at an index, or a hole. */
    CHECK_ITEM,
    /** An array of the expected length using the intrinsic iterator, before reading its elements. */
    CHECK_LENGTH,
    /** A new array with the receiver and the arguments as its elements. */
    CREATE,
    /**
     * An empty array for the results that a method such as {@code map} has for the receiver. A receiver that asks for
     * an object of another kind needs the interpreter. The argument is the number of elements to make room for.
     */
    CREATE_RESULT,
    /**
     * What an array pattern gets from the receiver at an index. The plan has to make sure that iterating an array runs
     * no script; see {@link ValueLoop.Source#ARRAY_ITERATION}. A receiver that is not an ordinary array needs the
     * interpreter.
     */
    ITEM,
    /** What {@link #CREATE_RESULT} has created is complete. The array gets the length that it has reached. */
    PUBLISH_RESULT;

    /** The most elements to make room for before there are any. */
    private static final int MAX_CAPACITY = 1024;
    /** The most elements that {@link #CREATE} takes. */
    static final int MAX_ELEMENTS = 3;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0),
                JSValue.argumentOrUndefined(args, 1));
    }

    private JSValue checkOrRead(JSContext context, JSValue receiver, int index) {
        if (!hasIntrinsicIteration(context, receiver)) {
            return null;
        }
        if (this == CHECK_ITEM) {
            return index < ((JSArray) receiver).getLength() ? receiver : null;
        }
        if (this == CHECK) {
            return receiver;
        }
        if (this == CHECK_LENGTH) {
            return ((JSArray) receiver).getLength() == index ? receiver : null;
        }
        return item(receiver, index);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        if (this == CREATE_RESULT) {
            return createResult(context, receiver, first);
        }
        return this != CREATE
                ? checkOrRead(context, receiver, (int) first)
                : JSNativeCallback.Pure.super.evaluate(context, receiver, arity, first, second);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        if (this == CHECK) {
            return checkOrRead(context, receiver, 0);
        }
        if (this == CREATE_RESULT) {
            return createResult(context, receiver, first instanceof JSNumber capacity ? capacity.value() : 0);
        }
        if (this == PUBLISH_RESULT) {
            ((JSArray) receiver).publishLength();
            return receiver;
        }
        if (this != CREATE) {
            return first instanceof JSNumber index ? checkOrRead(context, receiver, (int) index.value()) : null;
        }
        return context.createJSArray(switch (arity) {
            case 0 -> new JSValue[]{receiver};
            case 1 -> new JSValue[]{receiver, first};
            default -> new JSValue[]{receiver, first, second};
        }, true);
    }

    private static JSValue createResult(JSContext context, JSValue receiver, double capacity) {
        return receiver instanceof JSArray array && context.hasIntrinsicSpecies(array)
                ? context.createJSArray(0, (int) Math.min(capacity, MAX_CAPACITY))
                : null;
    }

    /** Whether a value is an array whose iteration gives its elements without running script. */
    public static boolean hasIntrinsicIteration(JSContext context, JSValue receiver) {
        IterationGuard guard = context.getArrayIterationGuard();
        return guard != null && receiver instanceof JSArray array && guard.inheritsValues(array);
    }

    /** What an array pattern gets from an array that passes {@link #hasIntrinsicIteration}, or null. */
    public static JSValue item(JSValue receiver, int index) {
        JSArray array = (JSArray) receiver;
        if (index >= array.getLength()) {
            return JSUndefined.INSTANCE;
        }
        JSValue element = array.getDenseElement(index);
        return element != null ? element : array.getMissingElement(index);
    }

    /** The same for a number. For anything else, {@link JSArray#isDenseNumber} is false. */
    public static double itemNumber(JSValue receiver, int index) {
        return ((JSArray) receiver).getDenseNumber(index);
    }
}
