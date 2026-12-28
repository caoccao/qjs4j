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

import com.caoccao.qjs4j.core.error.BuiltinErrors;

import com.caoccao.qjs4j.core.*;

/** Typed array copying and mutation, including resize and overlapping-buffer handling. */
final class TypedArrayCopy {
    private TypedArrayCopy() {
    }

    /**
     * Transfer elements after length and type validation. Slice observes forward writes on an alias; set must read the
     * original source.
     */
    private static boolean copyElements(JSContext context, JSTypedArray source, long start, JSTypedArray target,
            long targetIndex, long count, boolean snapshot) {
        if (source.getClass() == target.getClass()) {
            int width = source.getBytesPerElement();
            JSByteBuffer sourceBuffer = source.getBuffer().getBuffer();
            JSByteBuffer targetBuffer = target.getBuffer().getBuffer();
            long from = source.getByteOffset() + start * width;
            long to = target.getByteOffset() + targetIndex * width;
            long bytes = count * width;
            if (!snapshot && source.getBuffer() == target.getBuffer() && to > from && to - from < bytes) {
                for (long i = 0; i < bytes; i++) {
                    context.checkExecutionInterrupt();
                    targetBuffer.put(to + i, sourceBuffer.get(from + i));
                }
            } else {
                sourceBuffer.copyTo(targetBuffer, from, to, bytes);
            }
            return true;
        }
        if (snapshot && source.getBuffer() == target.getBuffer()) {
            source = source.copyStorage();
        }
        for (long i = 0; i < count; i++) {
            context.checkExecutionInterrupt();
            target.set(JSPropertyKey.fromIndex(targetIndex + i), source.getJSElement(start + i));
            if (context.hasPendingException()) {
                return false;
            }
        }
        return true;
    }

    static JSValue copyWithin(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.validateTypedArray(context, thisArg,
                "%TypedArray%.prototype.copyWithin");
        if (typedArray == null) {
            return context.getPendingException();
        }
        // Step 3: Capture length before coercion
        long length = typedArray.getLength();

        ArrayIndexRange.Copy copy = ArrayIndexRange.Copy.read(context, args, length);
        if (copy == null) {
            return context.getPendingException();
        }
        long count = copy.count();
        if (count <= 0) {
            return typedArray;
        }

        // Step 15: Check for OOB after all argument coercion
        if (typedArray.isOutOfBounds()) {
            return BuiltinErrors.viewBecameInvalid(context, typedArray, "%TypedArray%.prototype.copyWithin");
        }

        // Steps 15d-i: Re-read length, clamp to/from/count
        long currentLength = typedArray.getLength();
        long target = Math.min(copy.target(), currentLength);
        long start = Math.min(copy.start(), currentLength);
        count = Math.min(count, currentLength - target);
        count = Math.min(count, currentLength - start);

        if (count <= 0) {
            return typedArray;
        }

        copyElements(context, typedArray, start, typedArray, target, count, true);
        return typedArray;
    }

    private static JSValue copyWithReplacement(JSContext context, JSTypedArray source, long length, boolean reversed,
            long replacedIndex, JSValue replacement) {
        JSTypedArray target = TypedArrayPrototype.createSameType(context, source, length);
        if (target == null) {
            return context.getPendingException();
        }
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            JSValue value = i == replacedIndex
                    ? replacement
                    : source.getElementOrUndefined(reversed ? length - 1 - i : i);
            target.set(JSPropertyKey.fromIndex(i), value);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return target;
    }

    static JSValue fill(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.validateTypedArray(context, thisArg,
                "%TypedArray%.prototype.fill");
        if (typedArray == null) {
            return context.getPendingException();
        }
        JSValue rawValue = JSValue.argumentOrUndefined(args, 0);

        // Step 3: Capture length BEFORE value conversion (per spec order)
        long length = typedArray.getLength();

        // Step 4/5: Convert value ONCE before coercing start/end
        JSValue convertedValue = TypedArrayPrototype.convertElement(context, typedArray.hasBigIntElements(), rawValue);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        ArrayIndexRange range = ArrayIndexRange.read(context, args, 1, length);
        if (range == null) {
            return context.getPendingException();
        }
        long start = range.start();
        long end = range.end();

        // Step 14: Check if buffer is now detached (after value/start/end coercion)
        if (typedArray.isOutOfBounds()) {
            return BuiltinErrors.viewBecameInvalid(context, typedArray, "%TypedArray%.prototype.fill");
        }

        // Step 15-17: Re-read length, clamp endIndex and startIndex
        long currentLength = typedArray.getLength();
        end = Math.min(end, currentLength);
        start = Math.min(start, end);

        if (convertedValue instanceof JSNumber number) {
            double value = number.value();
            for (long i = start; i < end; i++) {
                context.checkExecutionInterrupt();
                typedArray.setElement(i, value);
            }
        } else {
            for (long i = start; i < end; i++) {
                context.checkExecutionInterrupt();
                typedArray.set(JSPropertyKey.fromIndex(i), convertedValue);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
            }
        }
        return typedArray;
    }

