package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DirectEvalScopeTest extends BaseJavetTest {
    @Test
    void aFunctionContainingDirectEvalCapturesWhatTheEvalCanName() {
        // The eval writes the enclosing binding itself, after the function that defined it returned, from an arrow
        // with a concise or a block body, an ordinary function, a method, or a function nested more than one level in.
        assertStringWithJavet(
                """
                        function pair() { let x = 1; return [() => x, () => eval('x = 2')]; }
                        const [get, set] = pair();
                        set();
                        function f1() { let x = 1; (() => { eval('x = 3'); })(); return x; }
                        function f2() { let x = 1; function g() { eval('x = 4'); } g(); return x; }
                        function f3() { var x = 1; (function () { eval('x = 5'); })(); return x; }
                        function f4() { let x = 1; const read = () => x; (function () { return () => eval('x = 6'); })()(); return read(); }
                        function f5() { let x = 1; class A { m() { eval('x = 7'); } } new A().m(); return x; }
                        function f6() { let x = 1; const o = { m() { eval('x = 8'); } }; o.m(); return x; }
                        function f7(binding) { return (function (binding) { return typeof eval('binding'); })(9); }
                        [get(), f1(), f2(), f3(), f4(), f5(), f6(), f7('outer'), typeof globalThis.x].join()""");
    }

    @Test
    void aMethodWithoutEvalNextToOneWithItCapturesNothingExtra() {
        assertStringWithJavet("""
                function f() {
                  let x = 1;
                  class A { m() { return 'm'; } n() { eval('x = 3'); return x; } }
                  const a = new A();
                  return [a.m(), a.n(), x].join();
                }
                f()""");
    }

    @Test
    void anEvalInAFunctionNestedInAWithBlockSeesTheWithObject() {
        // The function captures the with objects in scope, through each function between, and the eval resolves names
        // on them before the globals; a binding declared inside the with statement, here or in a function between,
        // still comes first.
        assertIntegerWithJavet("""
                function f() { with ({ y: 1 }) { return (function () { return (() => eval('y + 1'))(); })(); } }
                f()""", """
                function f() { with ({ y: 1 }) { return (function () { return eval('y + 1'); })(); } }
                f()""", """
                function f() { with ({ y: 1 }) { return (() => eval('y + 1'))(); } }
                f()""", """
                with ({ y: 1 }) { var r = (function () { return (() => eval('y + 1'))(); })(); }
                r""",
                """
                        function f() { with ({ y: 1 }) { return (function () { return function () { return eval('y + 1'); }(); })(); } }
                        f()""",
                """
                        function f() { with ({ x: 1 }) { return (function (y) { return eval('x + y'); })(2); } }
                        f()""",
                """
                        function f() { with ({ x: 4 }) { return new (class { constructor() { this.v = eval('x'); } })().v; } }
                        f()""");
        assertStringWithJavet(
                """
                        function f() { with ({ x: 'with' }) { return (function () { let x = 'mid'; return (() => eval('x'))(); })(); } }
                        f()""",
                """
                        function f() { with ({ x: 'with' }) { return (function () { var x = 'inner'; return eval('x'); })(); } }
                        f()""",
                """
                        function f() {
                          with ({ a: 1 }) { with ({ b: 2 }) { return (function () { with ({ c: 3 }) { return (() => [a, b, c, eval('a + b + c')].join())(); } })(); } }
                        }
                        f()""",
                """
                        function f() { with ({ x: 'outer' }) { return (function () { with ({ x: 'inner' }) { return (() => x + eval('x'))(); } })(); } }
                        f()""",
                """
                        var x = 'global';
                        function f() { with ({ x: 'with' }) { return (function () { return eval('x'); })(); } }
                        f()""", """
                        function f() { var r = eval('typeof x'); with ({ x: 1 }) {} return r; }
                        f()""");
    }

    @Test
    void aSloppyEvalVarIsTheCallingFunctionsOwnBinding() {
        // `var x` in a direct eval declares x in the function that called eval, shadowing an enclosing x from then
        // on in that function only.
        assertStringWithJavet("""
                function outer() {
                  var x = 1;
                  function inner() { eval('var x = 2'); return x; }
                  function untouched() { eval('var x = 3'); }
                  function kind() { eval('var x = "s"'); return typeof x; }
                  const results = [inner(), x];
                  untouched();
                  results.push(x, kind(), x);
                  return results.join();
                }
                outer()""");
    }

    @Test
    void displacedBindingsKeepTheirWriteRestrictions() {
        assertStringWithJavet("""
                (() => {
                    function outer() {
                        const x = 1;
                        return eval(`
                            const write = () => {
                                try { x = 7; return 'accepted'; }
                                catch (error) { return error.name; }
                            };
                            const during = (function () {
                                let x = 2;
                                return eval('JSON.stringify([write(), x])');
                            })();
                            JSON.stringify([during, write(), x]);
                        `);
                    }
                    return outer();
                })()
                """, """
                (() => {
                    function outer() {
                        const x = 1;
                        return eval(`
                            const write = () => {
                                try { x += 7; return 'accepted'; }
                                catch (error) { return error.name; }
                            };
                            const during = (function () {
                                let x = 2;
                                return eval('JSON.stringify([write(), x])');
                            })();
                            JSON.stringify([during, write(), x]);
                        `);
                    }
                    return outer();
                })()
                """, """
                (() => {
                    function outer() {
                        const x = 1;
                        return eval(`
                            const write = () => {
                                try { x++; return 'accepted'; }
                                catch (error) { return error.name; }
                            };
                            const during = (function () {
                                let x = 2;
                                return eval('JSON.stringify([write(), x])');
                            })();
                            JSON.stringify([during, write(), x]);
                        `);
                    }
                    return outer();
                })()
                """, """
                (() => {
                    function outer() {
                        const x = 1;
                        return eval(`
                            const write = () => {
                                try { [x] = [7]; return 'accepted'; }
                                catch (error) { return error.name; }
                            };
                            const during = (function () {
                                let x = 2;
                                return eval('JSON.stringify([write(), x])');
                            })();
                            JSON.stringify([during, write(), x]);
                        `);
                    }
                    return outer();
                })()
                """, """
                (() => {
                    function outer() {
                        const x = 1;
                        return eval(`
                            const write = () => {
                                try { ({x} = {x: 7}); return 'accepted'; }
                                catch (error) { return error.name; }
                            };
                            const during = (function () {
                                let x = 2;
                                return eval('JSON.stringify([write(), x])');
                            })();
                            JSON.stringify([during, write(), x]);
                        `);
                    }
                    return outer();
                })()
                """, """
                (() => {
                    function outer() {
                        let x = 1;
                        const during = eval(`
                            const write = () => { x = 8; return x; };
                            (function () {
                                const x = 2;
                                return eval('JSON.stringify([write(), x])');
                            })();
                        `);
                        return JSON.stringify([during, x]);
                    }
                    return outer();
                })()
                """, """
                (function named() {
                    return eval(`
                        const write = () => {
                            try { named = 7; return typeof named; }
                            catch (error) { return error.name; }
                        };
                        const during = (function () {
                            let named = 2;
                            return eval('JSON.stringify([write(), named])');
                        })();
                        JSON.stringify([during, write(), typeof named]);
                    `);
                })()
                """);
    }

    @Test
    void evalResolvesRemappedAndTemplatePrivateSymbols() {
        JSBytecodeFunction caller = (JSBytecodeFunction) context.eval("(function caller() {})");
        EvalRunner runner = new EvalRunner(context, new ModuleSourceTransformer(context));
        JSSymbol template = new JSSymbol("#field");
        JSSymbol active = new JSSymbol("#field");
        JSSymbol inherited = new JSSymbol("#outer");
        caller.setClassPrivateSymbols(List.of(template, inherited, new JSSymbol("ordinary"), new JSSymbol("#")));
        assertThat(runner.collectEvalPrivateSymbols(caller)).isEqualTo(Map.of("field", template, "outer", inherited));

        IdentityHashMap<JSSymbol, JSSymbol> remap = new IdentityHashMap<>();
        remap.put(template, active);
        remap.put(inherited, null);
        caller.setClassPrivateSymbolRemap(remap);
        assertThat(runner.collectEvalPrivateSymbols(caller)).isEqualTo(Map.of("field", active, "outer", inherited));

        remap.clear();
        remap.put(new JSSymbol("ordinary"), active);
        assertThat(runner.collectEvalPrivateSymbols(caller)).isEqualTo(Map.of("field", template, "outer", inherited));
    }

    @Test
    void evalUsesThePrivateNamesOfItsClassEvaluation() {
        assertStringWithJavet("""
                (() => {
                  function make(value) {
                    return new class {
                      #value = value;
                      read(other) { return eval('other.#value'); }
                    };
                  }
                  const first = make(1), second = make(2);
                  try { first.read(second); }
                  catch (error) { return [first.read(first), second.read(second), error.name].join('|'); }
                  return 'accepted a different class';
                })()
                """);
    }

    @Test
    void nestedEvalOverlaysKeepEachEnvironmentsOwnBinding() {
        assertStringWithJavet(
                """
                        (()=>{function f(){let x=1;return eval('globalThis.read=()=>x;(function(){let x=2;return eval("read()")})()')}
                        return String(f())})()
                        """,
                """
                        (()=>{function f(){let x=1;const inner=eval('globalThis.write=v=>{x=v};(function(){let x=2;eval("write(7)");return x})()');
                        return [inner,x]}return JSON.stringify(f())})()
                        """,
                """
                        (()=>{function f(){let x=1;const inner=eval('globalThis.assign=()=>{[x]=[8]};(function(){let x=2;eval("assign()");return x})()');
                        return [inner,x]}return JSON.stringify(f())})()
                        """,
                """
                        (()=>{function f(){let x=1;let y=10;return eval('globalThis.read2=()=>[x,y];(function(){let x=2;return JSON.stringify(eval("read2()"))})()')}
                        return f()})()
                        """,
                """
                        (()=>{function f(){let x=1;const out=eval('globalThis.bump=()=>{x+=10;return x};(function(){let x=2;const a=eval("bump()");x+=100;return [a,x,eval("bump()")]})()');
                        return JSON.stringify([out,x])}return f()})()
                        """,
                """
                        (()=>{function f(){let x=1;return eval('const read=()=>x;(function(r){let x=2;return eval("r()")})(read)')}
                        return String(f())})()
                        """,
                """
                        (()=>{function f(){let x=1;return eval('(function(){let x=2;const readInner=()=>x;return String(eval("readInner()"))+x})()+x')}
                        return f()})()
                        """);
    }

    @Test
    void nestedEvalResolvesTheNearestDisplacedValue() {
        assertStringWithJavet("""
                (() => {
                    function outer() {
                        let x = 1;
                        const values = eval(`
                            const readOuter = () => x;
                            const writeOuter = () => ++x;
                            (function () {
                                let x = 20;
                                return eval(\"const readMiddle = () => x;\"
                                    + \"(function () { let x = 300;\"
                                    + \"return eval('JSON.stringify([readOuter(), readMiddle(), writeOuter(), x])');\"
                                    + \"})()\");
                            })();
                        `);
                        return JSON.stringify([values, x]);
                    }
                    return outer();
                })()
                """);
    }

    @Test
    void nestedEvalRestoresShadowedGlobalVar() {
        assertStringWithJavet("""
                var shadowed = 'global';
                function readNestedScope() {
                    'use strict';
                    var shadowed = 'function';
                    const inner = eval("var shadowed = 'eval'; eval('shadowed')");
                    return [inner, shadowed];
                }
                const readings = readNestedScope();
                const descriptor = Object.getOwnPropertyDescriptor(globalThis, 'shadowed');
                JSON.stringify([readings, descriptor.value, descriptor.configurable, descriptor.writable]);
                """);
    }
}
