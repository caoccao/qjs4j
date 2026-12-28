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
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

/** The variables around a direct eval are not properties of the global object, also while its code runs. */
public class EvalGlobalObjectTest extends BaseJavetTest {
    @Test
    public void testAScriptRunDuringAnEvalDeclaresGlobalVariables() {
        JSNativeFunction run = new JSNativeFunction(context, "run", 1,
                (context, thisArg, args) -> context.eval(args[0].toString()));
        run.initializePrototypeChain(context);
        context.getGlobalObject().set(JSPropertyKey.fromString("run"), run);
        assertThat(context.eval("""
                function outer() { let q = 1; return eval('run("var q = 5"); q'); }
                [outer(), q].join()""").toString()).isEqualTo("1,5");
        assertThat(context.eval("""
                function reader() { let q = 1; return eval('run("q") + q'); }
                [reader(), delete globalThis.q].join()""").toString()).isEqualTo("6,false");
    }

    @Test
    public void testAssignments() {
        assertStringWithJavet("""
                (function () {
                  let x = 'local';
                  const log = [eval('globalThis.x = 1; x'), x, globalThis.x];
                  log.push(eval('x = 2; globalThis.x'), x, globalThis.x);
                  const { get } = Object.getOwnPropertyDescriptor(eval(
                      "Object.defineProperty(globalThis, 'x', { get() { return x; }, configurable: true })"), 'x');
                  log.push(typeof get, globalThis.x, delete globalThis.x, x);
                  return log.join();
                })()""", """
                (function (x) {
                  const set = eval('value => { globalThis.x = value; return x; }');
                  const log = [set(1), x, globalThis.x];
                  const own = eval('value => { x = value; return globalThis.x; }');
                  log.push(own(2), x, globalThis.x, delete globalThis.x);
                  return log.join();
                })('parameter')""");
    }

    @Test
    public void testBlocksOfAScript() {
        assertStringWithJavet("""
                { let x; eval('x = 5'); var log = [x, typeof globalThis.x]; }
                log.join()""", """
                { let x; var log = [String(eval('x')), eval('typeof x')]; }
                log.join()""", """
                { let x = 1; const next = eval('() => ++x'); next(); next(); var log = [x, typeof globalThis.x]; }
                log.join()""", """
                { let x = 1; { let x; var log = [String(eval('x'))]; } }
                log.join()""", """
                { const x = 1; try { eval('x = 2'); } catch (e) { var log = [e.name, x]; } }
                log.join()""", """
                for (let x = 0; x < 3; x++) { eval('x += 1'); var log = [...(log ?? []), x]; }
                log.join()""", """
                { class A { static m() { return eval('A.name'); } } var log = [A.m(), eval('typeof A')]; }
                log.join()""");
    }

    @Test
    public void testDeletion() {
        assertStringWithJavet("""
                globalThis.x = 'global';
                var log = [];
                (function () {
                  var x = 'local';
                  log.push(eval('delete globalThis.x'), typeof globalThis.x, x);
                })();
                log.push(typeof globalThis.x);
                log.join()""", """
                globalThis.x = 'global';
                var log = [];
                (function (x) {
                  log.push(eval("(() => { log.push(delete globalThis.x, 'x' in globalThis); return x; })()"), x);
                  globalThis.x = 'again';
                  eval('eval("log.push(delete globalThis.x, x)")');
                })('parameter');
                log.push('x' in globalThis);
                log.join()""", """
                globalThis.x = 'global';
                var log = [];
                (function () {
                  const x = 'local';
                  function remove() { return delete globalThis.x; }
                  log.push(eval('remove()'), 'x' in globalThis, eval('x'));
                })();
                log.join()""");
    }

    @Test
    public void testEveryFormOfAssignment() {
        assertStringWithJavet(
                """
                        (function () {
                          let x = 1;
                          eval('x++; x += 2; --x; x **= 2; [x] = [x + 1]; x &&= x * 2; ({ x } = { x: x + 1 }); for (x of [x + 1]);');
                          return [x, 'x' in globalThis].join();
                        })()""",
                """
                        (function () {
                          const x = 1, log = [];
                          for (const code of ['x++', 'x += 1', '[x] = [1]', 'x &&= 2', 'x ??= 2', '({ x } = { x: 1 })', 'for (x of [1]);']) {
                            try { eval(code); log.push('assigned'); } catch (e) { log.push(e.name); }
                          }
                          return log.join() + x;
                        })()""",
                """
                        (function f() {
                          const log = [];
                          for (const code of ['f++', 'f += 1', '[f] = [1]', 'f &&= 2', '({ f } = { f: 1 })']) {
                            try { eval(code); log.push('ignored'); } catch (e) { log.push(e.name); }
                          }
                          return log.join() + typeof f;
                        })()""");
    }

    @Test
    public void testFunctionsCreatedInALoopOfEvalCode() {
        // A hot loop creates the functions, which find a variable that eval code declares later.
        assertStringWithJavet("""
                (function () {
                  const readers = eval(`
                    const readers = [];
                    for (let i = 0; i < 30000; i++) { readers[i & 3] = () => typeof later; }
                    readers`);
                  const log = readers.map(read => read());
                  eval('var later = 1');
                  log.push(...readers.map(read => read() === typeof later));
                  return log.join();
                })()""");
    }

