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
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class IndexedPredicateTest extends BaseJavetTest {
    @Test
    public void testBatchGuardsAndIntrinsicInterrupt() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((items, ctor, n) => {
                  let hits = 0;
                  for (let i = 0; i < n; i++) if (items[i & 3] instanceof ctor) ++hits;
                  return hits;
                })
                """);
        JSArray items = (JSArray) context.eval("[{}, 1, Object.create({}), null]");
        JSValue[] args = {items, context.eval("Object"), JSNumber.of(160000)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 80000);
        NumericLoop plan = plan(loop);
        assertThat(plan).isInstanceOf(NumericLoop.ComparisonStore.class);
        assertThat(plan.handlerCost).isEqualTo(2);
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            frame.locals[3] = JSNumber.of(0);
            frame.locals[4] = JSNumber.of(0);
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertNumberValue(frame.locals[3], interval / 2);
            assertNumberValue(frame.locals[4], interval);

            virtualMachine.interruptCounter = 10000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(9998);

            items.set(2, context.eval("new Proxy({}, {getPrototypeOf() { throw Error('trap'); }})"));
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertNumberValue(frame.locals[3], interval / 2);
            assertNumberValue(frame.locals[4], interval);
            assertThat(context.hasPendingException()).isFalse();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testComparisonAndEquality() {
        assertStringWithJavet("""
                (() => {
                  function count(a, x, n) {
                    let s = 0;
                    for (let i = 0; i < n; i++) if (a[i & 7] === x) s++;
                    return s;
                  }
                  function sum(a, n) {
                    let s = 0;
                    for (let i = 0; i < n; i++) if (!(a[(i * 3) & 7] >= 1.5)) s = (s + i) | 0;
                    return s;
                  }
                  const a = [NaN, -0, 0, {}, Symbol(), 'x', 1n, undefined];
                  const log = [count(a, 0, 160000), ...a.map(x => count(a, x, 4097))];
                  const b = [0, -0, 1, 2, NaN, 1.5, Infinity, -Infinity];
                  log.push(sum(b, 160000));
                  let calls = 0;
                  b[7] = { valueOf() { calls++; b[1] = 100; return 2; } };
                  log.push(sum(b, 4097), calls);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testCounterAndMaskAcrossBatches() {
        disableGeneratedCode();
        assertStringWithJavet("""
                (() => {
                  function sum(a, start, end, mask) {
                    let s = 0;
                    for (let i = start; i >= end; --i) if (a[mask & i] >= 2) s = (s + i) | 0;
                    return s;
                  }
                  function count(a, start, end, delta) {
                    let s = 0;
                    for (let i = start; i >= end; --i) if (a[i] === 1) s += delta;
                    return s;
                  }
                  const a = [0, 1, 2, 3, 4, 5, 6, 7];
                  const log = [sum(a, 160000, 0, 7), sum(a, 1024, -0.5, 3.75),
                    sum(a, 513.5, -12, 6), sum(a, 1073741826, 1073741300, 4294967303)];
                  const b = Array(160000).fill(1);
                  log.push(count(b, b.length - 1, 0, 0.25), count(b, 513, 0.5, -2));
                  let calls = 0;
                  Object.defineProperty(b, '-1', { get() { ++calls; return 1; } });
                  log.push(count(b, 1024, -1, 3), calls);
                  delete b[777];
                  log.push(count(b, 1024, 0, 1));
                  return log.join();
                })()
                """);
    }

    @Test
    public void testGuardsRebindAndResumeWithoutRepeatingEffects() {
        assertStringWithJavet("""
                (() => {
                  function make(items, ctor) {
                    return n => {
                      let s = 0;
                      for (let i = 0; i < n; ++i) if (!(items[i & 1023] instanceof ctor)) s += i;
                      return s;
                    };
                  }
                  function A() {}
                  function B() {}
                  const items = Array(1024).fill(new A());
                  const a = make(items, A), b = make(items, B);
                  const log = [a(160000), b(4097)];
                  B.prototype = A.prototype;
                  A.prototype = {};
                  log.push(a(4097), b(4097));
                  let traps = 0, gets = 0;
                  items[739] = new Proxy({}, {getPrototypeOf() { ++traps; return A.prototype; }});
                  log.push(a(4097), traps);
                  Object.defineProperty(items, 773, {get() { ++gets; return new A(); }});
                  log.push(a(4097), traps, gets);
                  let calls = 0;
                  Object.defineProperty(A, Symbol.hasInstance, { value() { return (++calls & 1) === 0; } });
                  const custom = make(Array(1024).fill(new A()), A);
                  log.push(custom(4097), calls, traps, gets);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testInvariantOperandAndHandlerCosts() {
        JSBytecodeFunction equality = (JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) if (a[i & 1] !== 0) s++;
                  return s;
                })
                """);
        JSBytecodeFunction comparison = (JSBytecodeFunction) context.eval("""
                ((a, x, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) if (a[i & 1] < x) s--;
                  return s;
                })
                """);
        JSArray items = (JSArray) context.eval("[0, 2]");
        JSNumber number = JSNumber.of(160000);
        assertNumberValue(equality.call(context, JSUndefined.INSTANCE, items, number), 80000);
        assertNumberValue(comparison.call(context, JSUndefined.INSTANCE, items, JSNumber.of(1), number), -80000);
        for (JSBytecodeFunction loop : new JSBytecodeFunction[]{equality, comparison}) {
            NumericLoop plan = plan(loop);
            assertThat(plan).isInstanceOf(NumericLoop.ComparisonStore.class);
            assertThat(plan.handlerCost).isOne();
        }
        // Neither the counter nor the accumulator is invariant.
        assertThat(plan((JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) if (a[i & 1] === i) s++;
                  return s;
                })
                """))).isNull();
        assertThat(plan((JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) if (a[i & 1] > s) s++;
                  return s;
                })
                """))).isNull();
    }

    @Test
    public void testLoopCarriedOperandsStayLive() {
        disableGeneratedCode();
        assertStringWithJavet("""
                (() => {
                  function changingMask(a, n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) if (a[i & s] !== 0) s++;
                    return s;
                  }
                  function changingOperand(a, n) {
                    let s = 1;
                    for (let i = 0; i < n; ++i) if (a[i & 1023] === 1) s += s;
                    return s;
                  }
                  const a = Array(1024).fill(0);
                  changingMask(a, 160000);
                  changingOperand(a, 160000);
                  a[0] = a[173] = a[174] = 1;
                  return [changingMask(a, 1023), changingOperand(a, 4097)].join();
                })()
                """);
    }

    @Test
    public void testPrototypeChangesDuringFallback() {
        assertStringWithJavet("""
                (() => {
                  function C() {}
                  function sum(a, ctor, start, end) {
                    let s = 0;
                    for (let i = start; i > end; --i) if (a[i & 1023] instanceof ctor) s += i;
                    return s;
                  }
                  const items = Array(1024).fill(new C());
                  const log = [sum(items, C, 160000, 0)];
                  let traps = 0;
                  items[512] = new Proxy({}, {
                    getPrototypeOf() {
                      ++traps;
                      const previous = C.prototype;
                      C.prototype = {};
                      items[512] = new C();
                      return previous;
                    }
                  });
                  log.push(sum(items, C, 12000, 0), traps);
                  C.prototype = 42;
                  items.fill(null);
                  log.push(sum(items, C, 4097, 0));
                  items[511] = {};
                  try { sum(items, C, 4097, 0); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    private static NumericLoop plan(JSBytecodeFunction loop) {
        Bytecode code = loop.getBytecode();
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.GOTO) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                FunctionCaches caches = loop.getTemplate().getCaches();
                caches.sampleLoop(header, pc);
                return caches.sampleLoop(header, pc);
            }
            pc += opcode.getSize();
        }
        throw new AssertionError("Missing loop back edge");
    }
}
