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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.numeric.NumericCallback;

import java.util.*;

/** Stable sorting with V8's TimSort, which accepts any JavaScript comparator and stops on abrupt completion. */
final class SortOperations {
    private SortOperations() {
    }

    /** Both sorts exclude undefined from the work array. */
    private static Comparator<JSValue> callbackComparator(JSContext context, JSValue comparator, int length) {
        // An ordinary bytecode function snapshots its arguments on entry. A native function, proxy or suspended
        // activation can keep the array, so it must still get its own copy for each comparison.
        JSValue[] arguments = comparator instanceof JSBytecodeFunction function && !function.isAsync()
                && !function.isGenerator() ? new JSValue[2] : null;
        // A single comparator type keeps TimSort's callback site monomorphic across ordinary and numeric sorts.
        NumericCallback.Difference difference = NumericCallback.prepareComparator(context, comparator, length);
        return (left, right) -> {
            if (difference != null) {
                Integer order = difference.tryCompare(left, right);
                if (order != null) {
                    return order;
                }
            }
            return compareWithCallback(context, comparator, arguments, left, right);
        };
    }

    /**
     * CompareTypedArrayElements per ES2024 23.2.4.4. Default comparison for typed array sort when no compareFn is
     * provided.
     */
    private static int compareTypedArrayElements(JSValue x, JSValue y) {
        if (x instanceof JSBigInt xBig && y instanceof JSBigInt yBig) {
            return xBig.value().compareTo(yBig.value());
        }
        double xValue = ((JSNumber) x).value();
        double yValue = ((JSNumber) y).value();
        if (Double.isNaN(xValue) && Double.isNaN(yValue)) {
            return 0;
        }
        if (Double.isNaN(xValue)) {
            return 1;
        }
        if (Double.isNaN(yValue)) {
            return -1;
        }
        if (xValue < yValue) {
            return -1;
        }
        if (xValue > yValue) {
            return 1;
        }
        if (xValue == 0 && yValue == 0) {
            // +0 > -0 per spec
            boolean xNegative = (Double.doubleToRawLongBits(xValue) & 0x8000000000000000L) != 0;
            boolean yNegative = (Double.doubleToRawLongBits(yValue) & 0x8000000000000000L) != 0;
            if (xNegative && !yNegative) {
                return -1;
            }
            if (!xNegative && yNegative) {
                return 1;
            }
        }
        return 0;
    }

    private static int compareWithCallback(JSContext context, JSValue comparator, JSValue[] arguments, JSValue left,
            JSValue right) {
        JSValue[] args = arguments != null ? arguments : new JSValue[2];
        args[0] = left;
        args[1] = right;
        JSValue result = JSCall.call(context, comparator, JSUndefined.INSTANCE, args);
        if (context.hasPendingException()) {
            return 0;
        }
        return comparisonSign(
                result instanceof JSNumber number ? number.value() : JSTypeConversions.toDouble(context, result));
    }

