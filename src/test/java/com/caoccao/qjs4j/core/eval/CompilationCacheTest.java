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

package com.caoccao.qjs4j.core.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import org.junit.jupiter.api.Test;

/** Evaluations of the same source share its compiled code and nothing a script can see. */
public class CompilationCacheTest extends BaseJavetTest {
    /** Evaluate a source that returns a function until its code is kept, and return the code of the last function. */
    private FunctionTemplate repeat(String source) {
        for (int i = 0; i < 2; i++) {
            context.eval(source);
        }
        return template(source);
    }

    private FunctionTemplate template(String source) {
        return ((JSBytecodeFunction) context.eval(source)).getTemplate();
    }

    @Test
    void testAnotherRealmHasItsOwnCode() {
        String source = "(function () {})";
        FunctionTemplate template = repeat(source);
        assertThat(template(source)).isSameAs(template);
        try (JSContext other = context.getRuntime().createContext()) {
            for (int i = 0; i < 3; i++) {
                assertThat(((JSBytecodeFunction) other.eval(source)).getTemplate()).isNotSameAs(template);
            }
        }
    }

    @Test
    void testCodeIsKeptWhenTheSourceComesBack() {
        CompiledCode first = compile(context, "1 + 1");
        assertThat(find(context, "1 + 1")).isNull();
        CompiledCode second = compile(context, "1 + 1");
        assertThat(find(context, "1 + 1")).isSameAs(second).isNotSameAs(first);
        assertThat(find(context, "1 + 2")).isNull();
        // Code that is not shared runs as it is; shared code runs as a new function each time.
        assertThat(first.createFunction()).isSameAs(first.createFunction());
        assertThat(second.createFunction()).isNotSameAs(second.createFunction());
        assertThat(second.createFunction().getTemplate()).isSameAs(second.createFunction().getTemplate());
    }

    @Test
    void testCodeOfEveryEntryPointIsShared() {
        for (String source : new String[]{"(function () {})", "(0, eval)('(function () {})')",
                "(function () { return eval('(function () {})'); })()", "eval('(function () {})')",
                "new Function('a', 'return a')", "new (Object.getPrototypeOf(function* () {}).constructor)('yield 1')",
                "new (Object.getPrototypeOf(async function () {}).constructor)('await 1')"}) {
            FunctionTemplate template = repeat(source);
            assertThat(template(source)).as(source).isSameAs(template);
        }
    }

    @Test
    void testCompilerSettingsTellCodeApart() {
        String source = "(function () { return f(); })";
        FunctionTemplate template = repeat(source);
        assertThat(template(source)).isSameAs(template);
        context.getRuntime().getOptions().setProperTailCalls(true);
        assertThat(template(source)).isNotSameAs(template);
        context.getRuntime().getOptions().setProperTailCalls(false);
        assertThat(template(source)).isSameAs(template);
        // A script is not eval code, and a file name is part of the code.
        assertThat(((JSBytecodeFunction) context.evalIndirect(source, "<eval>")).getTemplate()).isNotSameAs(template);
        assertThat(((JSBytecodeFunction) context.eval(source, "other.js", false)).getTemplate()).isNotSameAs(template);
    }

    @Test
    void testDirectEvalKeepsItsCallers() {
        assertStringWithJavet(
                """
                        const log = [];
                        const outer = 'script';
                        for (let i = 0; i < 5; i++) {
                          const first = (function (value) { return eval('() => value + outer'); })('a' + i);
                          const second = (function (outer) { const value = 'b'; return eval('() => value + outer'); })('own' + i);
                          const third = (function (value) { 'use strict'; return eval('(function () { return typeof this; })'); })();
                          const fourth = (function (value) { return eval('(function () { return typeof this; })'); })();
                          log.push(first(), second(), third(), fourth());
                        }
                        log.join();""",
                """
                              const log = [];
                              class Base { constructor(value) { this.value = value; } get name() { return 'base' + this.value; } }
                              for (let i = 0; i < 4; i++) {
                                class Derived extends Base {
                          constructor() { eval('super(i)'); }
                          read() { return eval('super.name'); }
                        }
                        class Single {
                          #secret = i * 2;
                          field = eval('1 + 1');
                          read() { return eval('this.#secret'); }
                          target() { return eval('new.target'); }
                        }
                        const single = new Single();
                        log.push(new Derived().read(), single.read(), single.field, single.target());
                        try { log.push(eval('new.target')); } catch (e) { log.push(e.name); }
                                try { log.push((() => { class A { x = eval('arguments'); } return new A(); })()); } catch (e) { log.push(e.name); }
                              }
                              log.join();""");
    }

    @Test
    void testEvaluationsShareNoState() {
        assertStringWithJavet("""
                const log = [];
                const run = eval;
                for (let i = 0; i < 4; i++) {
                  const counter = run('let count = 0; () => ++count');
                  counter();
                  const expression = run('/a/g');
                  log.push(counter(), expression.lastIndex, expression.test('aa'), expression.lastIndex);
                  const list = run('[1, [2], { a: { b: 1 } }]');
                  log.push(list.length, list[1].length, list[2].a.b);
                  list.push(3);
                  list[1].push(3);
                  list[2].a.b++;
                  const f = run('(function f(a, b) { return a; })');
                  log.push(f.extra, f.length, f.name, f.prototype.constructor === f, Object.keys(f.prototype).length);
                  f.extra = 1;
                  f.prototype.extra = 1;
                }
                log.join();""", """
                const log = [];
                const make = () => (0, eval)(`(class {
                  static count = 0;
                  #brand = 1;
                  static has(value) { return #brand in value; }
                  add() { return ++this.constructor.count; }
                })`);
                const classes = [make(), make(), make(), make()];
                for (const A of classes) {
                  new A().add();
                  log.push(A.count, classes.filter((B) => B.has(new A())).length);
                }
                log.join();""", """
                const log = [];
                for (let i = 0; i < 4; i++) {
                  const f = new Function('a', 'b', 'return a + b');
                  log.push(f(1, i), f.name, f.length, f.extra, f.toString(), f.prototype.constructor === f);
                  f.extra = 1;
                  Object.setPrototypeOf(f, null);
                }
                log.join();""");
    }

