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

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.builtins.number.MathObject;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class NumberFunctionTest extends BaseTest {
    private static final double[] NUMBERS = {0, -0.0, 0.5, -0.5, 0.49999999999999994, -0.49999999999999994, 1, -1, 1.5,
            2.5, -1.5, -2.5, 3.7, -3.7, 9, 31, 32, 0x1p31 - 1, -0x1p31, 0x1p31, 0x1p32 + 5, 0x1p52 - 0.5, 0x1p52 + 1,
            -0x1p52 - 1, 0x1p53 - 1, 0x1p53, -0x1p53, 1e21, -1e300, Double.MIN_VALUE, -Double.MIN_VALUE,
            Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN};

    @Test
    public void testBuiltinFunctions() {
        // What a function computes from numbers is what a call of it returns.
        for (String name : new String[]{"Math.atan2", "Math.clz32", "Math.floor", "Math.hypot", "Math.imul", "Math.max",
                "Math.min", "Math.pow", "Math.round", "Math.trunc", "Number", "Number.isFinite", "Number.isInteger",
                "Number.isNaN", "Number.isSafeInteger", "isFinite", "isNaN"}) {
            JSNativeFunction function = (JSNativeFunction) context.eval(name);
            JSNativeCallback.Pure callback = function.getPureCallback(context);
            NumberFunction numberFunction = callback.numberFunction();
            int arity = numberFunction.form().arity;
            for (double first : NUMBERS) {
                for (double second : NUMBERS) {
                    JSNumber[] arguments = {JSNumber.of(first), JSNumber.of(second)};
                    JSValue expected = callback.call(context, JSUndefined.INSTANCE, arguments);
                    JSValue actual = numberFunction.box(numberFunction.compute(first, second));
                    assertThat(actual).as("%s(%s, %s)", name, first, second).hasToString(expected.toString());
                    assertThat(callback.evaluate(context, JSUndefined.INSTANCE, arity, arguments[0], arguments[1]))
                            .hasToString(expected.toString());
                    assertThat(callback.tryCall(context, JSUndefined.INSTANCE, arity, arguments[0], arguments[1]))
                            .hasToString(expected.toString());
                    if (expected instanceof JSNumber number) {
                        assertSame(((JSNumber) actual).value(), number.value(), name);
                    }
                }
            }
        }
    }

    @Test
    public void testIntegers() {
        int[] integers = {0, 1, -1, 2, 7, -8, 1000, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (JSNativeCallback.Pure callback : new JSNativeCallback.Pure[]{MathObject.MAX, MathObject.MIN,
                MathObject.Unary.CEIL, MathObject.Unary.FLOOR, MathObject.Unary.ROUND, MathObject.Unary.TRUNC}) {
            NumberFunction function = callback.numberFunction();
            for (int first : integers) {
                for (int second : integers) {
                    double result = function.integers().compute(first, second);
                    assertSame(result, function.compute(first, second), callback);
                    assertThat(result).isIn((double) first, (double) second);
                }
            }
        }
        assertThat(MathObject.POW.numberFunction().integers()).isNull();
        assertThat(MathObject.Unary.ABS.numberFunction().integers()).isNull();
    }

    @Test
    public void testInterruptCheck() {
        JSNumber one = JSNumber.of(1);
        context.getRuntime().requestInterrupt();
        try {
            assertThatThrownBy(() -> MathObject.MAX.tryCall(context, JSUndefined.INSTANCE, 2, one, one))
                    .isInstanceOf(JSTerminationException.class);
            // A call that needs a conversion by script checks later.
            assertThat(MathObject.MAX.tryCall(context, JSUndefined.INSTANCE, 2, new JSArray(context), one)).isNull();
        } finally {
            context.getRuntime().clearInterrupt();
        }
    }

    @Test
    public void testNumberOfArguments() {
        NumberFunction max = MathObject.MAX.numberFunction();
        assertThat(max.folds()).isTrue();
        assertThat(max.accepts(1)).isFalse();
        assertThat(max.accepts(5)).isTrue();
        // The operands of a direct call do not include the third argument.
        JSNumber one = JSNumber.of(1);
        JSNumber two = JSNumber.of(2);
        assertThat(MathObject.MAX.evaluate(context, JSUndefined.INSTANCE, 3, one, two)).isNull();
        assertNumberValue(MathObject.MAX.evaluate(context, JSUndefined.INSTANCE, 2, one, two), 2);
        assertNumberValue(MathObject.MAX.evaluate(context, JSUndefined.INSTANCE, 1, one, JSUndefined.INSTANCE), 1);
        assertThat(MathObject.POW.evaluate(context, JSUndefined.INSTANCE, 1, one, JSUndefined.INSTANCE))
                .hasToString("NaN");
        assertNumberValue(MathObject.POW.evaluate(context, JSUndefined.INSTANCE, 2, new JSString("3"), two), 9);
        assertThat(MathObject.POW.evaluate(context, JSUndefined.INSTANCE, 2, new JSArray(context), two)).isNull();
        assertThat(context.hasPendingException()).isFalse();
    }

    @Test
    public void testRound() {
        for (double number : NUMBERS) {
            // The nearest integer, and the one above in the middle between two.
            double below = Math.floor(number);
            double expected = number - below >= 0.5 ? below + 1 : below;
            double result = MathObject.Unary.ROUND.applyAsDouble(number);
            assertThat(result == expected || Double.isNaN(result) && Double.isNaN(expected)).as("%s", number).isTrue();
            if (result == 0) {
                assertSame(result, number < 0 ? -0.0 : number == 0 ? number : 0, number);
            }
        }
    }

    @Test
    public void testSharedCode() {
        // The interpreter computes the functions in another place than generated code.
        for (MathObject.Unary function : MathObject.Unary.values()) {
            for (double number : NUMBERS) {
                assertSame(function.applyAsDouble(number), function.numberFunction().compute(number, 0), function);
            }
        }
    }

    private static void assertSame(double actual, double expected, Object description) {
        assertThat(Double.compare(actual, expected)).as("%s: %s, %s", description, actual, expected).isZero();
    }
}
