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

package com.caoccao.qjs4j.core.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Where the declarations of eval code live, and what they leave alone. */
public class EvalDeclarationTest extends BaseJavetTest {
    @Test
    void testBlockFunctionUnderALexicalBindingOfTheScript() {
        // The function gets no var where the script that calls eval has a lexical binding of the name.
        assertStringWithJavet("""
                let f = 1;
                eval('{ function f() {} }');
                eval("eval('{ function f() {} }')");
                try { throw 2; } catch (f) { eval('{ function f() {} }'); }
                [f, 'f' in globalThis].join()""", """
                class f {}
                for (const i of [1]) { eval('{ function f() {} } { function g() {} }'); }
                [String(f), 'f' in globalThis, typeof globalThis.g].join()""");
        assertStringWithJavet("""
                let f = 1;
                try { eval('var f'); 'declared'; } catch (e) { e.message; }""", """
                let f = 1;
                try { eval('function f() {}'); 'declared'; } catch (e) { e.message; }""", """
                let f = 1;
                try { (0, eval)('var f'); 'declared'; } catch (e) { e.message; }""");
        for (String source : List.of("eval('{ function f() {} }')", "(0, eval)('{ function f() {} }')")) {
            resetContext();
            context.eval("let f = 1;");
            assertThatThrownBy(() -> context.eval(source)).as("a binding of an earlier script is in the way, as in V8")
                    .hasMessage("SyntaxError: Identifier 'f' has already been declared");
            assertThat(context.eval("f").toString()).isEqualTo("1");
        }
    }

    @Test
    void testCallerSettingsDecideWhatTheCodeDeclares() {
        // Code that is only valid where the caller stands declares its vars like any other.
        assertStringWithJavet(
                """
                        const log = [];
                        function f() { eval('var target = new.target === undefined'); return target; }
                        log.push(f(), typeof target);
                        const object = { __proto__: { value: 8 }, m() { eval('var inherited = super.value'); return inherited; } };
                        log.push(object.m(), typeof inherited);
                        log.join();""",
                """
                        (function () {
                          'use strict';
                          const name = 1;
                          return String(eval('{ function name() {} } name'));
                        })();""");
    }

    @Test
    void testEvalOfAnotherRealmDeclaresThere() {
        try (JSContext other = context.getRuntime().createContext()) {
            context.getGlobalObject().set(JSPropertyKey.fromString("other"), other.getGlobalObject());
            other.eval("let taken = 1;");
            assertThat(context.eval("""
                    const log = [];
                    for (const code of ['var made = 1; made', 'function made2() {} typeof made2', 'var taken = 2',
                      'let own = 1; globalThis.own = 2; own', 'throw 3', 'let x = ;']) {
                      try {
                        log.push(other.eval(code));
                      } catch (e) {
                        log.push(e.name ?? e, e instanceof SyntaxError);
                      }
                    }
                    log.push(other.made, typeof other.made2, other.own, typeof made, typeof own);
                    log.push(Object.getOwnPropertyDescriptor(other, 'made').configurable);
                    log.push(Object.getOwnPropertyDescriptor(other, 'made2').configurable);
                    log.join();""").toString()).isEqualTo("1,function,SyntaxError,false,1,3,false,SyntaxError,false,"
                    + "1,function,2,undefined,undefined,true,true");
        }
    }

    @Test
    void testFunctionOfIndirectEvalSeesTheGlobalScope() {
        assertStringWithJavet("""
                var name = 'global';
                const log = [];
                function f() {
                  let name = 'local';
                  const g = eval("(0, eval)('(function () { return name; })')");
                  const h = eval("const k = (0, eval)('(function () { return name; })'); k() + eval('k()')");
                  return g() + h + eval('g()') + eval('name');
                }
                log.push(f(), f(), f());
                log.join();""", """
                var count = 0;
                (0, eval)('function increment(n) { for (let i = 0; i < n; i++) count += 1; return count; }');
                const log = [increment(3000)];
                delete globalThis.increment;
                count = 'a';
                (0, eval)('function increment(n) { for (let i = 0; i < n; i++) count += 1; return count; }');
                log.push(increment(3), typeof increment);
                log.join();""");
    }

    @Test
    void testGlobalPropertyOutlivesOwnDeclaration() {
        assertStringWithJavet("""
                const log = [];
                for (let i = 0; i < 4; i++) {
                  (0, eval)('let a = 1; const b = 2; class c {} globalThis.a = 3; globalThis.b = 4; globalThis.c = 5;');
                  (0, eval)("'use strict'; var d = 1; function e() {} globalThis.d = 6; globalThis.e = 7;");
                  eval('let f = 1; globalThis.f = 8;');
                  log.push(globalThis.a, globalThis.b, globalThis.c, globalThis.d, globalThis.e, globalThis.f);
                  for (const name of ['a', 'b', 'c', 'd', 'e', 'f']) log.push(delete globalThis[name]);
                }
                log.join();""");
    }

    @Test
    void testGlobalVarsExistBeforeTheCodeRuns() {
        assertStringWithJavet("""
                const log = [];
                eval("log.push('a' in globalThis, 'b' in globalThis, typeof c); var a, c = 1; { function b() {} }");
                (0, eval)("var d;");
                log.push('a' in globalThis, typeof globalThis.b, 'd' in globalThis);
                log.join()""", """
                var x = 1;
                eval('var x');
                eval('var z = 2'); eval('var z'); (0, eval)('var z');
                (0, eval)('var x; var y = [x, globalThis.z].join("-")');
                eval('{ function x() {} }');
                [typeof x, y, JSON.stringify(Object.getOwnPropertyDescriptor(globalThis, 'x'))].join()""", """
                eval('var a; function b() {}; var c; { function d() {} }');
                Object.keys(globalThis).slice(-4).join()""", """
                eval('var toString');
                Object.hasOwn(globalThis, 'toString') + typeof toString""");
    }

