package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import java.util.Collections;

public class WithIdentifierResolutionTest extends BaseJavetTest {
    private void assertStringWithTest262Semantics(String expected, String... scripts) {
        // Test262 requires HasProperty in both HasBinding and GetBindingValue.
        // The bundled V8 omits the second check, so it is not the oracle for these cases.
        for (String code : scripts) {
            assertStringValue(resetContext().eval(code), expected);
            assertStringValue(resetContext().eval("'use strict';\n" + code), expected);
        }
    }

    @Test
    public void testABindingInsideAWithStatementComesBeforeItsObject() {
        assertStringWithJavet("""
                (function (object) {
                  const results = [];
                  with (object) {
                    let a = 'let';
                    results.push(a, typeof a, (() => a)(), (() => typeof a)(), (function () { return a; })());
                    a += '!';
                    (() => { a += '?'; })();
                    results.push(a, delete a);
                    with ({ b: 1 }) { results.push(a, b, typeof b); a = 'set'; }
                    results.push(a);
                  }
                  return results.join() + object.a;
                })({ a: 1 })""", """
                (function (object) {
                  const results = [];
                  with (object) {
                    try { throw 'caught'; } catch (a) { results.push(a); }
                    for (const a of ['loop']) { results.push(a, (() => a)()); }
                    { function a() { return 'function'; } results.push(a()); }
                    { class a { static x = typeof a; } results.push(a.x); }
                    switch (1) { case 1: let a = 'switch'; results.push(a); }
                    results.push(((a) => a)('parameter'), (function a() { return typeof a; })());
                  }
                  return results.join() + object.a;
                })({ a: 1 })""", """
                (function (object) {
                  with (object) {
                    const a = 1;
                    const results = [];
                    for (const update of [() => { a++; }, () => { a = 2; }, () => { a += 2; }]) {
                      try { update(); } catch (e) { results.push(e.name); }
                    }
                    try { --a; } catch (e) { results.push(e.name); }
                    return results.join() + a + object.a;
                  }
                })({ a: 5 })""", """
                (function (object) {
                  with ({ a: 'far' }) { let a = 'between'; with (object) { return [a, typeof a, (() => a)()].join(); } }
                })({ b: 1 })""", """
                (function (object) {
                  with (object) { try { a; } catch (e) { return e.name; } let a = 1; }
                })({ a: 1 })""");
    }

    @Test
    public void testABindingOfAFunctionBetweenComesBeforeTheWithObjectsAroundIt() {
        // A with object of a function enclosing the one that binds a name is farther than the binding, an arrow
        // function's arguments binding, the function's it is in, included; one inside that function is nearer.
        assertStringWithJavet("""
                (function f() {
                  with ({ x: 'with' }) { return (function () { var x = 'inner'; return (() => x)(); })(); }
                })()""", """
                (function f() {
                  with ({ x: 'with' }) {
                    return (function () { var x = 'inner'; return (() => { with ({}) { return x; } })(); })();
                  }
                })()""", """
                (function f() {
                  with ({ arguments: 'with' }) { return (function () { return typeof (() => arguments)(); })(); }
                })()""", """
                (function () { with ({ arguments: 1 }) { return String((() => arguments)()); } })()""");
    }

