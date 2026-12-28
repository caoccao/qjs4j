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

package com.caoccao.qjs4j.builtins.number;

import com.caoccao.qjs4j.builtins.iterator.IteratorPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.utils.Float16;
import com.caoccao.qjs4j.utils.ExponentialFunctions;
import com.caoccao.qjs4j.utils.HyperbolicFunctions;

/**
 * Implementation of JavaScript Math object. Based on ES2020 Math object specification.
 */
public final class MathObject {
    // Math constants
    public static final double E = Math.E; // 2.718281828459045

    public static final double LN10 = 2.302585092994046;
    public static final double LN2 = 0.6931471805599453;
    public static final double LOG10E = 0.4342944819032518;
    public static final double LOG2E = 1.4426950408889634;
    /**
     * Where V8 changes the formulas of the inverse hyperbolic functions, as it compares only the first 32 bits. The
     * last digits depend on the formula.
     */
    private static final double MORE_THAN_TWO = 0x1.00001p1;
    public static final double PI = Math.PI; // 3.141592653589793
    public static final JSNativeCallback RANDOM = new JSNativeCallback.Source(Math::random, MathObject::random);
    public static final double SQRT1_2 = Math.sqrt(0.5); // 0.7071067811865476
    public static final double SQRT2 = Math.sqrt(2); // 1.4142135623730951
    private static final int SUM_PRECISE_ACCUMULATOR_LENGTH = 39;
    private static final int SUM_PRECISE_INITIAL_COUNTER = 250;
    private static final int SUM_PRECISE_LIMB_BITS = 56;
    private static final long SUM_PRECISE_LIMB_MASK = (1L << SUM_PRECISE_LIMB_BITS) - 1;
    private static final int SUM_PRECISE_ROUNDING_BITS = SUM_PRECISE_LIMB_BITS - 53;

    /**
     * Math.abs(x) ES2020 20.2.2.1
     */
    public static JSValue abs(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.ABS.call(context, thisArg, args);
    }

    /**
     * Math.acos(x) ES2020 20.2.2.2
     */
    public static JSValue acos(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.ACOS.call(context, thisArg, args);
    }

    /**
     * Math.acosh(x) ES2020 20.2.2.3
     */
    public static JSValue acosh(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        if (Double.isNaN(x)) {
            return JSNumber.of(Double.NaN);
        }
        if (x < 1.0) {
            return JSNumber.of(Double.NaN);
        }
        if (x == 1.0) {
            return JSNumber.of(0.0);
        }
        if (Double.isInfinite(x)) {
            return JSNumber.of(Double.POSITIVE_INFINITY);
        }

        double result;
        if (x >= 0x1.0p28) {
            result = ExponentialFunctions.log(x) + LN2;
        } else if (x >= MORE_THAN_TWO) {
            result = ExponentialFunctions.log(2.0 * x - 1.0 / (x + Math.sqrt(x * x - 1.0)));
        } else {
            double delta = x - 1.0;
            result = ExponentialFunctions.log1p(delta + Math.sqrt(2.0 * delta + delta * delta));
        }
        return JSNumber.of(result);
    }

    /**
     * Math.asin(x) ES2020 20.2.2.4
     */
    public static JSValue asin(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.ASIN.call(context, thisArg, args);
    }

    /**
     * Math.asinh(x) ES2020 20.2.2.5
     */
    public static JSValue asinh(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        if (x == 0.0 || Double.isNaN(x) || Double.isInfinite(x)) {
            return JSNumber.of(x);
        }

        double absoluteValue = Math.abs(x);
        double resultMagnitude;
        if (absoluteValue < 0x1.0p-28) {
            resultMagnitude = absoluteValue;
        } else if (absoluteValue >= 0x1.00001p28) {
            resultMagnitude = ExponentialFunctions.log(absoluteValue) + LN2;
        } else if (absoluteValue >= MORE_THAN_TWO) {
            resultMagnitude = ExponentialFunctions
                    .log(2.0 * absoluteValue + 1.0 / (Math.sqrt(absoluteValue * absoluteValue + 1.0) + absoluteValue));
        } else {
            double squared = absoluteValue * absoluteValue;
            resultMagnitude = ExponentialFunctions.log1p(absoluteValue + squared / (1.0 + Math.sqrt(1.0 + squared)));
        }
        return JSNumber.of(Math.copySign(resultMagnitude, x));
    }