    /** As in QuickJS js_array_cmp_generic, NaN and both zeros compare equal. */
    private static int comparisonSign(double number) {
        return number < 0 ? -1 : number > 0 ? 1 : 0;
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

    /** Whether a value can be the comparison function of a sort. A TypeError is pending when it cannot. */
    static boolean isComparator(JSContext context, JSValue value) {
        if (value instanceof JSUndefined || JSTypeChecking.isCallable(value)) {
            return true;
        }
        context.throwTypeError(
                "The comparison function must be either a function or undefined: " + JSCall.describeValue(value));
        return false;
    }

    /**
     * Sort {@code [from, to)} of a typed array's elements as V8 does with a comparison function
     * ({@code TypedArrayMergeSort} in {@code typed-array-sort.tq}), so that the function sees the same pairs in the
     * same order. V8 has another algorithm for ordinary arrays, which is {@link TimSort}.
     *
     * @param source
     *            the elements, which this uses as its work space
     * @param target
     *            the same elements, sorted afterwards
     * @return false with an exception pending
     */
    private static boolean mergeSort(JSContext context, JSValue[] source, int from, int to, JSValue[] target,
            Comparator<JSValue> comparator) {
        int middle = from + (to - from >>> 1);
        // The arrays swap their roles at every level, which saves copying the merged half back.
        if (middle - from > 1 && !mergeSort(context, target, from, middle, source, comparator)
                || to - middle > 1 && !mergeSort(context, target, middle, to, source, comparator)) {
            return false;
        }
        int left = from;
        int right = middle;
        for (int i = from; i < to; i++) {
            if (left < middle && right < to) {
                context.checkExecutionInterrupt();
                int order = comparator.compare(source[left], source[right]);
                if (context.hasPendingException()) {
                    return false;
                }
                target[i] = order <= 0 ? source[left++] : source[right++];
            } else {
                target[i] = left < middle ? source[left++] : source[right++];
            }
        }
        return true;
    }

    private static int requireWorkspaceLength(JSContext context, long length) {
        if (length > Integer.MAX_VALUE - 8L) {
            throw new JSException(context.throwRangeError("Invalid array length"));
        }
        return (int) length;
    }

    static JSValue sortArray(JSContext context, JSValue thisArg, JSValue[] args, boolean copy) {
        // ES2024 23.1.3.30 step 1: validate comparefn before anything else
        JSValue compareFunction = JSValue.argumentOrUndefined(args, 0);
        if (!isComparator(context, compareFunction)) {
            return context.getPendingException();
        }

        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, copy ? "toSorted" : "sort");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        if (copy) {
            // The result has an element for every index, so it has to fit before anything is read.
            requireWorkspaceLength(context, length);
        }
        // sort skips holes. toSorted reads through them, materializing undefined.
        List<JSValue> sortableElements = new ArrayList<>();
        long undefinedCount = 0;
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            JSValue value = copy
                    ? ArrayPrototype.getElement(context, object, i)
                    : ArrayLikeElements.getPresent(context, object, i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (value == null) {
                continue;
            }
            // Undefined sorts last without a comparison, as V8 leaves it out of the work array.
            if (value instanceof JSUndefined) {
                undefinedCount++;
                continue;
            }
            sortableElements.add(value);
        }

        // Phase 2: Sort only the defined, present elements.
        JSValue[] sorted = sortableElements.toArray(new JSValue[sortableElements.size()]);
        boolean completed = compareFunction instanceof JSUndefined
                ? sortInDefaultOrder(context, sorted)
                : stableSort(context, sorted, callbackComparator(context, compareFunction, sorted.length));
        if (!completed) {
            return context.getPendingException();
        }
        if (copy) {
            if (undefinedCount > 0) {
                int definedCount = sorted.length;
                sorted = Arrays.copyOf(sorted, (int) (definedCount + undefinedCount));
                Arrays.fill(sorted, definedCount, sorted.length, JSUndefined.INSTANCE);
            }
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
        if (object instanceof JSArray array && undefinedCount <= Integer.MAX_VALUE
                && array.writeSortedDense(length, sorted, (int) undefinedCount)) {
            return object;
        }
        long writeIndex = 0;

        // Write sorted elements
        for (JSValue value : sorted) {
            context.checkExecutionInterrupt();
            JSPropertyKey key = JSPropertyKey.fromIndexString(writeIndex);
            if (!PropertyOperations.setOrThrow(context, object, key, value)) {
                return context.getPendingException();
            }
            writeIndex++;
        }

        // Write undefined values after sorted elements
        for (long i = 0; i < undefinedCount; i++) {
            context.checkExecutionInterrupt();
            JSPropertyKey key = JSPropertyKey.fromIndexString(writeIndex);
            if (!PropertyOperations.setOrThrow(context, object, key, JSUndefined.INSTANCE)) {
                return context.getPendingException();
            }
            writeIndex++;
        }

        // Delete remaining holes
        for (long i = writeIndex; i < length; i++) {
            context.checkExecutionInterrupt();
            JSPropertyKey key = JSPropertyKey.fromIndexString(i);
            if (!PropertyOperations.deleteOrThrow(context, object, key)) {
                return context.getPendingException();
            }
        }

        return object;
    }

    private static JSValue sortElements(JSContext context, JSTypedArray typedArray, JSTypedArray target, long length,
            JSValue compareArg) {
        // Collect elements into array
        JSValue[] elements = new JSValue[requireWorkspaceLength(context, length)];
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            elements[(int) i] = typedArray.getJSElement(i);
        }

        if (compareArg instanceof JSUndefined) {
            stableSort(context, elements, SortOperations::compareTypedArrayElements);
        } else if (!mergeSort(context, elements.clone(), 0, elements.length, elements,
                callbackComparator(context, compareArg, elements.length))) {
            return context.getPendingException();
        }

        // Write back
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            target.set(JSPropertyKey.fromIndex(i), elements[(int) i]);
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
        if (compareArg instanceof JSUndefined && !typedArray.hasBigIntElements()) {
            if (countingSort16BitIntegerArray(context, typedArray, target, length)) {
                return target;
            }
            double[] elements = new double[requireWorkspaceLength(context, length)];
            for (int i = 0; i < elements.length; i++) {
                context.checkExecutionInterrupt();
                elements[i] = typedArray.getElement(i);
            }
            Arrays.sort(elements);
            for (int i = 0; i < elements.length; i++) {
                context.checkExecutionInterrupt();
                target.setElement(i, elements[i]);
            }
            return target;
        }

        return sortElements(context, typedArray, target, length, compareArg);
    }

    /**
     * Sort in place with V8's TimSort, polling the host interrupt before each comparison and stopping at the first
     * comparison that leaves an exception pending.
     *
     * @return true when sorted; false with an exception pending, the array's order then unspecified
     */
    static <T> boolean stableSort(JSContext context, T[] values, Comparator<T> comparator) {
        return TimSort.sort(context, values, comparator);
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