    static JSValue reverse(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.validateTypedArray(context, thisArg,
                "%TypedArray%.prototype.reverse");
        if (typedArray == null) {
            return context.getPendingException();
        }
        long length = typedArray.getLength();
        long middle = length / 2;
        for (long lower = 0; lower < middle; lower++) {
            context.checkExecutionInterrupt();
            long upper = length - 1 - lower;
            JSValue lowerValue = typedArray.getJSElement(lower);
            JSValue upperValue = typedArray.getJSElement(upper);
            typedArray.set(JSPropertyKey.fromIndex(lower), upperValue);
            typedArray.set(JSPropertyKey.fromIndex(upper), lowerValue);
        }
        return typedArray;
    }

    static JSValue set(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray target = TypedArrayPrototype.toTypedArray(context, thisArg, "%TypedArray%.prototype.set");
        if (target == null) {
            return context.getPendingException();
        }
        JSValue source = JSValue.argumentOrUndefined(args, 0);

        // Step 3: ToIntegerOrInfinity(offset) - may detach buffer
        double targetOffsetD = args.length > 1 ? JSTypeConversions.toInteger(context, args[1]) : 0;
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (targetOffsetD < 0) {
            return context.throwRangeError("offset is out of bounds");
        }
        long targetOffset = (long) targetOffsetD;

        // Step 5: Check if target is detached/OOB (after offset coercion)
        if (target.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "%TypedArray%.prototype.set");
        }
        long targetLength = target.getLength();

