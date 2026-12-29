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

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Hot loops that build strings, whose concatenations and conversions run on a register plan. */
public class StringLoopTest extends BaseJavetTest {
    private ValueLoop plan(String source) {
        return plan(source, new JSArray(context));
    }

    private ValueLoop plan(String source, JSValue argument) {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("(" + source + ")");
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000), argument);
        return LoopPlans.find(loop);
    }

    @Test
    public void testBuiltinFunctions() {
        // Generated code calls the function that it has met by itself, and checks that it is still the same one.
        assertStringWithJavet(
                """
                        const log = [], digits = [0, 1, 2, 5, 20, 21, 100, undefined, null, '3', true, NaN, -0.5];
                        let s = 0;
                        for (let i = 0; i < 4000; i++) {
                          const text = (i / 8).toFixed(digits[i % digits.length]);
                          s = (s * 31 + text.length + text.charCodeAt(i % text.length)) | 0;
                          if (i % 500 < 13) log.push(text, (-i / 1000).toFixed(2), (i / 1000).toFixed(2), (i * 1e18).toFixed(1));
                        }
                        [s, log].join()
                        """,
                """
                        const log = [];
                        const run = (digits, limit) => {
                          let i = 0, s = 0;
                          try {
                            for (; i < 3000; i++) s += (i / 4).toFixed(i < limit ? digits : 101).length;
                          } catch (error) {
                            log.push(error.constructor.name, error.message);
                          }
                          log.push(i, s);
                        };
                        run(2, 3000); run(2, 2500); run(2, 0); run(101, 5000); run(-1, 1); run(3, 2999);
                        log.join()
                        """, """
                        const log = [], counts = [2, 0, 3, 1];
                        let s = 0;
                        for (let i = 0; i < 3000; i++) {
                          try {
                            s += 'ab'.repeat(i % 700 === 699 ? -1 : counts[i & 3]).length;
                            s += (i & 63).toString(i % 900 === 899 ? 1 : 2 + (i & 31)).length;
                          } catch (error) {
                            log.push(i, error.message);
                          }
                        }
                        [s, log].join()
                        """, """
                        const original = Number.prototype.toFixed, log = [];
                        let s = 0;
                        const run = (from, to) => {
                          for (let i = from; i < to; i++) s = (s * 7 + (i / 3).toFixed(1).length) | 0;
                          log.push(s);
                        };
                        run(0, 3000);
                        Number.prototype.toFixed = function (digits) { return 'n'.repeat(digits + 4); };
                        run(0, 3000);
                        Number.prototype.toFixed = Number.prototype.toExponential;
                        run(1, 3000);
                        Number.prototype.toFixed = original;
                        run(0, 3000);
                        delete Number.prototype.toFixed;
                        try { run(0, 3000); } catch (error) { log.push(error.message); }
                        Number.prototype.toFixed = original;
                        log.join()
                        """, """
                        const values = ['abc', 12, 'de', 7.5, [1, 2], true, 'f', 255], log = [];
                        let s = 0;
                        for (let i = 0; i < 4000; i++) {
                          const value = values[i % (i < 2000 ? 4 : 8)];
                          const text = value.toString();
                          s = (s * 31 + text.length + text.charCodeAt(0)) | 0;
                          if (i % 499 === 0) log.push(text);
                        }
                        [s, log].join()
                        """,
                """
                        const words = ['abcdef', 'xyz', '', 'long text'], log = [];
                        let s = 0;
                        for (let i = 0; i < 3000; i++) {
                          const word = words[i & 3];
                          s = (s * 31 + word.slice().length + word.slice(1).length + word.slice(1, 3).length + word.slice(1, 3, 5).length) | 0;
                          s = (s + parseInt('12', 8, 0) + parseInt(word) + Number('3') + String(i).length + word.at(-1)?.length) | 0;
                          s = (s + word.indexOf('x') + word.padEnd(4, '-').length + word.concat('a', 'b', 'c').length) | 0;
                        }
                        String(s)
                        """,
                """
                        const log = [];
                        const odd = [1, { valueOf() { log.push('valueOf'); return 2; } }, 10n, Symbol.iterator, 3];
                        let s = 0;
                        for (let i = 0; i < 2000; i++) {
                          const argument = i % 400 === 399 ? odd[(i / 400) | 0] : 2;
                          try { s += (i / 7).toFixed(argument).length; } catch (error) { log.push(i, error.constructor.name); }
                        }
                        [s, log].join()
                        """,
                """
                        const run = (digits, n) => {
                          const log = [], o = { x: 0 };
                          const converted = { valueOf() { log.push(o.x); return 2; } };
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            o.x++;
                            s += (i / 3).toFixed(i % 50 === 49 ? converted : digits).length;
                          }
                          return [s, log.length, log.slice(0, 5)].join();
                        };
                        [run(undefined, 3000), run(2, 3000), run('2', 3000), run(null, 3000)].join('|')
                        """);
    }

    @Test
    public void testConversionFunctions() {
        assertStringWithJavet(
                """
                        function run(f, values) {
                          const out = [];
                          for (let i = 0; i < 4000; i++) {
                            const r = f(values[i % values.length]);
                            if (i > 4000 - 2 * values.length) out.push(typeof r, r);
                          }
                          return out.join();
                        }
                        const values = ['', 'a', '12', ' 0x1f ', 0, -0, 1, 1023, 1024, -1, 2 ** 31, -(2 ** 31), 2 ** 53, 1e21, 1e-7,
                                        0.1, NaN, -Infinity, true, false, null, undefined];
                        [
                          run((x) => String(x), values), run((x) => Number(x), values), run((x) => Boolean(x), values),
                          run((x) => String.fromCharCode(x), values), run((x) => `${x}`, values), run((x) => '' + x, values),
                        ].join('|')
                        """,
                """
                        const values = ['', 'a', '12', 0, -0, 1023, 1024, -1, 65.9, 65601, 2 ** 53, 1e21, 0.1, NaN, true, null, undefined];
                        let s = 0, t = 0, b = 0, c = 0;
                        for (let i = 0; i < 5000; i++) s += String(values[i % 17]).length;
                        for (let i = 0; i < 5000; i++) t = (t + Number(values[i % 17])) || 0;
                        for (let i = 0; i < 5000; i++) if (Boolean(values[i % 17])) b++;
                        for (let i = 0; i < 5000; i++) c += String.fromCharCode(values[i % 17]).charCodeAt(0);
                        for (let i = 0; i < 5000; i++) c += String.fromCharCode(i, i).length + String.fromCharCode().length;
                        for (let i = 0; i < 5000; i++) c += String().length + Number() + String(i, 1).length;
                        [s, t, b, c].join()
                        """,
                """
                        const objects = [{}, [1, 2], { toString: () => 'x' }, { valueOf: () => 7 }, Symbol('s'), 10n, null];
                        let s = '', b = 0;
                        for (let i = 0; i < 3000; i++) { const x = String(objects[i % 7]); if (i > 2990) s += x; }
                        for (let i = 0; i < 3000; i++) if (Boolean(objects[i % 7])) b++;
                        [s, b, typeof new String(1), typeof new Number(1), typeof new Boolean(false)].join()
                        """);
    }

    @Test
    public void testDecodedPlans() {
        ValueLoop plan = plan("(n) => { let s = 0; for (let i = 0; i < n; i++) s += ('key' + i).length; return s; }");
        assertThat(plan.steps).extracting(ValueLoop.Step::opcode).containsExactly(ValueLoop.CALL, ValueLoop.LENGTH,
                ValueLoop.ADD);
        assertThat(intrinsics(plan)).containsExactly(Addition.APPEND);
        assertThat(plan.steps[0].unboxed()).isTrue();
        plan = plan("(n) => { let s = 0; for (let i = 0; i < n; i++) s += (i + 'px').length; return s; }");
        assertThat(intrinsics(plan)).containsExactly(Addition.PREPEND);
        assertThat(plan.steps[0].unboxed()).isTrue();
        plan = plan("(n) => { let s = 0; for (let i = 0; i < n; i++) s += String(i).length; return s; }");
        assertThat(plan.steps).extracting(ValueLoop.Step::opcode).containsExactly(ValueLoop.CALL, ValueLoop.LENGTH,
                ValueLoop.ADD);
        assertThat(plan.steps[0].unboxed()).isTrue();
        // Such plans leave the profile of the loop that runs arithmetic and method calls alone.
        assertThat(plan).isInstanceOf(BranchingValueLoop.class);
        assertThat(
                plan("(n) => { const t = 'abc'; let s = 0; for (let i = 0; i < n; i++) s += t.slice(i & 1).length; }"))
                .isExactlyInstanceOf(ValueLoop.class);
        // Nothing but an earlier run shows that these additions concatenate strings.
        JSValue names = context.eval("Array.from({ length: 5000 }, (_, i) => 'n' + i)");
        String join = "(n, a) => { let s; for (let i = 1; i < n; i++) s = a[i] + a[i - 1]; return s; }";
        assertThat(intrinsics(plan(join, names))).containsExactly(Addition.APPEND);
        JSValue numbers = context.eval("Array.from({ length: 5000 }, (_, i) => i)");
        plan = plan(join, numbers);
        assertThat(plan == null ? List.of() : intrinsics(plan)).isEmpty();
    }

    @Test
    public void testDecodesAgainForStrings() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (n, a) => { let s, t = 0; for (let i = 1; i < n; i++) { s = a[i] + a[i - 1]; t = i; } return s + t; }
                """);
        JSValue numbers = context.eval("Array.from({ length: 5000 }, (_, i) => i)");
        JSValue names = context.eval("Array.from({ length: 5000 }, (_, i) => 'n' + i)");
        JSNumber count = JSNumber.of(5000);
        assertThat(loop.call(context, JSUndefined.INSTANCE, count, numbers)).isEqualTo(JSNumber.of(14996));
        assertThat(intrinsics(LoopPlans.find(loop))).isEmpty();
        assertThat(loop.call(context, JSUndefined.INSTANCE, count, names)).hasToString("n4999n49984999");
        assertThat(intrinsics(LoopPlans.find(loop))).containsExactly(Addition.APPEND);
        // The same plan still adds numbers.
        assertThat(loop.call(context, JSUndefined.INSTANCE, count, numbers)).isEqualTo(JSNumber.of(14996));
    }

    @Test
    public void testInterrupts() {
        JSBytecodeFunction endless = (JSBytecodeFunction) context
                .eval("(() => { let i = 0, s; while (true) { i++; s = 'a' + i; } })");
        Thread stop = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            context.getRuntime().requestInterrupt();
        });
        stop.start();
        try {
            assertThatThrownBy(() -> endless.call(context, JSUndefined.INSTANCE))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
    }

    @Test
    public void testLengthLimit() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 'ab', i = 0;
                  try {
                    for (i = 0; i < n; i++) { s = i % 200 === 199 ? s + s : s + 'x'; }
                  } catch (e) { return [e.name, e.message, i, s.length].join(); }
                  return s.length;
                }
                String(run(9000))
                """);
    }

    @Test
    public void testObjectsRunTheirConversions() {
        assertStringWithJavet("""
                let log = 0;
                const o = {
                  toString() { log = (log * 31 + 1) | 0; return 'S'; },
                  valueOf() { log = (log * 31 + 2) | 0; return 'V'; },
                };
                const values = ['a', 1, o, null];
                let s = 0, last = '';
                for (let i = 0; i < 4000; i++) { last = 'x' + values[i & 3] + (i & 7 ? 'y' : o); s += last.length; }
                for (let i = 0; i < 4000; i++) { last = `${values[i & 3]}-${i & 7 ? 'y' : o}`; s += last.length; }
                [s, last, log].join()
                """,
                """
                        const s = Symbol('q');
                        const values = ['a', 1, true, null, undefined, 5n];
                        let errors = 0, length = 0, message = '';
                        for (let i = 0; i < 5000; i++) {
                          try { length += ('x' + (i % 900 === 899 ? s : values[i % 6])).length; } catch (e) { errors++; message = e.message; }
                        }
                        for (let i = 0; i < 5000; i++) {
                          try { length += `${i % 900 === 899 ? s : values[i % 6]}x`.length; } catch (e) { errors++; message += e.message; }
                        }
                        [errors, length, message].join()
                        """);
    }

    @Test
    public void testOperands() {
        assertStringWithJavet(
                """
                        const values = ['', 'a', 'é', '\\u{1F600}', '\\uD83D', 0, -0, 7, 1023, 1024, -5, 2147483648, 1e21, 1e-7, 0.1, NaN,
                                        Infinity, true, false, null, undefined];
                        const out = [];
                        const n = values.length;
                        let s = '';
                        for (let i = 0; i < 6000; i++) {
                          const x = values[i % n], y = values[(i * 7 + 3) % n];
                          s = x + '|' + y + i + (x + ':') + (0.5 * i) + (i < 9) + ('' + y);
                          if (i > 6000 - 2 * n) out.push(s);
                        }
                        out.join('\\n')
                        """,
                """
                        const values = ['a', 'b', 1, 2, 'c'];
                        const out = [];
                        for (let k = 0; k < 3; k++) {
                          let s = values[k], t = 0;
                          for (let i = 0; i < 3000; i++) { s = s + values[i % 5]; if (i % 40 === 39) { out.push(s); s = values[i % 3 + 1]; } }
                          for (let i = 0; i < 3000; i++) { t = values[(i + 2) % 4] + values[(i + 3) % 4]; if (i > 2980) out.push(typeof t, t); }
                        }
                        out.join()
                        """,
                """
                        let s = 'a', t = '', n = 0;
                        for (let i = 0; i < 5000; i++) {
                          if (i % 100 === 0) { n += t.length; t = i % 200 === 0 ? '' : i; }
                          t += i % 3 === 0 ? 'x' : i;
                          s = typeof t + t.length;
                        }
                        [s, t, n].join()
                        """, """
                        var g = '', k = 0;
                        for (var i = 0; i < 5000; i++) { g += i; if (g.length > 500) { k += g.length; g = ''; } }
                        const names = {};
                        for (let i = 0; i < 3000; i++) names['k' + (i & 63)] = i;
                        let sum = 0;
                        for (let i = 0; i < 5000; i++) sum += names['k' + (i & 63)];
                        [g, k, sum, Object.keys(names).length].join()
                        """);
    }

    @Test
    public void testReplacedFunctions() {
        assertStringWithJavet("""
                const original = String;
                let s = 0;
                for (let i = 0; i < 4000; i++) {
                  if (i === 2000) String = (x) => 'replaced' + x;
                  s += String(i).length;
                }
                String = original;
                const f = original.fromCharCode;
                original.fromCharCode = () => 'xyz';
                for (let i = 0; i < 3000; i++) s += String.fromCharCode(i).length;
                original.fromCharCode = f;
                String(s)
                """);
    }

    private static List<JSNativeCallback.Pure> intrinsics(ValueLoop plan) {
        return Arrays.stream(plan.steps).map(ValueLoop.Step::intrinsic).filter(step -> step != null).toList();
    }
}
