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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/**
 * What {@code arguments}, {@code new.target} and {@code await} are in class field initializers and static blocks, and
 * in the arrow functions and direct evals in them: {@code arguments} is an early error, {@code new.target} is
 * undefined, and only an async function in one can await.
 */
public class ClassInitializerScopeTest extends BaseJavetTest {
    @Test
    public void testArgumentsIsAnEarlyError() {
        assertErrorWithJavet("class C { static { arguments; } }", "class C { static { () => arguments; } }",
                "class C { static { () => { return typeof arguments; } } }",
                "class C { static { async () => { arguments[0]; } } }", "class C { static { () => () => arguments; } }",
                "class C { static { ({ arguments }); } }", "class C { static { () => ({ arguments }); } }",
                "class C { static { class D { [arguments]() {} } } }",
                "class C { static { class D extends arguments {} } }",
                "class C { static { () => { var arguments; } } }", "class C { x = arguments; }",
                "class C { x = { arguments }; }", "class C { static x = () => arguments; }",
                "function f() { class C { static { (() => arguments)(); } } }");
    }

    @Test
    public void testArgumentsOfFunctionsInInitializers() {
        assertStringWithJavet("""
                let results;
                class C {
                  static {
                    results = [
                      (function () { return arguments.length; })(1, 2), { m() { return arguments[0]; } }.m('m'),
                      (function (a = arguments[1]) { return a; })(undefined, 'default'), { arguments: 'key' }.arguments,
                      new (class { constructor() { this.count = arguments.length; } })(1).count
                    ];
                  }
                  x = (function () { return arguments.length; })(1);
                }
                results.join() + new C().x""");
    }

    @Test
    public void testAwaitInAsyncArrowFunctionsOfInitializers() {
        assertStringWithJavet(
                """
                        class C {
                          load = async () => await 'field';
                          block = async (x) => { const y = await x; return y + 1; };
                          nested = () => async () => { for await (const x of ['nested']) return x; };
                          static load = async x => await x;
                        }
                        const c = new C();
                        Promise.all([c.load(), c.block('b'), c.nested()(), C.load('static')]).then((values) => values.join())""",
                """
                        let results;
                        class C { static { results = [(async () => await 'block')(), (async () => { return await 'body'; })()]; } }
                        Promise.all(results).then((values) => values.join())""",
                "(async () => { class C { x = async () => { class D { [await 'k'] = 1; } return Object.keys(new D())[0]; }; }"
                        + " return new C().x(); })()");
        assertErrorWithJavet("class C { static { (async () => arguments)(); } }");
    }

    @Test
    public void testAwaitIsANameInOtherArrowFunctions() {
        // The parser runs in script mode, where await is only reserved in async functions and static blocks.
        assertStringWithJavet("""
                var await = 'name';
                let block;
                class C { x = await; y = () => await; static { block = (() => await)(); } }
                [new C().x, new C().y(), block].join()""", """
                var await = 'name';
                (async function () { return (() => await)(); })()""", """
                var await = 'name';
                class C { x = async () => (() => await)(); }
                new C().x()""");
    }

    @Test
    public void testDirectEvalAfterAnInitializerThatCalledAnotherEval() {
        // The function that replaces eval is called for the class, so nothing of the class is left for a later eval.
        assertStringWithJavet("""
                (function () {
                  const original = globalThis.eval;
                  globalThis.eval = (code) => 'replaced ' + code;
                  let x;
                  try { class C { x = eval('x'); } x = new C().x; } finally { globalThis.eval = original; }
                  return x + eval('arguments.length');
                })(1, 2)""");
    }

    @Test
    public void testDirectEvalInInitializers() {
        assertStringWithJavet(
                """
                        function run(code) {
                          const results = [];
                          const attempt = (f) => { try { results.push(String(f())); } catch (e) { results.push(e.name + ': ' + e.message); } };
                          attempt(() => { let r; class C { static { r = eval(code); } } return r; });
                          attempt(() => { let r; class C { static { r = (() => eval(code))(); } } return r; });
                          attempt(() => { let r; class C { static { r = eval('eval(code)'); } } return r; });
                          attempt(() => { let r; class C { static { r = eval(...[code]); } } return r; });
                          attempt(() => { class C { static x = eval(code); } return C.x; });
                          attempt(() => { class C { x = eval(code); } return new C().x; });
                          attempt(() => { class C { x = eval(...[code]); } return new C().x; });
                          return results.join('|');
                        }
                        [run('arguments'), run('typeof arguments'), run('(() => arguments)()'), run('typeof new.target'),
                          run('(() => typeof new.target)()'), run('(function () { return arguments.length; })(1)')].join()""",
                """
                        function around(value) {
                          return () => {
                            let block;
                            class C { static { block = eval('value + 1'); } static x = eval('value + 2'); y = eval('value + 3'); }
                            class D { constructor() {} y = eval('value + 4'); }
                            return [block, C.x, new C().y, new D().y].join();
                          };
                        }
                        around(1)()""",
                """
                        function f() {
                          var eval = (code) => 'own ' + code;
                          class C { x = eval('x'); }
                          return new C().x + (0, globalThis.eval)('typeof new.target');
                        }
                        try { f(); } catch (e) { e.name; }""");
    }

    @Test
    public void testNewTargetIsUndefined() {
        assertStringWithJavet(
                """
                        const results = [];
                        function record() {
                          class C {
                            static { results.push(typeof new.target, (() => typeof new.target)(), (() => () => typeof new.target)()()); }
                            static x = results.push(typeof new.target, (() => typeof new.target)());
                            y = results.push(typeof new.target, (() => typeof new.target)());
                          }
                          new C();
                          results.push(typeof new.target);
                        }
                        record();
                        new record();
                        results.join()""",
                """
                        let r;
                        class C { static { r = (() => typeof new.target)(); } }
                        r""",
                """
                        let r;
                        class C {
                          static {
                            r = [new (function () { this.x = typeof new.target; })().x, (function () { return typeof new.target; })()];
                            class D { [r.push(typeof new.target)]() {} static { r.push(typeof new.target); } }
                          }
                        }
                        r.join()""");
        assertErrorWithJavet("class C { static { new.target = 1; } }", "() => new.target",
                "class C { static { } } new.target");
    }

    @Test
    public void testReturnAndYieldInInitializers() {
        assertStringWithJavet("""
                let r;
                class C { static { r = (() => { return 'arrow'; })() + [...(function* () { yield 1; })()]; } }
                r""");
        assertErrorWithJavet("class C { static { return; } }", "function f() { class C { static { return; } } }",
                "function* g() { class C { static { yield; } } }", "function* g() { class C { x = yield; } }");
    }
}