    @Test
    public void testAbruptGetBindingValueHasProperty() {
        assertStringWithTest262Semantics("true|has,get:Symbol(Symbol.unscopables),has", """
                (() => {
                  const log = [];
                  const marker = {};
                  let count = 0;
                  const scope = new Proxy({}, {
                    has(target, key) {
                      if (key !== 'value') return false;
                      log.push('has');
                      if (++count === 2) throw marker;
                      return true;
                    },
                    get(target, key) { log.push('get:' + String(key)); }
                  });
                  try { Function('object', 'outer', "with (object) { return value; }")(scope, null); }
                  catch (e) { return (e === marker) + '|' + log.join(','); }
                  return 'missing error';
                })()
                """, """
                (() => {
                  const log = [];
                  const marker = {};
                  let count = 0;
                  const scope = new Proxy({}, {
                    has(target, key) {
                      if (key !== 'value') return false;
                      log.push('has');
                      if (++count === 2) throw marker;
                      return true;
                    },
                    get(target, key) { log.push('get:' + String(key)); }
                  });
                  try { Function('object', 'outer', "with (object) { return value(); }")(scope, null); }
                  catch (e) { return (e === marker) + '|' + log.join(','); }
                  return 'missing error';
                })()
                """,
                """
                        (() => {
                          const log = [];
                          const marker = {};
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has');
                              if (++count === 2) throw marker;
                              return true;
                            },
                            get(target, key) { log.push('get:' + String(key)); }
                          });
                          try { Function('object', 'outer', "with (object) { return function () { return value; }; }")(scope, null)(); }
                          catch (e) { return (e === marker) + '|' + log.join(','); }
                          return 'missing error';
                        })()
                        """,
                """
                        (() => {
                          const log = [];
                          const marker = {};
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has');
                              if (++count === 2) throw marker;
                              return true;
                            },
                            get(target, key) { log.push('get:' + String(key)); }
                          });
                          try { Function('object', 'outer', "with (object) { return function () { return value(); }; }")(scope, null)(); }
                          catch (e) { return (e === marker) + '|' + log.join(','); }
                          return 'missing error';
                        })()
                        """,
                """
                        (() => {
                          const log = [];
                          const marker = {};
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has');
                              if (++count === 2) throw marker;
                              return true;
                            },
                            get(target, key) { log.push('get:' + String(key)); }
                          });
                          try { Function('object', 'outer', "with (object) { return function () { 'use strict'; return value; }; }")(scope, null)(); }
                          catch (e) { return (e === marker) + '|' + log.join(','); }
                          return 'missing error';
                        })()
                        """,
                """
                        (() => {
                          const log = [];
                          const marker = {};
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has');
                              if (++count === 2) throw marker;
                              return true;
                            },
                            get(target, key) { log.push('get:' + String(key)); }
                          });
                          try { Function('object', 'outer', "with (object) { return function () { 'use strict'; return value(); }; }")(scope, null)(); }
                          catch (e) { return (e === marker) + '|' + log.join(','); }
                          return 'missing error';
                        })()
                        """);
    }

