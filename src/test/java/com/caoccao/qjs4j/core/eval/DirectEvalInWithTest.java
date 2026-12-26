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

/** Direct eval inside {@code with} statements resolves names on their objects, as the code around the call does. */
public class DirectEvalInWithTest extends BaseJavetTest {
    @Test
    public void testAccessorsPrototypesAndUnscopables() {
        assertStringWithJavet("""
                (function (object) {
                  const log = [];
                  var a = 'outer';
                  with (Object.create({ get a() { log.push('get'); return 1; }, set a(value) { log.push(value); } })) {
                    eval('a = a + 1');
                  }
                  with ({ a: 'blocked', [Symbol.unscopables]: { a: true } }) { log.push(eval('a')); eval("a = 'set'"); }
                  return log.join() + a;
                })()""", """
                (function () {
                  const log = [];
                  const object = new Proxy({ a: 1 }, {
                    get(target, key) { log.push(String(key)); return target[key]; },
                    set(target, key, value) { log.push('set'); target[key] = value; return true; }
                  });
                  with (object) { eval('a = 2'); }
                  return log.join() + object.a;
                })()""", """
                (function () {
                  with ({ value: 1, method() { return this.value; } }) { return String(eval('method()')); }
                })()""");
    }

    @Test
    public void testArrowFunctionsWithAnExpressionBody() {
        assertStringWithJavet(
                """
                        (function (object) {
                          with (object) {
                            ((a = 1) => eval("var x = 'variable'"))();
                            ((a = eval("var x = 'variable'")) => 0)();
                            const results = [((a = 1) => [eval("var x = 'variable'"), x][1])(), ((...a) => [eval("var x = 'rest'"), (() => x)()][1])(),
                              ((a = eval("var x = 'list'"), f = () => x) => f())(), ((a = 1, f = () => x) => [eval("var x = 'body'"), f(), x].join())()];
                            return results.concat(object.x).join('|');
                          }
                        })({ x: 'object' })""");
    }

    @Test
    public void testAssignments() {
        assertStringWithJavet(
                """
                        (function (object) {
                          var a = 'outer';
                          with (object) {
                            for (const code of ['a = 1', 'a += 2', 'a++', '--a', 'a &&= 9', 'a ??= 0', '[a] = [4]', '({ a } = { a: 5 })',
                              'for (a of [6]);', 'for (a in { seven: 7 });', 'var a = 8', 'for (var a of [10]);',
                              '(() => { a = 11; })()', "eval('a = 12')", 'with ({}) { a = 13; }']) {
                              eval(code);
                              object.log.push(object.a);
                            }
                          }
                          return object.log.join() + a;
                        })({ a: 0, log: [] })""",
                """
                        (function (object) {
                          var a = 'outer';
                          const b = 'constant';
                          with (object) {
                            eval('a = 1');
                            try { eval('b = 1'); } catch (e) { a += e.message; }
                            eval('var c = 2; let d = 3; d++; object.d = d;');
                          }
                          return [a, b, c, JSON.stringify(object)].join('|');
                        })({})""",
                """
                        (function (object) {
                          with (object) { eval('delete a'); return [eval('typeof a'), eval('delete object'), 'a' in object].join(); }
                        })({ a: 1 })""");
    }

    @Test
    public void testDeletedVariables() {
        assertStringWithJavet(
                """
                        (function () { eval('var a = 1'); return (() => eval('delete a; typeof a'))() + eval('var b = 1; delete b; typeof b'); })()""",
                """
                        (function (object) {
                          with (object) {
                            return (function () {
                              eval("var a = 'variable'");
                              return [eval('delete a'), eval('typeof a'), a].join();
                            })();
                          }
                        })({ a: 1 })""",
                """
                        (function () {
                          return (function (object) { with (object) { eval('var a = 1; delete a'); } return typeof a; })({});
                        })()""",
                """
                        (function (object) {
                          let a = null;
                          eval("with (object) { (() => { eval('var a = 1'); delete a; })(); a = 'assigned'; }");
                          return a;
                        })({})""");
    }

