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

package com.caoccao.qjs4j.vm.codegen;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Class files that the JVM verifies, loads and runs. */
public class JvmCodeTest {
    private static final JvmClass.Member ABS = JvmClass.Member.staticMethod(Math.class, "abs", double.class,
            double.class);

    private final JvmCode code;
    private final JvmClass type;

    public JvmCodeTest() {
        type = new JvmClass("com/caoccao/qjs4j/vm/codegen/Assembled", Object.class);
        code = new JvmCode(type);
    }

    /** Load the class with one static method, which returns what the code leaves on the operand stack. */
    private MethodHandle define(MethodType signature) throws Exception {
        code.op(signature.returnType() == int.class ? JvmCode.IRETURN : 0xAF);
        type.addMethod(JvmClass.ACC_STATIC, "run", signature.toMethodDescriptorString(), code);
        MethodHandles.Lookup lookup = MethodHandles.lookup().defineHiddenClass(type.toByteArray(), true);
        return lookup.findStatic(lookup.lookupClass(), "run", signature);
    }

    @Test
    public void testConstants() throws Throwable {
        double sum = 0;
        code.push(0.0);
        for (double value : new double[]{0, -0.0, 1, -1, 1e300, 4.9e-324, 0.1}) {
            code.push(value).op(JvmCode.DADD);
            sum += value;
        }
        for (int value : new int[]{-2, -1, 0, 5, 6, 127, 128, -128, -129, 32767, 32768, -32768, -32769,
                Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            code.push(value).op(JvmCode.I2D).op(JvmCode.DADD);
            sum += value;
        }
        for (long value : new long[]{0, 1, -1, 1L << 40, Long.MIN_VALUE}) {
            code.push(value).op(JvmCode.L2D).op(JvmCode.DADD);
            sum += value;
        }
        code.push(-0.0).invoke(ABS).op(JvmCode.DADD);
        assertThat((double) define(MethodType.methodType(double.class)).invokeExact()).isEqualTo(sum);
    }

    /** Frames that are close together, far apart, at the same place and at the start of a handler. */
    @Test
    public void testFrames() throws Throwable {
        int parameter = code.addLocal(double.class);
        int result = code.addLocal(int.class);
        int wide = code.addLocal(long.class);
        code.push(0).store(int.class, result).push(5L).store(long.class, wide);
        JvmCode.Label start = new JvmCode.Label();
        JvmCode.Label same = new JvmCode.Label();
        JvmCode.Label far = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        code.bind(start);
        code.bind(same);
        code.load(double.class, parameter).push(1.0).op(JvmCode.DCMPG).jump(JvmCode.IFLT, far);
        for (int i = 0; i < 100; i++) {
            code.increment(result, 1);
        }
        code.jump(JvmCode.GOTO, end);
        code.bind(far);
        code.load(double.class, parameter).push(0.0).op(JvmCode.DCMPG).jump(JvmCode.IFGE, end);
        code.load(double.class, parameter).push(1.0).op(JvmCode.DADD).store(double.class, parameter);
        code.increment(result, 1).jump(JvmCode.GOTO, start);
        code.bind(end);
        code.load(int.class, result).load(long.class, wide).op(JvmCode.L2I).op(JvmCode.IADD).op(JvmCode.IRETURN);
        code.bindHandler(start, end);
        code.instanceOf(RuntimeException.class);
        MethodHandle run = define(MethodType.methodType(int.class, double.class));
        assertThat((int) run.invokeExact(3.0)).isEqualTo(105);
        assertThat((int) run.invokeExact(0.5)).isEqualTo(5);
        assertThat((int) run.invokeExact(-7.5)).isEqualTo(13);
    }

    /** A slot above 255 and a constant index above 255 need instructions of another form. */
    @Test
    public void testLargeIndices() throws Throwable {
        int parameter = code.addLocal(int.class);
        int last = 0;
        double sum = 0;
        for (int i = 0; i < 300; i++) {
            last = code.addLocal(double.class);
            code.push(i + 0.5).store(double.class, last);
            sum += i + 0.5;
        }
        int total = code.addLocal(double.class);
        int counter = code.addLocal(int.class);
        assertThat(total).isGreaterThan(511);
        code.push(0.0).store(double.class, total).load(int.class, parameter).store(int.class, counter);
        for (int slot = 1; slot <= last; slot += 2) {
            code.load(double.class, total).load(double.class, slot).op(JvmCode.DADD).store(double.class, total);
        }
        JvmCode.Label start = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        code.bind(start);
        code.load(int.class, counter).push(100_000).jump(JvmCode.IF_ICMPGE, end);
        code.increment(counter, 1).increment(counter, -3).increment(counter, 1000);
        code.jump(JvmCode.GOTO, start);
        code.bind(end);
        code.load(int.class, counter).op(JvmCode.I2D).load(double.class, total).op(JvmCode.DADD);
        MethodHandle run = define(MethodType.methodType(double.class, int.class));
        assertThat((double) run.invokeExact(7)).isEqualTo(7 + 998 * 101 + sum);
        assertThat((double) run.invokeExact(200_000)).isEqualTo(200_000 + sum);
    }

    @Test
    public void testNegativeZero() throws Throwable {
        code.push(-0.0);
        double zero = (double) define(MethodType.methodType(double.class)).invokeExact();
        assertThat(Double.doubleToRawLongBits(zero)).isEqualTo(Long.MIN_VALUE);
    }
}
