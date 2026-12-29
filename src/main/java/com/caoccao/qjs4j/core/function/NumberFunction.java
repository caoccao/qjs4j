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

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSValue;

import java.util.function.DoubleBinaryOperator;
import java.util.function.DoublePredicate;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntBinaryOperator;
import java.util.function.IntUnaryOperator;

/**
 * What a built-in function such as {@code Math.max} computes, as Java code that takes and returns unboxed numbers. It
 * depends on its operands alone and has no effect, so a caller can run it ahead, repeat it or drop its result. Only a
 * {@linkplain Form#SOURCE source} gives another number each time.
 * <p>
 * The code is an object with one of the functional interfaces of the JDK. A caller that knows the function calls the
 * method of that interface on a constant. HotSpot then knows the code, inlines it, and has an instruction of the
 * processor for a method such as {@link Math#sqrt}. V8's optimizing compilers replace calls of the same functions by
 * their own operations on unboxed numbers.
 *
 * @param form
 *            the types of the operands and the result
 * @param operation
 *            the code, an object with the interface of the form
 * @param integers
 *            the same function for operands that all are 32-bit integers, if its result always is one of them then, or
 *            null. There is no negative zero among them.
 * @param folds
 *            whether the function takes more than two operands, too: the third one with the result of the first two,
 *            and so on
 */
public record NumberFunction(Form form, Object operation, NumberFunction integers, boolean folds) {
    /** The conversion to a number, which leaves a number as it is. */
    public static final NumberFunction CONVERSION = rounding(DoubleUnaryOperator.identity());

    /** Whether a call with this many arguments is a call of the function. It ignores the ones that it does not need. */
    public boolean accepts(int count) {
        return count >= form.arity;
    }

    public JSValue box(double result) {
        return form == Form.TEST ? JSBoolean.valueOf(result != 0) : JSNumber.of(result);
    }

    /**
     * Compute the function without knowing it.
     *
     * @param second
     *            the second operand, without a meaning if the function has only one
     * @return the result, which is one for true and zero for false
     */
    public double compute(double first, double second) {
        return switch (form) {
            case BINARY -> ((DoubleBinaryOperator) operation).applyAsDouble(first, second);
            case INTEGER_BINARY -> ((IntBinaryOperator) operation).applyAsInt(JSTypeConversions.toInt32(first),
                    JSTypeConversions.toInt32(second));
            case INTEGER_UNARY -> ((IntUnaryOperator) operation).applyAsInt(JSTypeConversions.toInt32(first));
            case SOURCE -> ((DoubleSupplier) operation).getAsDouble();
            case TEST -> ((DoublePredicate) operation).test(first) ? 1 : 0;
            case UNARY -> ((DoubleUnaryOperator) operation).applyAsDouble(first);
        };
    }

    public static NumberFunction binary(DoubleBinaryOperator operation) {
        return new NumberFunction(Form.BINARY, operation, null, false);
    }

    /** A function that takes any number of operands from two on. */
    public static NumberFunction folding(DoubleBinaryOperator operation, IntBinaryOperator integers) {
        return new NumberFunction(Form.BINARY, operation, integers == null ? null : integer(integers), true);
    }

    /** A function that converts its operand to a 32-bit integer. */
    public static NumberFunction integer(IntUnaryOperator operation) {
        return new NumberFunction(Form.INTEGER_UNARY, operation, null, false);
    }

    /** A function that converts its operands to 32-bit integers. */
    public static NumberFunction integer(IntBinaryOperator operation) {
        return new NumberFunction(Form.INTEGER_BINARY, operation, null, false);
    }

    /** Whether scripts call the function for values that need not be numbers, to test or to convert them. */
    public boolean isForAnyValue() {
        return form == Form.TEST || this == CONVERSION;
    }

    /** A function that gives an integer back as it is. */
    public static NumberFunction rounding(DoubleUnaryOperator operation) {
        return new NumberFunction(Form.UNARY, operation, integer(IntUnaryOperator.identity()), false);
    }

    /** A function without operands, such as a clock or a {@linkplain RandomNumbers generator of random numbers}. */
    public static NumberFunction source(DoubleSupplier operation) {
        return new NumberFunction(Form.SOURCE, operation, null, false);
    }

    /** A function whose result is a boolean. */
    public static NumberFunction test(DoublePredicate operation) {
        return new NumberFunction(Form.TEST, operation, null, false);
    }

    public static NumberFunction unary(DoubleUnaryOperator operation) {
        return new NumberFunction(Form.UNARY, operation, null, false);
    }

    /** The types of the operands and the result, by the functional interface that has them. */
    public enum Form {
        BINARY(DoubleBinaryOperator.class, "applyAsDouble", double.class, double.class, 2),
        INTEGER_BINARY(IntBinaryOperator.class, "applyAsInt", int.class, int.class, 2),
        INTEGER_UNARY(IntUnaryOperator.class, "applyAsInt", int.class, int.class, 1),
        SOURCE(DoubleSupplier.class, "getAsDouble", double.class, double.class, 0),
        TEST(DoublePredicate.class, "test", boolean.class, double.class, 1),
        UNARY(DoubleUnaryOperator.class, "applyAsDouble", double.class, double.class, 1);

        public final int arity;
        public final String method;
        /** The type of each operand. */
        public final Class<?> operand;
        public final Class<?> result;
        public final Class<?> type;

        Form(Class<?> type, String method, Class<?> result, Class<?> operand, int arity) {
            this.type = type;
            this.method = method;
            this.result = result;
            this.operand = operand;
            this.arity = arity;
        }
    }
}
