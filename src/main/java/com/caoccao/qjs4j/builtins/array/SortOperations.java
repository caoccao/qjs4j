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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.buffer.JSInt16Array;
import com.caoccao.qjs4j.core.buffer.JSTypedArray;
import com.caoccao.qjs4j.core.buffer.JSUint16Array;

import java.util.*;

/** Stable sorting that accepts arbitrary JavaScript comparators and stops on abrupt completion. */
final class SortOperations {
    private SortOperations() {
    }

    /**
     * SortCompare with a comparator: undefined last, everything else by the comparator.
     */
    static int compareArrayElements(JSContext context, JSValue comparator, JSValue left, JSValue right) {
        if (left instanceof JSUndefined) {
            return right instanceof JSUndefined ? 0 : 1;
        }
        if (right instanceof JSUndefined) {
            return -1;
        }
        return compareWithCallback(context, comparator, left, right);
    }

    /**
     * CompareTypedArrayElements per ES2024 23.2.4.4. Default comparison for typed array sort when no compareFn is
     * provided.
     */
    private static int compareTypedArrayElements(JSValue x, JSValue y) {
        if (x instanceof JSBigInt xBig && y instanceof JSBigInt yBig) {
            return xBig.value().compareTo(yBig.value());
        }
        double dx = ((JSNumber) x).value();
        double dy = ((JSNumber) y).value();
        if (Double.isNaN(dx) && Double.isNaN(dy)) {
            return 0;
        }
        if (Double.isNaN(dx)) {
            return 1;
        }
        if (Double.isNaN(dy)) {
            return -1;
        }
        if (dx < dy) {
            return -1;
        }
        if (dx > dy) {
            return 1;
        }
        if (dx == 0 && dy == 0) {
            // +0 > -0 per spec
            boolean xNeg = (Double.doubleToRawLongBits(dx) & 0x8000000000000000L) != 0;
            boolean yNeg = (Double.doubleToRawLongBits(dy) & 0x8000000000000000L) != 0;
            if (xNeg && !yNeg) {
                return -1;
            }
            if (!xNeg && yNeg) {
                return 1;
            }
        }
        return 0;
    }

    static int compareWithCallback(JSContext context, JSValue comparator, JSValue left, JSValue right) {
        JSValue result = JSCall.call(context, comparator, JSUndefined.INSTANCE, left, right);
        if (context.hasPendingException()) {
            return 0;
        }
        double number = JSTypeConversions.toDouble(context, result);
        return Double.isNaN(number) || number == 0 ? 0 : number < 0 ? -1 : 1;
    }