        if (source instanceof JSTypedArray sourceTypedArray) {
            return setFromTypedArray(context, target, sourceTypedArray, targetOffset, targetLength);
        } else {
            return setFromArrayLike(context, target, source, targetOffset, targetLength);
        }
    }

    private static JSValue setFromArrayLike(JSContext context, JSTypedArray target, JSValue source, long targetOffset,
            long targetLength) {
        // Step 7: ToObject(source)
        JSObject sourceObject = JSTypeConversions.toObject(context, source);
        if (sourceObject == null || context.hasPendingException()) {
            return context.hasPendingException()
                    ? context.getPendingException()
                    : context.throwTypeError("Cannot convert undefined or null to object");
        }

        // Step 8: Get source length
        long sourceLength = ArrayPrototype.lengthOfArrayLike(context, sourceObject);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        // Step 9: Range check
        if (targetOffset > targetLength || sourceLength > targetLength - targetOffset) {
            return context.throwRangeError("offset is out of bounds");
        }

        boolean isBigInt = target.hasBigIntElements();

        // Step 11: Loop - convert values and write
        for (long k = 0; k < sourceLength; k++) {
            context.checkExecutionInterrupt();
            JSPropertyKey key = JSPropertyKey.fromIndexString(k);
            JSValue value = sourceObject.get(key);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }

            // Convert value (may cause side effects including detaching/resizing buffer)
            JSValue convertedValue = TypedArrayPrototype.convertElement(context, isBigInt, value);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }

            // After value conversion, check if buffer is still valid before writing
            long targetIndex = (targetOffset + k);
            if (!target.getBuffer().isDetached() && !target.isOutOfBounds() && targetIndex < target.getLength()) {
                target.set(JSPropertyKey.fromIndex(targetIndex), convertedValue);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
            }
        }
        return JSUndefined.INSTANCE;
    }

    private static JSValue setFromTypedArray(JSContext context, JSTypedArray target, JSTypedArray source,
            long targetOffset, long targetLength) {
        if (source.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "%TypedArray%.prototype.set");
        }
        long sourceLength = source.getLength();

        // Step 13: Range check
        if (targetOffset > targetLength || sourceLength > targetLength - targetOffset) {
            return context.throwRangeError("offset is out of bounds");
        }

        // Step 14: Check content type compatibility
        boolean targetIsBigInt = target.hasBigIntElements();
        boolean sourceIsBigInt = source.hasBigIntElements();
        if (targetIsBigInt != sourceIsBigInt) {
            return context.throwTypeError("Cannot mix BigInt and other types, use explicit conversions");
        }

        return copyElements(context, source, 0, target, targetOffset, sourceLength, true)
                ? JSUndefined.INSTANCE
                : context.getPendingException();
    }

    static JSValue slice(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.validateTypedArray(context, thisArg,
                "%TypedArray%.prototype.slice");
        if (typedArray == null) {
            return context.getPendingException();
        }
        long length = typedArray.getLength();

        ArrayIndexRange range = ArrayIndexRange.read(context, args, 0, length);
        if (range == null) {
            return context.getPendingException();
        }

        long count = range.count();

        // TypedArraySpeciesCreate
        JSTypedArray resultArray = TypedArrayPrototype.speciesOfLength(context, typedArray, count, "slice");
        if (resultArray == null) {
            return context.getPendingException();
        }

        if (count > 0) {
            if (typedArray.isOutOfBounds()) {
                return BuiltinErrors.invalidView(context, "%TypedArray%.prototype.slice");
            }
            if (typedArray.hasBigIntElements() != resultArray.hasBigIntElements()) {
                return context.throwTypeError("Cannot mix BigInt and other types, use explicit conversions");
            }
            // Re-read length after species constructor may have resized (step 14c)
            long currentLength = typedArray.getLength();
            long newEnd = Math.min(range.end(), currentLength);
            long sourceCount = Math.max(0, newEnd - range.start());

            if (sourceCount > 0 && !resultArray.getBuffer().isDetached()
                    && !copyElements(context, typedArray, range.start(), resultArray, 0, sourceCount, false)) {
                return context.getPendingException();
            }
        }
        return resultArray;
    }

    static JSValue subarray(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.toTypedArray(context, thisArg, "%TypedArray%.prototype.subarray");
        if (typedArray == null) {
            return context.getPendingException();
        }

        // Step 5-7: Get sourceLength (0 if OOB)
        long sourceLength = typedArray.getLength();

        ArrayIndexRange range = ArrayIndexRange.read(context, args, 0, sourceLength);
        if (range == null) {
            return context.getPendingException();
        }
        boolean endIsUndefined = args.length <= 1 || args[1].isUndefined();

        // Step 13-14: Compute beginByteOffset using stored byteOffset (preserved even when OOB)
        int elementSize = typedArray.getBytesPerElement();
        long sourceByteOffset = typedArray.getByteOffset();
        long beginByteOffset = sourceByteOffset + range.start() * elementSize;

        // SpeciesConstructor(O, defaultConstructor)
        IJSArrayBuffer buffer = typedArray.getBuffer();
        JSValue chosenConstructor = TypedArrayPrototype.speciesConstructor(context, typedArray);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        // Step 15-16: Build argument list
        JSValue bufferArg = (buffer instanceof JSValue bufferValue) ? bufferValue : typedArray;
        JSValue[] constructArgs;
        if (typedArray.isLengthTracking() && endIsUndefined) {
            // Step 15: Length-tracking + end undefined → (buffer, beginByteOffset)
            // Result will also be length-tracking
            constructArgs = new JSValue[]{bufferArg, JSNumber.of(beginByteOffset)};
        } else {
            // Step 16: Fixed length → (buffer, beginByteOffset, newLength)
            long newLength = range.count();
            constructArgs = new JSValue[]{bufferArg, JSNumber.of(beginByteOffset), JSNumber.of(newLength)};
        }

        JSTypedArray result = TypedArrayPrototype.constructTypedArray(context, chosenConstructor, constructArgs, 0,
                "prototype.subarray");
        return result == null ? context.getPendingException() : result;
    }

    static JSValue toReversed(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.validateTypedArray(context, thisArg,
                "%TypedArray%.prototype.toReversed");
        if (typedArray == null) {
            return context.getPendingException();
        }
        long length = typedArray.getLength();

        // Create new typed array of same type (not species - ignores species per spec)
        return copyWithReplacement(context, typedArray, length, true, -1, JSUndefined.INSTANCE);
    }

    static JSValue withMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = TypedArrayPrototype.validateTypedArray(context, thisArg,
                "%TypedArray%.prototype.with");
        if (typedArray == null) {
            return context.getPendingException();
        }
        // Step 3: Snapshot length
        long length = typedArray.getLength();

        // Step 4: ToIntegerOrInfinity(index)
        long actualIndex = ArrayIndexRange.elementIndex(context, args, length);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        // Steps 7-8: Convert value (may resize/detach buffer)
        JSValue value = JSValue.argumentOrUndefined(args, 1);
        JSValue convertedValue = TypedArrayPrototype.convertElement(context, typedArray.hasBigIntElements(), value);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        // Step 9: After value conversion, check if buffer was detached/OOB or index is out of range.
        // Following QuickJS: combined OOB + index check throws RangeError.
        if (typedArray.isOutOfBounds() || actualIndex < 0 || actualIndex >= typedArray.getLength()) {
            return context.throwRangeError("Invalid typed array index");
        }

        // Step 10: TypedArrayCreateSameType uses ORIGINAL length (not currentLength)
        return copyWithReplacement(context, typedArray, length, false, actualIndex, convertedValue);
    }
}
