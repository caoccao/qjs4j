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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class CallLoopTest extends BaseJavetTest {
    /** Exercise the plan directly so a fallback to ordinary dispatch cannot hide a guard that always fails. */
    private JSValue executeInterval(JSBytecodeFunction loop, JSValue... operands) {
        JSValue[] args = Arrays.copyOf(operands, operands.length + 1);
        // Warm the shared template past its initial profiling interval on all supported JDKs.
        args[operands.length] = JSNumber.of(150000);
        loop.call(context, JSUndefined.INSTANCE, args);
        Bytecode code = loop.getBytecode();
        int jump = findJump(code);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().caches.sampleLoop(header, jump);
        assertThat(plan).isNotNull();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            frame.locals[args.length] = JSNumber.of(0);
            frame.locals[args.length + 1] = JSNumber.of(0);
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
            return frame.locals[args.length];
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testArbitraryCallsAndResults() {
        assertStringWithJavet("""
                function run(n, api, fn) {
                  let x, y, z, s = 0;
                  for (let i = 0; i < n; i++) {
                    x = api.slice(i & 3, 5);
                    y = fn(x);
                    z = Object.is(y, 'de');
                    if (z) ++s;
                  }
                  return [x, y, z, s].join();
                }
                run(4099, 'abcdef', String)
                """, """
                function run(n, C, obj) {
                  let v;
                  for (let i = 0; i < n; i++) v = new C(obj.f(i), obj.g(i), 3, 4);
                  return v.result;
                }
                let index = 0;
                class Pair {
                  constructor(a, b, c, d) { this.result = [a, b, c, d].join(); }
                }
                const obj = {f(i) { return index++ + i; }, g() { return index++; }};
                [run(3073, Pair, obj), index].join()
                """, """
                function run(n, items, f, end) {
                  let result;
                  for (let i = n; i > end; i--) result = f(items[i & 1], i, false, null, 'x');
                  return result.join();
                }
                let hits = 0;
                const f = new Proxy((...x) => x, {
                  apply(t, receiver, args) { ++hits; return Reflect.apply(t, receiver, args); }
                });
                [run(4097, ['a', 'b'], f, 0), hits].join()
                """);
    }

    @Test
    public void testCallbackStateAndInterrupts() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((api, n) => {
                  let result;
                  for (let i = 0; i < n; i++) result = api.mix(i, 2, 'x', true);
                  return result;
                })
                """);
        JSObject api = context.createJSObject();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        List<JSValue[]> seen = new ArrayList<>();
        api.set("mix", new JSNativeFunction(context, "mix", 4, (context, receiver, args) -> {
            assertThat(receiver).isSameAs(api);
            assertThat(virtualMachine.nativeCallFrame).isSameAs(virtualMachine.getCurrentFrame());
            assertThat(loop.getBytecode().readOpcode(virtualMachine.nativeCallFrame.pc))
                    .isEqualTo(OpcodeCodes.CALL_METHOD);
            if (seen.size() == 700) {
                // A re-entrant call can replace the stack while the outer caller still has live operands.
                virtualMachine.valueStack
                        .reserve(virtualMachine.valueStack.stack.length - virtualMachine.valueStack.stackTop + 1);
            }
            seen.add(args);
            return args[2];
        }));
        int saved = virtualMachine.interruptCounter;
        try {
            int iterations = 1537;
            int charge = 1 + loop.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            virtualMachine.interruptCounter = 10000;
            JSValue result = loop.call(context, JSUndefined.INSTANCE, api, JSNumber.of(iterations));
            assertThat(result.toString()).isEqualTo("x");
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000 - charge - iterations - 1536);
            assertThat(seen).hasSize(iterations);
            assertThat(seen.get(701)).isNotSameAs(seen.get(702));
            assertNumberValue(seen.get(701)[0], 701);
            assertThat(seen.get(701)[3]).isSameAs(JSBoolean.TRUE);
            Bytecode code = loop.getBytecode();
            int jump = findJump(code);
            int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
            assertThat(loop.getTemplate().caches.getCallLoop(header, jump)).isNotNull();
            api.set("mix", new JSNativeFunction(context, "replacement", 4, (context, receiver, args) -> {
                if (((JSNumber) args[0]).value() == 700) {
                    context.getRuntime().requestInterrupt();
                }
                seen.add(args);
                return receiver;
            }));
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, api, JSNumber.of(iterations)))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(seen).hasSize(iterations + 701);
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testClosureResults() {
        assertStringWithJavet("""
                function make(start) {
                  let total = start;
                  return function (n) {
                    for (let i = 0; i < n; ++i) total = (total + i) | 0;
                    return total;
                  };
                }
                const a = make(7), b = make(9), c = make('1');
                [a(150003), b(8192), a(513), c(1024)].join()
                """, """
                function make(start) {
                  let total = start;
                  return function (n) {
                    for (let i = 0; i < n; ++i) total = total + i;
                    return total;
                  };
                }
                const add = make(3), append = make('start');
                [add(150003), append(2048).length, add(513)].join()
                """, """
                function run(n) {
                  let value = 0;
                  const seen = [];
                  function read(i) {
                    if (i % 257 === 0) seen.push(value);
                    if (i === 1400) throw 'stop';
                    return i;
                  }
                  function write(limit) {
                    for (let i = 0; i < limit; ++i) value = read(i);
                  }
                  try { write(n); } catch (e) { seen.push(e, value); }
                  return seen.join();
                }
                run(4096)
                """);
    }

    @Test
    public void testEffectfulCallsAndExits() {
        assertStringWithJavet("""
                function run(n) {
                  let calls = 0, gets = 0, total = 0, reads = 0;
                  const api = {
                    value(i) {
                      ++calls;
                      if (i === 601) Object.defineProperty(this, 'read', {get() {
                        ++gets;
                        return function (j) {
                          ++reads;
                          if (j === 899) throw 'stop';
                          return j;
                        };
                      }});
                      return i;
                    },
                    read(i) { return i; }
                  };
                  try {
                    for (let i = 0; i < n; ++i) total += api.read(api.value(i));
                  } catch (e) { return [e, calls, gets, reads, total].join(); }
                }
                run(2048)
                """, """
                function run(n) {
                  let count = 0, sum = 0;
                  const api = {read(i) {
                    ++count;
                    if (i === 631) { sum = 0; n = 1123; }
                    if (i === 730) return {valueOf() { ++count; return 3; }};
                    return 1;
                  }};
                  for (let i = 0; i < n; i++) sum = sum + (api.read(i) * 2);
                  return [count, sum, n].join();
                }
                run(4096)
                """, """
                function run(n, api) {
                  let result = 0;
                  for (let i = 0; i < n; i++) if (i >> 10) result = api.call(i);
                  return result;
                }
                const api = {hits: 0, call(i) { return ++this.hits + i; }};
                [run(2049, api), api.hits].join()
                """);
    }

    @Test
    public void testExplicitCallbackConvention() {
        JSNativeFunction callback = new JSNativeFunction(context, "read", 1, new JSNativeCallback.UnaryNumber() {
            @Override
            public double applyAsDouble(double value) {
                throw new AssertionError("A full call frame is required");
            }

            @Override
            public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
                assertThat(context.getVirtualMachine().nativeCallFrame).isNotNull();
                return args[0];
            }

            @Override
            public CallingConvention convention() {
                return CallingConvention.CALLBACK;
            }
        });
        assertThat(callback.getDirectCallback(context)).isNull();
        JSObject api = context.createJSObject();
        api.set("read", callback);
        JSFunction run = (JSFunction) context.eval("""
                ((api, n) => {
                  let s = 0;
                  for (let i = 0; i < n; ++i) s += api.read(i);
                  return s;
                })
                """);
        assertNumberValue(run.call(context, JSUndefined.INSTANCE, api, JSNumber.of(4096)), 8386560);
    }

    @Test
    public void testFailedTailCallStopsNativeIteration() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setProperTailCalls(true));
                JSContext context = runtime.createContext()) {
            assertThat(context.eval("""
                    let n = 0, error;
                    try {
                      [1, 2].forEach(function () {
                        'use strict';
                        n++;
                        return Map();
                      });
                    } catch (e) { error = e.name; }
                    [n, error].join()
                    """).toString()).isEqualTo("1,TypeError");
            assertThat(context.getVirtualMachine().valueStack.getStackTop()).isZero();
        }
    }

    @Test
    public void testLiveMethodSelection() {
        disableGeneratedCode();
        JSBytecodeFunction indexed = (JSBytecodeFunction) context.eval("""
                ((table, keys, n) => {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) if (table.has(keys[i & 3])) ++hits;
                  return hits;
                })
                """);
        JSValue keys = context.eval("[0, NaN, 'a', null]");
        JSValue set = context.eval("new Set([0, 'a'])");
        JSValue map = context.eval("new Map([[NaN, 1]])");
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        assertNumberValue(executeInterval(indexed, set, keys), interval / 2);
        assertNumberValue(executeInterval(indexed, map, keys), interval / 4);

        JSBytecodeFunction unary = (JSBytecodeFunction) context.eval("""
                ((api, n) => {
                  let s = 0;
                  for (let i = 0; i < n; ++i) s += api.read(i & 1);
                  return s;
                })
                """);
        JSObject api = (JSObject) context.eval("({read: Math.abs})");
        assertNumberValue(executeInterval(unary, api), interval / 2);
        api.set("read", new JSNativeFunction(context, "triple", 1, new JSNativeCallback.UnaryNumber() {
            @Override
            public double applyAsDouble(double value) {
                return value * 3;
            }

            @Override
            public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
                return JSNumber.of(applyAsDouble(((JSNumber) args[0]).value()));
            }
        }));
        assertNumberValue(executeInterval(unary, api), interval * 3 / 2);
        api.set("read", context.eval("x => x * 2 + 1"));
        assertNumberValue(executeInterval(unary, api), interval * 2);
        api.set("read", context.eval("function f(x) { return x + 3; } f"));
        assertNumberValue(executeInterval(unary, api), interval * 7 / 2);
        assertThat(context.getVirtualMachine().lastConstructorThisArg).isSameAs(api);
        assertNumberValue(executeInterval(unary, context.eval("""
                Object.assign(new Map([[0, 3], [1, 5]]), {read: Map.prototype.get})
                """)), interval * 4);
        JSBytecodeFunction binary = (JSBytecodeFunction) context.eval("""
                ((api, n) => {
                  let s = 0;
                  for (let i = 0; i < n; ++i) s = api.update(s, i);
                  return s;
                })
                """);
        assertNumberValue(executeInterval(binary, context.eval("({update(a, b) { return a + b; }})")),
                interval * (interval - 1) / 2);
        JSBytecodeFunction nullary = (JSBytecodeFunction) context.eval("""
                ((api, n) => {
                  let x = 0;
                  for (let i = 0; i < n; ++i) x = api.read();
                  return x;
                })
                """);
        JSValue time = executeInterval(nullary, context.eval("({read: Date.now})"));
        assertThat(((JSNumber) time).value()).isPositive();
    }

    @Test
    public void testMethodEffectsAcrossReceivers() {
        assertStringWithJavet("""
                function run(n, table) {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) {
                    table.save(i & 31, i);
                    if (table.contains(i & 63)) ++hits;
                  }
                  return [hits, table.size, table.get(0)].join();
                }
                const map = new Map();
                map.save = Map.prototype.set;
                map.contains = Map.prototype.has;
                run(8193, map)
                """, """
                function run(n, table) {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) table.include(i & 31);
                  for (let i = 0; i < n; ++i) if (!table.contains(i & 63)) ++hits;
                  return [hits, table.size].join();
                }
                const set = new Set();
                set.include = Set.prototype.add;
                set.contains = Set.prototype.has;
                run(8193, set)
                """, """
                function run(n, table, keys) {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) if (table.has(keys[i & 3])) ++hits;
                  return hits;
                }
                const keys = [0, NaN, 'a', null];
                [run(8193, new Set([0, 'a']), keys), run(8193, new Map([[NaN, 1]]), keys)].join()
                """);
    }

    @Test
    public void testMutableReceiversAndIndependentStorage() {
        JSObject prototype = (JSObject) context.eval("Number.prototype");
        JSNativeCallback.Read plus = new JSNativeCallback.Read(
                (context, receiver, args) -> JSNumber.of(((JSNumber) receiver).value() + 1), JSNumber.class,
                (receiver, key) -> JSNumber.of(((JSNumber) receiver).value() + 1), false);
        prototype.set("plus", new JSNativeFunction(context, "plus", 1, plus));
        try {
            assertNumberValue(context.eval("""
                    (function (n) {
                      let s = 0;
                      for (let i = 0; i < n; ++i) s += i.plus(1);
                      return s;
                    })(4096)
                    """), 4096 * 4097 / 2);
            assertNumberValue(context.eval("""
                    (function (n) {
                      let s = 0;
                      for (let i = 0; i < n; ++i) s = s.plus(1);
                      return s;
                    })(4096)
                    """), 4096);
        } finally {
            prototype.delete("plus");
        }
        JSObject table = (JSObject) context.eval("new Map()");
        JSNativeCallback.Read other = new JSNativeCallback.Read((context, receiver, args) -> JSNumber.of(7),
                JSMap.class, (receiver, key) -> JSNumber.of(7), false);
        table.set("other", new JSNativeFunction(context, "other", 1, other));
        JSFunction run = (JSFunction) context.eval("""
                ((m, n) => {
                  let s = 0;
                  for (let i = 0; i < n; ++i) {
                    m.set(1, i);
                    s += m.other(1);
                  }
                  return s + m.get(1);
                })
                """);
        assertNumberValue(run.call(context, JSUndefined.INSTANCE, table, JSNumber.of(4096)), 7 * 4096 + 4095);
    }

    @Test
    public void testNumberCallsAndRetry() {
        disableGeneratedCode();
        assertIntegerWithJavet("""
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Math.floor(Math.random() + Date.now() * 0);
                  return s;
                }
                run(32768)
                """, """
                function run(n, x) {
                  for (let i = 0; i < n; i++) x = Math.abs(x);
                  return x;
                }
                run(32768, -3)
                """);
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                globalThis.api = {f: Math.abs};
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += api.f(i);
                  return s;
                })
                """);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(32768)), 536854528);
        JSObject api = (JSObject) context.eval("api");
        JSValue intrinsic = api.get("f");
        api.set("f", context.eval("i => 1"));
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(8192)), 8192);
        // The retry delay counts polls, including polls reached through general calls.
        api.set("f", intrinsic);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(4096)), 8386560);
        Bytecode code = loop.getBytecode();
        int jump = findJump(code);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        assertThat(loop.getTemplate().caches.sampleLoop(header, jump)).isInstanceOf(NumericLoop.NumberCalls.class);
    }

    @Test
    public void testOrdinaryCallResults() {
        assertStringWithJavet("""
                function run() {
                  const f = Number.isInteger;
                  const api = {mix: Math.max};
                  let result = 'kept';
                  const values = [];
                  result = f(3);
                  values.push(result);
                  result = api.mix(3, 5, 6, 8, 1);
                  values.push(result);
                  try { result = api.mix(2, Symbol(), 0); } catch (e) { values.push(e.name, result); }
                  try { result = f(1) && JSON.parse('['); } catch (e) { values.push(e.name, result); }
                  try { result = BigInt(1.5); } catch (e) { values.push(e.name, result); }
                  const convert = new Proxy(BigInt, {});
                  try { result = convert(2.5); } catch (e) { values.push(e.name, result); }
                  const proxy = new Proxy(f, {apply(t, receiver, args) { return args[0] + 1; }});
                  result = proxy(4);
                  values.push(result);
                  return values.join();
                }
                run()
                """, """
                function run() {
                  let count = 0;
                  const api = {mix: Math.max};
                  const n = {valueOf() { count++; api.mix = Math.min; return 42; }};
                  let result = api.mix(3, n, 8);
                  let next = api.mix(3, n, 8);
                  api.mix(3, n, 8);
                  return [result, next, count].join();
                }
                run()
                """);
    }

    private static int findJump(Bytecode code) {
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.GOTO) {
                return pc;
            }
            pc += opcode.getSize();
        }
        throw new AssertionError();
    }
}