    @Test
    public void testFunctionsOfAParameterListDoNotSeeTheVariablesOfTheBody() {
        assertStringWithJavet("""
                (function (object) {
                  with (object) {
                    return (function (read = () => a, evaluate = code => eval(code), write = () => { a = 'written'; }) {
                      eval("var a = 'body'");
                      const results = [read(), evaluate('a'), a];
                      write();
                      return results.concat(read(), a, object.a).join();
                    })();
                  }
                })({ a: 'object' })""");
    }

    @Test
    public void testFunctionsThatEvalCodeCreates() {
        assertStringWithJavet("""
                (function () {
                  const functions = [];
                  for (var i = 0; i < 3; i++) {
                    with ({ a: i }) { functions.push(eval('() => a++')); }
                  }
                  return functions.map(f => [f(), f()].join()).join('|');
                })()""", """
                (function (object) {
                  var a = 'outer';
                  let read, write;
                  with (object) { eval('read = () => a; write = value => { a = value; };'); }
                  const results = [read()];
                  write('written');
                  results.push(object.a, a);
                  delete object.a;
                  results.push(read());
                  write('again');
                  results.push(object.a, a);
                  return results.join();
                })({ a: 'property' })""");
    }

    @Test
    void testGlobalObjectInWith() {
        // The names are properties of the object, although the caller has variables with the same names.
        assertStringWithJavet(
                """
                        globalThis.x = 1;
                        globalThis.result = new Function(`
                          let x = 5;
                          eval('with (globalThis) { x += 3; x++; [x] = [x + 1]; for (x of [x * 2]); ({ x } = { x: x + 1 }); x &&= x + 1; }');
                          return [x, globalThis.x].join();`)();
                        result""",
                """
                        globalThis.x = 1;
                        globalThis.result = new Function(`
                          const x = 5;
                          eval('with (globalThis) { x = 3; }');
                          with (globalThis) { eval('x++'); (() => { x += 2; })(); }
                          return [x, globalThis.x].join();`)();
                        result""", """
                        globalThis.x = 1;
                        globalThis.result = new Function(`
                          eval('var x = 5');
                          with (globalThis) { x = 3; x++; eval('x++'); }
                          return [x, globalThis.x, delete x, x].join();`)();
                        result""", """
                        globalThis.x = 1;
                        globalThis.result = new Function(`
                          let x = 5;
                          return eval('with (globalThis) { [typeof x, x, delete x, typeof x, x].join() }');`)();
                        result""");
    }

    @Test
    public void testNearestBinding() {
        assertStringWithJavet("""
                (function (object) {
                  const results = [];
                  with (object) {
                    let a = 'let';
                    results.push(eval('a'));
                    with ({ a: 'inner' }) { results.push(eval('a')); }
                    results.push((a => eval('a'))('parameter'), (function a() { return eval('typeof a'); })());
                    results.push((() => { const a = 'const'; return (() => eval('a'))(); })());
                    try { throw 'caught'; } catch (a) { results.push(eval('a')); }
                    results.push(eval("let a = 'own'; a"), eval("(a => a)('own parameter')"));
                  }
                  return results.join();
                })({ a: 'object' })""", """
                (function (a, object) {
                  with (object) { return [eval('a'), (() => eval('a'))(), (() => eval('(() => a)()'))()].join(); }
                })('parameter', { a: 'object' })""", """
                (function (object) {
                  with (object) { return (a => eval('a') + object.a)('parameter'); }
                })({ a: 'object' })""",
                """
                        (function (object) {
                          with (object) { return (function () { 'use strict'; return eval('var b = a; b') + eval('typeof b'); })(); }
                        })({ a: 'object' })""");
    }