    /**
     * Math.atan(x) ES2020 20.2.2.6
     */
    public static JSValue atan(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.ATAN.call(context, thisArg, args);
    }

    /**
     * Math.atan2(y, x) ES2020 20.2.2.8
     */
    public static JSValue atan2(JSContext context, JSValue thisArg, JSValue[] args) {
        double y = args.length > 0 ? JSTypeConversions.toDouble(context, args[0]) : Double.NaN;
        double x = args.length > 1 ? JSTypeConversions.toDouble(context, args[1]) : Double.NaN;
        return JSNumber.of(Math.atan2(y, x));
    }

    /**
     * Math.atanh(x) ES2020 20.2.2.7
     */
    public static JSValue atanh(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        if (Double.isNaN(x)) {
            return JSNumber.of(Double.NaN);
        }
        if (x < -1.0 || x > 1.0) {
            return JSNumber.of(Double.NaN);
        }
        if (x == -1.0) {
            return JSNumber.of(Double.NEGATIVE_INFINITY);
        }
        if (x == 1.0) {
            return JSNumber.of(Double.POSITIVE_INFINITY);
        }
        if (x == 0.0) {
            return JSNumber.of(x);
        }

        double absoluteValue = Math.abs(x);
        double resultMagnitude;
        if (absoluteValue < 0.5) {
            resultMagnitude = 0.5 * ExponentialFunctions
                    .log1p(2.0 * absoluteValue + 2.0 * absoluteValue * absoluteValue / (1.0 - absoluteValue));
        } else {
            resultMagnitude = 0.5 * ExponentialFunctions.log1p((2.0 * absoluteValue) / (1.0 - absoluteValue));
        }
        return JSNumber.of(Math.copySign(resultMagnitude, x));
    }

    /**
     * Math.cbrt(x) ES2020 20.2.2.9
     */
    public static JSValue cbrt(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.CBRT.call(context, thisArg, args);
    }

    /**
     * Math.ceil(x) ES2020 20.2.2.10
     */
    public static JSValue ceil(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.CEIL.call(context, thisArg, args);
    }

