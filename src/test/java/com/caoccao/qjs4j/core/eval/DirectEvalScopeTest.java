package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSSymbol;
import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DirectEvalScopeTest extends BaseJavetTest {
    @Test
    void aBlockBindingIsInScopeForAnEvalOnlyInsideItsBlock() {
        // A block's binding keeps its slot after the block ends, and two blocks may each declare the same name: the
        // eval sees the nearest binding of each name in the blocks around the call, and nothing of the others.
        assertStringWithJavet("""
                function test() {
                  { let f = 1; }
                  eval('{ function f() {} }');
                  return typeof f;
                }
                test()""", """
                function test() {
                  { let f = 1; }
                  eval('var f = 2');
                  return typeof f;
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  { const y = 2; }
                  { class C {} }
                  for (let i = 0; i < 1; i++) {}
                  try { throw 1; } catch (e) {}
                  switch (1) { case 1: let s = 3; }
                  return eval('[typeof x, typeof y, typeof C, typeof i, typeof e, typeof s].join()');
                }
                test()""", """
                function test() {
                  const values = [];
                  let x = 0;
                  { let x = 1; { let x = 2; } values.push(eval('x')); }
                  { let x = 3; }
                  values.push(eval('x'), eval(...['x']));
                  return values.join();
                }
                test()""", """
                function test() {
                  let x = 1;
                  { let x = 2; eval('x = 3'); }
                  { let x = 4; }
                  eval('x += 10');
                  return x;
                }
                String(test())""", """
                function test() {
                  { let x = 1; }
                  eval('x = 5');
                  return typeof globalThis.x;
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  return [eval('typeof x'), eval(...['typeof x'])].join();
                }
                test()""", """
                { let x = 1; }
                eval('typeof x')""", """
                { let x = 1; }
                eval('var x = 2');
                String(x)""", """
                { let x = 1; eval('typeof x') }""");
    }

    @Test
    void aBlockBindingOrCatchParameterHidesAVarAnEarlierEvalDeclared() {
        // A var of eval code is a binding of the function's variable environment, farther than a block's binding or a
        // catch parameter of the same name around a later eval.
        assertStringWithJavet("""
                (function () { eval('var y = 5'); { let y = 2; var r = eval('y'); } return r + ' ' + y; })()""", """
                (function () {
                  try { throw 1; } catch (e) { eval('function e() {}'); var t = eval('typeof e'); }
                  return t + ' ' + typeof e;
                })()""");
    }

    @Test
    void aCatchParameterOrBlockBindingOfTheCallerRejectsAnEvalVar() {
        // An eval var may not redeclare a binding between the call and the eval's variable environment, at the top of
        // a script too; a simple catch parameter may be redeclared (Annex B.3.4), a destructured one may not, and a
        // block-level function of the same name is skipped instead.
        assertStringWithJavet("""
                function test() {
                  try { throw {e: 1}; } catch ({e}) {
                    try { eval('var e = 2'); return 'no error'; } catch (err) { return err.name + ': ' + err.message; }
                  }
                }
                test()""", """
                function test() {
                  try { throw [1]; } catch ([e]) {
                    try { eval('function e() {}'); return 'no error'; } catch (err) { return err.name; }
                  }
                }
                test()""", """
                function test() {
                  try { throw {e: 1}; } catch ({e}) { eval('{ function e() {} }'); return typeof e; }
                }
                test()""", """
                function test() {
                  try { throw {e: 1}; } catch ({e}) {
                    try { eval('for (var e of [5]);'); return 'no error'; } catch (err) { return err.name; }
                  }
                }
                test()""", """
                function test() {
                  try { throw 1; } catch (e) { eval('var e = 2'); return String(e); }
                }
                test()""", """
                function test() {
                  try { throw {e: 1}; } catch ({e}) {
                    return (() => { try { eval('var e = 2'); return 'no error'; } catch (err) { return err.name; } })();
                  }
                }
                test()""", """
                function test() {
                  var x;
                  { let x = 1; try { eval('var x = 2'); return 'no error'; } catch (e) { return e.name; } }
                }
                test()""", """
                function test(x) {
                  try {} catch (x) {}
                  { let x = 1; try { eval('var x = 2'); return 'no error'; } catch (e) { return e.name; } }
                }
                test()""",
                """
                        var r = [];
                        { let x = 1; try { eval('var x = 2'); r.push('no error'); } catch (e) { r.push(e.name); } }
                        { class y {} try { eval('function y() {}'); r.push('no error'); } catch (e) { r.push(e.name); } }
                        for (let z of [1]) { try { eval('var z = 2'); r.push('no error'); } catch (e) { r.push(e.name); } }
                        try { throw {e: 1}; } catch ({e}) { try { eval('var e = 2'); r.push('no error'); } catch (err) { r.push(err.name); } }
                        { let w = 1; eval('{ function w() {} }'); r.push(typeof w); }
                        try { throw 1; } catch (v) { eval('var v = 2'); r.push(v); }
                        r.join()""");
    }

    @Test
    void aClosureCallingEvalSeesTheBlocksInScopeWhereItWasCreated() {
        // A function that calls eval looks the bindings of the code that created it up by name: it sees those in scope
        // where it was created, not a binding of a block that had ended, nor one it was created before.
        assertStringWithJavet("""
                function test() {
                  { let x = 1; }
                  return (() => eval('typeof x'))();
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  function inner() { return eval('typeof x'); }
                  return inner();
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  return (function (a = 0) { return eval('typeof x'); })();
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  return (function (a = eval('typeof x')) { return a; })();
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  class K { m() { return eval('typeof x'); } }
                  return new K().m();
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  let r;
                  class K { static { r = eval('typeof x'); } }
                  return r;
                }
                test()""", """
                function test() {
                  { let x = 1; }
                  return { m() { return eval('typeof x'); } }.m();
                }
                test()""", """
                function test() {
                  let r;
                  { let x = 'block'; r = (a = 0) => eval('x'); }
                  return r();
                }
                test()""", """
                function test() {
                  let x = 'function';
                  { let x = 'block'; }
                  return eval('(() => eval("x"))()');
                }
                test()""");
    }

    @Test
    void aClosureCreatedByACallbackSeesTheBlocksInScopeWhereItWasCreated() {
        // A callback created by eval code and run as a job creates the closure: the closure sees what the callback
        // sees, not a block of the eval code that had ended.
        assertStringWithJavet("""
                function test() {
                  let outer = 'outer';
                  return eval(`
                    { let hidden = 1; }
                    let seen = 'seen';
                    Promise.resolve().then(function () {
                      return (() => eval('[typeof hidden, seen, outer].join()'))();
                    })`);
                }
                test()""", """
                function test() {
                  return eval(`
                    { let hidden = 1; }
                    Promise.resolve().then(function () { return (function () { return typeof hidden; })(); })`);
                }
                test()""");
    }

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
    void aFunctionCreatedBeforeABlockFindsNoBindingOfItThroughAnEvalInIt() {
        // The function sees the bindings in scope where it was created, so a block's binding an eval running in the
        // block exposes is not one of them.
        assertStringWithJavet("""
                (function () {
                  return (function () {
                    var c = function () { return typeof n; };
                    { let n = 'block'; return eval('c()'); }
                  })();
                })()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeAssignsTheBindingItFindsByName() {
        // A logical assignment stores by name: in the caller's binding the eval exposed, in a with statement's object,
        // in
        // a function's own name or a captured function binding, which stay as they are, and not in a constant or a
        // binding before its declaration.
        assertStringWithJavet(
                """
                        (function () { var a = 1; var h = eval('(v) => { a ??= v; a ||= v; }'); h(5); a = null; h(6); return '' + a; })()""",
                """
                        (function () {
                          var results = [];
                          const truthy = 1, falsy = 0;
                          for (var write of [eval('() => { truthy ||= 2; }'), eval('() => { falsy ||= 2; }')]) {
                            try { write(); results.push('none'); } catch (e) { results.push(e.name); }
                          }
                          return results.join();
                        })()""",
                """
                        (function () { var o = { x: null }; with (o) { var h = eval('() => { x ??= 7; }'); } h(); return '' + o.x; })()""",
                """
                        (function () {
                          var h = eval('() => { t ??= 1; }');
                          var r;
                          try { h(); } catch (e) { r = e.name; }
                          let t;
                          return r;
                        })()""", """
                        (function g() { var h = eval('() => { g ??= 1; g ||= 1; }'); h(); return typeof g; })()""", """
                        (function g() {
                          var h = eval('() => { "use strict"; g &&= 1; }');
                          try { h(); } catch (e) { return e.name; }
                        })()""", """
                        (function () { function f() { return eval('() => f'); } return typeof f()(); })()""",
                """
                        (function () { function f() { return eval('() => { f ??= 1; f ||= 2; }'); } f()(); return typeof f; })()""",
                """
                        var f = function n(a = () => eval('() => n')) { var n; return a()(); };
                        typeof f()""",
                """
                        var f = function n(a = () => eval('() => { n ??= 1; return typeof n; }')) { var n; return a()(); };
                        f()""",
                """
                        (function () {
                          var b = 2;
                          function f() { b; return eval('(v) => { b ??= v; b ||= v; }'); }
                          b = null;
                          f()(4);
                          return '' + b;
                        })()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeFindsACallerBindingTheEvalDidNotBind() {
        // The eval code names the caller's binding only through an escape, so the eval does not bind it; a function
        // the eval code creates still finds it in the frames that enclose it.
        assertStringWithJavet("""
                { let u = 5; eval('(function () { return typeof \\\\u0075; })()') }""");
    }

    @Test
    void aFunctionCreatedByEvalCodeInALoopKeepsTheIterationsBinding() {
        assertStringWithJavet("""
                (function () {
                  var hs = [];
                  for (let i = 0; i < 3; i++) hs.push(eval('() => i'));
                  for (const k of [4, 5]) hs.push(eval('() => k'));
                  return hs.map(h => h()).join();
                })()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeInAWithStatementPassesOverAWithObjectWithoutTheName() {
        assertStringWithJavet("""
                (function () { var x = 0; with ({}) { var h = eval('() => x'); } return '' + h(); })()""", """
                (function () {
                  var x = 0;
                  with ({ x: 1, [Symbol.unscopables]: { x: false } }) { var h = eval('() => x'); }
                  return '' + h();
                })()""", """
                (function () {
                  var o = {};
                  Object.defineProperty(o, 'x', { value: 1 });
                  with (o) { var h = eval('() => delete x'); }
                  return '' + h();
                })()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeInAWithStatementSeesTheWithObject() {
        // The with objects are looked up when the function runs, innermost first, past those Symbol.unscopables blocks.
        assertStringWithJavet("""
                (function () {
                  var x = 0;
                  var o = { x: 1, y: 1 };
                  with (o) {
                    var read = eval('() => x + y');
                    var write = eval('(v) => { x = v; }');
                    var drop = eval('() => delete y');
                  }
                  o.x = 2;
                  var parts = [read()];
                  write(5);
                  parts.push(o.x, drop(), 'y' in o, x);
                  return parts.join();
                })()""", """
                (function () {
                  var x = 9;
                  var o = { x: 1, [Symbol.unscopables]: { x: true } };
                  with (o) { var h = eval('() => x'); }
                  var a = { v: 1 }, b = { v: 2 };
                  with (a) { with (b) { var nested = eval('() => v'); } }
                  return '' + h() + nested();
                })()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeKeepsTheCallersBindingsOnceTheEvalReturns() {
        assertStringWithJavet("""
                (function () {
                  var a = 1;
                  var read = eval('() => a');
                  var write = eval('(v) => { a = v; }');
                  var bump = eval('() => a++');
                  var parts = [read()];
                  a = 2;
                  parts.push(read());
                  write(3);
                  parts.push(a);
                  bump();
                  parts.push(a, eval('() => typeof a')(), eval('() => delete a')(), a);
                  return parts.join();
                })()""", """
                (function () {
                  var outer = (function () { var a = 1; var s = (v) => { a = v; }; return [eval('() => a'), s]; })();
                  outer[1](5);
                  return '' + outer[0]();
                })()""", """
                (function () {
                  function make() { var z = 1; return function () { return eval('() => z'); }; }
                  var b = 2;
                  function capture() { b; return eval('() => { b = 4; }'); }
                  capture()();
                  return '' + make()()() + b;
                })()""", """
                (function (p) { var h = eval('() => p'); p = 8; return '' + h(); })(5)""", """
                (function () {
                  var h = eval('() => t');
                  var r;
                  try { h(); } catch (e) { r = e.name; }
                  let t = 3;
                  return r + h();
                })()""", """
                (function () {
                  const c = 1;
                  try { eval('() => { c = 2; }')(); } catch (e) { return e.name; }
                })()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeSeesTheEvalBlocksInScope() {
        assertStringWithJavet("""
                function test() {
                  return eval('{ let y = 1; } (function () { return typeof y; })()');
                }
                test()""", """
                function test() {
                  return eval('{ let y = 1; } (() => typeof y)()');
                }
                test()""", """
                eval('{ let y = 1; } (function () { return typeof y; })()')""", """
                eval('{ let y = "block"; (() => y)() }')""", """
                function test() {
                  { let hidden = 1; }
                  return eval(`
                    { let inEval = 1; }
                    function inner() { return [typeof hidden, typeof inEval].join(); }
                    function outer() { return inner(); }
                    outer()`);
                }
                test()""", """
                function test() {
                  return eval(`
                    let seen = 'eval';
                    Promise.resolve().then(function () { return (() => eval('seen'))(); })`);
                }
                test()""");
    }

    @Test
    void aFunctionCreatedByEvalCodeWritesTheBindingItFindsByName() {
        // A binding before its declaration throws; a function declaration's own name is a binding of the code around
        // it; a named function expression's own name is immutable until a var of eval code takes it over, even after
        // the function was created.
        assertStringWithJavet("""
                (function () {
                  var h = eval('() => { t = 1; }');
                  var r;
                  try { h(); } catch (e) { r = e.name; }
                  let t = 3;
                  return r + t;
                })()""", """
                (function g() { var h = eval('(v) => { g = v; }'); eval('var g = 1'); h(5); return '' + g; })()""", """
                (function g() { var h = eval('() => { g &&= 1; return typeof g; }'); return h(); })()""",
                """
                        (function g() { 'use strict'; var h = eval('() => { g = 1; }'); try { h(); } catch (e) { return e.name; } })()""",
                """
                        var f = function n(a = () => eval('() => { n &&= 1; return typeof n; }')) { var n; return a()(); };
                        f()""",
                """
                        (function g() { with ({}) { var h = eval('() => typeof g'); } return h(); })()""", """
                        (function () { function f() { eval('f = 1'); } f(); return typeof f; })()""",
                """
                        (function () { function f() { return eval('() => { f &&= 1; }'); } f()(); return typeof f; })()""");
    }

    @Test
    void aFunctionCreatedWhileAnEvalRunsSeesNoEndedBlockOfItsCreator() {
        // A function created while an eval runs looks up a name it could not resolve in the frames of the eval; of the
        // frame that created it, it sees no binding it did not capture.
        assertStringWithJavet("""
                function test() {
                  let x = 1;
                  function maker() { const read = function () { return typeof nothing; }; return read(); }
                  return eval('maker()');
                }
                test()""", """
                function test() {
                  let x = 1;
                  function maker() {
                    { let hidden = 1; }
                    const read = function () { return typeof hidden; };
                    return read();
                  }
                  return eval('maker()');
                }
                test()""");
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
    void anEvalAndAFunctionAnEarlierEvalCreatedShareTheCallersBindings() {
        assertStringWithJavet("""
                (function () { var a = 1; var h = eval('() => a'); return '' + eval('a = 7; h()'); })()""",
                """
                        (function () { var a = 1; var s = eval('(v) => { a = v; }'); var r = eval('s(4); a'); return '' + r + a; })()""",
                """
                        (function () { var a = 1; var h = eval('() => a'); h = eval('h'); return '' + eval('h()'); })()""");
    }

    @Test
    void anEvalAssignmentToABindingBeforeItsDeclarationThrows() {
        assertStringWithJavet("""
                function test() {
                  try { eval('x = 2'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { eval('x += 2'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { eval('x++'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { eval('[x] = [2]'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { eval('for (x of [1]);'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { eval('x = 2'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                  const x = 1;
                }
                test()""",
                """
                        function test() {
                          try { eval('(() => { x = 2; })()'); return 'no error'; } catch (e) { return e.name + ': ' + e.message; }
                          class x {}
                        }
                        test()""",
                """
                        var r;
                        { try { eval('x = 2'); r = 'no error'; } catch (e) { r = e.name + ': ' + e.message; } let x = 1; }
                        r""",
                """
                        function test() { let x = 1; eval('x = 2'); return String(x); }
                        test()""");
    }

    @Test
    void anEvalAssignmentToAConstantInScopeThrows() {
        // Whether a binding is constant is a property of the binding in scope, not of every binding of its name.
        assertStringWithJavet("""
                function test() {
                  { const x = 1; }
                  let x = 2;
                  eval('x = 3');
                  return String(x);
                }
                test()""", """
                function test() {
                  { const x = 1; }
                  var x = 2;
                  eval('x = 3');
                  return String(x);
                }
                test()""", """
                function test() {
                  const x = 1;
                  { let x = 2; eval('x = 3'); return String(x); }
                }
                test()""", """
                function test() {
                  for (const k of [1]) {
                    try { eval('k = 2'); return 'assigned'; } catch (e) { return e.name; }
                  }
                }
                test()""", """
                var r;
                { const x = 1; try { eval('x = 2'); r = 'assigned'; } catch (e) { r = e.name; } }
                r""");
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
    void anEvalInAFunctionWithoutLocalsDeclaresItsVars() {
        assertStringWithJavet("""
                (() => { 'use strict'; return String(eval('var x = 1; x')); })()""", """
                (() => { eval('var x = 1'); return String(x); })()""", """
                (() => eval('() => typeof zz'))()()""");
    }

    @Test
    void anEvalReadOfABindingBeforeItsDeclarationThrows() {
        assertStringWithJavet("""
                function test() {
                  try { return eval('x'); } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { return eval('typeof x'); } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""", """
                function test() {
                  try { return eval('c'); } catch (e) { return e.name + ': ' + e.message; }
                  const c = 1;
                }
                test()""", """
                function test() {
                  try { return eval('C'); } catch (e) { return e.name + ': ' + e.message; }
                  class C {}
                }
                test()""", """
                function test() {
                  try { return eval('(() => x)()'); } catch (e) { return e.name + ': ' + e.message; }
                  let x = 1;
                }
                test()""");
    }

    @Test
    void anEvalSeesOnlyTheFunctionsThatEncloseItLexically() {
        // A function's eval does not see the locals of the function that called the function that created it, nor
        // does a function called while an eval runs see, or assign, the bindings the eval code sees.
        assertStringWithJavet("""
                function outer() { let q = 1; return inner(); }
                function inner() { return (() => eval('typeof q'))(); }
                outer()""", """
                function outer() { let q = 1; return inner(); }
                function inner() { return (function () { return eval('typeof q'); })(); }
                outer()""", """
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { return (() => eval('typeof q'))(); }
                outer()""", """
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { return eval('typeof q'); }
                outer()""", """
                function outer() { let q = 1; return eval('[q, inner()].join()'); }
                function inner() { return typeof q; }
                outer()""", """
                var q = 'global';
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { return q; }
                outer()""", """
                function outer() { let q = 1; eval('inner()'); return [q, typeof q].join(); }
                function inner() { q = 5; }
                [outer(), typeof q].join()""", """
                var q = 'g';
                function outer() { let q = 1; eval('inner()'); return q; }
                function inner() { q = 5; }
                [outer(), q].join()""", """
                function outer() { let q = 1; return eval('q += 1; inner(); q'); }
                function inner() { q = 9; }
                [outer(), q].join()""", """
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { try { return q; } catch (e) { return e.name; } }
                outer()""", """
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { try { q += 1; return 'no error'; } catch (e) { return e.name; } }
                outer()""", """
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { 'use strict'; try { q = 5; return 'no error'; } catch (e) { return e.name; } }
                outer()""",
                """
                        function A() { let q = 1; return (function (y = 0) { return (function (x = 0) { return eval('q'); })(); })(); }
                        String(A())""",
                """
                        function A() { let q = 1; return (function ({y}) { return (function ({x}) { return eval('q'); })({}); })({}); }
                        String(A())""",
                """
                        function outer() { eval('var z = 2'); var f = eval('(function () { return () => z; })')(); return f(); }
                        String(outer())""");
    }

    @Test
    void anEvalVarNamedLikeASimpleCatchParameterIsAVarOfTheVariableEnvironment() {
        // Annex B.3.4: the eval code sees the catch parameter, and its var, a function's included, is a binding of the
        // variable environment: the next binding of the name outwards, or a new one, a global in a script.
        assertStringWithJavet("""
                (function () {
                  try { throw 1; } catch (e) { eval('function e() {}'); var inside = typeof e; }
                  return inside + ' ' + typeof e;
                })()""", """
                (function () { try { throw 1; } catch (e) { eval('var e = 2; var t = e'); } return t + ' ' + e; })()""",
                """
                        (function () { var e = 0; try { throw 1; } catch (e) { eval('function e() {}'); } return typeof e; })()""",
                """
                        (function (e = 0) { try { throw 1; } catch (e) { eval('function e() {}'); } return typeof e; })()""",
                """
                        (function g() { try { throw 1; } catch (g) { eval('var g = 3'); var t = g; } return t + ' ' + typeof g; })()""",
                """
                        (function () {
                          try {
                            throw 1;
                          } catch (e) {
                            eval('{ function e() {} }');
                            eval('if (false) { function e() {} }');
                            var t = e;
                          }
                          return t + ' ' + typeof e;
                        })()""", """
                        (function () {
                          eval("try { throw 1; } catch (e) { eval('function e() {}'); var t = typeof e; }");
                          return t + typeof e;
                        })()""", """
                        (function () {
                          var r;
                          { let e; try { throw 1; } catch (e) { try { eval('var e'); } catch (x) { r = x.name; } } }
                          return String(r);
                        })()""",
                """
                        try { throw 1; } catch (e) { eval('function e() {}'); var inside = typeof e; }
                        inside + ' ' + typeof e + ' ' + Object.getOwnPropertyDescriptor(globalThis, 'e')?.configurable""",
                """
                        try { throw 1; } catch (e) { eval('var e = 2'); var inside = e; }
                        inside + ' ' + e""", """
                        try { throw 1; } catch (e) { eval('{ function e() {} }'); var inside = typeof e; }
                        inside + ' ' + typeof e""", """
                        eval("try { throw 1; } catch (e) { eval('function e() {}'); var t = typeof e; }");
                        t + typeof e""");
    }

    @Test
    void anEvalVarNamedLikeNestedSimpleCatchParametersIsAVarOfTheVariableEnvironment() {
        assertStringWithJavet("""
                (function () {
                  try { throw 1; } catch (e) { try { throw 2; } catch (e) { eval('function e() {}'); var t = e; } }
                  return t + typeof e;
                })()""", """
                (function g(a = 0) {
                  try { throw 1; } catch (g) { eval('var g = 3'); var t = g; }
                  return t + ' ' + typeof g;
                })()""", """
                (function (e = 0, f = 0) {
                  try { throw 1; } catch (e) { try { throw 2; } catch (f) { eval('var e = 3, f = 4'); var t = e + f; } }
                  return t + ' ' + e + f;
                })()""", """
                try { throw 1; } catch (e) { try { throw 2; } catch (e) { eval('var e = 3'); var t = e; } }
                t + ' ' + typeof e""",
                """
                        try { throw 1; } catch (e) { try { throw 2; } catch (f) { eval('function e() {} if (false) { function f() {} }'); } }
                        typeof e + typeof f""",
                """
                        globalThis.e = 5;
                        try { throw 1; } catch (e) { eval('function e() {}'); }
                        typeof e""");
    }

    @Test
    void anEvalVarNamedLikeSeveralSimpleCatchParametersIsAVarOfTheVariableEnvironment() {
        assertStringWithJavet("""
                (function () {
                  try { throw 1; } catch (e) { try { throw 2; } catch (f) { eval('var e = 3, f = 4'); var t = e + f; } }
                  return t + ' ' + e + ' ' + f;
                })()""", """
                (function () {
                  try {
                    throw 1;
                  } catch (e) {
                    try { throw 2; } catch (f) { eval('function e() {} function f() {}'); var t = typeof e + typeof f; }
                  }
                  return t + ' ' + typeof e + typeof f;
                })()""", """
                (function () {
                  try {
                    throw 1;
                  } catch (e) {
                    try {
                      throw 2;
                    } catch (f) {
                      eval('function e() {} if (false) { function f() {} }');
                      var t = typeof e + typeof f;
                    }
                  }
                  return t + ' ' + typeof e + typeof f;
                })()""", """
                (function () {
                  eval("try { throw 1; } catch (e) { try { throw 2; } catch (f) { eval('var e = 3, f = 4'); } }");
                  return typeof e + typeof f;
                })()""", """
                (function () { var q; try { throw 1; } catch (e) { eval('var q = 1'); } return '' + q; })()""", """
                try { throw 1; } catch (e) { eval("eval('function e() {}')"); var t = typeof e; }
                t + typeof e""", """
                try { throw 1; } catch (e) { eval("eval('var e = 2')"); var t = e; }
                t + ' ' + typeof e""", """
                var e;
                try { throw 1; } catch (e) { eval("eval('var e = 2')"); }
                typeof e""", """
                var e = 5;
                try { throw 1; } catch (e) { eval('function e() {}'); }
                typeof e""", """
                var e = 5;
                try { throw 1; } catch (e) { eval('var e = 2'); }
                '' + e""");
    }

    @Test
    void anEvalVarOfEvalCodeIsAVarOfTheFunctionOrScriptTheEvalCodeIsIn() {
        // Sloppy eval code has the variable environment of the code calling it, so a var of an eval it calls is one of
        // that code's, which may not redeclare a lexical binding of the eval code between.
        assertStringWithJavet("""
                (function () { eval("eval('var x = 2')"); return '' + x; })()""", """
                (function () { eval("let q = 1; eval('var x = q + 1'); x = x + 1"); return '' + x; })()""", """
                (function () { eval("eval(\\"eval('function f() { return 7; }')\\")"); return '' + f(); })()""", """
                (function (a = 1) { eval("eval('var a = 2')"); return '' + a; })()""", """
                (function g() { eval("eval('var g = 2')"); return '' + g; })()""", """
                (function () { eval("eval('var x = 2'); var h = () => x"); x = 5; return '' + h(); })()""", """
                eval("eval('var nestedGlobal = 2')");
                '' + nestedGlobal""", """
                (function () {
                  var r;
                  eval("let x = 1; try { eval('var x = 2'); } catch (e) { r = e.name; }");
                  return r + typeof x;
                })()""");
    }

    @Test
    void anEvalVarRedeclaresAVarOfTheCallerWhereverItIsDeclared() {
        assertStringWithJavet("""
                function test() {
                  if (true) { var a = 1; } else { var b = 2; }
                  while (false) { var c = 3; }
                  label: { var d = 4; }
                  eval('var a = 10, b = 20, c = 30, d = 40');
                  return [a, b, c, d].join();
                }
                test()""");
    }

    @Test
    void anEvalVarShadowsTheNameOfTheFunctionExpressionCallingIt() {
        // The function's own name is bound outside its variable environment, so the var is a new binding there, which
        // a closure created in the parameter list does not see; strict eval code keeps its vars to itself.
        assertStringWithJavet("""
                (function f() { eval('var f = 1'); return typeof f; })()""", """
                (function f(g = () => f) { eval('var f = 1'); return [typeof f, typeof g()].join(); })()""", """
                (function f() { 'use strict'; eval('var f = 1'); return typeof f; })()""", """
                (function (a) { 'use strict'; eval('var a = 2'); return String(a); })(1)""");
    }

    @Test
    void anEvalVarThatShadowsAParameterIsSeenByTheBodysFunctionsCreatedBefore() {
        // The body of a function whose parameter list is not simple has a variable environment of its own, so the var
        // is a new binding there. The functions the body created before the eval see it, as the body does; those the
        // parameter list created, and the functions they create, keep the parameter.
        assertStringWithJavet("""
                (function (a = 1) { var g = () => a; eval('var a = 2'); return '' + g() + a; })()""", """
                (function (a = 1, h = () => a) { var g = () => a; eval('var a = 2'); return '' + h() + g() + a; })()""",
                """
                        (function (a = 1) { var set = v => a = v; eval('var a = 2'); set(9); return '' + a; })()""",
                """
                        (function (a = 1) { var g = () => () => a; var inner = g(); eval('var a = 2'); return '' + inner(); })()""",
                """
                        (function (a = 1, h = () => () => a) {
                          var hh = h();
                          var g = () => a;
                          eval('var a = 2');
                          return '' + hh() + h()() + g() + a;
                        })()""",
                """
                        (function (a = 1, h = () => a) { { let q = 0; var g = () => a + q; } eval('var a = 2'); return '' + h() + g(); })()""",
                """
                        (function (a = 1, {b} = {b: () => a}) { var g = () => a; eval('var a = 2'); return '' + b() + g() + a; })()""",
                """
                        (function (a, b = () => a) { var g = () => a; eval('var a = 2'); return '' + b() + g() + a + arguments[0]; })(7)""",
                """
                        (function (a = 1, b = 2, h = () => b) { var g = () => a; eval('var a = 3'); return '' + g() + h() + a; })()""",
                """
                        (function (a = 1) { var g = () => a; eval('var a'); return '' + g(); })()""", """
                        (function (a = 1) { var g = () => a; eval('function a() {}'); return typeof g(); })()""",
                """
                        (function () {
                          var it = (function* (a = 1, h = () => a) { var g = () => a; yield 0; eval('var a = 2'); yield '' + h() + g() + a; })();
                          it.next();
                          return it.next().value;
                        })()""");
    }

    @Test
    void anEvalVarThatShadowsAParameterLeavesTheParameterListItsBinding() {
        // The functions of the parameter list share the parameter, which the body's functions no longer see, also
        // after the call returns; a second eval of the var redeclares the body's binding.
        assertStringWithJavet("""
                (function (a = 1, h = () => a, s = v => a = v) { eval('var a = 2'); s(7); return '' + h() + a; })()""",
                """
                        (function () {
                          var o = (function (a = 1, h = () => a) { var s = v => a = v; eval('var a = 3'); return [h, s]; })();
                          o[1](5);
                          return '' + o[0]();
                        })()""",
                """
                        (function (a = 1, h = () => a) { var g = () => a; eval('var a = 2'); a = 5; return '' + h() + g() + a; })()""",
                """
                        (function (a = 1, h = () => a) { var g = () => a; eval('var a = 2'); eval('var a = 3'); return '' + h() + g() + a; })()""",
                """
                        (function (a = 1) { eval('var a = 2'); eval('var a'); return '' + a; })()""",
                """
                        (function (a = 1, h = () => a) { eval('var a = 2'); eval('a = 3'); return '' + h() + a; })()""");
    }

    @Test
    void anEvalVarThatShadowsTheFunctionsOwnNameIsSeenByTheBodysFunctionsCreatedBefore() {
        assertStringWithJavet("""
                (function () {
                  var f = function g() { var h = () => typeof g; eval('var g = 2'); return h() + typeof g; };
                  return f();
                })()""",
                """
                        (function () {
                          var f = function g() { var h = () => g; var r = h(); eval('var g = 2'); return (r === f) + '' + h(); };
                          return f();
                        })()""",
                """
                        (function () {
                          var f = function g() { var h = () => g; eval('function g() { return 1; }'); return h() === f ? 'old' : h()(); };
                          return '' + f();
                        })()""",
                """
                        (function () {
                          var f = function g(x = () => typeof g) { var h = () => typeof g; eval('var g = 2'); return x() + h() + typeof g; };
                          return f();
                        })()""",
                """
                        (function () {
                          var hs = [];
                          var f = function g(n) { hs.push(() => typeof g); if (n) { eval('var g = 1'); } };
                          f(0);
                          f(1);
                          return hs[0]() + hs[1]();
                        })()""",
                """
                        (function () {
                          var f = function g() { var h = () => g; eval('var g = 2'); eval('var g'); eval('g = 3'); return '' + g + h(); };
                          return f();
                        })()""");
    }

    @Test
    void anEvalWritesTheOwnNameOfTheFunctionExpressionCallingItThroughItsOverlay() {
        // A logical assignment stores by name; a function of an outer eval reaches the name while an inner eval, which
        // it cannot see, binds it too.
        assertStringWithJavet("""
                (function g() { eval('g &&= 5'); return typeof g; })()""", """
                (function g() { return eval("var c = () => { g++; return typeof g; }; eval('c()')"); })()""", """
                (function () { const c = 1; try { eval('c++'); } catch (e) { return e.name; } })()""");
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
    void aStrictEvalVarNamedLikeALocalOfTheCallerIsTheEvalsOwn() {
        assertStringWithJavet("""
                (function () { var a = 1; var r = eval('"use strict"; var a = 2; a'); return '' + r + a; })()""", """
                (function () { var a = 1; return String(eval('"use strict"; var a; a')); })()""");
    }

    @Test
    void aVarOfEvalCodeANestedEvalDeclaresMayNotRedeclareAGlobalLexicalBinding() {
        assertStringWithJavet("""
                let z = 1;
                var r;
                try { eval("eval('var z = 2')"); } catch (x) { r = x.name; }
                String(r)""", """
                (function () { eval("'use strict'; eval('var x = 1')"); return typeof x; })()""");
    }

    @Test
    void aVarTheEvalCodeDeletedIsMadeAgainByItsBlockFunction() {
        assertStringWithJavet("""
                function h() {
                  var r = eval(`
                    var log = String(delete q);
                    { function q() { return 'q'; } log += String(delete q); }
                    log`);
                  return r + q();
                }
                h()""");
    }

    @Test
    void codeOutsideAnEvalUsesTheGlobalsBeneathItsOverlay() {
        // A function called while an eval runs, and that eval code cannot see, reads and assigns the global
        // properties the eval's overlay hides, and a global lexical binding before them; an older overlay of another
        // name does not hide a newer one.
        assertStringWithJavet("""
                var q = 'g';
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { q += '!'; return q; }
                [outer(), q].join()""", """
                let q = 'g';
                function outer() { let q = 1; return eval('inner()'); }
                function inner() { q += '!'; return q; }
                [outer(), q].join()""", """
                function outer() { let a = 1; return eval('mid()'); }
                function mid() { let q = 2; return eval('inner()'); }
                function inner() { return typeof q; }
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
        JSSymbol template = new JSSymbol("#field");
        JSSymbol active = new JSSymbol("#field");
        JSSymbol inherited = new JSSymbol("#outer");
        caller.setClassPrivateSymbols(List.of(template, inherited, new JSSymbol("ordinary"), new JSSymbol("#")));
        assertThat(EvalRunner.collectEvalPrivateSymbols(caller))
                .isEqualTo(Map.of("field", template, "outer", inherited));

        IdentityHashMap<JSSymbol, JSSymbol> remap = new IdentityHashMap<>();
        remap.put(template, active);
        remap.put(inherited, null);
        caller.setClassPrivateSymbolRemap(remap);
        assertThat(EvalRunner.collectEvalPrivateSymbols(caller)).isEqualTo(Map.of("field", active, "outer", inherited));

        remap.clear();
        remap.put(new JSSymbol("ordinary"), active);
        assertThat(EvalRunner.collectEvalPrivateSymbols(caller))
                .isEqualTo(Map.of("field", template, "outer", inherited));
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

    @Test
    public void testAFunctionOfAnEvalCallsEval() {
        assertStringWithJavet(
                """
                        (function named() {
                          const a = 1; let b = 1;
                          const results = [];
                          for (const code of ['a = 2', 'b = 2', 'named = 2', 'c = 2', 'typeof c', '[a, b, typeof named].join()']) {
                            try { results.push(eval('code => eval(code)')(code)); } catch (e) { results.push(e.name); }
                            try { results.push((() => eval('code => eval(code)'))()(code)); } catch (e) { results.push(e.name); }
                          }
                          const c = 1;
                          return results.join('|');
                        })()""",
                """
                        (function () {
                          const functions = [];
                          for (let i of [1, 2]) { functions.push(eval("() => eval('i')")); }
                          { let i = 3; functions.push(eval("let j = 4; () => eval('i + j')")); }
                          return functions.map(f => f()).join();
                        })()""");
    }

    @Test
    public void testAFunctionOfAnEvalInsideAnEvalSeesTheNearestBinding() {
        assertStringWithJavet(
                """
                        (function () {
                          { const f = () => eval('late = 2'); const late = 1; try { f(); } catch (e) { return e.message + late; } }
                        })()""",
                """
                        (function () {
                          let b = 'outer';
                          return eval(`
                            const results = [];
                            { let b = 'block'; const f = eval('() => b'), g = eval('value => { b = value; }');
                              results.push(f()); g('set'); results.push(f(), b); }
                            try { throw 'caught'; } catch (b) { results.push(eval('() => b')()); }
                            results.push((b => eval('() => b'))('parameter')(), eval('() => b')());
                            { const b = 1; try { eval('() => { b = 2; }')(); } catch (e) { results.push(e.name, b); } }
                            results.join()`) + b;
                        })()""", """
                        (function (object) {
                          let b = 'outer';
                          return eval("with (object) { let b = 'block'; const f = eval('() => [a, b].join()'); f(); }");
                        })({ a: 'property' })""");
    }

    @Test
    public void testAFunctionsOwnNameInAnEvalInsideAnEval() {
        assertStringWithJavet("""
                (function () {
                  let b = 1;
                  return eval("(function b() { return (function () { return eval('() => typeof b'); })(); })()()");
                })()""", """
                (function () {
                  let b = 1;
                  return eval("(function b() { return eval('() => { b = 2; return typeof b; }'); })()()") + b;
                })()""");
    }

    @Test
    public void testCatchParameterDoesNotHideTheLexicalBindingOfTheFunction() {
        assertStringWithJavet(
                """
                        (function () {
                          let a = 1;
                          try { throw 2; } catch (a) { try { eval('var a = 3'); return 'none'; } catch (e) { return e.name + a; } }
                        })()""",
                """
                        (function () {
                          let b = 1;
                          try { throw 2; } catch (a) { eval('var a = 3'); }
                          return [a, b].join();
                        })()""");
    }

    @Test
    public void testDeletedVariableUncoversWhatItHid() {
        assertStringWithJavet(
                """
                        (function () {
                          return eval(`var a = 1;
                            eval("var a = null; const results = [delete a]; try { (() => a)(); } catch (e) { results.push(e.name); } results.join()")`);
                        })()""",
                """
                        (function () {
                          let a = 'outer'; const b = 'constant';
                          const results = (function () {
                            const results = [eval("var a = 1; delete a; typeof a"), eval("var a = 1; eval('delete a'); a"),
                              eval("var a = 1; (() => delete a)(); a = 'assigned'; a")];
                            try { eval('var b = 1; delete b; b = 2'); } catch (e) { results.push(e.message); }
                            eval('var a = 2; delete a');
                            a += '!';
                            return results.concat(a, b);
                          })();
                          return results.concat(a, b).join('|');
                        })()""",
                """
                        (function () {
                          const results = [];
                          for (const code of ['var a = 1; delete a; typeof a', "var a = 1; eval('var a = 2; delete a'); typeof a",
                            'var a = 1; delete a; var a = 3; typeof globalThis.a', 'typeof a']) { results.push(eval(code)); }
                          delete globalThis.a;
                          return results.join();
                        })()""",
                """
                        (function a() { return (function () { eval('var a = 1'); return eval('delete a; typeof a'); })(); })()""",
                """
                        (function a() {
                          return eval("(function () { eval('var a = 1'); return (() => eval('delete a') + typeof a)(); })() + typeof a");
                        })()""");
    }

    @Test
    public void testDeleteFindsTheGlobalVariableBeneathTheBindingOfARunningEval() {
        assertStringWithJavet("""
                (() => {
                  globalThis.deletedGlobal = 1;
                  const remove = () => delete deletedGlobal, log = [];
                  (function (deletedGlobal) { eval('log.push(remove(), deletedGlobal, remove())'); })('parameter');
                  log.push(typeof deletedGlobal, (undefined => eval('(() => delete undefined)() + undefined'))('own'));
                  return log.join();
                })()""");
    }

    @Test
    public void testDeleteLeavesTheVariablesOfTheCaller() {
        assertStringWithJavet(
                """
                        (function (a) {
                          var b = 1; let c = 2;
                          try { throw 3; } catch (d) {
                            return [eval('delete a'), eval('delete b'), eval('delete c'), eval('delete d'), eval('delete arguments'),
                              (() => eval('delete b'))(), eval('(() => delete b)()'), a, b, c, d].join();
                          }
                        })(0)""",
                """
                        (function named() { return [eval('delete named'), typeof named, eval('delete undeclared')].join(); })()""",
                """
                        (function () {
                          eval('var a = 1; function f() {}');
                          return [eval('delete a'), typeof a, eval('var b = 1; delete b'), (() => eval('delete f'))(), typeof f].join();
                        })()""");
    }

    @Test
    public void testEvalInAFunctionOfTheParameterListDoesNotSeeTheVariablesOfTheBody() {
        assertStringWithJavet("""
                (function (read = () => eval('typeof a'), readLater = eval('() => typeof a')) {
                  eval("var a = 'body'");
                  return [read(), readLater(), typeof a].join();
                })()""", """
                (function (x = eval('var a = 1'), read = () => eval('a'), readLater = eval('() => a')) {
                  eval('var a = 2');
                  return [read(), readLater(), a].join();
                })()""", """
                (function (count = eval('var a = 1; () => a++')) { count(); return [a, count(), a].join(); })()""");
    }

    @Test
    public void testEvalInsideEvalAssignsTheSameVariable() {
        assertStringWithJavet("""
                (function () { eval("var a = 'first'; eval(\\"var a = 'second'\\")"); return a; })()""", """
                (function () { eval("eval(\\"var a = 'inner'\\"); var a;"); return a; })()""", """
                (function () { eval("var a = 1; eval('var b = a + 1; a = 7')"); return [a, b].join(); })()""", """
                (function () { eval("function a() {} eval('a = 2')"); return String(a); })()""",
                """
                        (function () { eval("var a = 1; (() => { a++; })(); [1].forEach(() => { a++; })"); return String(a); })()""");
    }

    @Test
    public void testFunctionBetweenAnEvalAndTheNearestBinding() {
        assertStringWithJavet("""
                (function () {
                  eval("var x = 'far'");
                  const values = (function () {
                    let x = 'near';
                    class C {
                      static field = (() => eval('x'))();
                      static method() { return (() => eval('x'))(); }
                    }
                    const nested = () => () => eval('x += 1; x');
                    return [C.field, C.method(), nested()(), x, (y => (() => eval('delete x'))())()];
                  })();
                  return values.concat(x).join();
                })()""", """
                (function () {
                  eval("var x = 'far'");
                  return (function (x) {
                    for (const y of [1, 2]) { { let x = 'block' + y; var read = () => () => eval('x'); } }
                    return [read()(), (() => () => eval('x'))()()].join();
                  })('parameter') + x;
                })()""");
    }

    @Test
    public void testFunctionsSeeTheVariablesThatEvalCodeDeclaresAroundThem() {
        assertStringWithJavet("""
                (function () {
                  let a = 'outer';
                  const b = 'outer';
                  function inner() {
                    const early = () => a;
                    eval("var a = 'inner'; var b = 1;");
                    const results = [a, early(), (() => () => a)()(), typeof a, (function () { return a; })()];
                    a += '!'; results.push(a);
                    (() => { a += '?'; [a] = [a + '.']; b++; ++b; })();
                    b += 1;
                    results.push(a, ++b, b++, b, delete a, a, (() => delete b)(), b);
                    return results.join();
                  }
                  return [inner(), a, b].join('|');
                })()""", """
                (function () {
                  let a = 1;
                  const count = (function () {
                    eval('0');
                    a++; ++a; a += 1;
                    return [a, (() => { a++; return a; })()].join();
                  })();
                  return [count, a].join('|');
                })()""", """
                (function () {
                  let a = 1;
                  return (function () { eval('var a = 5'); return [++a, a++, a, --a, a--, a].join(); })() + a;
                })()""", """
                (function () {
                  const a = 1;
                  return (function () {
                    eval("var a = 'variable'");
                    (() => { 'use strict'; eval("a = 'strict'"); })();
                    return a;
                  })() + a;
                })()""",
                """
                        (function () {
                          let call = () => 'outer';
                          return (function () { eval('var call = function () { return this === globalThis; }'); return (() => String(call()))(); })();
                        })()""");
    }

    @Test
    public void testNamesThatAreNotInTheSource() {
        assertStringWithJavet("""
                (function (first) {
                  let second = 'second';
                  return (function own() {
                    const third = 'third';
                    return [eval('f\\\\u0069rst'), eval("eval('sec' + 'ond')"), eval("(() => eval('thi' + 'rd'))()"),
                      typeof eval("eval('o' + 'wn')"), eval("(() => \\\\u{74}hird)()"),
                      eval("s\\\\u0065cond += '!'; f\\\\u0069rst = 1"), second, first].join();
                  })();
                })('first')""",
                """
                        (function (name, other) {
                          // A long source.
                          return eval(' '.repeat(5000) + 'name' + ' '.repeat(5000)) + eval('/* other */ typeof othe') + eval('`${other}`');
                        })('name', 'other')""");
    }

    @Test
    public void testNamesThatCannotChange() {
        assertStringWithJavet(
                """
                        (function named() {
                          const a = 1; let b = 1;
                          const results = [];
                          for (const code of ['a = 2', 'a++', '[a] = [2]', 'for (a of [2]);', '(() => { a = 2; })()', "eval('a = 2')",
                            'b = 2', 'named = 2']) {
                            (() => { try { results.push(eval(code)); } catch (e) { results.push(e.message); } })();
                          }
                          return results.concat(a, b, typeof named).join('|');
                        })()""",
                """
                        (function () {
                          const a = 1;
                          return [(() => { eval('var a = 2'); eval('a = 3'); return a; })(), (() => { eval('var a = 2; a = 4'); return a; })(),
                            (function (a) { eval('a = 5'); return a; })(0), a].join();
                        })()""",
                """
                        (function named() {
                          eval('var named = 1');
                          return [(() => { eval('named = 2'); return named; })(), named].join();
                        })()""",
                """
                        (function named() { return (() => { 'use strict'; try { eval('named = 1'); } catch (e) { return e.message; } })(); })()""",
                """
                        (function () {
                          let write;
                          const a = 1;
                          (() => { write = eval('() => { a = 2; }'); })();
                          try { write(); } catch (e) { return e.message + a; }
                        })()""",
                """
                        (() => { class A { method() { try { eval('A = 1'); } catch (e) { return e.message + typeof A; } } }
                          return new A().method(); })()""");
    }

    @Test
    void testPrivateNameOfTheNearestClass() {
        assertStringWithJavet(
                """
                        class A {
                          #a = 1; #b = 1; #c = 1; #d = 1; #e = 1; #f = 1; #g = 1; #h = 1;
                          m() {
                            class B {
                              #a = 2; #b = 2; #c = 2; #d = 2; #e = 2; #f = 2; #g = 2; #h = 2;
                              n() { return eval('[this.#a, this.#b, this.#c, this.#d, this.#e, this.#f, this.#g, this.#h].join()'); }
                            }
                            return [new B().n(), eval('this.#a + this.#h')].join();
                          }
                        }
                        new A().m()""",
                """
                        class A {
                          #q = 4;
                          #r = 6;
                          m(a) {
                            class B {
                              #q = 5;
                              n(b) { return eval('[b.#q, a.#r].join()'); }
                              static in(value) { return eval('#q in value'); }
                            }
                            return [new B().n(new B()), B.in(a), B.in(new B()), eval('this.#q')].join();
                          }
                        }
                        new A().m(new A())""", """
                        class A {
                          #q = 1;
                          m() {
                            const before = () => eval('this.#q');
                            class B { #q = 2; }
                            return [before(), eval('this.#q'), typeof B].join();
                          }
                        }
                        new A().m()""");
    }

    @Test
    public void testTypeofFindsTheNearestBinding() {
        assertStringWithJavet(
                """
                        (function () {
                          var a = 'outer';
                          return [(function a() { return eval('typeof a'); })(), (function () { let a = 1; return eval('typeof a'); })(),
                            (function (a) { return eval('typeof a'); })(null), (function () { eval('var a = 1n'); return eval('typeof a'); })(),
                            (() => eval('typeof a'))()].join();
                        })()""");
    }

    @Test
    public void testUninitializedVariableIsNamed() {
        assertStringWithJavet("""
                (function () {
                  const results = [];
                  for (const read of [() => a, () => typeof a, () => a.b, () => { a++; }, () => eval('a')]) {
                    try { read(); } catch (e) { results.push(e.name + e.message); }
                  }
                  let a = 1;
                  return results.join('|');
                })()""");
    }

    @Test
    public void testVariablesOfEvalCodeInAParameterList() {
        assertStringWithJavet("""
                (function (x = eval("var a = 'list'"), read = () => a, write = value => { a = value; }) {
                  const results = [a, read()];
                  write('written');
                  results.push(a, read(), typeof globalThis.a);
                  return results.join();
                })()""", """
                (function (x = eval("var a = 'list'"), read = () => a) {
                  eval("var a = 'body'");
                  return [a, read()].join();
                })()""", """
                (function (x = eval("var a = 'list'")) {
                  eval('var a');
                  return typeof a;
                })()""",
                """
                        (function (x = eval('function f() { return 5; }'), y = f(), call = () => f()) { return [y, call(), f(), typeof globalThis.f].join(); })()""",
                """
                        (function (read = () => typeof a, x = eval('var a = 1')) { return read(); })()""", """
                        (function (read = () => typeof a) { eval('var a = 1'); return read() + typeof a; })()""",
                """
                        ((x = eval('var a = 1'), read = () => eval('a'), remove = () => delete a) => [read(), remove(), typeof a].join())()""");
    }

    @Test
    void theParameterListAndTheBodyShareAParameterNoEvalShadows() {
        // Until an eval of the body declares a var of its name, a parameter is one binding for the functions of the
        // parameter list and those of the body, before and after the call returns. In the last function only a function
        // the body never creates calls eval, so the call's locals are released as it returns.
        assertStringWithJavet("""
                (function (a = 1, h = () => a) { eval(''); var s = v => a = v; s(5); return '' + h() + a; })()""", """
                (function () {
                  var o = (function (a = 1, h = () => a) { eval(''); var s = v => a = v; return [h, s]; })();
                  o[1](5);
                  return '' + o[0]();
                })()""", """
                (function () {
                  var o = (function (a = 1, h = () => a, k = () => a) {
                    var s = v => a = v;
                    if (false) { (() => eval(''))(); }
                    return [h, s, k];
                  })();
                  var before = o[0]();
                  o[1](5);
                  return '' + before + o[0]() + o[2]();
                })()""");
    }
}