    @Test
    public void testReceiverOfAnEvalOfTheObject() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [];
                          const object = { eval(...values) { log.push(this === object, values.join('-')); return values.length; } };
                          with (object) {
                            eval('x'); eval(); eval('x', 2); eval(...['x', 2, 3]); eval(...[]); eval(eval('nested'));
                            (() => eval('arrow'))(); (function () { return eval('tail'); })();
                            (function () { 'use strict'; return eval(...['strict']); })();
                            (class { static x = eval('field'); static { eval(...['block']); } });
                            with ({}) { eval('outer'); }
                            log.push((0, eval)('no receiver'));
                          }
                          return log.join();
                        })()""",
                """
                        (() => {
                          const object = { length: 0, eval: Array.prototype.push };
                          with (object) { eval('a'); eval(...['b', 'c']); }
                          return JSON.stringify(object);
                        })()""",
                """
                        (() => {
                          const proxy = new Proxy(function () {}, { apply(target, receiver, values) { return (receiver === object) + ':' + values; } });
                          const object = { eval: proxy };
                          with (object) { return eval('a', 'b') + eval(...['c']); }
                        })()""",
                """
                        (() => {
                          const log = [];
                          with ({ eval }) { var a = 1; log.push(eval('a'), eval(...['a + 1'])); }
                          with ({ eval: function () { return this; }.bind('bound') }) { log.push(String(eval('a'))); }
                          with ({ eval() { return 'blocked'; }, [Symbol.unscopables]: { eval: true } }) { log.push(eval('a')); }
                          with (Object.create({ eval() { return 'inherited' + this.x; } }, { x: { value: 1 } })) { log.push(eval('a')); }
                          return log.join();
                        })()""",
                """
                        (() => {
                          const object = { eval(...values) { return (this === object) + values.join('-'); } };
                          with (object) {
                            const generator = (function* () { return eval(yield, ...[yield]) + eval(yield); })();
                            generator.next();
                            generator.next('a');
                            generator.next('b');
                            return generator.next('c').value;
                          }
                        })()""", """
                        (function () {
                          eval('var eval = function () { return this === globalThis; }');
                          return [eval('x'), (() => eval('x'))(), eval(...['x'])].join();
                        })()""");
        assertErrorWithJavet("with ({ eval: 1 }) { eval('x'); }", "with ({ eval: class {} }) { eval('x'); }",
                "with ({ eval: null }) { (() => eval('x'))(); }");
    }

    @Test
    public void testReceivers() {
        assertStringWithJavet(
                """
                        (function (object) {
                          with (object) {
                            return [m(), m``, m?.(), eval('m()'), eval('m``'), (() => m())(), eval('(() => m``)()')].every(value => value === object)
                              + '|' + ((0, m)() === object);
                          }
                        })({ m() { return this; } })""");
    }

    @Test
    public void testVariablesThatEvalCodeDeclares() {
        // A var of eval code is a variable of the function that calls eval, nearer than the with objects around it.
        assertStringWithJavet("""
                (function (object) {
                  with (object) {
                    return (function () {
                      const results = [a];
                      eval("var a = 'variable'");
                      results.push(a, typeof a, (() => a)(), eval('a'), eval('(() => a)()'));
                      a = 'assigned';
                      (() => { a += '!'; })();
                      results.push(a, object.a, delete a, a);
                      return results.join();
                    })();
                  }
                })({ a: 'object' })""",
                """
                        (function (object) {
                          with (object) {
                            return (() => { eval('function f() { return this === undefined || this === globalThis; }'); return String(f()); })();
                          }
                        })({ f: null })""",
                """
                        (function (object) {
                          with (object) { eval("var a = 'initializer'"); }
                          return [a, object.a].join();
                        })({ a: 'object' })""", """
                        (function (object) {
                          with (object) {
                            return ((x, y) => { eval("var a = 'variable'"); return [x, y, a].join(); })(1, 2);
                          }
                        })({ a: 'object', x: 'x', y: 'y' })""", """
                        (function (object) {
                          with (object) {
                            return (function (x = eval("var a = 'parameter'"), y = a) { return y; })();
                          }
                        })({ a: 'object' })""");
    }
}