    /**
     * Math.clz32(x) ES2020 20.2.2.11 Count leading zeros in 32-bit representation
     */
    public static JSValue clz32(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSNumber.of(32);
        }
        int value = JSTypeConversions.toInt32(context, args[0]);
        return JSNumber.of(Integer.numberOfLeadingZeros(value));
    }

    /**
     * Math.cos(x) ES2020 20.2.2.12
     */
    public static JSValue cos(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.COS.call(context, thisArg, args);
    }

    /**
     * Math.cosh(x) ES2020 20.2.2.13
     */
    public static JSValue cosh(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.COSH.call(context, thisArg, args);
    }

    /**
     * Math.exp(x) ES2020 20.2.2.14
     */
    public static JSValue exp(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        if (x == 1.0) {
            return JSNumber.of(E);
        }
        if (x == -1.0) {
            return JSNumber.of(1.0 / E);
        }
        return JSNumber.of(ExponentialFunctions.exp(x));
    }

    /**
     * Math.expm1(x) ES2020 20.2.2.15 Returns e^x - 1
     */
    public static JSValue expm1(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.EXPM1.call(context, thisArg, args);
    }

    private static JSValue extremum(JSContext context, JSValue[] args, boolean maximum) {
        double result = maximum ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        // Even after a NaN, later arguments can have observable conversions.
        for (JSValue arg : args) {
            double value = JSTypeConversions.toDouble(context, arg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            result = maximum ? Math.max(result, value) : Math.min(result, value);
        }
        return JSNumber.of(result);
    }

    /**
     * Math.f16round(x) QuickJS extension.
     */
    public static JSValue f16round(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        short half = Float16.toHalf(x);
        return JSNumber.of(Float16.toFloat(half));
    }

    /**
     * Math.floor(x) ES2020 20.2.2.16
     */
    public static JSValue floor(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.FLOOR.call(context, thisArg, args);
    }

    /**
     * Math.fround(x) ES2020 20.2.2.17 Round to nearest 32-bit float
     */
    public static JSValue fround(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        return JSNumber.of((float) x);
    }

    /**
     * Math.hypot(...values) ES2020 20.2.2.18 Returns sqrt(sum of squares)
     */
    public static JSValue hypot(JSContext context, JSValue thisArg, JSValue[] args) {
        double result = 0.0;
        for (JSValue arg : args) {
            double x = JSTypeConversions.toDouble(context, arg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            result = Math.hypot(result, x);
        }
        return JSNumber.of(result);
    }

    /**
     * Math.imul(x, y) ES2020 20.2.2.19 32-bit integer multiplication
     */
    public static JSValue imul(JSContext context, JSValue thisArg, JSValue[] args) {
        int left = args.length > 0 ? JSTypeConversions.toInt32(context, args[0]) : 0;
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        int right = args.length > 1 ? JSTypeConversions.toInt32(context, args[1]) : 0;
        return JSNumber.of(left * right);
    }

    /**
     * Math.log(x) ES2020 20.2.2.20
     */
    public static JSValue log(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.LOG.call(context, thisArg, args);
    }

    /**
     * Math.log10(x) ES2020 20.2.2.22
     */
    public static JSValue log10(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.LOG10.call(context, thisArg, args);
    }

    /**
     * ExponentialFunctions.log1p(x) ES2020 20.2.2.21 Returns ln(1 + x)
     */
    public static JSValue log1p(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.LOG1P.call(context, thisArg, args);
    }

    /**
     * Math.log2(x) ES2020 20.2.2.23
     */
    public static JSValue log2(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        return JSNumber.of(ExponentialFunctions.log2(x));
    }

    /**
     * Math.max(...values) ES2020 20.2.2.24
     */
    public static JSValue max(JSContext context, JSValue thisArg, JSValue[] args) {
        return extremum(context, args, true);
    }

    /**
     * Math.min(...values) ES2020 20.2.2.25
     */
    public static JSValue min(JSContext context, JSValue thisArg, JSValue[] args) {
        return extremum(context, args, false);
    }

    private static double numberArgument(JSContext context, JSValue[] args) {
        return args.length == 0 ? Double.NaN : JSTypeConversions.toDouble(context, args[0]);
    }

    /**
     * Math.pow(base, exponent) ES2020 20.2.2.26
     */
    public static JSValue pow(JSContext context, JSValue thisArg, JSValue[] args) {
        double base = args.length > 0 ? JSTypeConversions.toDouble(context, args[0]) : Double.NaN;
        double exponent = args.length > 1 ? JSTypeConversions.toDouble(context, args[1]) : Double.NaN;
        return JSNumber.of(ExponentialFunctions.pow(base, exponent));
    }

    /**
     * Math.random() ES2020 20.2.2.27
     */
    public static JSValue random(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSNumber.of(Math.random());
    }

    /**
     * Math.round(x) ES2020 20.2.2.28
     */
    public static JSValue round(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        if (Double.isNaN(x) || x == 0.0 || Double.isInfinite(x)) {
            return JSNumber.of(x);
        }
        if (x >= -0.5 && x < 0) {
            return JSNumber.of(-0.0);
        }
        // Use floor(x) then check fractional part to avoid double-rounding
        // issues that occur with floor(x + 0.5) when x + 0.5 is exact
        double floor = Math.floor(x);
        if (x - floor >= 0.5) {
            return JSNumber.of(floor + 1.0);
        }
        return JSNumber.of(floor);
    }

    /**
     * Math.sign(x) ES2020 20.2.2.29
     */
    public static JSValue sign(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.SIGN.call(context, thisArg, args);
    }

    /**
     * Math.sin(x) ES2020 20.2.2.30
     */
    public static JSValue sin(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.SIN.call(context, thisArg, args);
    }

    /**
     * Math.sinh(x) ES2020 20.2.2.31
     */
    public static JSValue sinh(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.SINH.call(context, thisArg, args);
    }

    /**
     * Math.sqrt(x) ES2020 20.2.2.32
     */
    public static JSValue sqrt(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.SQRT.call(context, thisArg, args);
    }

    /**
     * Math.sumPrecise(items): the exactly rounded sum of an iterable of numbers (TC39 proposal-math-sum). Its
     * TypeErrors carry V8's text, which names the value as the object its iterator method is read from.
     */
    public static JSValue sumPrecise(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue iterable = JSValue.argumentOrUndefined(args, 0);
        if (iterable.isNullOrUndefined()) {
            return context.throwTypeError("Math.sumPrecise called on null or undefined");
        }
        JSValue method = JSIteratorHelper.getIteratorMethod(context, iterable);
        if (method == null) {
            return context.getPendingException();
        }
        if (!JSTypeChecking.isCallable(method)) {
            JSObject object = JSTypeConversions.toObject(context, iterable);
            return context.throwTypeError(method.isNullOrUndefined()
                    ? JSCall.describeValue(object) + " is not iterable"
                    : IteratorPrototype.notCallableProperty(method, JSPropertyKey.SYMBOL_ITERATOR, object));
        }
        JSValue opened = JSCall.call(context, method, iterable);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!(opened instanceof JSObject iteratorObject)) {
            return context.throwTypeError(JSCall.describeValue(opened) + " is not an iterator");
        }
        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIteratorDirect(context, iteratorObject);
        if (iterator == null) {
            return context.getPendingException();
        }

        SumPreciseState state = new SumPreciseState();
        // A step that fails leaves the iterator open; a value that is not a number closes it.
        while (iterator.advance(context)) {
            if (!(iterator.value() instanceof JSNumber number)) {
                context.throwTypeError("Type of 'Iterator value' must be 'number', found '"
                        + JSTypeChecking.typeof(iterator.value()) + "'");
                iterator.closeAfterThrow(context);
                return JSUndefined.INSTANCE;
            }
            state.add(number.value());
        }
        return context.hasPendingException() ? JSUndefined.INSTANCE : JSNumber.of(state.getResult());
    }

    /**
     * Math.tan(x) ES2020 20.2.2.33
     */
    public static JSValue tan(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.TAN.call(context, thisArg, args);
    }

    /**
     * Math.tanh(x) ES2020 20.2.2.34
     */
    public static JSValue tanh(JSContext context, JSValue thisArg, JSValue[] args) {
        return Unary.TANH.call(context, thisArg, args);
    }

    /**
     * Math.trunc(x) ES2020 20.2.2.35
     */
    public static JSValue trunc(JSContext context, JSValue thisArg, JSValue[] args) {
        double x = numberArgument(context, args);
        if (Double.isNaN(x) || Double.isInfinite(x) || x == 0.0) {
            return JSNumber.of(x);
        }
        return JSNumber.of(x > 0 ? Math.floor(x) : Math.ceil(x));
    }

    private static final class SumPreciseState {
        private final long[] accumulator;
        private int counter;
        private int limbCount;
        private SumPreciseStateType state;

        private SumPreciseState() {
            this.accumulator = new long[SUM_PRECISE_ACCUMULATOR_LENGTH];
            this.counter = SUM_PRECISE_INITIAL_COUNTER;
            this.limbCount = 0;
            this.state = SumPreciseStateType.FINITE;
        }

        private void add(double value) {
            long bits = Double.doubleToRawLongBits(value);
            int sign = (int) (bits >>> 63);
            int exponent = (int) ((bits >>> 52) & 0x7ffL);
            long mantissa = bits & ((1L << 52) - 1);

            if (exponent == 2047) {
                if (mantissa == 0) {
                    if (state == SumPreciseStateType.NAN || (state == SumPreciseStateType.MINUS_INFINITY && sign == 0)
                            || (state == SumPreciseStateType.INFINITY && sign != 0)) {
                        state = SumPreciseStateType.NAN;
                    } else {
                        state = sign == 0 ? SumPreciseStateType.INFINITY : SumPreciseStateType.MINUS_INFINITY;
                    }
                } else {
                    state = SumPreciseStateType.NAN;
                }
                return;
            }

            int limbIndex;
            int shift;
            if (exponent == 0) {
                if (mantissa == 0) {
                    if (limbCount == 0 && sign == 0) {
                        limbCount = 1;
                    }
                    return;
                }
                limbIndex = 0;
                shift = 0;
            } else {
                mantissa |= (1L << 52);
                shift = exponent - 1;
                limbIndex = shift / SUM_PRECISE_LIMB_BITS;
                shift = shift % SUM_PRECISE_LIMB_BITS;
            }

            long lowPart = (mantissa << shift) & SUM_PRECISE_LIMB_MASK;
            long highPart = mantissa >>> (SUM_PRECISE_LIMB_BITS - shift);
            if (sign == 0) {
                accumulator[limbIndex] += lowPart;
                accumulator[limbIndex + 1] += highPart;
            } else {
                accumulator[limbIndex] -= lowPart;
                accumulator[limbIndex + 1] -= highPart;
            }
            limbCount = Math.max(limbCount, limbIndex + 2);

            if (--counter == 0) {
                counter = SUM_PRECISE_INITIAL_COUNTER;
                renormalize();
            }
        }

        private double getResult() {
            if (state != SumPreciseStateType.FINITE) {
                return switch (state) {
                    case INFINITY -> Double.POSITIVE_INFINITY;
                    case MINUS_INFINITY -> Double.NEGATIVE_INFINITY;
                    default -> Double.NaN;
                };
            }

            renormalize();
            int length = limbCount;
            if (length == 0) {
                return -0.0;
            }
            while (length > 0 && accumulator[length - 1] == 0) {
                length--;
            }
            if (length == 0) {
                return 0.0;
            }

            boolean isNegative = accumulator[length - 1] < 0;
            if (isNegative) {
                long carry = 1;
                for (int i = 0; i < length - 1; i++) {
                    long limb = SUM_PRECISE_LIMB_MASK - accumulator[i] + carry;
                    carry = limb >> SUM_PRECISE_LIMB_BITS;
                    accumulator[i] = limb & SUM_PRECISE_LIMB_MASK;
                }
                accumulator[length - 1] = -accumulator[length - 1] + carry - 1;
                while (length > 1 && accumulator[length - 1] == 0) {
                    length--;
                }
            }

            if (length == 1 && Long.compareUnsigned(accumulator[0], 1L << 52) < 0) {
                long bits = ((isNegative ? 1L : 0L) << 63) | accumulator[0];
                return Double.longBitsToDouble(bits);
            }

            int exponent = length * SUM_PRECISE_LIMB_BITS;
            int limbIndex = length - 1;
            long mantissa = accumulator[limbIndex];
            int shift = Long.numberOfLeadingZeros(mantissa) - (64 - SUM_PRECISE_LIMB_BITS);
            exponent = exponent - shift - 52;
            if (shift != 0) {
                mantissa <<= shift;
                if (limbIndex > 0) {
                    limbIndex--;
                    int shift1 = SUM_PRECISE_LIMB_BITS - shift;
                    long remainder = accumulator[limbIndex] & ((1L << shift1) - 1);
                    mantissa = mantissa | (accumulator[limbIndex] >>> shift1) | (remainder != 0 ? 1L : 0L);
                }
            }

            long roundMask = (1L << SUM_PRECISE_ROUNDING_BITS) - 1;
            long half = 1L << (SUM_PRECISE_ROUNDING_BITS - 1);
            if ((mantissa & roundMask) == half) {
                while (limbIndex > 0) {
                    limbIndex--;
                    if (accumulator[limbIndex] != 0) {
                        mantissa |= 1L;
                        break;
                    }
                }
            }

            long addend = half - 1 + ((mantissa >> SUM_PRECISE_ROUNDING_BITS) & 1L);
            mantissa = (mantissa + addend) >> SUM_PRECISE_ROUNDING_BITS;
            if (mantissa == (1L << 53)) {
                exponent++;
            }
            if (exponent >= 2047) {
                long bits = ((isNegative ? 1L : 0L) << 63) | ((long) 2047 << 52);
                return Double.longBitsToDouble(bits);
            }

            mantissa &= ((1L << 52) - 1);
            long bits = ((isNegative ? 1L : 0L) << 63) | ((long) exponent << 52) | mantissa;
            return Double.longBitsToDouble(bits);
        }

        private void renormalize() {
            long carry = 0;
            for (int i = 0; i < limbCount; i++) {
                long limb = accumulator[i] + carry;
                accumulator[i] = limb & SUM_PRECISE_LIMB_MASK;
                carry = limb >> SUM_PRECISE_LIMB_BITS;
            }
            if (carry != 0 && limbCount < SUM_PRECISE_ACCUMULATOR_LENGTH) {
                accumulator[limbCount++] = carry;
            }
        }
    }

    private enum SumPreciseStateType {
        FINITE,
        INFINITY,
        MINUS_INFINITY,
        NAN,
    }

    /**
     * QuickJS's JS_CFUNC_f_f calling convention for the Math built-ins that directly wrap a Java double operation. With
     * a Number argument these callbacks cannot run script or observe the receiver. Other inputs still go through
     * ToNumber in the native call frame.
     */
    public enum Unary implements JSNativeCallback.UnaryNumber, JSNativeCallback.Pure {
        ABS,
        ACOS,
        ASIN,
        ATAN,
        CBRT,
        CEIL,
        COS,
        COSH,
        EXPM1,
        FLOOR,
        LOG,
        LOG10,
        LOG1P,
        SIGN,
        SIN,
        SINH,
        SQRT,
        TAN,
        TANH;

        public JSNumber apply(double value) {
            return JSNumber.of(applyAsDouble(value));
        }

        @Override
        public double applyAsDouble(double value) {
            // Use direct calls even when the same script mixes many different Math functions.
            return switch (this) {
                case ABS -> Math.abs(value);
                case ACOS -> Math.acos(value);
                case ASIN -> Math.asin(value);
                case ATAN -> Math.atan(value);
                case CBRT -> Math.cbrt(value);
                case CEIL -> Math.ceil(value);
                case COS -> Math.cos(value);
                case COSH -> HyperbolicFunctions.cosh(value);
                case EXPM1 -> ExponentialFunctions.expm1(value);
                case FLOOR -> Math.floor(value);
                case LOG -> ExponentialFunctions.log(value);
                case LOG10 -> ExponentialFunctions.log10(value);
                case LOG1P -> ExponentialFunctions.log1p(value);
                case SIGN -> Math.signum(value);
                case SIN -> Math.sin(value);
                case SINH -> HyperbolicFunctions.sinh(value);
                case SQRT -> Math.sqrt(value);
                case TAN -> Math.tan(value);
                case TANH -> HyperbolicFunctions.tanh(value);
            };
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return apply(numberArgument(context, args));
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            return arity == 1 ? apply(first) : null;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return arity == 1 && first instanceof JSNumber number ? apply(number.value()) : null;
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return JSNativeCallback.UnaryNumber.super.tryCall(context, receiver, arity, first, second);
        }
    }
}
