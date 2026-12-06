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

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class JavaOverloadResolverTest extends BaseTest {
    private List<Method> methods(String name) {
        List<Method> methods = new ArrayList<>();
        for (Method method : Overloads.class.getMethods()) {
            if (method.getName().equals(name)) {
                methods.add(method);
            }
        }
        return methods;
    }

    @Test
    public void testArrayOverloadsReadJavaScriptGettersOnce() {
        JSValue array = context.eval("""
                globalThis.reads = 0;
                const values = ['value'];
                Object.defineProperty(values, 0, { get() { reads++; return 'value'; } });
                values;
                """);
        JavaOverloadResolver.Invocation invocation = JavaOverloadResolver.resolve(methods("array"),
                new JSValue[]{array}, JSValue::toJavaObject);
        assertThat(invocation.executable().getParameterTypes()).containsExactly(String[].class);
        assertThat((String[]) invocation.arguments()[0]).containsExactly("value");
        assertEvalNumber("reads", 1);
    }

    @Test
    public void testCharacterBooleanAndEnumConversion() {
        assertThat(JavaOverloadResolver.convert(new JSString("x"), char.class, JSValue::toJavaObject)).isEqualTo('x');
        assertThat(JavaOverloadResolver.convert(JSBoolean.TRUE, boolean.class, JSValue::toJavaObject)).isEqualTo(true);
        assertThat(JavaOverloadResolver.convert(new JSString("RUNNABLE"), Thread.State.class, JSValue::toJavaObject))
                .isEqualTo(Thread.State.RUNNABLE);
        assertThatThrownBy(() -> JavaOverloadResolver.convert(new JSString("xy"), char.class, JSValue::toJavaObject))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void testCrossingOverloadsStayAmbiguousInBothOrders() {
        List<Method> candidates = methods("cross");
        JSValue[] arguments = {new JSNumber(1), new JSNumber(2)};
        assertThatThrownBy(() -> JavaOverloadResolver.resolve(candidates, arguments, JSValue::toJavaObject))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Ambiguous Java overload");
        Collections.reverse(candidates);
        assertThatThrownBy(() -> JavaOverloadResolver.resolve(candidates, arguments, JSValue::toJavaObject))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Ambiguous Java overload");
    }

    @Test
    public void testExplicitJSValueParametersDoNotConvertObjects() {
        JSValue object = context.eval("""
                ({ get value() { throw new Error('must not be read'); } });
                """);
        JavaOverloadResolver.Invocation invocation = JavaOverloadResolver.resolve(methods("script"),
                new JSValue[]{object}, JSValue::toJavaObject);
        assertThat(invocation.arguments()[0]).isSameAs(object);
        assertThat(context.hasPendingException()).isFalse();
    }

    @Test
    public void testFloatingPointSpecialValuesAndNegativeZero() {
        for (double value : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.0}) {
            JavaOverloadResolver.Invocation invocation = JavaOverloadResolver.resolve(methods("number"),
                    new JSValue[]{new JSNumber(value)}, JSValue::toJavaObject);
            assertThat(invocation.executable().getParameterTypes()).containsExactly(double.class);
            assertThat(Double.doubleToRawLongBits((Double) invocation.arguments()[0]))
                    .isEqualTo(Double.doubleToRawLongBits(value));
        }
    }

    @Test
    public void testHostBoxedTypesAndMultidimensionalArrays() {
        JSJavaObject integer = new JSJavaObject(context, context.getJavaInterop(), Integer.valueOf(7));
        JavaOverloadResolver.Invocation invocation = JavaOverloadResolver.resolve(methods("boxed"),
                new JSValue[]{integer}, JSValue::toJavaObject);
        assertThat(invocation.executable().getParameterTypes()).containsExactly(Integer.class);
        int[][] values = (int[][]) JavaOverloadResolver.convert(context.eval("""
                [[1, 2], [3]];
                """), int[][].class, JSValue::toJavaObject);
        assertThat(values[0]).containsExactly(1, 2);
        assertThat(values[1]).containsExactly(3);
    }

    @Test
    public void testLongAndBigIntegerBoundsAreExact() {
        assertThat(JavaOverloadResolver.convert(new JSBigInt(Long.MAX_VALUE), long.class, JSValue::toJavaObject))
                .isEqualTo(Long.MAX_VALUE);
        assertThat(JavaOverloadResolver.convert(new JSBigInt(Long.MIN_VALUE), long.class, JSValue::toJavaObject))
                .isEqualTo(Long.MIN_VALUE);
        assertThat(JavaOverloadResolver.convert(new JSNumber(-0x1p63), long.class, JSValue::toJavaObject))
                .isEqualTo(Long.MIN_VALUE);
        assertThatThrownBy(() -> JavaOverloadResolver.convert(new JSNumber(0x1p63), long.class, JSValue::toJavaObject))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JavaOverloadResolver.convert(new JSBigInt(BigInteger.ONE.shiftLeft(63)), long.class,
                JSValue::toJavaObject)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JavaOverloadResolver.convert(new JSNumber(1.5), int.class, JSValue::toJavaObject))
                .isInstanceOf(IllegalArgumentException.class);
    }

    public static class Overloads {
        public static void array(Object[] values) {
        }

        public static void array(String[] values) {
        }

        public static void boxed(int value) {
        }

        public static void boxed(Integer value) {
        }

        public static void boxed(Object value) {
        }

        public static void cross(double left, int right) {
        }

        public static void cross(int left, double right) {
        }

        public static void number(double value) {
        }

        public static void number(int value) {
        }

        public static void number(long value) {
        }

        public static void script(JSValue value) {
        }
    }
}
