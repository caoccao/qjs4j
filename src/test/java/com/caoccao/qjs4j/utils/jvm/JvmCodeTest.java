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

package com.caoccao.qjs4j.utils.jvm;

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
        type = new JvmClass("com/caoccao/qjs4j/utils/jvm/Assembled", Object.class);
        code = new JvmCode(type);
    }

    /** Load the class with one static method, which returns what the code leaves on the operand stack. */
    private MethodHandle define(MethodType signature) throws Exception {
        code.emit(signature.returnType() == int.class ? JvmCode.IRETURN : 0xAF);
        type.addMethod(JvmClass.ACC_STATIC, "run", signature.toMethodDescriptorString(), code);
        MethodHandles.Lookup lookup = MethodHandles.lookup().defineHiddenClass(type.toByteArray(), true);
        return lookup.findStatic(lookup.lookupClass(), "run", signature);
    }

    @Test
    public void testConstants() throws Throwable {
        double sum = 0;
        code.push(0.0);
        for (double value : new double[]{0, -0.0, 1, -1, 1e300, 4.9e-324, 0.1}) {
            code.push(value).emit(JvmCode.DADD);
            sum += value;
        }
        for (int value : new int[]{-2, -1, 0, 5, 6, 127, 128, -128, -129, 32767, 32768, -32768, -32769,
                Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            code.push(value).emit(JvmCode.I2D).emit(JvmCode.DADD);
            sum += value;
        }
        for (long value : new long[]{0, 1, -1, 1L << 40, Long.MIN_VALUE}) {
            code.push(value).emit(JvmCode.L2D).emit(JvmCode.DADD);
            sum += value;
        }
        code.push(-0.0).invoke(ABS).emit(JvmCode.DADD);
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
        code.load(double.class, parameter).push(1.0).emit(JvmCode.DCMPG).jump(JvmCode.IFLT, far);
        for (int i = 0; i < 100; i++) {
            code.increment(result, 1);
        }
        code.jump(JvmCode.GOTO, end);
        code.bind(far);
        code.load(double.class, parameter).push(0.0).emit(JvmCode.DCMPG).jump(JvmCode.IFGE, end);
        code.load(double.class, parameter).push(1.0).emit(JvmCode.DADD).store(double.class, parameter);
        code.increment(result, 1).jump(JvmCode.GOTO, start);
        code.bind(end);
        code.load(int.class, result).load(long.class, wide).emit(JvmCode.L2I).emit(JvmCode.IADD).emit(JvmCode.IRETURN);
        JvmCode.Label handler = new JvmCode.Label();
        code.guard(start, end, handler, Throwable.class);
        code.bindHandler(handler);
        code.instanceOf(RuntimeException.class);
        MethodHandle run = define(MethodType.methodType(int.class, double.class));
        assertThat((int) run.invokeExact(3.0)).isEqualTo(105);
        assertThat((int) run.invokeExact(0.5)).isEqualTo(5);
        assertThat((int) run.invokeExact(-7.5)).isEqualTo(13);
    }

    /** Regions that overlap. The first one that covers an instruction and has the class of the exception counts. */
    @Test
    public void testHandlers() throws Throwable {
        int text = code.addLocal(String.class);
        int result = code.addLocal(int.class);
        JvmClass.Member parse = JvmClass.Member.staticMethod(Integer.class, "parseInt", int.class, String.class);
        JvmClass.Member length = JvmClass.Member.method(String.class, "length", int.class);
        JvmCode.Label number = new JvmCode.Label();
        JvmCode.Label any = new JvmCode.Label();
        code.push(0).store(int.class, result);
        JvmCode.Label outer = code.here();
        code.load(String.class, text).invoke(length).store(int.class, result);
        JvmCode.Label inner = code.here();
        code.load(String.class, text).invoke(parse).store(int.class, result);
        JvmCode.Label end = code.here();
        code.guard(inner, end, number, NumberFormatException.class);
        code.load(int.class, result).emit(JvmCode.IRETURN);
        code.bindHandler(number);
        code.emit(JvmCode.POP).increment(result, 100).load(int.class, result).emit(JvmCode.IRETURN);
        code.guard(outer, end, any, Throwable.class);
        code.bindHandler(any);
        code.instanceOf(NullPointerException.class);
        MethodHandle run = define(MethodType.methodType(int.class, String.class));
        assertThat((int) run.invokeExact("42")).isEqualTo(42);
        assertThat((int) run.invokeExact("text")).isEqualTo(104);
        assertThat((int) run.invokeExact((String) null)).isEqualTo(1);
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
            code.load(double.class, total).load(double.class, slot).emit(JvmCode.DADD).store(double.class, total);
        }
        JvmCode.Label start = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        code.bind(start);
        code.load(int.class, counter).push(100_000).jump(JvmCode.IF_ICMPGE, end);
        code.increment(counter, 1).increment(counter, -3).increment(counter, 1000);
        // The slot is far away for these, and the amount is large for the others.
        code.increment(parameter, 100).increment(parameter, -5000).increment(parameter, 40_000);
        code.jump(JvmCode.GOTO, start);
        code.bind(end);
        code.load(int.class, counter).emit(JvmCode.I2D).load(double.class, total).emit(JvmCode.DADD);
        code.load(int.class, parameter).emit(JvmCode.I2D).emit(JvmCode.DADD);
        MethodHandle run = define(MethodType.methodType(double.class, int.class));
        assertThat((double) run.invokeExact(7)).isEqualTo(7 + 998 * 101 + sum + 7 + 35_100 * 101);
        assertThat((double) run.invokeExact(200_000)).isEqualTo(200_000 + sum + 200_000);
    }

    @Test
    public void testNegativeZero() throws Throwable {
        code.push(-0.0);
        double zero = (double) define(MethodType.methodType(double.class)).invokeExact();
        assertThat(Double.doubleToRawLongBits(zero)).isEqualTo(Long.MIN_VALUE);
    }

    /** Tables that start at each distance from a multiple of four, with targets in front of them and behind them. */
    @Test
    public void testTableSwitch() throws Throwable {
        int parameter = code.addLocal(int.class);
        int result = code.addLocal(int.class);
        code.push(0).store(int.class, result);
        JvmCode.Label end = new JvmCode.Label();
        for (int i = 0; i < 4; i++) {
            JvmCode.Label again = new JvmCode.Label();
            JvmCode.Label[] targets = {new JvmCode.Label(), again, new JvmCode.Label()};
            JvmCode.Label other = new JvmCode.Label();
            code.emit(JvmCode.NOP);
            code.bind(again);
            code.increment(result, 1).increment(parameter, -1);
            code.load(int.class, parameter).tableSwitch(targets, other);
            code.bind(targets[0]);
            code.increment(result, 100).jump(JvmCode.GOTO, end);
            code.bind(targets[2]);
            code.increment(result, 10).jump(JvmCode.GOTO, again);
            assertThat(other.isUsed()).isTrue();
            code.bind(other);
        }
        code.bind(end);
        code.load(int.class, result);
        MethodHandle run = define(MethodType.methodType(int.class, int.class));
        assertThat((int) run.invokeExact(1)).isEqualTo(101);
        assertThat((int) run.invokeExact(2)).isEqualTo(102);
        assertThat((int) run.invokeExact(3)).isEqualTo(113);
        assertThat((int) run.invokeExact(4)).isEqualTo(114);
        assertThat((int) run.invokeExact(5)).isEqualTo(115);
        assertThat((int) run.invokeExact(-7)).isEqualTo(4);
        assertThat((int) run.invokeExact(1000)).isEqualTo(4);
    }
}