    @Test
    void testFunctionParametersEndWhereTheyEnd() {
        // Both calls build the same text, and the parameters of the second are no parameter list.
        assertThat(context.eval("""
                const log = [];
                for (let i = 0; i < 4; i++) {
                  for (const [parameters, body] of [['a', '\\n) {\\n'], ['a\\n) {\\n', '']]) {
                    try {
                      log.push(typeof new Function(parameters, body + '}), (function () {'));
                    } catch (e) {
                      log.push(e.name);
                    }
                  }
                }
                log.join();""").toString()).isEqualTo("SyntaxError,SyntaxError,".repeat(4).replaceAll(",$", ""));
        assertStringWithJavet("""
                const log = [];
                for (let i = 0; i < 4; i++) {
                  for (const [parameters, body] of [['/*', '*/){'], ['', '/*\\n) {\\n*/){'], ['a', 'return a']]) {
                    try {
                      log.push(new Function(parameters, body)(i));
                    } catch (e) {
                      log.push(e.name);
                    }
                  }
                }
                log.join();""");
    }

    @Test
    void testRecentSourcesStay() {
        for (int i = 0; i < 2; i++) {
            compile(context, "'kept'");
        }
        CompiledCode kept = find(context, "'kept'");
        assertThat(kept).isNotNull();
        for (int round = 0; round < 4; round++) {
            for (int i = 0; i < CompilationCache.MAX_SOURCES; i++) {
                String source = "'" + round + "-" + i + "'";
                compile(context, source);
                compile(context, source);
                assertThat(find(context, source)).isNotNull();
            }
            // A source that is used moves to the recent generation.
            assertThat(find(context, "'kept'")).isSameAs(kept);
        }
        assertThat(find(context, "'0-0'")).isNull();
        assertThat(find(context, "'3-1'")).isNotNull();
    }

    @Test
    void testReleasedWithTheRealm() {
        CompilationCache cache;
        Compiler.CacheKey key;
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            compile(context, "1");
            compile(context, "1");
            cache = context.getCompilationCache();
            key = new Compiler("1", "test.js").setContext(context).getCacheKey(null);
            assertThat(cache.find(key)).isNotNull();
        }
        assertThat(cache.find(key)).isNull();
    }

    @Test
    void testScriptsDeclareTheirGlobalsEachTime() {
        for (int i = 1; i < 5; i++) {
            assertThat(context.eval("var total = (typeof total === 'undefined' ? 0 : total) + 1; total").toString())
                    .isEqualTo(String.valueOf(i));
        }
        assertThat(context.eval("(() => { const make = () => 1; return make; })()()").toString()).isEqualTo("1");
        context.eval("let once = 1; once");
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> context.eval("let once = 1; once")).isInstanceOf(JSException.class)
                    .hasMessageContaining("Identifier 'once' has already been declared");
        }
    }

    @Test
    void testSourceThatIsTooLongIsNotKept() {
        String longest = "'" + "a".repeat(CompilationCache.MAX_SOURCE_LENGTH - 2) + "'";
        compile(context, longest);
        compile(context, longest);
        assertThat(find(context, longest)).isNotNull();
        compile(context, longest + ";");
        compile(context, longest + ";");
        assertThat(find(context, longest + ";")).isNull();
        // The generation is full of it, and the next source starts another.
        assertThat(find(context, longest)).isNotNull();
        compile(context, "2");
        compile(context, "2");
        assertThat(find(context, longest)).isNotNull();
        assertThat(find(context, "2")).isNotNull();
    }

    @Test
    void testTaggedTemplateHasItsStringsForItself() {
        assertStringWithJavet("""
                const log = [];
                globalThis.tag = (strings) => strings;
                const made = new Set(), nested = new Set(), functions = new Set();
                for (let i = 0; i < 5; i++) {
                  made.add((0, eval)('tag`a${1}b`'));
                  const inner = (0, eval)('(() => () => tag`c`)()');
                  log.push(inner() === inner());
                  nested.add(inner());
                  functions.add(new Function('t', 'return t`d`')(globalThis.tag));
                }
                log.push(made.size, nested.size, functions.size);
                log.join();""");
        for (int i = 0; i < 2; i++) {
            compile(context, "() => (class { m() { return String.raw`a`; } })");
        }
        assertThat(find(context, "() => (class { m() { return String.raw`a`; } })")).isNull();
    }

    /** Compile the source as a script and offer it to the cache. */
    private static CompiledCode compile(JSContext context, String source) {
        Compiler compiler = new Compiler(source, "test.js").setContext(context);
        CompiledCode code = new CompiledCode(compiler.compile(false));
        context.getCompilationCache().add(compiler.getCacheKey(null), code);
        return code;
    }

    private static CompiledCode find(JSContext context, String source) {
        return context.getCompilationCache()
                .find(new Compiler(source, "test.js").setContext(context).getCacheKey(null));
    }
}