    @Test
    public void testAbruptUnscopablesLookup() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const marker = {};
                  const scope = new Proxy({ value: 7 }, {
                    has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                    get(target, key) {
                      log.push('get:' + String(key));
                      if (key === Symbol.unscopables) throw marker;
                      return target[key];
                    }
                  });
                  try { Function('object', 'outer', "with (object) { return value; }")(scope, null); }
                  catch (e) { return (e === marker) + '|' + log.join(','); }
                  return 'missing error';
                })()
                """,
                """
                        (() => {
                          const log = [];
                          const marker = {};
                          const scope = new Proxy({ value: 7 }, {
                            has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                            get(target, key) {
                              log.push('get:' + String(key));
                              if (key === Symbol.unscopables) throw marker;
                              return target[key];
                            }
                          });
                          try { Function('object', 'outer', "with (object) { return function () { return value; }; }")(scope, null)(); }
                          catch (e) { return (e === marker) + '|' + log.join(','); }
                          return 'missing error';
                        })()
                        """,
                """
                        (() => {
                          const log = [];
                          const marker = {};
                          const scope = new Proxy({ value: 7 }, {
                            has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                            get(target, key) {
                              log.push('get:' + String(key));
                              if (key === Symbol.unscopables) throw marker;
                              return target[key];
                            }
                          });
                          try { Function('object', 'outer', "with (object) { return function () { 'use strict'; return value; }; }")(scope, null)(); }
                          catch (e) { return (e === marker) + '|' + log.join(','); }
                          return 'missing error';
                        })()
                        """);
    }

    @Test
    public void testAWithInANestedFunctionKeepsTheEnclosingWithObjects() {
        // A nested function's own with object does not hide an enclosing function's: each is named for its level in
        // the function nesting, and a call resolved on either has it as the receiver.
        assertStringWithJavet("""
                function g() { with ({ x: 'a' }) { return (function () { with ({ y: 'b' }) { return x + y; } })(); } }
                g()""",
                """
                        function g() { with ({ x: 'a' }) { return (function () { with ({ y: 'b' }) { return (() => x + y)(); } })(); } }
                        g()""",
                """
                        with ({ x: 'a' }) { var r = (function () { with ({ y: 'b' }) { return (() => x + y)(); } })(); }
                        r""",
                """
                        function f() { with ({ x: 'outer' }) { return (function () { with ({ x: 'inner' }) { return x; } })(); } }
                        f()""",
                """
                        function f() {
                          with ({ a: 1 }) { with ({ b: 2 }) { return (function () { with ({ c: 3 }) { return [a, b, c].join(); } })(); } }
                        }
                        f()""",
                """
                        function f() { var o = { x: 1 }; with (o) { (function () { with ({}) { x = 5; } })(); } return String(o.x); }
                        f()""",
                """
                        function f() {
                          with ({ m() { return this.v; }, v: 7 }) { return (function () { with ({ w: 1 }) { return String(m() + w); } })(); }
                        }
                        f()""",
                """
                        function f() {
                          with ({ m() { return this === undefined ? 'undefined' : this.v; }, v: 7 }) {
                            return (function () {
                              var m = function () { return this === undefined || this === globalThis ? 'plain' : 'with'; };
                              with ({ w: 1 }) { return m() + w; }
                            })();
                          }
                        }
                        f()""",
                """
                        function f() { with ({ arguments: 'with' }) { return (function () { with ({ w: 1 }) { return typeof arguments + w; } })(); } }
                        f()""",
                """
                        function g() { return this === globalThis ? 'global' : typeof this; }
                        function f() { with ({ v: 1 }) { return (function () { with ({ w: 1 }) { return g() + w; } })(); } }
                        f()""",
                """
                        function f() {
                          with ({ arguments() { return 'with'; } }) {
                            return (function () { with ({}) { try { return arguments(); } catch (e) { return e.constructor.name; } } })();
                          }
                        }
                        f()""",
                """
                        function f() {
                          with ({ arguments() { return 'with'; } }) {
                            return (function () {
                              return (() => { with ({}) { try { return arguments(); } catch (e) { return e.constructor.name; } } })();
                            })();
                          }
                        }
                        f()""",
                """
                        var r;
                        with ({ arguments() { return this.v; }, v: 'with' }) { r = (() => { with ({}) { return arguments(); } })(); }
                        r""");
    }

    @Test
    public void testBindingDeletedByUnscopablesGetter() {
        assertStringWithTest262Semantics("none|undefined|1;none|undefined|1",
                """
                        (() => [null, {}].map(unscopables => {
                          let count = 0;
                          const outer = { value() { return 'outer'; } };
                          const scope = {
                            value: 7,
                            get [Symbol.unscopables]() {
                              count++;
                              delete this.value;
                              return unscopables;
                            }
                          };
                          let result = 'unchanged';
                          let error = 'none';
                          try { result = String(Function('object', 'outer', "with (outer) { with (object) { return value; } }")(scope, outer)); }
                          catch (e) { error = e.name; }
                          return [error, result, count].join('|');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics("TypeError|unchanged|1;TypeError|unchanged|1",
                """
                        (() => [null, {}].map(unscopables => {
                          let count = 0;
                          const outer = { value() { return 'outer'; } };
                          const scope = {
                            value: 7,
                            get [Symbol.unscopables]() {
                              count++;
                              delete this.value;
                              return unscopables;
                            }
                          };
                          let result = 'unchanged';
                          let error = 'none';
                          try { result = String(Function('object', 'outer', "with (outer) { with (object) { return value(); } }")(scope, outer)); }
                          catch (e) { error = e.name; }
                          return [error, result, count].join('|');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics("none|undefined|1;none|undefined|1",
                """
                        (() => [null, {}].map(unscopables => {
                          let count = 0;
                          const outer = { value() { return 'outer'; } };
                          const scope = {
                            value: 7,
                            get [Symbol.unscopables]() {
                              count++;
                              delete this.value;
                              return unscopables;
                            }
                          };
                          let result = 'unchanged';
                          let error = 'none';
                          try { result = String(Function('object', 'outer', "with (outer) { with (object) { return function () { return value; }; } }")(scope, outer)()); }
                          catch (e) { error = e.name; }
                          return [error, result, count].join('|');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics("TypeError|unchanged|1;TypeError|unchanged|1",
                """
                        (() => [null, {}].map(unscopables => {
                          let count = 0;
                          const outer = { value() { return 'outer'; } };
                          const scope = {
                            value: 7,
                            get [Symbol.unscopables]() {
                              count++;
                              delete this.value;
                              return unscopables;
                            }
                          };
                          let result = 'unchanged';
                          let error = 'none';
                          try { result = String(Function('object', 'outer', "with (outer) { with (object) { return function () { return value(); }; } }")(scope, outer)()); }
                          catch (e) { error = e.name; }
                          return [error, result, count].join('|');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics("ReferenceError|unchanged|1;ReferenceError|unchanged|1",
                """
                        (() => [null, {}].map(unscopables => {
                          let count = 0;
                          const outer = { value() { return 'outer'; } };
                          const scope = {
                            value: 7,
                            get [Symbol.unscopables]() {
                              count++;
                              delete this.value;
                              return unscopables;
                            }
                          };
                          let result = 'unchanged';
                          let error = 'none';
                          try { result = String(Function('object', 'outer', "with (outer) { with (object) { return function () { 'use strict'; return value; }; } }")(scope, outer)()); }
                          catch (e) { error = e.name; }
                          return [error, result, count].join('|');
                        }).join(';'))()
                        """,
                """
                        (() => [null, {}].map(unscopables => {
                          let count = 0;
                          const outer = { value() { return 'outer'; } };
                          const scope = {
                            value: 7,
                            get [Symbol.unscopables]() {
                              count++;
                              delete this.value;
                              return unscopables;
                            }
                          };
                          let result = 'unchanged';
                          let error = 'none';
                          try { result = String(Function('object', 'outer', "with (outer) { with (object) { return function () { 'use strict'; return value(); }; } }")(scope, outer)()); }
                          catch (e) { error = e.name; }
                          return [error, result, count].join('|');
                        }).join(';'))()
                        """);
    }

    @Test
    public void testBlockedNestedLookupAndDelete() {
        assertStringWithJavet(
                """
                        (() => {
                          const outer = { value: 7, method() { return this === outer ? 'outer' : 'wrong'; } };
                          const inner = { value: 9, method() { return 'inner'; },
                            [Symbol.unscopables]: { value: true, method: true } };
                          const log = [];
                          const scope = new Proxy(inner, {
                            has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                            get(target, key, receiver) {
                              log.push('get:' + String(key)); return Reflect.get(target, key, receiver);
                            },
                            deleteProperty(target, key) { log.push('delete:' + key); return Reflect.deleteProperty(target, key); }
                          });
                          const read = Function('object', 'outer', "with (outer) { with (object) { return value; } }")(scope, outer);
                          const call = Function('object', 'outer', "with (outer) { with (object) { return method(); } }")(scope, outer);
                          const deleted = Function('object', 'outer', "with (outer) { with (object) { return delete value; } }")(scope, outer);
                          return [read, call, deleted, 'value' in outer, inner.value, log.join(',')].join('|');
                        })()
                        """,
                """
                        (() => {
                          const outer = { value: 7, method() { return this === outer ? 'outer' : 'wrong'; } };
                          const inner = { value: 9, method() { return 'inner'; },
                            [Symbol.unscopables]: { value: true, method: true } };
                          const log = [];
                          const scope = new Proxy(inner, {
                            has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                            get(target, key, receiver) {
                              log.push('get:' + String(key)); return Reflect.get(target, key, receiver);
                            },
                            deleteProperty(target, key) { log.push('delete:' + key); return Reflect.deleteProperty(target, key); }
                          });
                          const read = Function('object', 'outer', "with (outer) { with (object) { return function () { return value; }; } }")(scope, outer)();
                          const call = Function('object', 'outer', "with (outer) { with (object) { return function () { return method(); }; } }")(scope, outer)();
                          const deleted = Function('object', 'outer', "with (outer) { with (object) { return function () { return delete value; }; } }")(scope, outer)();
                          return [read, call, deleted, 'value' in outer, inner.value, log.join(',')].join('|');
                        })()
                        """);
    }

    @Test
    public void testFunctionsNestedTwiceInsideWithStillResolveThroughIt() {
        // The middle function holds no with object of its own, only the names it inherited; the innermost one
        // inherits them from it.
        assertStringWithJavet("""
                var f = Function('o', "with (o) { return function () { return function () { return x; }; }; }");
                var x = 'global';
                var scope = { x: 'from with' };
                var inner = f(scope)();
                var before = inner();
                scope.x = 'changed';
                delete scope.x;
                [before, inner()].join('|')""");
    }

    @Test
    public void testPropertyDisappearsAfterHasBinding() {
        assertStringWithTest262Semantics(
                "undefined|has,get:Symbol(Symbol.unscopables),has;undefined|has,get:Symbol(Symbol.unscopables),has",
                """
                        (() => [undefined, {}].map(unscopables => {
                          const log = [];
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has'); return ++count === 1;
                            },
                            get(target, key) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : 7;
                            }
                          });
                          let result;
                          try { result = String(Function('object', 'outer', "with (object) { return value; }")(scope, null)); }
                          catch (e) { result = e.name; }
                          return result + '|' + log.join(',');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics(
                "TypeError|has,get:Symbol(Symbol.unscopables),has;TypeError|has,get:Symbol(Symbol.unscopables),has",
                """
                        (() => [undefined, {}].map(unscopables => {
                          const log = [];
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has'); return ++count === 1;
                            },
                            get(target, key) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : 7;
                            }
                          });
                          let result;
                          try { result = String(Function('object', 'outer', "with (object) { return value(); }")(scope, null)); }
                          catch (e) { result = e.name; }
                          return result + '|' + log.join(',');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics(
                "undefined|has,get:Symbol(Symbol.unscopables),has;undefined|has,get:Symbol(Symbol.unscopables),has",
                """
                        (() => [undefined, {}].map(unscopables => {
                          const log = [];
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has'); return ++count === 1;
                            },
                            get(target, key) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : 7;
                            }
                          });
                          let result;
                          try { result = String(Function('object', 'outer', "with (object) { return function () { return value; }; }")(scope, null)()); }
                          catch (e) { result = e.name; }
                          return result + '|' + log.join(',');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics(
                "TypeError|has,get:Symbol(Symbol.unscopables),has;TypeError|has,get:Symbol(Symbol.unscopables),has",
                """
                        (() => [undefined, {}].map(unscopables => {
                          const log = [];
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has'); return ++count === 1;
                            },
                            get(target, key) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : 7;
                            }
                          });
                          let result;
                          try { result = String(Function('object', 'outer', "with (object) { return function () { return value(); }; }")(scope, null)()); }
                          catch (e) { result = e.name; }
                          return result + '|' + log.join(',');
                        }).join(';'))()
                        """);
        assertStringWithTest262Semantics(
                "ReferenceError|has,get:Symbol(Symbol.unscopables),has;ReferenceError|has,get:Symbol(Symbol.unscopables),has",
                """
                        (() => [undefined, {}].map(unscopables => {
                          const log = [];
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has'); return ++count === 1;
                            },
                            get(target, key) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : 7;
                            }
                          });
                          let result;
                          try { result = String(Function('object', 'outer', "with (object) { return function () { 'use strict'; return value; }; }")(scope, null)()); }
                          catch (e) { result = e.name; }
                          return result + '|' + log.join(',');
                        }).join(';'))()
                        """,
                """
                        (() => [undefined, {}].map(unscopables => {
                          const log = [];
                          let count = 0;
                          const scope = new Proxy({}, {
                            has(target, key) {
                              if (key !== 'value') return false;
                              log.push('has'); return ++count === 1;
                            },
                            get(target, key) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : 7;
                            }
                          });
                          let result;
                          try { result = String(Function('object', 'outer', "with (object) { return function () { 'use strict'; return value(); }; }")(scope, null)()); }
                          catch (e) { result = e.name; }
                          return result + '|' + log.join(',');
                        }).join(';'))()
                        """);
    }

    @Test
    public void testReadAndCallTrapOrderAndReceiver() {
        String trace = "7:receiver|has:value,get:Symbol(Symbol.unscopables),has:value,get:value,"
                + "has:method,get:Symbol(Symbol.unscopables),has:method,get:method";
        assertStringWithTest262Semantics(String.join(";", Collections.nCopies(5, trace)), """
                (() => [undefined, null, 42, {}, function () {}].map(unscopables => {
                  const log = [];
                  const target = { value: 7, method() { return this === scope ? 'receiver' : 'wrong'; } };
                  const scope = new Proxy(target, {
                    has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                    get(target, key, receiver) {
                      log.push('get:' + String(key));
                      return key === Symbol.unscopables ? unscopables : Reflect.get(target, key, receiver);
                    }
                  });
                  const read = Function('object', 'outer', "with (object) { return value; }")(scope, null);
                  const call = Function('object', 'outer', "with (object) { return method(); }")(scope, null);
                  return read + ':' + call + '|' + log.join(',');
                }).join(';'))()
                """,
                """
                        (() => [undefined, null, 42, {}, function () {}].map(unscopables => {
                          const log = [];
                          const target = { value: 7, method() { return this === scope ? 'receiver' : 'wrong'; } };
                          const scope = new Proxy(target, {
                            has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                            get(target, key, receiver) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : Reflect.get(target, key, receiver);
                            }
                          });
                          const read = Function('object', 'outer', "with (object) { return function () { return value; }; }")(scope, null)();
                          const call = Function('object', 'outer', "with (object) { return function () { return method(); }; }")(scope, null)();
                          return read + ':' + call + '|' + log.join(',');
                        }).join(';'))()
                        """,
                """
                        (() => [undefined, null, 42, {}, function () {}].map(unscopables => {
                          const log = [];
                          const target = { value: 7, method() { return this === scope ? 'receiver' : 'wrong'; } };
                          const scope = new Proxy(target, {
                            has(target, key) { log.push('has:' + String(key)); return Reflect.has(target, key); },
                            get(target, key, receiver) {
                              log.push('get:' + String(key));
                              return key === Symbol.unscopables ? unscopables : Reflect.get(target, key, receiver);
                            }
                          });
                          const read = Function('object', 'outer', "with (object) { return function () { 'use strict'; return value; }; }")(scope, null)();
                          const call = Function('object', 'outer', "with (object) { return function () { 'use strict'; return method(); }; }")(scope, null)();
                          return read + ':' + call + '|' + log.join(',');
                        }).join(';'))()
                        """);
    }

    @Test
    public void testTheInitializersOfAClassSeeTheWithObject() {
        assertStringWithJavet("""
                (function (object) {
                  with (object) {
                    let block;
                    class Implicit { x = a; static { block = a + (() => a)(); } static y = a; }
                    class Explicit { constructor() {} x = a; }
                    class Derived extends Implicit { z = a; }
                    return [new Implicit().x, block, Implicit.y, new Explicit().x, new Derived().z].join();
                  }
                })({ a: 'with' })""");
    }

    @Test
    public void testTypeofReadsTheWithObject() {
        assertStringWithJavet("""
                (function (objects) {
                  var outer = 1n;
                  const results = [];
                  for (const object of objects) {
                    with (object) {
                      results.push(typeof a, typeof (a), (() => typeof a)(), (function () { return typeof a; })());
                      with ({ near: 1 }) { results.push(typeof a, typeof near, typeof outer, typeof missing); }
                    }
                  }
                  return results.join();
                })([{ a: 'text' }, {}, { a: undefined }, Object.create({ a: 1 }), { get a() { return Symbol(); } },
                  { a: 1, [Symbol.unscopables]: { a: true } }, Object.assign(() => {}, { a() {} }), 'primitive'])""",
                """
                        (function (object) {
                          with (object) {
                            const results = [typeof a === 'undefined', typeof a == 'function', typeof a !== 'string'];
                            class C { static [typeof a] = 1; field = typeof a; static { results.push(typeof a); } static x = typeof a; }
                            results.push(Object.keys(C), new C().field, C.x, ((p = typeof a) => p)(), { m() { return typeof a; } }.m());
                            results.push([...(function* () { yield typeof a; })()], (function () { 'use strict'; return typeof a; })());
                            return results.join();
                          }
                        })({ a: true })""",
                """
                        with ({ a: 'x', get broken() { throw new RangeError('getter'); } }) {
                          let result = typeof a + (() => typeof a)() + typeof missing;
                          try { typeof broken; } catch (e) { result += e.name; }
                          result;
                        }""", """
                        (function () {
                          // The property is gone by the time that typeof reads it.
                          const make = () => ({ a: 1, get [Symbol.unscopables]() { delete this.a; } });
                          const results = [];
                          with (make()) { results.push(typeof a, typeof a); }
                          with (make()) { results.push((function () { 'use strict'; return typeof a; })()); }
                          with (make()) { class C { static [typeof a] = 1; } results.push(Object.keys(C)); }
                          return results.join();
                        })()""");
    }
}