    private static boolean countingSort16BitIntegerArray(JSContext context, JSTypedArray typedArray,
            JSTypedArray target, long length) {
        if (length < (1 << 16)) {
            return false;
        }
        int valueOffset;
        if (typedArray instanceof JSInt16Array) {
            valueOffset = 1 << 15;
        } else if (typedArray instanceof JSUint16Array) {
            valueOffset = 0;
        } else {
            return false;
        }

        long[] counts = new long[1 << 16];
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            counts[(int) typedArray.getElement(i) + valueOffset]++;
        }
        long outputIndex = 0;
        for (int countIndex = 0; countIndex < counts.length; countIndex++) {
            context.checkExecutionInterrupt();
            long count = counts[countIndex];
            double value = countIndex - valueOffset;
            for (long i = 0; i < count; i++) {
                context.checkExecutionInterrupt();
                target.setElement(outputIndex++, value);
            }
        }
        return true;
    }

    private static int requireWorkspaceLength(JSContext context, long length) {
        if (length > Integer.MAX_VALUE - 8L) {
            throw new com.caoccao.qjs4j.exceptions.JSException(context.throwRangeError("Invalid array length"));
        }
        return (int) length;
    }

    static JSValue sortArray(JSContext context, JSValue thisArg, JSValue[] args, boolean copy) {
        // ES2024 23.1.3.30 step 1: validate comparefn before anything else
        JSValue compareFunction = JSValue.argumentOrUndefined(args, 0);
        if (!(compareFunction instanceof JSUndefined) && !JSTypeChecking.isCallable(compareFunction)) {
            return context.throwTypeError("The comparison function must be either a function or undefined: "
                    + (compareFunction instanceof JSObject ? "#<Object>" : compareFunction.toString()));
        }

        JSObject obj = ArrayPrototype.requireArrayLike(context, thisArg, copy ? "toSorted" : "sort");
        long length = ArrayPrototype.checkedLength(context, obj);
        if (length < 0) {
            return context.getPendingException();
        }

        if (copy && length > 0xFFFF_FFFFL) {
            return context.throwRangeError("Invalid array length");
        }
        // sort skips holes. toSorted reads through them, materializing undefined.
        List<JSValue> sortableElements = new ArrayList<>();
        int undefinedCount = 0;
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            JSValue value = copy
                    ? ArrayPrototype.getElement(context, obj, i)
                    : ArrayLikeElements.getPresent(context, obj, i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (value == null) {
                continue;
            }
            if (!copy && value instanceof JSUndefined) {
                undefinedCount++;
                continue;
            }
            sortableElements.add(value);
        }

        // Phase 2: Sort only the defined, present elements.
        JSValue[] sorted = sortableElements.toArray(new JSValue[sortableElements.size()]);
        boolean completed = compareFunction instanceof JSUndefined
                ? sortInDefaultOrder(context, sorted)
                : stableSort(context, sorted, (a, b) -> compareArrayElements(context, compareFunction, a, b));
        if (!completed) {
            return context.getPendingException();
        }
        if (copy) {
            if (sorted.length <= JSArray.MAX_DENSE_SIZE) {
                return context.createJSArray(sorted, true);
            }
            JSArray result = context.createJSArray(0, sorted.length);
            for (JSValue value : sorted) {
                context.checkExecutionInterrupt();
                result.push(value);
            }
            return result;
        }

        // Phase 3: Write back sorted elements, then undefined values, then delete holes.
        if (obj instanceof JSArray array && array.writeSortedDense(length, sorted, undefinedCount)) {
            return obj;
        }
        long writeIndex = 0;

        // Write sorted elements
        for (JSValue value : sorted) {
            context.checkExecutionInterrupt();
            PropertyKey key = PropertyKey.fromIndexString(writeIndex);
            if (!ArrayMutation.setOrThrow(context, obj, key, value)) {
                return context.getPendingException();
            }
            writeIndex++;
        }

        // Write undefined values after sorted elements
        for (int i = 0; i < undefinedCount; i++) {
            context.checkExecutionInterrupt();
            PropertyKey key = PropertyKey.fromIndexString(writeIndex);
            if (!ArrayMutation.setOrThrow(context, obj, key, JSUndefined.INSTANCE)) {
                return context.getPendingException();
            }
            writeIndex++;
        }

        // Delete remaining holes
        for (long i = writeIndex; i < length; i++) {
            context.checkExecutionInterrupt();
            PropertyKey key = PropertyKey.fromIndexString(i);
            if (!ArrayMutation.deleteOrThrow(context, obj, key)) {
                return context.getPendingException();
            }
        }

        return obj;
    }

    private static JSValue sortElements(JSContext context, JSTypedArray typedArray, JSTypedArray target, long length,
            JSValue compareArg) {
        // Collect elements into array
        JSValue[] elements = new JSValue[requireWorkspaceLength(context, length)];
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            elements[(int) i] = typedArray.getJSElement(i);
        }

        // Sort
        if (!stableSort(context, elements,
                (a, b) -> compareArg instanceof JSUndefined
                        ? compareTypedArrayElements(a, b)
                        : compareWithCallback(context, compareArg, a, b))) {
            return context.getPendingException();
        }

        // Write back
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            target.set(PropertyKey.fromIndex(i), elements[(int) i]);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return target;
    }

    /**
     * Sort in the default order, SortCompare without a comparator: undefined last, everything else by {@code ToString}.
     * <p>
     * A primitive other than a symbol is converted once, before sorting, rather than twice per comparison: its
     * {@code ToString} runs no script and cannot fail, so doing it early is unobservable. Converting per comparison ran
     * the number-to-string conversion 2.6 million times to sort 80,000 numbers. An object is still converted at every
     * comparison, as V8 does, because its {@code toString} can be observed; so is a symbol, whose conversion throws.
     */
    private static boolean sortInDefaultOrder(JSContext context, JSValue[] values) {
        SortEntry[] entries = new SortEntry[values.length];
        for (int i = 0; i < values.length; i++) {
            JSValue value = values[i];
            boolean convertEachTime = value instanceof JSObject || value instanceof JSSymbol
                    || value instanceof JSUndefined;
            entries[i] = new SortEntry(value, convertEachTime ? null : JSTypeConversions.toJavaString(context, value));
        }
        if (!stableSort(context, entries, (left, right) -> left.compareTo(context, right))) {
            return false;
        }
        for (int i = 0; i < values.length; i++) {
            values[i] = entries[i].value();
        }
        return true;
    }

    static JSValue sortTypedArray(JSContext context, JSTypedArray typedArray, JSTypedArray target, long length,
            JSValue compareArg) {
        // The default numeric ordering is exactly Java's primitive double ordering: NaN values
        // sort last and -0 sorts before +0. Keep BigInt and user callbacks on the JSValue path,
        // where their comparison semantics cannot be represented by a primitive double array.
        if (compareArg instanceof JSUndefined && !TypedArrayPrototype.isBigIntTypedArray(typedArray)) {
            if (countingSort16BitIntegerArray(context, typedArray, target, length)) {
                return target;
            }
            double[] elements = new double[requireWorkspaceLength(context, length)];
            for (long i = 0; i < length; i++) {
                context.checkExecutionInterrupt();
                elements[(int) i] = typedArray.getElement(i);
            }
            Arrays.sort(elements);
            for (long i = 0; i < length; i++) {
                context.checkExecutionInterrupt();
                target.setElement(i, elements[(int) i]);
            }
            return target;
        }

        return sortElements(context, typedArray, target, length, compareArg);
    }

    /** Bottom-up merge sort: bounded progress even when the comparison relation is inconsistent. */
    static <T> boolean stableSort(JSContext context, T[] values, Comparator<T> comparator) {
        int length = values.length;
        if (length < 2) {
            return true;
        }
        T[] source = values;
        T[] destination = values.clone();
        for (long width = 1; width < length; width *= 2) {
            for (long start = 0; start < length; start += width * 2) {
                int left = (int) start;
                int middle = (int) Math.min(start + width, length);
                int right = middle;
                int end = (int) Math.min(start + width * 2, length);
                for (int output = left; output < end; output++) {
                    context.checkExecutionInterrupt();
                    boolean takeLeft = right == end;
                    if (!takeLeft && left < middle) {
                        takeLeft = comparator.compare(source[left], source[right]) <= 0;
                        if (context.hasPendingException()) {
                            return false;
                        }
                    }
                    destination[output] = takeLeft ? source[left++] : source[right++];
                }
            }
            T[] temporary = source;
            source = destination;
            destination = temporary;
        }
        if (source != values) {
            System.arraycopy(source, 0, values, 0, length);
        }
        return true;
    }

    /**
     * An element being sorted in the default order, with its string form when that was computed up front.
     *
     * @param value
     *            the element
     * @param string
     *            its {@code ToString}, or null when it has to be converted at each comparison
     */
    private record SortEntry(JSValue value, String string) {
        int compareTo(JSContext context, SortEntry other) {
            if (value instanceof JSUndefined) {
                return other.value instanceof JSUndefined ? 0 : 1;
            }
            if (other.value instanceof JSUndefined) {
                return -1;
            }
            String leftString = string != null ? string : JSTypeConversions.toJavaString(context, value);
            if (context.hasPendingException()) {
                return 0;
            }
            String rightString = other.string != null
                    ? other.string
                    : JSTypeConversions.toJavaString(context, other.value);
            return leftString.compareTo(rightString);
        }
    }
}
