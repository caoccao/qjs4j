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

package com.caoccao.qjs4j.core.interop;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSValue;

import java.lang.reflect.Array;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;

/** Converts arguments once and resolves overloads independently of reflection enumeration order. */
final class JavaOverloadResolver {
    private JavaOverloadResolver() {
    }

    private static String argumentTypes(JSValue[] arguments) {
        List<String> types = new ArrayList<>();
        for (JSValue argument : arguments) {
            types.add(argument.type().toString());
        }
        return types.toString();
    }

    private static Class<?> boxed(Class<?> type) {
        if (type == boolean.class) {
            return Boolean.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        if (type == char.class) {
            return Character.class;
        }
        return type;
    }

    private static int compareConversion(Conversion left, Class<?> leftType, Conversion right, Class<?> rightType) {
        if (left.rank() != right.rank()) {
            return Integer.compare(left.rank(), right.rank());
        }
        if (left.elements() != null && right.elements() != null) {
            boolean better = false;
            for (int i = 0; i < left.elements().length; i++) {
                int comparison = compareConversion(left.elements()[i], leftType.getComponentType(), right.elements()[i],
                        rightType.getComponentType());
                if (comparison > 0) {
                    return 1;
                }
                better |= comparison < 0;
            }
            if (better) {
                return -1;
            }
        }
        return compareTypes(leftType, rightType);
    }

    private static int compareTypes(Class<?> left, Class<?> right) {
        left = boxed(left);
        right = boxed(right);
        if (left == right) {
            return 0;
        }
        if (right.isAssignableFrom(left)) {
            return -1;
        }
        // Unrelated types are incomparable, not equally specific.
        return 1;
    }

    static Object convert(JSValue value, Class<?> targetType, Function<JSValue, Object> converter) {
        Conversion conversion = convertArgument(value, targetType, converter, new IdentityHashMap<>());
        if (conversion == null) {
            throw new ConversionException(
                    "Cannot convert JavaScript " + value.type() + " to Java " + targetType.getTypeName());
        }
        return conversion.value();
    }

    private static Conversion convertArgument(JSValue original, Class<?> target, Function<JSValue, Object> converter,
            IdentityHashMap<JSValue, Object> cache) {
        if (JSValue.class.isAssignableFrom(target) && target.isInstance(original)) {
            return new Conversion(original, target == original.getClass() ? -1 : 12);
        }
        if (!cache.containsKey(original)) {
            cache.put(original, converter.apply(original));
        }
        Object value = cache.get(original);
        // Host objects retain their Java class and boxed type before considering coercions.
        boolean preserveType = original instanceof JSObject && !(original instanceof JSArray);
        return convertValue(value, target, preserveType, original instanceof JSNumber);
    }

    private static Conversion convertBigInteger(BigInteger value, Class<?> target) {
        if (target == BigInteger.class) {
            return new Conversion(value, 0);
        }
        if (target == Long.class && value.bitLength() < 64) {
            return new Conversion(value.longValue(), 2);
        }
        if (target == Integer.class && value.bitLength() < 32) {
            return new Conversion(value.intValue(), 4);
        }
        if (target == Short.class && value.bitLength() < 16) {
            return new Conversion(value.shortValue(), 6);
        }
        if (target == Byte.class && value.bitLength() < 8) {
            return new Conversion(value.byteValue(), 8);
        }
        if (target == Double.class && Double.isFinite(value.doubleValue())) {
            return new Conversion(value.doubleValue(), 10);
        }
        if (target == Float.class && Float.isFinite(value.floatValue())) {
            return new Conversion(value.floatValue(), 12);
        }
        return null;
    }

    private static Conversion convertNumber(Number value, Class<?> target) {
        double number = value.doubleValue();
        boolean integral = Double.isFinite(number) && number == Math.rint(number);
        boolean exactInteger = value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long;
        long integer = exactInteger ? value.longValue() : 0;
        // A negative zero is a floating point value even though Math.rint(-0.0) equals it.
        boolean preferIntegral = integral && Double.doubleToRawLongBits(number) != Long.MIN_VALUE;
        if (target == Integer.class && (exactInteger
                ? integer >= Integer.MIN_VALUE && integer <= Integer.MAX_VALUE
                : integral && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE)) {
            return new Conversion(exactInteger ? (int) integer : (int) number, preferIntegral ? 0 : 8);
        }
        // Long.MAX_VALUE rounds up to 2^63 as a double; the upper bound must be exclusive.
        if (target == Long.class && (exactInteger || integral && number >= -0x1p63 && number < 0x1p63)) {
            return new Conversion(exactInteger ? integer : (long) number, preferIntegral ? 2 : 8);
        }
        if (target == Double.class) {
            return new Conversion(number, preferIntegral ? 4 : 0);
        }
        if (target == Float.class && (!Double.isFinite(number) || Math.abs(number) <= Float.MAX_VALUE)) {
            return new Conversion((float) number, preferIntegral ? 6 : 2);
        }
        if (target == Short.class && (exactInteger
                ? integer >= Short.MIN_VALUE && integer <= Short.MAX_VALUE
                : integral && number >= Short.MIN_VALUE && number <= Short.MAX_VALUE)) {
            return new Conversion(exactInteger ? (short) integer : (short) number, 8);
        }
        if (target == Byte.class && (exactInteger
                ? integer >= Byte.MIN_VALUE && integer <= Byte.MAX_VALUE
                : integral && number >= Byte.MIN_VALUE && number <= Byte.MAX_VALUE)) {
            return new Conversion(exactInteger ? (byte) integer : (byte) number, 10);
        }
        return null;
    }

    private static Conversion convertValue(Object value, Class<?> target, boolean preserveType, boolean jsNumber) {
        if (value == null) {
            return target.isPrimitive() ? null : new Conversion(null, 0);
        }
        Class<?> box = boxed(target);
        if (preserveType && box.isInstance(value)) {
            return new Conversion(value, target.isPrimitive() ? 1 : 0);
        }
        if (value instanceof Number number && (jsNumber || isNumericTarget(box))) {
            Conversion numeric = number instanceof BigInteger integer
                    ? convertBigInteger(integer, box)
                    : isPrimitiveNumber(number) ? convertNumber(number, box) : null;
            if (numeric != null) {
                int boxingRank = target.isPrimitive() || box == BigInteger.class ? 0 : 1;
                Object converted = box == value.getClass() ? value : numeric.value();
                return new Conversion(converted, numeric.rank() + boxingRank + (preserveType ? 32 : 0));
            }
        }
        if (box.isInstance(value)) {
            int rank = target == Object.class ? 20 : 0;
            if (value instanceof Number || value instanceof Boolean || value instanceof Character) {
                rank = 20;
            }
            if ((box == Boolean.class || box == Character.class) && box == value.getClass()) {
                rank = target.isPrimitive() ? 0 : 1;
            }
            return new Conversion(value, rank);
        }
        if (value instanceof String string) {
            if (box == Character.class && string.length() == 1) {
                return new Conversion(string.charAt(0), target.isPrimitive() ? 8 : 9);
            }
            if (target.isEnum()) {
                for (Object constant : target.getEnumConstants()) {
                    if (((Enum<?>) constant).name().equals(string)) {
                        return new Conversion(constant, 10);
                    }
                }
            }
        }
        if (target.isArray() && value instanceof List<?> list) {
            Class<?> component = target.getComponentType();
            Object array = Array.newInstance(component, list.size());
            Conversion[] elements = new Conversion[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Object element = list.get(i);
                Conversion conversion = convertValue(element, component, false, element instanceof Number);
                if (conversion == null) {
                    return null;
                }
                Array.set(array, i, conversion.value());
                elements[i] = conversion;
            }
            return new Conversion(array, 4, elements);
        }
        return null;
    }

    private static boolean dominates(Match left, Match right) {
        boolean better = false;
        for (int i = 0; i < left.conversions().length; i++) {
            int comparison = compareConversion(left.conversions()[i], left.types()[i], right.conversions()[i],
                    right.types()[i]);
            if (comparison > 0) {
                return false;
            }
            better |= comparison < 0;
        }
        if (left.expanded() && right.expanded()) {
            Class<?>[] leftParameters = left.invocation().executable().getParameterTypes();
            Class<?>[] rightParameters = right.invocation().executable().getParameterTypes();
            if (leftParameters.length == rightParameters.length
                    && left.conversions().length == leftParameters.length - 1) {
                Class<?> leftComponent = leftParameters[leftParameters.length - 1].getComponentType();
                Class<?> rightComponent = rightParameters[rightParameters.length - 1].getComponentType();
                int comparison = compareTypes(leftComponent, rightComponent);
                if (comparison > 0) {
                    return false;
                }
                better |= comparison < 0;
            }
        }
        return better;
    }

    private static boolean hasBridgeTarget(Method bridge, List<Executable> candidates) {
        for (Executable candidate : candidates) {
            if (!(candidate instanceof Method method) || method.isBridge() || !method.getName().equals(bridge.getName())
                    || method.getDeclaringClass() != bridge.getDeclaringClass()
                    || method.getParameterCount() != bridge.getParameterCount()
                    || !bridge.getReturnType().isAssignableFrom(method.getReturnType())) {
                continue;
            }
            Class<?>[] bridgeTypes = bridge.getParameterTypes();
            Class<?>[] methodTypes = method.getParameterTypes();
            boolean compatible = true;
            for (int i = 0; i < bridgeTypes.length; i++) {
                compatible &= bridgeTypes[i].isAssignableFrom(methodTypes[i]);
            }
            if (compatible) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNumericTarget(Class<?> target) {
        return target == Byte.class || target == Short.class || target == Integer.class || target == Long.class
                || target == Float.class || target == Double.class || target == BigInteger.class;
    }

    private static boolean isPrimitiveNumber(Number value) {
        return value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long
                || value instanceof Float || value instanceof Double;
    }

    private static Match match(Executable executable, JSValue[] arguments, boolean expanded,
            Function<JSValue, Object> converter, IdentityHashMap<JSValue, Object> cache) {
        Class<?>[] parameters = executable.getParameterTypes();
        int fixedCount = expanded ? parameters.length - 1 : parameters.length;
        if ((!expanded && arguments.length != fixedCount)
                || (expanded && (!executable.isVarArgs() || arguments.length < fixedCount))) {
            return null;
        }
        Object[] converted = new Object[parameters.length];
        Conversion[] conversions = new Conversion[arguments.length];
        Class<?>[] types = new Class<?>[arguments.length];
        Class<?> component = expanded ? parameters[fixedCount].getComponentType() : null;
        Object tail = expanded ? Array.newInstance(component, arguments.length - fixedCount) : null;
        for (int i = 0; i < arguments.length; i++) {
            Class<?> target = i < fixedCount ? parameters[i] : component;
            Conversion conversion = convertArgument(arguments[i], target, converter, cache);
            if (conversion == null) {
                return null;
            }
            conversions[i] = conversion;
            types[i] = target;
            if (i < fixedCount) {
                converted[i] = conversion.value();
            } else {
                Array.set(tail, i - fixedCount, conversion.value());
            }
        }
        if (expanded) {
            converted[fixedCount] = tail;
        }
        return new Match(new Invocation(executable, converted), conversions, types, expanded);
    }

    private static List<Executable> normalize(List<? extends Executable> candidates) {
        List<Executable> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparing(Executable::toString));
        List<Executable> result = new ArrayList<>();
        for (Executable candidate : sorted) {
            if (candidate instanceof Method bridge && bridge.isBridge() && hasBridgeTarget(bridge, sorted)) {
                continue;
            }
            int duplicate = -1;
            for (int i = 0; i < result.size(); i++) {
                Executable previous = result.get(i);
                if (candidate.equals(previous) || candidate instanceof Method && previous instanceof Method
                        && candidate.getName().equals(previous.getName())
                        && Modifier.isStatic(candidate.getModifiers()) == Modifier.isStatic(previous.getModifiers())
                        && Arrays.equals(candidate.getParameterTypes(), previous.getParameterTypes())) {
                    duplicate = i;
                    break;
                }
            }
            if (duplicate < 0) {
                result.add(candidate);
            } else if (preferredDeclaration(candidate, result.get(duplicate))) {
                result.set(duplicate, candidate);
            }
        }
        return result;
    }

    private static boolean preferredDeclaration(Executable candidate, Executable previous) {
        if (candidate instanceof Method method && previous instanceof Method previousMethod) {
            if (method.isBridge() != previousMethod.isBridge()) {
                return !method.isBridge();
            }
            if (method.isSynthetic() != previousMethod.isSynthetic()) {
                return !method.isSynthetic();
            }
            if (method.getDeclaringClass() != previousMethod.getDeclaringClass()) {
                return previousMethod.getDeclaringClass().isAssignableFrom(method.getDeclaringClass());
            }
            return previousMethod.getReturnType() != method.getReturnType()
                    && previousMethod.getReturnType().isAssignableFrom(method.getReturnType());
        }
        return false;
    }

    static Invocation resolve(List<? extends Executable> candidates, JSValue[] arguments,
            Function<JSValue, Object> converter) {
        IdentityHashMap<JSValue, Object> cache = new IdentityHashMap<>();
        List<Executable> normalized = normalize(candidates);
        List<Match> matches = new ArrayList<>();
        for (int phase = 0; phase < 2 && matches.isEmpty(); phase++) {
            for (Executable candidate : normalized) {
                Match match = match(candidate, arguments, phase == 1, converter, cache);
                if (match != null) {
                    matches.add(match);
                }
            }
        }
        if (matches.isEmpty()) {
            throw new ConversionException(
                    "No matching Java overload for " + argumentTypes(arguments) + "; candidates: " + normalized);
        }
        List<Match> best = new ArrayList<>();
        // Compare the full set: discarding a tied candidate early can hide a later ambiguity.
        for (Match candidate : matches) {
            boolean dominated = false;
            for (Match other : matches) {
                if (other != candidate && dominates(other, candidate)) {
                    dominated = true;
                    break;
                }
            }
            if (!dominated) {
                best.add(candidate);
            }
        }
        if (best.size() != 1) {
            List<Executable> ambiguous = new ArrayList<>();
            for (Match match : best) {
                ambiguous.add(match.invocation().executable());
            }
            throw new ConversionException(
                    "Ambiguous Java overload for " + argumentTypes(arguments) + "; candidates: " + ambiguous);
        }
        return best.get(0).invocation();
    }

    private record Conversion(Object value, int rank, Conversion[] elements) {
        private Conversion(Object value, int rank) {
            this(value, rank, null);
        }
    }

    static final class ConversionException extends IllegalArgumentException {
        private ConversionException(String message) {
            super(message);
        }
    }

    record Invocation(Executable executable, Object[] arguments) {
    }

    private record Match(Invocation invocation, Conversion[] conversions, Class<?>[] types, boolean expanded) {
    }
}
