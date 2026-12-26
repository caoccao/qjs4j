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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * A var of eval code that has the name of a function expression calling eval, or of a parameter seen from a body with a
 * variable scope of its own, hides that binding until the var is deleted.
 */
public class EvalVariableHidingTest extends BaseJavetTest {
    @Test
    public void testArgumentsInAnArrowFunction() {
        assertStringWithJavet("((a = eval('var arguments = 1')) => typeof arguments)()",
                """
                        (() => {
                          const log = [];
                          ((a = eval('var arguments = 1'), f = () => arguments) => { log.push(f(), arguments); var arguments; log.push(arguments); })();
                          return log.join();
                        })()""",
                """
                        (function () {
                          return ((a = 1) => { const before = arguments.length; eval('var arguments = 7'); return before + '-' + arguments + (delete arguments) + arguments.length; })();
                        })(1, 2)""");
    }

    @Test
    public void testArgumentsInAParameterList() {
        assertStringWithJavet("""
                try { (function (a = eval('var arguments')) {})(); 'declared'; } catch (e) { e.message; }""", """
                try { (function (a = eval('function arguments() {}')) {})(); 'declared'; } catch (e) { e.message; }""",
                """
                        try { ({ m(a = eval('var arguments')) {} }).m(); 'declared'; } catch (e) { e.message; }""",
                """
                        try { ((arguments, a = eval('var arguments')) => {})(); 'declared'; } catch (e) { e.message; }""",
                """
                        try { (function (a = eval('eval("var arguments = 5")')) {})(); 'declared'; } catch (e) { e.message; }""",
                """
                        try { (function arguments(a = eval('var arguments = 1')) {})(); 'declared'; } catch (e) { e.message; }""",
                """
                        (function (a = eval('(() => eval("var arguments = 5; arguments"))()')) { return a + typeof arguments; })()""");
    }

    @Test
    public void testArgumentsInBlocks() {
        assertStringWithJavet("""
                (function () {
                  { let arguments = 1; try { eval('var arguments'); } catch (e) { return e.message; } }
                  return 'declared';
                })()""", """
                (function (a = 1) {
                  const arguments = 1;
                  try { eval('var arguments'); } catch (e) { return e.message; }
                  return 'declared';
                })()""", """
                (() => {
                  { class arguments {} try { eval('function arguments() {}'); } catch (e) { return e.message; } }
                  return 'declared';
                })()""",
                """
                        (function () { { let arguments = 1; eval('{ function arguments() {} }'); } return typeof arguments; })()""",
                """
                        (function () { try { throw 1; } catch (arguments) { eval('var arguments = 3'); return arguments + ''; } })()""");
    }

    @Test
    public void testArgumentsOfABlockFunction() {
        // Annex B.3.2.3: the function gets no variable where one would clash with the implicit arguments object.
        assertStringWithJavet("""
                (function (a = eval('{ function arguments() {} }')) { return typeof arguments; })()""", """
                (function (a = eval('{ function arguments() {} } typeof arguments')) { return a; })()""", """
                (function (a = eval('var inner; { inner = typeof arguments; function arguments() {} } inner')) {
                  return [a, typeof arguments].join();
                })()""", """
                (function (a = eval("eval('{ function arguments() {} }')")) { return typeof arguments; })()""", """
                (function* (a = eval('{ function arguments() {} }')) { yield typeof arguments; })().next().value""", """
                (function (arguments, a = eval('{ function arguments() {} } typeof arguments')) { return a; })(1)""",
                """
                        (function (a = eval('switch (1) { case 1: function arguments() {} } typeof arguments')) { return a; })()""",
                """
                        ((a = eval('{ function arguments() {} } typeof arguments')) => a)()""", """
                        (function (a = 1) { eval('{ function arguments() {} }'); return typeof arguments; })()""", """
                        (function (a = () => typeof arguments) {
                          const before = typeof arguments;
                          { function arguments() {} }
                          return before + typeof arguments + a();
                        })()""");
    }

