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
import com.caoccao.qjs4j.builtins.regexp.RegExpPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Hot loops that match regular expressions, which leaves a record of the last match in the realm. */
public class RegExpLoopTest extends BaseJavetTest {
    /** On JDK 21, a loop with a direct call is profiled for half of these iterations before it gets a plan. */
    private static final int WARM_UP = 262144;

    private void assertRecords(String source) {
        ValueLoop plan = plan(source);
        assertThat(plan).as(source).isInstanceOf(GeneralValueLoop.class);
        assertThat(((GeneralValueLoop) plan).records).as(source).isTrue();
        assertThat(plan.skip).as(source).isZero();
    }

    private ValueLoop plan(String source) {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("(" + source + ")");
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(WARM_UP), context.eval("['a1', 'b', '22', 'c33']"));
        return LoopPlans.find(loop);
    }

    @Test
    public void testDecodedPlans() {
        disableCompiledFunctions();
        assertRecords(
                "(n, w) => { const r = /^[a-z]\\d+$/; let s = 0; for (let i = 0; i < n; i++) { if (r.test(w[i & 3])) s++; } return s; }");
        assertRecords(
                "(n, w) => { const r = /(\\d)$/; let s = 0; for (let i = 0; i < n; i++) { const m = r.exec(w[i & 3]); if (m) s += m[1].length + m.index; } return s; }");
        assertRecords(
                "(n, w) => { const r = /\\d/, has = (x) => r.test(x); let s = 0; for (let i = 0; i < n; i++) { s += has(w[i & 3]) ? 1 : 0; } return s; }");
        for (String call : new String[]{"w[i & 3].split(/\\d/).length", "w[i & 3].replace(/\\d/g, '-').length",
                "w[i & 3].replaceAll(/(\\d)/g, '$1$1').length", "w[i & 3].search(/\\d/)",
                "(w[i & 3].match(/\\d/g) || '').length", "w[i & 3].split(/\\d/, 1)[0].length"}) {
            assertRecords("(n, w) => { let s = 0; for (let i = 0; i < n; i++) { s += " + call + "; } return s; }");
        }
        // Other loops that change objects need no record.
        ValueLoop plan = plan(
                "(n, w) => { const a = []; for (let i = 0; i < n; i++) { a.push(w[i & 3]); } return a; }");
        assertThat(((GeneralValueLoop) plan).records).isFalse();
    }

    /** A call that exceeds a limit reports that itself. Asking for the ordinary call would take as long once more. */
    @Test
    public void testExceededLimit() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setRegExpBacktrackLimit(1000));
                JSContext context = runtime.createContext()) {
            JSValue pattern = context.eval("/(a+)+$/");
            JSString text = new JSString("a".repeat(40) + "b");
            for (RegExpPrototype.Search search : RegExpPrototype.Search.values()) {
                assertThatThrownBy(() -> search.tryCall(context, pattern, 1, text, JSUndefined.INSTANCE))
                        .isInstanceOf(JSRangeErrorException.class);
                // A caller that runs ahead leaves the report to the interpreter.
                assertThat(search.evaluate(context, pattern, 1, text, JSUndefined.INSTANCE)).isNull();
            }
            assertThat(context
                    .eval("""
                            const patterns = [/a/, /(a+)+$/], text = 'a'.repeat(40) + 'b';
                            let s = 0, i = 0;
                            try { for (; i < 3000; i++) { if (patterns[i < 2500 ? 0 : 1].test(text)) s++; } } catch (e) { s += e.name; }
                            s + ' ' + i"""))
                    .hasToString("2500RangeError 2500");
        }
    }

    @Test
    public void testGlobalPatterns() {
        assertStringWithJavet("""
                const r = /a/g, words = ['aab', 'b', 'xa', 'aaaa'], out = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  if (r.test(words[i & 3])) s += r.lastIndex;
                  if (i % 500 === 499) out.push(RegExp.leftContext, r.lastIndex);
                }
                [s, r.lastIndex, out].join()""", """
                const r = /(\\w)y/y, out = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  const m = r.exec('ayby c');
                  s += m === null ? 1 : m.index + 10;
                  if (i % 700 === 3) out.push(RegExp.$1);
                }
                [s, r.lastIndex, out].join()""");
    }

    /** A call that a plan has made too early and that fails leaves the regular expression as it was. */
    @Test
    public void testIndexAfterFailure() {
        for (String call : new String[]{"text.search(regexp)", "text.split(regexp).length",
                "text.replace(regexp, '').length", "text.match(regexp) ? 1 : 0"}) {
            try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setRegExpBacktrackLimit(1000));
                    JSContext context = runtime.createContext()) {
                assertThat(context.eval("""
                        const regexp = /b|(a+)+$/, texts = Array(3000).fill('b'), log = [];
                        texts[2500] = 'a'.repeat(40) + 'c';
                        for (const index of [2.5, -0, NaN, 1e10, -1]) {
                          for (let round = 0; round < 3; round++) {
                            regexp.lastIndex = index;
                            let s = 0;
                            try { for (const text of texts) { s += %s; } } catch (e) { log.push(e.name); }
                            log.push(Object.is(regexp.lastIndex, index));
                          }
                        }
                        [...new Set(log)].join()""".formatted(call))).as(call).hasToString("RangeError,true");
            }
        }
    }

    /** The matches of an iteration that does not complete are taken back, because the interpreter would repeat it. */
    @Test
    public void testInterrupts() {
        context.eval(
                """
                        let i = 0;
                        const words = ['aa', 'bb', 'cc', 'dd', 'ee', 'ff', 'gg', 'hh'], text = 'x'.repeat(20000);
                        const short = /^\\w+$/, long = /y/;
                        // An interrupt can arrive before the first loop match, even after i++.
                        short.test(words[0]);
                        const endless = () => { while (true) { i++; short.test(words[i & 7]); if (long.test(text)) i = 0; } };""");
        for (int round = 0; round < 5; round++) {
            Thread stop = new Thread(() -> {
                try {
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                context.getRuntime().requestInterrupt();
            });
            stop.start();
            try {
                assertThatThrownBy(() -> context.eval("endless()")).isInstanceOf(JSTerminationException.class);
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(context.eval("[words[i & 7], words[(i - 1) & 7]].includes(RegExp.lastMatch)"))
                    .isEqualTo(JSBoolean.TRUE);
        }
    }

    /** Converting lastIndex can run script, which sees what the loop has done so far. */
    @Test
    public void testLastIndex() {
        assertStringWithJavet("""
                const r = /b/, log = [];
                let s = 0, i = 0;
                r.lastIndex = { valueOf() { if (i % 500 === 7) log.push(i, s); return 0; } };
                for (i = 0; i < 3000; i++) { if (r.test('abc')) s++; }
                [s, log].join()""", """
                const r = /b/, log = [];
                const run = (n) => {
                  let s = 0;
                  const bad = { valueOf() { log.push('converted'); return 0; } };
                  for (let i = 0; i < n; i++) { r.lastIndex = i === 1200 ? bad : 5; if (r.test('abc')) s++; }
                  return s;
                };
                [run(3000), r.lastIndex, log].join()""", """
                const r = /b/;
                let s = 0, i = 0;
                r.lastIndex = Symbol('x');
                try { for (i = 0; i < 3000; i++) { if (r.test('abc')) s++; } } catch (e) { s = e.name + i; }
                r.lastIndex = 1n;
                try { for (i = 0; i < 3000; i++) { if (r.test('abc')) s++; } } catch (e) { s += e.name + i; }
                r.lastIndex = '7';
                for (i = 0; i < 3000; i++) { if (r.exec('abc').index === 1) s += ''; }
                s""", """
                const r = Object.freeze(/b/);
                let s = 0;
                for (let i = 0; i < 3000; i++) { if (r.test('abc')) s++; }
                [s, r.lastIndex].join()""");
    }

    @Test
    public void testLastMatch() {
        assertStringWithJavet("""
                const words = ['a1', 'b', 'c22', '-'], r = /([a-z])(\\d+)/, out = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  if (i % 333 === 5) out.push(RegExp.$1, RegExp.$2, RegExp.lastMatch, RegExp.input);
                  if (r.test(words[i & 3])) s++;
                  if (i % 333 === 7) out.push(RegExp.$1, RegExp.$2, RegExp.leftContext, RegExp.rightContext);
                }
                [s, out, RegExp.lastMatch, RegExp.lastParen, RegExp.input].join()""",
                """
                        // The last iterations find nothing, so the last match is an earlier one.
                        const r = /(\\d)$/;
                        const run = (n, last) => {
                          let k = 0;
                          for (let i = 0; i < n; i++) { const m = r.exec(i < last ? 'x' + i : 'none'); if (m !== null) k += +m[1]; }
                          return [k, RegExp.input, RegExp.$1].join();
                        };
                        [run(3000, 2999), run(3000, 1234), run(600, 0), run(3000, 1)].join('|')""",
                """
                        const o = { n: 0, get value() { this.n++; return RegExp.lastMatch.length; } }, r = /a+/, words = ['a', 'xaa', 'aaa', 'b'];
                        let s = 0;
                        for (let i = 0; i < 3000; i++) { r.test(words[i & 3]); if (i % 100 === 99) s += o.value; }
                        [s, o.n].join()""",
                """
                        const r = /a+/, words = ['a', 'xaa', 'aaa', 'b'];
                        for (let i = 0; i < 3000; i++) { r.test(words[i & 3]); if (i % 1000 === 998) RegExp.input = 'set' + i; }
                        [RegExp.input, RegExp.lastMatch].join()""",
                """
                        const r = /a+/, words = ['a', 'xaa', 'aaa', 'b'], out = [];
                        for (let k = 0; k < 40; k++) {
                          try { for (let i = 0; i < 300; i++) { if (r.test(words[i & 3]) && i === 7 * k) throw i; } }
                          catch (e) { out.push(e, RegExp.lastMatch); }
                        }
                        out.join()""");
    }

    @Test
    public void testMethodsOfStrings() {
        assertStringWithJavet(
                """
                        const words = ['a1b', 'b', '22', 'c33', 'x-1', '', '9', 'a b'], regexps = [/\\d/, /(\\w)(\\d)/, /b|$/, /-/];
                        let s = 0;
                        for (let i = 0; i < 6000; i++) {
                          const word = words[i & 7], regexp = regexps[i & 3];
                          s = (s * 31 + word.split(regexp).length + word.search(regexp) + word.replace(regexp, '$1$&').length) | 0;
                        }
                        [s, RegExp.lastMatch, RegExp.$1].join()""",
                """
                        const words = ['a1b', 'b', '22', 'c33'], out = [];
                        let s = 0;
                        for (let i = 0; i < 6000; i++) {
                          const parts = words[i & 3].split(/\\d/), digits = words[i & 3].match(/\\d/g);
                          s = (s * 31 + parts.length * 7 + parts[0].length + (digits ? digits.length : 9)) | 0;
                          if (i % 1500 === 1499) out.push(parts.join('.'), RegExp.leftContext);
                        }
                        [s, out].join()""", """
                        const words = ['a1b', 'b', '22', 'c33'], all = /\\d/g;
                        let s = 0;
                        for (let i = 0; i < 6000; i++) {
                          if (i % 1000 === 7) all.lastIndex = 2;
                          s = (s * 31 + words[i & 3].replace(all, '').length + all.lastIndex) | 0;
                        }
                        String(s)""",
                """
                        const words = ['a1b', 'b', '22', 'c33'];
                        let s = 0, k = 0;
                        for (let i = 0; i < 900; i++) {
                          for (const part of words[i & 3].split(/\\d/)) { s = (s * 31 + part.length) | 0; }
                          for (const match of words[i & 3].matchAll(/[a-z]|(\\d)/g)) { s = (s * 31 + match.index + (match[1] ? 1 : 0)) | 0; }
                          k += /b/.test(words[i & 3]) ? 1 : 0;
                        }
                        [s, k, RegExp.lastMatch].join()""",
                """
                        const make = (i) => /a/g, made = new Set();
                        for (let i = 0; i < 3000; i++) { const regexp = /a/g; regexp.lastIndex = i; made.add(regexp); }
                        [made.size, [...made][5].lastIndex, make() === make()].join()""");
    }

    @Test
    public void testOtherOperands() {
        assertStringWithJavet(
                """
                        const values = ['12', 12, null, undefined, true, 1.5, -0, [3], { toString: () => '4' }, 'x'], r = /\\d|null|undef/;
                        let s = 0, t = 0;
                        for (let i = 0; i < 3000; i++) { if (r.test(values[i % 10])) s++; }
                        for (let i = 0; i < 3000; i++) { const m = r.exec(values[i % 10]); if (m) t += m[0].length; }
                        for (let i = 0; i < 3000; i++) { if (r.test()) s++; }
                        [s, t].join()""",
                """
                        class Sub extends RegExp { exec(x) { return super.exec(x + '!'); } }
                        const patterns = [/a/, new Sub('!$'), new RegExp('b', 'i'), Object.setPrototypeOf(/c/, { __proto__: RegExp.prototype })];
                        let s = 0;
                        for (let i = 0; i < 3000; i++) { if (patterns[i & 3].test('ab')) s += (i & 3) + 1; }
                        String(s)""",
                """
                        const list = [/a/, { test: () => true }, { __proto__: RegExp.prototype, exec: () => null }, new Proxy(/a/, {})];
                        let s = 0, errors = 0;
                        for (let i = 0; i < 3000; i++) { try { if (list[i & 3].test('a')) s++; } catch (e) { errors++; } }
                        [s, errors].join()""",
                """
                        const { test } = RegExp.prototype;
                        let s = 0, errors = 0;
                        for (let i = 0; i < 2000; i++) { try { if (i % 7 ? test.call(/a/, 'a') : test('a')) s++; } catch (e) { errors++; } }
                        [s, errors].join()""");
    }

    @Test
    public void testReplacedExec() {
        assertStringWithJavet("""
                const r = /b/, proto = RegExp.prototype, exec = proto.exec, none = () => null;
                const run = (n, last) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { proto.exec = i === last ? none : exec; if (r.test('abc')) s++; }
                  return s;
                };
                [run(3000, -1), run(3000, 1200), run(3000, 777), run(3000, 2999), r.test('b')].join()""", """
                const r = /b/, exec = RegExp.prototype.exec, none = () => null;
                r.exec = exec;
                const run = (n, last) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { r.exec = i === last ? none : exec; if (r.test('abc')) s++; }
                  return s;
                };
                [run(3000, -1), run(3000, 1200), run(3000, 777), run(3000, 2999)].join()""",
                """
                        const r = /b/, exec = RegExp.prototype.exec, calls = [];
                        let s = 0;
                        for (let i = 0; i < 3000; i++) {
                          if (i === 1000) RegExp.prototype.exec = function (x) { calls.push(i); return i % 2 ? exec.call(this, x) : null; };
                          if (i === 1010) RegExp.prototype.exec = exec;
                          if (r.test('abc')) s++;
                        }
                        [s, calls].join()""",
                """
                        const r = /b/, test = RegExp.prototype.test;
                        let s = 0;
                        for (let i = 0; i < 3000; i++) {
                          if (i === 1000) RegExp.prototype.test = () => 5;
                          if (i === 2000) RegExp.prototype.test = test;
                          s += Number(r.test('abc'));
                        }
                        String(s)""", """
                        const r = /b/;
                        let s = 0;
                        for (let i = 0; i < 3000; i++) { if (i === 1500) r.compile('x'); if (r.test('abc')) s++; }
                        String(s)""");
    }

    /** A pattern with many groups inside of one another needs much of the stack. The script can catch the overflow. */
    @Test
    public void testStackOverflow() throws InterruptedException {
        String[] result = new String[1];
        // Where the stack ends, there is no room for an error. Going up from there, the loop has to catch one at each
        // depth until there is room for the pattern. The pattern is nested so deeply that this takes many depths,
        // however large the frames of the JVM are. On Linux, the thread can get the stack of one that has ended, up to
        // four times as large as it asks for, so the limits of the runtime must not end the calls before the stack
        // does.
        Thread thread = new Thread(null, () -> {
            try (JSRuntime runtime = createRuntime()) {
                runtime.getOptions().setMaxCallDepth(1_000_000).setMaxOperandStackSize(4_000_000);
                try (JSContext context = runtime.createContext()) {
                    result[0] = context
                            .eval("""
                                    const n = 2000, deep = new RegExp('(?='.repeat(n) + 'a' + ')'.repeat(n)), list = [/a/, deep], results = new Set();
                                    const hot = () => {
                                      try {
                                        let s = 0;
                                        for (let i = 0; i < 3000; i++) { if (list[i < 2500 ? 0 : 1].test('a')) s++; }
                                        return s;
                                      } catch (e) { return e.name; }
                                    };
                                    hot();
                                    let depths = 0;
                                    const down = () => {
                                      try { down(); } catch (e) {
                                        if (depths++ % 8 === 0) results.add(hot());
                                        if (!results.has(3000)) throw e;
                                      }
                                    };
                                    try { down(); } catch (e) { results.add('escaped ' + e.name); }
                                    [...results].sort().join()""")
                            .toString();
                }
            }
        }, "small stack", 8 << 20);
        thread.start();
        thread.join();
        assertThat(result[0]).isEqualTo("3000,RangeError");
    }

    @Test
    public void testStoresInTheSameIteration() {
        assertStringWithJavet(
                """
                        const words = ['a1', 'b', 'c22', '-'], r = /[a-z](\\d+)/, found = [], counts = new Map(), last = { text: '', n: 0 };
                        const run = (n) => {
                          for (let i = 0; i < n; i++) {
                            const w = words[i & 3], m = r.exec(w);
                            if (m) { found.push(m[1]); last.text = m[0]; }
                            counts.set(w, i);
                            if (i % 501 === 500) last.n = RegExp.$1;
                          }
                        };
                        run(3000);
                        [found.length, found.slice(-3), [...counts], last.text, last.n].join()""");
    }
}
