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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class NumericCallbackTest extends BaseJavetTest {
    @Test
    public void testComparatorRequiresFullSampleWindow() {
        JSValue subtract = context.eval("(a, b) => a - b");
        JSNumber x = JSNumber.of(1), y = JSNumber.of(2);
        NumericCallback.Difference small = NumericCallback.prepareComparator(context, subtract, 100);
        for (int i = 0; i <= NumericCallback.WARMUP_COUNT; i++) {
            small.tryCompare(x, y);
        }
        assertThat(NumericCallback.warmupCount(subtract)).isEqualTo(NumericCallback.WARMUP_COUNT);
        NumericCallback.Difference large = NumericCallback.prepareComparator(context, subtract, 512);
        for (int i = 0; i < NumericCallback.WARMUP_COUNT; i++) {
            assertThat(large.tryCompare(x, y)).isNull();
        }
        assertThat(NumericCallback.warmupCount(subtract)).isEqualTo(NumericCallback.WARMUP_COUNT);
        assertThat(large.tryCompare(x, y)).isNegative();
        assertThat(NumericCallback.prepareComparator(context, subtract, 512).tryCompare(x, y)).isNegative();
    }

    @Test
    public void testComparatorWarmupAndFallback() {
        assertStringWithJavet("""
                (() => {
                  const compare = (a, b) => a - b;
                  const values = Array.from({length: 512}, (_, i) => (i * 13) % 512);
                  values.sort(compare);
                  const log = [];
                  const object = {valueOf() { log.push('coerce'); return 3; }};
                  const sorted = [5, object, -1, 0].sort(compare);
                  log.push(sorted[0], sorted[1], sorted[2] === object, sorted[3]);
                  try { [1, 2n, 3, 4].sort(compare); } catch (e) { log.push(e.name); }
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testDifferenceComparatorGuards() {
        JSBytecodeFunction subtract = (JSBytecodeFunction) context.eval("(a, b) => a - b");
        assertThat(NumericCallback.prepareComparator(context, subtract, 3)).isNull();
        NumericCallback.Difference comparator = NumericCallback.prepareComparator(context, subtract, 32);
        assertThat(comparator).isNotNull();
        JSNumber x = JSNumber.of(1), y = JSNumber.of(2);
        for (int i = 0; i < 32; i++) {
            assertThat(comparator.tryCompare(x, y)).isNull();
        }
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 100;
            assertThat(subtract.call(context, JSUndefined.INSTANCE, x, y)).isEqualTo(JSNumber.of(-1));
            int charge = 100 - virtualMachine.interruptCounter;
            virtualMachine.interruptCounter = charge + 1;
            assertThat(comparator.tryCompare(x, y)).isNegative();
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            virtualMachine.interruptCounter = charge;
            assertThat(comparator.tryCompare(x, y)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(charge);
            virtualMachine.interruptCounter = 100;
            assertThat(comparator.tryCompare(y, x)).isPositive();
            assertThat(comparator.tryCompare(JSNumber.of(-0.0), JSNumber.of(0))).isZero();
            assertThat(comparator.tryCompare(y, JSNumber.of(Double.NaN))).isZero();
            assertThat(comparator.tryCompare(new JSString("1"), y)).isNull();
            assertThat(comparator.tryCompare(x, context.createJSObject())).isNull();
            subtract.setClassConstructor(true);
            assertThat(comparator.tryCompare(x, y)).isNull();
        } finally {
            virtualMachine.interruptCounter = saved;
        }
        for (String code : new String[]{"(a, b) => b", "(a, b) => a - 1", "(a, b) => a + b", "(a, b) => a - b < 0",
                "(a, b) => (a - b) | 0", "(a, b = 0) => a - b"}) {
            assertThat(NumericCallback.prepareComparator(context, context.eval(code), 32)).as(code).isNull();
        }
        // A host can supply a larger arity than the number of locals encoded in the bytecode.
        Bytecode oneLocal = ((JSBytecodeFunction) context.eval("a => a - 1")).getBytecode();
        JSBytecodeFunction padded = new JSBytecodeFunction(context, oneLocal, "cmp", 2, JSValue.NO_ARGS, null, false,
                false, false, false, false, null);
        assertThat(NumericCallback.prepareComparator(context, padded, 32)).isNull();
    }
}