    @Test
    public void testAssignments() {
        assertStringWithJavet(
                """
                        (function f() {
                          const log = [], type = () => typeof f;
                          f = 1; log.push(type());
                          eval('var f = 2');
                          f = 3; log.push(f); f += 1; log.push(f); f++; log.push(f); [f] = [6]; log.push(f); ({ f } = { f: 7 }); log.push(f);
                          for (f of [8]); log.push(f);
                          f &&= 9; log.push(f, type());
                          log.push(delete f, type());
                          f = 1; f += 1; f++; [f] = [6]; f &&= 9; log.push(type());
                          return log.join();
                        })()""",
                """
                        (function (a, b = 1) {
                          const log = [], read = () => a, write = value => { a = value; };
                          eval('var a = 2');
                          a += 1; log.push(a); a++; log.push(read()); write(5); log.push(a, arguments[0]);
                          log.push(delete a, a, read());
                          write(6); log.push(a, arguments[0]);
                          return log.join();
                        })('parameter')""");
    }

    @Test
    public void testAssignmentWhoseValueDeclaresTheVariable() {
        // V8 looks the variable up again for the assignment.
        assertStringWithJavet("""
                globalThis.x = 1;
                (function () {
                  x += (eval('var x = 5'), 1);
                  const log = [x, globalThis.x];
                  [x] = [(eval('var y = 6'), 7)];
                  y = (delete y, 8);
                  return [...log, x, globalThis.x, typeof globalThis.y].join();
                })()""", """
                (function (x, y = 1) {
                  eval('x += (eval("var x = 5"), 1)');
                  return [x, arguments[0], eval('typeof x')].join();
                })(1)""", """
                (function () {
                  let x = 1;
                  return eval(`(() => {
                    x += (eval('var x = 5'), 1);
                    return [x, eval('typeof x')].join();
                  })()`) + x;
                })()""", """
                (function () {
                  let x = 1;
                  return eval(`(() => {
                    x = (eval('var x = 5'), 2);
                    [x] = [(eval('var x = 6'), x + 1)];
                    return x;
                  })()`) + '-' + x;
                })()""");
    }

    @Test
    public void testDeletedNameOfTheFunction() {
        assertStringWithJavet("""
                (function f() {
                  const log = [delete f];
                  eval('var f = 1');
                  log.push(f, delete f, typeof f, delete f);
                  eval('var f = 2');
                  log.push(f, (() => delete f)(), typeof f);
                  eval('function f() { return 3; }');
                  log.push(f(), eval('delete f'), typeof f);
                  eval('var f');
                  log.push(typeof f, (() => eval('delete f'))(), typeof f);
                  return log.join();
                })()""", """
                (function f() {
                  const read = () => typeof f, evalRead = () => eval('typeof f'), log = [];
                  eval('var f = 1');
                  log.push(read(), evalRead());
                  delete f;
                  log.push(read(), evalRead());
                  return log.join();
                })()""", """
                (function f() {
                  const log = [];
                  try { throw 'caught'; } catch (f) { eval('var f = 1'); log.push(f, delete f); }
                  log.push(f, delete f, typeof f);
                  with ({ f: 'object' }) { eval('var f = 1'); log.push(f, delete f, typeof f, delete f, typeof f); }
                  return log.join();
                })()""",
                """
                        (function f() {
                          return eval('var f = 1; const log = [f, delete f, typeof f]; f = 2; log.push(typeof f); log.join()') + typeof f;
                        })()""",
                """
                        (() => {
                          const functions = [function f() { eval('var f = 1'); return delete f && typeof f; }, function* f() { eval('var f = 1'); yield delete f && typeof f; },
                            function f(a = 1) { eval('var f = 1'); return delete f && typeof f; }, function f() { var f = 1; eval('var f = 2'); return delete f || f; }, function f(f) { eval('var f = 2'); return delete f || f; }];
                          return functions.map(f => { const value = f(0); return typeof value === 'object' ? value.next().value : value; }).join();
                        })()""");
    }

    @Test
    public void testDeletedParameter() {
        assertStringWithJavet("""
                (function (a, b = () => a, c = value => { a = value; }) {
                  const log = [], read = () => a;
                  log.push(delete a);
                  eval('var a = 1');
                  log.push(a, b(), read());
                  c('changed');
                  log.push(a, b(), delete a, a, read(), delete a);
                  c('again');
                  log.push(a);
                  return log.join();
                })('parameter')""", """
                (function (a = eval("var x = 'list'"), f = () => x) {
                  const log = [x];
                  eval("var x = 'body'");
                  log.push(x, f(), delete x, x, delete x, typeof x);
                  return log.join();
                })()""", """
                (({ a }, [b], ...c) => {
                  eval('var a = 1, b = 2, c = 3');
                  return [a, b, c, delete a, delete b, delete c, a, b, c].join();
                })({ a: 'x' }, ['y'], 'z')""", """
                (function (a, b) { eval('var a = 1'); return [a, delete a, a, arguments[0]].join(); })('parameter')""");
    }