    @Test
    void testIndirectEvalIsApartFromTheEvalsAroundIt() {
        // What the global code does to a global that a local of the caller shadows happens to the global.
        assertStringWithJavet(
                """
                        const log = [];
                        for (let i = 0; i < 3; i++) {
                          globalThis.taken = 'global';
                          (function () { let taken = 'l'; log.push(eval("(0, eval)('taken = taken + 1; taken')"), taken); })();
                          log.push(globalThis.taken);
                          (function () { let taken = 'l'; eval("(0, eval)('delete globalThis.taken')"); log.push(taken); })();
                          log.push(typeof globalThis.taken);
                          (function () { let made = 'l'; log.push(eval("(0, eval)('var made = 5'); (0, eval)('made += 1; made')")); })();
                          log.push(globalThis.made, delete globalThis.made);
                          (function () { let f = 'l'; eval("(0, eval)('function f() { return 7; }')"); log.push(f); })();
                          log.push(globalThis.f(), delete globalThis.f);
                        }
                        log.join();""",
                """
                        globalThis.x = 'g';
                        const inner = "(function () { var x = 'b'; return eval(\\"(0, eval)('x')\\") + x; })() + x";
                        const log = [];
                        for (let i = 0; i < 3; i++) log.push((function () { var x = 'a'; return eval(inner); })());
                        log.join();""",
                """
                              const log = [];
                              for (let i = 0; i < 3; i++) {
                                (function () {
                                  let x = 'l';
                                  try { eval("(0, eval)('globalThis.x = 9; throw 1')"); } catch (e) { log.push(x, e); }
                                  let calls = 0;
                                  Object.defineProperty(globalThis, 'y', { get() { calls++; return 'get'; }, configurable: true });
                                  log.push((function () { return eval("(0, eval)('y')"); })(), calls);
                                })();
                                log.push(globalThis.x, delete globalThis.x, delete globalThis.y);
                        Object.defineProperty(globalThis, 'z', { value: 'fixed', configurable: true });
                        log.push(new Function(`let z = 'l'; return eval("(0, eval)('z') + z")`)());
                        log.push(JSON.stringify(Object.getOwnPropertyDescriptor(globalThis, 'z')), delete globalThis.z);
                              }
                              log.join();""");
        // A direct eval in the global code has the bindings of its own caller, and only its code sees them.
        assertStringWithJavet(
                """
                        globalThis.x = 'g';
                        const read = new Function('return x');
                        const log = [];
                        for (let i = 0; i < 3; i++) {
                          log.push((0, eval)("(function () { let x = 1; eval('x = 2'); return x; })()"));
                          log.push((0, eval)("(function (read) { let x = 'l'; return eval('read() + x'); })")(read));
                          log.push((function () { let x = 'o'; return eval("globalThis.h = () => x += 1; (0, eval)('h() + h()') + x"); })());
                        }
                        log.push(globalThis.x);
                        log.join();""");
    }

    @Test
    void testNamesOfConstantGlobalProperties() {
        assertStringWithJavet("""
                (function () {
                  eval('function NaN() {}');
                  const log = [typeof NaN, eval('typeof NaN'), (() => typeof NaN)()];
                  log.push(typeof globalThis.NaN);
                  return log.join();
                })()""", """
                (function () {
                  eval('function undefined() {}');
                  return typeof undefined + typeof globalThis.undefined + typeof void 0;
                })()""", """
                (function () { return eval('function Infinity() {} typeof Infinity') + Infinity; })()""", """
                (function () {
                  eval('var NaN = 1, undefined = 2');
                  return [NaN, undefined, eval('NaN + undefined')].join();
                })()""", """
                (function (NaN) { return eval('NaN = 5; NaN') + '-' + NaN; })(1)""", """
                (function NaN() { return eval('typeof NaN') + (() => eval('typeof NaN'))(); })()""", """
                (function undefined() { return eval('typeof undefined'); })()""", """
                { let undefined = 5; var log = [eval('undefined'), eval('undefined = 6; undefined')]; }
                log.join()""", """
                eval('{ function NaN() {} } typeof NaN')""");
        assertStringWithJavet("""
                try { eval('function NaN() {}'); 'declared'; } catch (e) { e.name + e.message; }""", """
                try { (0, eval)('function undefined() {}'); 'declared'; } catch (e) { e.name + e.message; }""", """
                try { eval('function Infinity() {}'); 'declared'; } catch (e) { e.name + e.message; }""");
    }

    @Test
    void testVarsOfAnEvalInAFunctionStayInTheFunction() {
        assertStringWithJavet("""
                const log = [];
                function f(n) {
                  eval('var kept = n; function made() { return kept; } { function block() { return n; } }');
                  kept++;
                  return made() + block();
                }
                for (let i = 0; i < 4; i++) log.push(f(i), typeof kept, typeof made, typeof block);
                log.join();""", """
                const log = [];
                for (let i = 0; i < 4; i++) {
                  (function () {
                    let block = 1;
                    try { throw 2; } catch (e) { eval('var e = 3; { function block() {} }'); log.push(e); }
                    log.push(typeof e, block);
                  })();
                }
                log.push(typeof e);
                log.join();""");
    }
}