    @Test
    public void testGlobalFunctionRedefinedByTheEvalThatDeclaresIt() {
        assertStringWithJavet("""
                const { get } = eval(`
                  function g() {}
                  Object.defineProperty(globalThis, 'g', { get() { return 5; }, configurable: true });
                  Object.getOwnPropertyDescriptor(globalThis, 'g')`);
                typeof get + typeof Object.getOwnPropertyDescriptor(globalThis, 'g')?.get""", """
                (0, eval)(`
                  function g() {}
                  Object.defineProperty(globalThis, 'g', { enumerable: false });`);
                JSON.stringify(Object.getOwnPropertyDescriptor(globalThis, 'g') ?? null)""");
    }

    @Test
    public void testGlobalThisIsNotNeeded() {
        assertStringWithJavet("""
                var log = [];
                (function (globalThis) { log.push(eval('var x = 1; x'), typeof globalThis); })(null);
                log.join()""", """
                const object = globalThis;
                globalThis = null;
                var log = [(0, eval)('var x; typeof x'), eval('var y = 2; y')];
                object.globalThis = object;
                log.join()""",
                """
                        var log = [];
                        (function (Array, Object, JSON) {
                          log.push(eval('[].concat([1]).constructor.name'), eval('typeof globalThis.JSON'), eval('typeof JSON'));
                        })(1, 2, 3);
                        log.join()""");
    }

    @Test
    public void testHostEvaluatesInTheRunningFunction() {
        JSNativeFunction host = new JSNativeFunction(context, "host", 1,
                (context, thisArg, args) -> context.evalDirect(args[0].toString(), "host.js", false));
        host.initializePrototypeChain(context);
        context.getGlobalObject().set(JSPropertyKey.fromString("host"), host);
        assertThat(context.eval("""
                (function (x) {
                  let y = 2;
                  const log = [host('var made; typeof made'), host('var sum = x + y; y = 5; sum'), y, eval('sum')];
                  log.push('made' in globalThis, 'sum' in globalThis);
                  try { host('missing'); } catch (e) { log.push(e.name); }
                  try { host('let let'); } catch (e) { log.push(e.name); }
                  return log.join();
                })(1)""").toString()).isEqualTo("undefined,3,5,3,false,false,ReferenceError,SyntaxError");
        assertThat(context.eval("(function () { 'use strict'; return host('var a; this') === undefined; })()"))
                .isEqualTo(JSBoolean.TRUE);
        // Without a running function the code is that of an indirect eval.
        assertThat(context.evalDirect("var b = 1; delete b", "host.js", false)).isEqualTo(JSBoolean.TRUE);
        assertThat(context.evalDirect("var c = 1; typeof globalThis.c", "host.js", true)).hasToString("undefined");
        assertThat(context.evalDirect("", "host.js", false).isUndefined()).isTrue();
        assertThatThrownBy(() -> context.evalDirect("throw 1", "host.js", false)).isInstanceOf(JSException.class);
        assertThat(context.hasPendingException()).isFalse();
    }

    @Test
    public void testKeys() {
        assertStringWithJavet("""
                (function (parameter) {
                  let local = 1;
                  const found = eval(`[
                    Object.keys(globalThis).filter(key => key === 'local' || key === 'parameter').length,
                    'local' in globalThis, Object.hasOwn(globalThis, 'parameter'), typeof globalThis.local,
                    Reflect.ownKeys(globalThis).includes('arguments')]`);
                  return found.join() + local + parameter;
                })(2)""", """
                (function f() { return eval("typeof globalThis.f + ('f' in globalThis)"); })()""");
    }

    @Test
    public void testOtherCodeThatRunsDuringAnEval() {
        assertStringWithJavet("""
                var x = 'global';
                const read = () => x, write = value => { x = value; };
                (function () {
                  let x = 'local';
                  const log = [eval('read()'), eval("write('written'); x"), eval('[1].map(() => x)[0]')];
                  log.push(eval("(0, eval)('x')"), eval("Function('return x')()"), read(), x);
                  return log.join();
                })()""", """
                (function () {
                  let inner = 1;
                  const outside = globalThis.outside = () => typeof inner;
                  return eval('outside()') + eval('(0, eval)("typeof inner")') + delete globalThis.outside;
                })()""");
    }

    @Test
    public void testReadsBeforeInitialization() {
        // The error comes before anything after the read.
        assertStringWithJavet(
                """
                        (function () {
                          const log = [], see = value => { log.push(value); return value; };
                          for (const code of ['x, see(1)', 'x += see(2)', 'x = see(3)', 'typeof x + see(4)', 'see(x)', '[x, see(5)]']) {
                            try { eval(code); } catch (e) { log.push(e.name); }
                          }
                          let x;
                          return log.join();
                        })()""");
    }

    @Test
    public void testVariablesDeclaredAfterTheFunctionThatCallsEval() {
        assertStringWithJavet("""
                (function (a = () => eval('b'), ...[b]) { return a() + 'x'; })(undefined, 2)""", """
                (function (a = () => eval('b + c'), { b } = { b: 1 }, c = 2) { return a() + 'x'; })()""", """
                (function () {
                  const read = () => eval('[typeof f, a, b].join()');
                  let a = 1;
                  const [{ b }] = [{ b: 2 }];
                  function f() {}
                  return read();
                })()""", """
                (function () {
                  switch (1) {
                    case 1:
                      const read = () => eval('typeof g + a');
                      let a = 1;
                      function g() {}
                      return read();
                  }
                })()""");
    }
}