    @Test
    public void testEvalInsideAnIndirectEval() {
        assertStringWithJavet(
                """
                        (() => {
                          // The code of an indirect eval is global code, so the vars are global variables wherever it is called.
                          (0, eval)("eval('var indirect1 = 1; function indirect2() { return indirect1; }')");
                          const { writable, enumerable, configurable } = Object.getOwnPropertyDescriptor(globalThis, 'indirect2');
                          return [indirect1, indirect2(), writable, enumerable, configurable, delete globalThis.indirect1, delete globalThis.indirect2].join();
                        })()""",
                """
                        (() => {
                          const log = [(0, eval)("'use strict'; eval('var indirect3 = 1'); typeof indirect3"), typeof globalThis.indirect3];
                          try { (0, eval)("let indirect4 = 1; eval('var indirect4 = 2')"); } catch (error) { log.push(error.message); }
                          return log.join();
                        })()""");
    }

    @Test
    public void testFunctionsThatEvalCodeCreated() {
        assertStringWithJavet("""
                (function (a, b = 1) {
                  const set = eval('var a = 1; (value => { a = value; return a; })'), log = [set(2), a];
                  log.push(delete a, a, set(3), a);
                  for (let i = 0; i < 20000; i++) { set(i); }
                  log.push(a);
                  return log.join();
                })('parameter')""", """
                (function () {
                  let a = 'outer';
                  const b = 'constant', log = [];
                  (function () {
                    const set = eval('var a = 1, b = 2; ((x, y) => { a = x; b = y; })');
                    set(3, 4); log.push(a, b);
                    delete a; delete b;
                    try { set(5, 6); } catch (error) { log.push(error.message); }
                    log.push(a, b);
                  })();
                  return log.concat(a, b).join();
                })()""", """
                (function () {
                  var a = 'outer';
                  // The function that the inner eval created runs while the outer eval does.
                  return eval(`(function () {
                    const a = 'constant';
                    return (function () {
                      const read = eval('var a = 1; (() => [a, delete a, a].join())');
                      return read() + read() + a;
                    })();
                  })()`) + a;
                })()""",
                """
                        (function f() {
                          const set = eval("var f = 1; (value => { f = value; return typeof f; })"), setStrict = eval("(value => { 'use strict'; f = value; })"), log = [];
                          set(2); log.push(f); setStrict(3); log.push(f, delete f);
                          log.push(set(4), typeof f);
                          try { setStrict(5); } catch (error) { log.push(error.message); }
                          log.push(eval("var f = 6; delete f; (value => { f = value; return typeof f; })")(7), typeof f);
                          return log.join();
                        })()""");
    }

    @Test
    public void testFunctionsThatNoScriptCalls() {
        // A promise calls them, so there is no script code below them on the call stack.
        assertStringWithJavet(
                """
                        Promise.resolve('parameter').then(function f(a, b = 1) {
                          eval('var f = 1, a = 2, leaked = 3; function leakedFunction() {}');
                          return [f, delete f, typeof f, a, delete a, a, leaked, typeof globalThis.leaked, typeof globalThis.leakedFunction].join();
                        })""",
                """
                        (() => {
                          let outer = 1;
                          return Promise.resolve().then(() => {
                            var x = 1;
                            let y;
                            eval('x = 5; y = 6; outer = 7');
                            return [x, y, outer, typeof globalThis.x, eval('typeof y + outer')].join();
                          });
                        })()""", """
                        (async function f() {
                          await 0;
                          eval('var f = 1; var leaked = 2');
                          await 0;
                          return [f, delete f, typeof f, leaked, typeof globalThis.leaked].join();
                        })()""");
    }

