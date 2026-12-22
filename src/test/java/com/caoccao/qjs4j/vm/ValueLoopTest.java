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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ValueLoopTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    @Test
    public void testBlockBindings() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 511;
                    const j = k * 2 + 1;
                    s = (s + j - k) | 0;
                  }
                  return s;
                }
                [run(3), run(256), run(8193)].join()
                """, """
                function run(n) {
                  let first = 1, second = 1, last;
                  for (let i = 0; i < n; i++) {
                    const next = (first + second) % 1000003;
                    first = second;
                    second = next;
                    last = i;
                  }
                  return [first, second, last].join();
                }
                [run(0), run(1), run(5000)].join()
                """, """
                function run(n) {
                  let a = 1, b = 2, swaps = 0;
                  for (let i = 0; i < n; i++) {
                    const t = a;
                    a = b;
                    b = t;
                    swaps = swaps + 1;
                  }
                  return [a, b, swaps].join();
                }
                [run(4096), run(4097)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = n; i > 0; i--) {
                    { const x = i % 7; s += x; }
                    { const x = -i / 4; s -= x; }
                  }
                  return s;
                }
                [run(1), run(5001)].join()
                """, """
                function run(n) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      s = s + 1;
                      const x = i > 1500 ? y : 1;
                      const y = x;
                      s = s + y;
                    }
                  } catch (e) { return [e.name, s].join(); }
                  return s;
                }
                [run(1000), run(3000)].join()
                """);
    }

    @Test
    public void testCallbackExceptionRunsOnce() {
        // The RangeError belongs to the first bad iteration. A dropped attempt must not leave a second one behind.
        assertStringWithJavet("""
                function run(n, step) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      const count = 1500 - i * step;
                      s += 'ab'.repeat(count).length;
                    }
                  } catch (e) { return [e instanceof RangeError, s].join(); }
                  return s;
                }
                [run(1501, 1), run(1502, 1), run(4000, 1)].join()
                """, """
                function run(n) {
                  let s = 0, i = 0;
                  try {
                    for (i = 0; i < n; i++) s += (i / 8).toFixed(i >> 4).length;
                  } catch (e) { return [e instanceof RangeError, i, s].join(); }
                  return s;
                }
                [run(1600), run(1700)].join()
                """);
    }

    @Test
    public void testCarriedValues() {
        assertStringWithJavet("""
                function run(n, text) {
                  let previous = 'none', current = 'start', s = 0;
                  for (let i = 0; i < n; i++) {
                    previous = current;
                    current = text.slice(i & 7, 9);
                    s += previous.length;
                  }
                  return [previous, current, s].join();
                }
                [run(1, 'abcdefghij'), run(4099, 'abcdefghij')].join()
                """, """
                function run(n) {
                  let current = 1, previous = 0, steps = 0, oldest = -1;
                  for (let i = 0; i < n; i++) {
                    const next = (current + previous) % 1009;
                    oldest = previous;
                    previous = current;
                    current = next;
                    steps++;
                  }
                  return [current, previous, oldest, steps].join();
                }
                [run(2), run(3000)].join()
                """, """
                function run(n, text) {
                  let last, code = 0;
                  for (let i = 0; i < n; i++) {
                    last = text.at(-1 - (i & 3));
                    code = last.codePointAt(0);
                  }
                  return [last, code].join();
                }
                [run(2, 'wxyz'), run(4098, 'wxyz')].join()
                """, """
                function run(n, text) {
                  let position = 0;
                  for (let i = 0; i < n; i++) position = text.indexOf('b', position) + 1;
                  return position;
                }
                [run(3, 'abcabcabc'), run(4100, 'abcabcabc')].join()
                """);
    }

    @Test
    public void testComputedAndIndexedReads() {
        assertStringWithJavet("""
                function run(n, keys, o) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + o[keys[i & 3]]) | 0;
                  return s;
                }
                const key = Symbol('d');
                const own = {a: 1, b: 2, c: 3, [key]: 4};
                const inherited = Object.create({b: 20, c: 30, [key]: 40}, {a: {value: 10}});
                let gets = 0;
                const getter = {a: 1, get b() { return ++gets; }, c: 3, [key]: 4};
                const keys = ['a', 'b', 'c', key];
                [run(4096, keys, own), run(4096, keys, inherited), run(4096, keys, getter), gets,
                  run(4096, ['a', 'x', 'c', key], own), run(4096, [0, 1, 2, '3'], [5, 6, 7, 8])].join()
                """, """
                function run(n, text, bytes, big) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const c = text[i & 15];
                    const b = bytes[i & 7];
                    s += c.length + b + big[i & 1];
                  }
                  return s;
                }
                const bytes = new Uint8Array([1, 2, 3, 4, 250, 6, 7, 8]);
                String(run(4096, 'abcdefghijklmnop', bytes, new Float64Array([0.5, -2])))
                """, """
                function run(n, items) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const item = items[i & 3];
                    s += item.name.length + item.tags.length;
                  }
                  return s;
                }
                const items = [{name: 'a', tags: []}, {tags: [1, 2], name: 'bcd'}, {name: 'ef', tags: ['x']}, null];
                items[3] = {name: '', tags: {length: 5}};
                String(run(4097, items))
                """);
    }

    @Test
    public void testConversionsStayInTheInterpreter() {
        assertStringWithJavet("""
                function run(n, x) {
                  let left, right, both;
                  for (let i = 0; i < n; i++) {
                    const k = i & 7;
                    left = 'a' + k;
                    right = k + 'b';
                    both = undefined + k;
                  }
                  return [left, right, both].join();
                }
                run(4096)
                """, """
                function run(n) {
                  let x = 1, y = 0, s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = x;
                    s = s + k;
                    y = true - k;
                    x = null;
                  }
                  return [x, y, s].join();
                }
                run(4096)
                """, """
                function run(n) {
                  let x = 1, s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 1;
                    s = x * k;
                    x = '20';
                  }
                  return [typeof x, x, s].join();
                }
                run(4096)
                """, """
                function run(n, x) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = x + 1;
                    s = s + k;
                  }
                  return [typeof s, String(s).length].join();
                }
                [run(1024, 1), run(1024, '1'), run(1024, null), run(1024, undefined), run(1024, true)].join()
                """, """
                function run(n, x) {
                  let s = x, hits = 0;
                  for (let i = 0; i < n; i++) {
                    const next = s * 3n + 1n;
                    s = next % 1000003n;
                    hits++;
                  }
                  return [s, hits].join();
                }
                run(1024, 5n)
                """);
    }

    @Test
    public void testDecodedPlans() {
        // Without this a body that the decoder rejects would still pass every other test here.
        String[] covered = {"""
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 511; s = (s + k) | 0; }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 7; s += 'abcdefghijkl'.slice(k, k + 3).charCodeAt(1); }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += parseInt('12', 10) + i.toString(16).trim().length;
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const r = Math.sqrt(i); const f = Math.floor(r); s += r - f; }
                  return s;
                })
                """, """
                (function (n) {
                  let current = 1, previous = 0, steps = 0;
                  for (let i = 0; i < n; i++) {
                    const next = (current + previous) % 1009;
                    previous = current;
                    current = next;
                    steps++;
                  }
                  return current + previous + steps;
                })
                """};
        for (String source : covered) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000));
            ValueLoop plan = plan(loop);
            assertThat(plan).as(source).isNotNull();
            JSNumber limit = JSNumber.of(20000);
            assertThat(plan.execute(frame(context.getVirtualMachine(), loop, limit), 0)).as(source).isEqualTo(INTERVAL);
        }
        // The interpreter keeps an effect, a branch, a conversion of a literal and locals that trade values.
        String[] rejected = {"""
                (function (n) {
                  const a = [];
                  for (let i = 0; i < n; i++) { const k = i & 7; a[k] = k; }
                  return a.length;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 7; if (k === 3) s++; }
                  return s;
                })
                """, """
                (function (n) {
                  const f = [];
                  for (let i = 0; i < n; i++) { const k = i & 7; f[0] = () => k; }
                  return f[0]();
                })
                """, """
                (function (n) {
                  let s;
                  for (let i = 0; i < n; i++) { const k = i & 7; s = 'a' + k; }
                  return s;
                })
                """, """
                (function (n) {
                  let a = 1, b = 2, s = 0;
                  for (let i = 0; i < n; i++) { const t = a; a = b; b = t; s = s + a; }
                  return s;
                })
                """};
        for (String source : rejected) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000));
            assertThat(plan(loop)).as(source).isNull();
        }
    }

    @Test
    public void testFailedIterationContinuesOnTheStack() {
        // One receiver in four has a method of its own. The plan stops there, and the call loop runs it exactly once.
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((items, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += items[i & 3].slice(1).length;
                  return s;
                })
                """);
        JSArray items = (JSArray) context.eval("['ab', 'abc', 'abcd', 'a']");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, items, JSNumber.of(20000)), 30000);
        ValueLoop plan = plan(loop);
        JSObject own = (JSObject) context.eval("({calls: 0, slice(x) { this.calls += x; return 'xyz'; }})");
        items.set(2, own);
        StackFrame frame = frame(context.getVirtualMachine(), loop, items, JSNumber.of(20000));
        assertThat(plan.execute(frame, 0)).isEqualTo(2);
        assertNumberValue(frame.locals[2], 3);
        assertNumberValue(frame.locals[3], 2);
        assertNumberValue(own.get("calls"), 0);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, items, JSNumber.of(20000)), 30000);
        assertNumberValue(own.get("calls"), 5000);
    }

    @Test
    public void testGuardsRepeatNoEffect() {
        assertStringWithJavet("""
                function run(n, items) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const item = items[i & 3];
                    s += item.slice(1).length;
                  }
                  return s;
                }
                let calls = 0;
                const own = {slice(x) { calls += x; return 'abc'; }};
                const strings = ['ab', 'abc', 'abcd', 'a'];
                const log = [run(4096, strings)];
                strings[2] = own;
                log.push(run(4096, strings), calls);
                strings[2] = [1, 2, 3];
                log.push(run(4096, strings));
                log.join()
                """, """
                function run(n, text, end) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 3;
                    s += text.slice(k, end).length;
                  }
                  return s;
                }
                let conversions = 0;
                const end = {valueOf() { return ++conversions & 7; }};
                const log = [run(2048, 'abcdefgh', 5), run(2048, 'abcdefgh', end), conversions];
                log.push(run(2048, 'abcdefgh', '6'), run(2048, 'abcdefgh'), run(2048, 'abcdefgh', null));
                const text = {toString() { conversions++; return 'abcdefgh'; }, slice: String.prototype.slice};
                log.push(run(2048, text, 7), conversions);
                log.join()
                """, """
                function run(n, text) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const c = text.charCodeAt(i & 3);
                    s = s + c;
                  }
                  return s;
                }
                const log = [run(2048, 'abcd')];
                const original = String.prototype.charCodeAt;
                let calls = 0;
                try {
                  String.prototype.charCodeAt = function (i) { calls++; return original.call(this, i) + 1; };
                  log.push(run(2048, 'abcd'), calls);
                } finally { String.prototype.charCodeAt = original; }
                log.push(run(2048, 'abcd'), run(2048, 'ab'), calls);
                log.join()
                """, """
                function run(n, read) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const x = read('0x1f', 16);
                    s = s + x;
                  }
                  return s;
                }
                let calls = 0;
                [run(4096, parseInt), run(4096, (a, b) => { calls++; return a.length + b; }), calls,
                  run(4096, parseInt), run(5, String)].join()
                """);
    }

    @Test
    public void testHostCallbacksRunOncePerCall() {
        // Only a callback that declares itself pure may run ahead. This one counts its calls.
        int[] calls = new int[2];
        JSNativeCallback.UnaryNumber meter = new JSNativeCallback.UnaryNumber() {
            @Override
            public double applyAsDouble(double value) {
                calls[0]++;
                return value;
            }

            @Override
            public JSValue call(JSContext cx, JSValue receiver, JSValue... args) {
                return JSNumber.of(applyAsDouble(((JSNumber) args[0]).value()));
            }
        };
        JSFunction run = (JSFunction) context.eval("""
                ((read, o, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const x = read(i & 1);
                    const y = o.v;
                    s += x + y;
                  }
                  return s;
                })
                """);
        assertNumberValue(run.call(context, JSUndefined.INSTANCE, new JSNativeFunction(context, "meter", 1, meter),
                context.eval("({get v() { return 1; }})"), JSNumber.of(20000)), 30000);
        assertThat(calls[0]).isEqualTo(20000);

        // A callback that throws in an ordinary call leaves its exception for the caller, not for a second attempt.
        JSNativeCallback.Primitive limited = new JSNativeCallback.Primitive((cx, receiver, args) -> {
            calls[1]++;
            return cx.throwRangeError("limit");
        }, JSString.class);
        ((JSObject) context.eval("String.prototype")).set("limited",
                new JSNativeFunction(context, "limited", 1, limited));
        try {
            assertThat(context.eval("""
                    let caught = '';
                    try { 'a'.limited(1); } catch (e) { caught = e.name + ': ' + e.message; }
                    caught
                    """).toString()).isEqualTo("RangeError: limit");
            assertThat(calls[1]).isEqualTo(1);
            assertThat(limited.evaluate(context, new JSString("a"), 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                    .isNull();
            assertThat(context.hasPendingException()).isFalse();
        } finally {
            context.eval("delete String.prototype.limited");
        }
    }

    @Test
    public void testInterruptBudgetAndTermination() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((text, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 3;
                    s += text.slice(k, k + 2).charCodeAt(1) + text.length;
                  }
                  return s;
                })
                """);
        JSString text = new JSString("abcdef");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, text, JSNumber.of(20000)), 2110000);
        ValueLoop plan = plan(loop);
        // Two calls and one read of an uncached name enter a handler.
        assertThat(plan.handlerCost).isEqualTo(3);
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            StackFrame frame = frame(vm, loop, text, JSNumber.of(300));
            vm.interruptCounter = 3 * INTERVAL;
            assertThat(plan.execute(frame, 0)).isZero();
            vm.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            assertThat(vm.interruptCounter).isOne();
            assertNumberValue(frame.locals[2], INTERVAL * 105.5);
            assertNumberValue(frame.locals[3], INTERVAL);
            // The loop ends inside the interval, then has nothing left to run.
            vm.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(300 - INTERVAL);
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(vm.interruptCounter).isEqualTo(10000 - 3 * (300 - INTERVAL));

            // A stop in the first call charges that call alone and commits nothing.
            frame.locals[3] = JSNumber.of(0);
            JSValue sum = frame.locals[2];
            vm.interruptCounter = 10000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(vm.interruptCounter).isEqualTo(9999);
            assertThat(frame.locals[2]).isSameAs(sum);
            assertNumberValue(frame.locals[3], 0);

            // A failed guard leaves the frame and the budget as they were.
            frame.locals[0] = context.eval("({slice() { throw new Error('called'); }, length: 1})");
            vm.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(vm.interruptCounter).isEqualTo(10000);
            assertThat(frame.locals[2]).isSameAs(sum);
            assertThat(context.hasPendingException()).isFalse();
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testInterruptBudgetOfPollingCallbacks() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((text, o, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const t = text.trim();
                    s += t.length + o.v;
                  }
                  return s;
                })
                """);
        JSString text = new JSString("   ab   ");
        JSValue data = context.eval("({v: 1})");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, text, data, JSNumber.of(20000)), 60000);
        ValueLoop plan = plan(loop);
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            StackFrame frame = frame(vm, loop, text, data, JSNumber.of(20000));
            vm.interruptCounter = 30000;
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            // Two handlers, and one poll for each of the six spaces.
            assertThat(vm.interruptCounter).isEqualTo(30000 - 8 * INTERVAL);
            // The read after trim fails its guard. Ordinary dispatch repeats the iteration and charges all of it.
            frame.locals[1] = context.eval("({get v() { return 1; }})");
            vm.interruptCounter = 30000;
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(vm.interruptCounter).isEqualTo(30000);
        } finally {
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testRealmAndCaptures() {
        assertStringWithJavet("""
                function make(text) {
                  let end = 3;
                  return {
                    run(n) {
                      let s = 0;
                      for (let i = 0; i < n; i++) {
                        const part = text.slice(i & 1, end);
                        s += part.length;
                      }
                      return s;
                    },
                    set(value) { end = value; }
                  };
                }
                const a = make('abcdef'), b = make('xy');
                const log = [a.run(2048), b.run(2048)];
                a.set(5);
                b.set(-1);
                log.push(a.run(2048), b.run(2048));
                a.set('4');
                log.push(a.run(2048));
                log.join()
                """, """
                function run(n) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      const x = later;
                      s += x;
                    }
                  } catch (e) { return [e.name, s].join(); }
                  return s;
                }
                const log = [run(4096)];
                let later = 2;
                log.push(run(4096));
                later = 'z';
                log.push(run(700).length);
                log.join()
                """);
        try (JSContext foreign = context.getRuntime().createContext()) {
            // A method of another realm keeps its own native frame and realm.
            JSFunction run = (JSFunction) context.eval("""
                    ((text, n) => {
                      let s = 0;
                      for (let i = 0; i < n; i++) { const c = text.read(i & 1); s += c; }
                      return s;
                    })
                    """);
            JSObject holder = context.createJSObject();
            JSNativeCallback.Read read = new JSNativeCallback.Read((cx, receiver, args) -> {
                assertThat(cx).isSameAs(foreign);
                return args[0];
            }, JSObject.class, (receiver, key) -> {
                throw new AssertionError("The realm guard must fail");
            }, false);
            holder.set("read", new JSNativeFunction(foreign, "read", 1, read));
            assertNumberValue(run.call(context, JSUndefined.INSTANCE, holder, JSNumber.of(4096)), 2048);
        }
    }

    private static StackFrame frame(VirtualMachine vm, JSBytecodeFunction loop, JSValue... args) {
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(vm, null, 0, 0, false);
        for (int i = args.length; i < frame.locals.length; i++) {
            frame.locals[i] = JSNumber.of(0);
        }
        return frame;
    }

    /** The plan of the only counted loop in a function that has run, or null when none covers it. */
    private static ValueLoop plan(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                CallLoop loop = function.getTemplate().caches
                        .getCallLoop(pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1), pc);
                return loop == null ? null : loop.values;
            }
        }
        throw new AssertionError("No loop");
    }
}
