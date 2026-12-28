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
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class NumericAccumulatorTest extends BaseJavetTest {
    @Test
    public void testActivationGuards() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            JSValue callback = foreign.eval("(() => { let s = 0; return v => { s = s + v; }; })()");
            assertThat(NumericAccumulator.prepare(context, callback, JSUndefined.INSTANCE)).isNull();
        }
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(3));
                JSContext limited = runtime.createContext()) {
            JSBytecodeFunction callback = (JSBytecodeFunction) limited.eval("""
                    (() => {
                      let sum = 0;
                      return v => { sum = sum + (v + (v + v)); };
                    })()
                    """);
            NumericAccumulator accumulator = NumericAccumulator.prepare(limited, callback, JSUndefined.INSTANCE);
            assertThat(accumulator).isNotNull();
            assertThat(accumulator.tryUpdate(JSNumber.of(1), 0)).isFalse();
            assertThat(callback.getVarRefs()[0].get()).isEqualTo(JSNumber.of(0));
        }
    }

    @Test
    public void testBinaryReductionsRespectOperandOrder() {
        assertStringWithJavet("""
                function run(values) {
                  let a = 1.5, b = 1.5, c = 7, d = 0;
                  values.forEach(v => { a = a - v; });
                  values.forEach(v => { b = v - b; });
                  values.forEach(v => { c = (c * v) | 0; });
                  values.forEach((v, i) => { d = d ^ i; });
                  return [a, b, c, d].join();
                }
                run(Array(256).fill(1).concat([3, -1.5, 0.125, 2147483648, 17]))
                """);
    }

    @Test
    public void testBindingAndInterruptBudget() {
        JSBytecodeFunction callback = (JSBytecodeFunction) context.eval("""
                (() => {
                  let total = 0;
                  return (v, i) => { total = (total + v * i) | 0; };
                })()
                """);
        NumericAccumulator accumulator = NumericAccumulator.prepare(context, callback, JSUndefined.INSTANCE);
        assertThat(accumulator).isNotNull();
        assertThat(NumericCallback.prepare(context, callback, JSUndefined.INSTANCE)).isNull();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            JSNumber input = JSNumber.of(3);
            virtualMachine.interruptCounter = 100;
            callback.call(context, JSUndefined.INSTANCE, input, JSNumber.of(2), context.createJSArray());
            int cost = 100 - virtualMachine.interruptCounter;
            VarRef varRef = callback.getVarRefs()[0];
            assertThat(varRef.get()).isEqualTo(JSNumber.of(6));
            virtualMachine.interruptCounter = cost + 1;
            assertThat(accumulator.tryUpdate(input, 3)).isTrue();
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertThat(varRef.get()).isEqualTo(JSNumber.of(15));
            virtualMachine.interruptCounter = cost;
            assertThat(accumulator.tryUpdate(input, 1)).isFalse();
            assertThat(virtualMachine.interruptCounter).isEqualTo(cost);
            assertThat(varRef.get()).isEqualTo(JSNumber.of(15));

            virtualMachine.interruptCounter = 100;
            VarRef replacement = new VarRef(VirtualMachine.UNINITIALIZED_MARKER);
            callback.getVarRefs()[0] = replacement;
            assertThat(accumulator.tryUpdate(input, 1)).isFalse();
            assertThat(replacement.get()).isSameAs(VirtualMachine.UNINITIALIZED_MARKER);
            replacement.set(JSNumber.of(1));
            assertThat(accumulator.tryUpdate(JSUndefined.INSTANCE, 1)).isFalse();
            assertThat(virtualMachine.interruptCounter).isEqualTo(100);
            assertThat(accumulator.tryUpdate(input, 1)).isTrue();
            assertThat(replacement.get()).isEqualTo(JSNumber.of(4));
            assertThat(varRef.get()).isEqualTo(JSNumber.of(15));
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testClosuresAndReentry() {
        assertStringWithJavet("""
                (() => {
                  function make(sum) {
                    return [(v, i) => { sum = (sum + v - i) | 0; }, () => sum];
                  }
                  const [add, first] = make(12), [other, second] = make(-3);
                  const values = Array(512).fill(2), log = [];
                  Object.defineProperty(values, 300, {get() {
                    delete values[300];
                    log.push(first());
                    new Int32Array(300).fill(4).forEach(add);
                    values.forEach(other);
                    log.push(first(), second());
                    return 8;
                  }, configurable: true});
                  log.push(values.forEach(add), first(), second());
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testGetterAndCoercionFallback() {
        assertStringWithJavet("""
                (() => {
                  let sum = 0;
                  const values = Array(512).fill(1), log = [];
                  const add = v => { sum = (sum + v) | 0; };
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, 302, {get() { log.push('inherited', sum); return 5; }});
                  Object.setPrototypeOf(values, proto);
                  Object.defineProperty(values, 300, {get() {
                    log.push(sum);
                    sum = {valueOf() { log.push('coerce'); return 7; }};
                    delete values[301];
                    delete values[302];
                    values.push(80);
                    return 2;
                  }});
                  values[303] = {valueOf() { log.push(sum); sum = 99; return 3; }};
                  values[304] = '4';
                  values[306] = 1n;
                  try { values.forEach(add); } catch (e) { log.push(e.name, sum); }
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testNumericBoundaries() {
        assertStringWithJavet("""
                (() => {
                  const input = new Float64Array(512), log = [];
                  for (const value of [2 ** 31, 2 ** 32 + 3.75, -2147483649, NaN, Infinity, -Infinity, -0]) {
                    let sum = 1;
                    input[511] = value;
                    input.forEach(v => { sum = (sum + v) | 0; });
                    log.push(sum);
                  }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testRecheckAfterGetter() {
        JSBytecodeFunction callback = (JSBytecodeFunction) context
                .eval("(() => { let s = 0; return v => { s = s + v; }; })()");
        context.getGlobalObject().set("add", callback);
        context.getGlobalObject().set("change",
                new JSNativeFunction(context, "change", 0, (context, receiver, args) -> {
                    callback.setClassConstructor(true);
                    return JSNumber.of(2);
                }));
        assertEvalString("""
                const values = Array(512).fill(1);
                Object.defineProperty(values, 300, {get: change});
                let result = '';
                try { values.forEach(add); } catch (e) { result = e.name; }
                result
                """, "TypeError");
        assertThat(callback.getVarRefs()[0].get()).isEqualTo(JSNumber.of(300));
    }

    @Test
    public void testUnsupportedBodies() {
        assertStringWithJavet("""
                (() => {
                  const input = Array(512).fill(2);
                  let sum = 0, other = 1, count = 0;
                  input.forEach(v => { sum = sum + v + other; });
                  input.forEach((v, i, a) => { sum = sum + a[i]; });
                  input.forEach(function (v) { count++; sum = sum + this.scale * v; }, {scale: 3});
                  input.forEach((v, i, a, scale = ++count) => { sum = sum + v; });
                  try { input.forEach(v => { late = v; }); } catch (e) { return [sum, count, e.name].join(); }
                  let late;
                })()
                """);
    }
}