    @Test
    public void testGlobalVariablesOfTheSameName() {
        // Each script has a global binding of its own.
        assertStringWithJavet("""
                let hiddenLet = 'global';
                (function hiddenLet() {
                  eval('hiddenLet = 5; hiddenLet += 1; hiddenLet++; [hiddenLet] = [7]; (() => { hiddenLet = 8; })()');
                  eval('var hiddenLet = 9'); delete hiddenLet; eval('hiddenLet = 10');
                  return typeof hiddenLet;
                })() + hiddenLet""",
                """
                        const hiddenConst = 'global';
                        (function hiddenConst() { eval('hiddenConst = 5'); return typeof hiddenConst + eval('typeof hiddenConst'); })() + hiddenConst""",
                """
                        var hiddenVar = 'global';
                        (function hiddenVar() {
                          const log = [typeof eval('hiddenVar')];
                          eval('hiddenVar = 5; var hiddenVar = 6');
                          log.push(hiddenVar, delete hiddenVar, eval('hiddenVar = 7; typeof hiddenVar'));
                          return log.join();
                        })() + hiddenVar""",
                """
                        var hiddenStrict = 'global';
                        (() => {
                          'use strict';
                          const read = () => { const hiddenStrict = 1; return eval('hiddenStrict'); };
                          class A { static hiddenStrict = (function hiddenStrict() { return typeof eval('hiddenStrict'); })(); }
                          return read() + A.hiddenStrict;
                        })() + hiddenStrict""");
        assertErrorWithJavet("""
                let hiddenError = 'global';
                (function hiddenError() { eval("'use strict'; hiddenError = 5"); })()""");
    }

    @Test
    public void testGlobalVariablesOfTheScript() {
        assertStringWithJavet("""
                var x = 'global';
                var log = new Function(`
                  eval('var x = 1');
                  const log = [typeof x];
                  log.push(delete x, x, delete x, (() => { eval('var x = 2'); return [delete x, x]; })());
                  return log;`)();
                log.join()""", """
                function f() {}
                let g = 1;
                class h {}
                var log = new Function(`
                  eval('var f = 1, g = 2, h = 3');
                  return [f, g, h, delete f, delete g, delete h, typeof f, g, typeof h];`)();
                log.join()""", """
                globalThis.y = 1;
                var y;
                new Function('return delete y')() + typeof y""");
    }

    @Test
    public void testNameOfTheFunctionInItsParameterList() {
        // The name is bound outside the environment that the variables of the eval are in, so each hides it.
        assertStringWithJavet("""
                try { (function f(a = eval('var f = 1')) {})(); 'declared'; } catch (e) { e.name + e.message; }""", """
                try { (function f(a = eval('var f')) {})(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { (function f(a = eval('function f() {}')) {})(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { (function* f({ a = eval('var f') } = {}) {})().next(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { (function f(...[a = eval('var g, f')]) {})(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { (function f(a = eval('eval("var f")')) {})(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { (function f(a = eval('var f')) { var f; })(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { (function f(a = eval('var f')) { let f; })(); 'declared'; } catch (e) { e.name + e.message; }""",
                """
                        try { new (function f(a = eval('for (var f of []);')) {})(); 'declared'; } catch (e) { e.name + e.message; }""");
        assertStringWithJavet(
                """
                        (function f(a = eval('{ function f() { return 1; } } typeof f')) { return a + typeof f + f.length; })()""",
                """
                        (function f(a = eval('typeof f'), b = () => eval('typeof f')) { var f; return a + typeof f + b(); })()""",
                """
                        (function f(a = (() => eval('var f = 1; f'))()) { return a + typeof f; })()""", """
                        (function f(a = eval('let f = 1; f')) { return a + typeof f; })()""", """
                        (function f(a = eval('typeof f')) { eval('var f = 1'); return a + typeof f; })()""",
                """
                        (function () { function f(a = eval('var f = 1; f')) { return a + typeof f; } return f(); })()""",
                """
                        ({ f(a = eval('var f = 1; f')) { return a + typeof f; } }).f()""", """
                        (function f(a, b = eval('var c = 1; c')) { return typeof f + b; })()""");
    }

    @Test
    public void testVariablesOfTheParameterList() {
        assertStringWithJavet("""
                (function (a = eval('var x = 1'), read = () => typeof x) {
                  const log = [delete x, read()];
                  eval('var x = 2');
                  log.push(x, read());
                  return log.join();
                })()""",
                """
                        (function (a = eval('var x = 1'), read = () => x, write = value => { x = value; }, remove = () => delete x) {
                          var x = 2;
                          eval('var x = 3');
                          write(4);
                          const log = [x, read()];
                          try { log.push(remove(), x, read()); } catch (error) { log.push(error.message); }
                          return log.join();
                        })()""",
                """
                        (function (a = eval('var x = 1'), read = () => eval('typeof x'), write = () => eval('x = 8'), remove = () => eval('delete x')) {
                          x = 2;
                          const log = [read(), x];
                          eval('var x');
                          log.push(typeof x, read());
                          x = 3; write(); log.push(x, remove(), read(), x, delete x, typeof x);
                          return log.join();
                        })()""");
    }
}
