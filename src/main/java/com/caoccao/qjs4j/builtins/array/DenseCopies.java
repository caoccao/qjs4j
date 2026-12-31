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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSProxy;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * What the methods of {@code Array.prototype} return that create an array from the elements of another one, as answers
 * of a {@link JSNativeCallback.Query}. Each one is null unless the elements are all in the array itself, the arguments
 * need no conversion and the new array is an ordinary one, so that no script runs. The ordinary method has the result
 * then.
 */
public final class DenseCopies {
    /**
     * The most elements that {@link #flat} looks at. An array can contain itself, and the method lets the host
     * interrupt it.
     */
    private static final int MAX_VISITS = 1 << 12;

    private DenseCopies() {
    }

    /**
     * Append the elements of an array. Those of an array in it take the place of that one.
     *
     * @param visits
     *            how many elements it can look at
     * @return how many it could still look at, or a negative number if the method has to do all of it
     */
    private static int append(JSArray result, JSArray source, double depth, int visits) {
        if (!source.hasFastElements()) {
            return -1;
        }
        int left = visits - 1;
        for (int i = 0; i < source.getLength() && left >= 0; i++) {
            JSValue element = source.getDenseElement(i);
            left--;
            if (depth >= 1 && element instanceof JSArray array) {
                left = append(result, array, depth - 1, left);
            } else if (depth >= 1 && element instanceof JSProxy || element != null && !result.appendHidden(element)) {
                return -1;
            }
        }
        return left;
    }

    public static JSValue flat(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        double depth = first instanceof JSNumber number ? number.value() : 1;
        if (!(receiver instanceof JSArray array) || !isIndex(first) || !context.hasIntrinsicSpecies(array)) {
            return null;
        }
        JSArray result = context.createJSArray();
        if (append(result, array, depth, MAX_VISITS) < 0) {
            return null;
        }
        result.publishLength();
        return result;
    }

    /** Whether an argument for a position in an array needs no conversion. */
    static boolean isIndex(JSValue argument) {
        return argument instanceof JSNumber || argument instanceof JSUndefined;
    }

    /** What an argument for a position in an array means, which can count from the end. */
    static long position(JSValue argument, long length, long missing) {
        if (!(argument instanceof JSNumber number)) {
            return missing;
        }
        long index = (long) number.value();
        return index < 0 ? Math.max(length + index, 0) : Math.min(index, length);
    }

    public static JSValue slice(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        if (!(receiver instanceof JSArray array) || !isIndex(first) || !isIndex(second)
                || !context.hasIntrinsicSpecies(array)) {
            return null;
        }
        long start = position(first, array.getLength(), 0);
        long end = position(second, array.getLength(), array.getLength());
        return array.copyRange(context, start, Math.max(end - start, 0));
    }

    public static JSValue toReversed(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        JSArray result = receiver instanceof JSArray array ? array.copyRange(context, 0, array.getLength()) : null;
        // The method reads a missing element, which gives undefined.
        return result != null && result.isPacked() && result.reverseDense() ? result : null;
    }

    public static JSValue with(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        if (!(receiver instanceof JSArray array) || !(first instanceof JSNumber number)) {
            return null;
        }
        long length = array.getLength();
        long index = (long) number.value();
        index += index < 0 ? length : 0;
        if (index < 0 || index >= length) {
            return null;
        }
        JSArray result = array.copyRange(context, 0, length);
        return result != null && result.isPacked() && result.setDenseElement((int) index, second) ? result : null;
    }
}
