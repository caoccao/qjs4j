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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSFileSystemModuleLoader;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSString;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Only a call in tail position becomes a tail call.
 * <p>
 * A strict-mode {@code return f()} in a try block was compiled as a tail call, which discarded the frame and its catch
 * handler, so {@code try { return f() } catch (e) {}} let the exception escape. A call in a catch block of a try
 * statement without finally is in tail position and still runs as one; a call where a finally block must run is not.
 */
public class TailCallPositionTest extends BaseJavetTest {
    /** These scripts run with proper tail calls on; where a call must not replace the frame, the result is V8's. */
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader())
                .setProperTailCalls(true).setTemporalEnabled(true));
    }

    @Test
    public void testCalleesThatCannotReplaceTheFrame() {
        // A tail call replaces the frame only for an ordinary bytecode function; class constructors, async and
        // generator functions, native and bound functions are called normally from tail position.
        assertStringWithJavet("""
                'use strict';
                class K {}
                async function af() { return 1; }
                function* gf() { yield 2; }
                function plain(n) { return n * 3; }
                function tailClass() { return K(); }
                function tailAsync() { return af(); }
                function tailGenerator() { return gf(); }
                function tailNative() { return Math.max(4, 1); }
                function tailBound() { return plain.bind(null, 5)(); }
                function tailPlain() { return plain(6); }
                var results = [];
                try { tailClass(); } catch (e) { results.push(e.name + ': ' + e.message); }
                results.push(tailAsync() instanceof Promise, tailGenerator().next().value, tailNative(), tailBound(),
                  tailPlain());
                results.join()""");
    }

    @Test
    public void testCallsInTryStatements() {
        assertStringWithJavet("""
                'use strict';
                function g() { throw new Error('x'); }
                function f() { try { return g(); } catch (e) { return 'caught bytecode'; } }
                function h() { try { return JSON.parse('{'); } catch (e) { return 'caught native'; } }
                const arrow = () => { try { return g(); } catch (e) { return 'caught arrow'; } };
                function nested() { try { if (true) { return g(); } } catch (e) { return 'caught nested'; } }
                function inCatch() { try { throw 1; } catch (e) { return g(); } }
                function outer() { try { return inCatch(); } catch (e) { return 'caught from catch block'; } }
                function conditional(flag) { try { return flag ? g() : 0; } catch (e) { return 'caught conditional'; } }
                function inLoop() { for (const x of [1]) { return g(); } }
                function loopCaller() { try { return inLoop(); } catch (e) { return 'caught loop'; } }
                const log = [];
                function step() { log.push('call'); return 1; }
                function withFinally() { try { return step(); } finally { log.push('finally'); } }
                withFinally();
                [f(), h(), arrow(), nested(), outer(), conditional(true), loopCaller(), log.join()].join('\\n')""");
    }

    @Test
    public void testCallsWhileAResourceIsHeld() {
        // A resource acquired by `using` is disposed after the returned call, so the call cannot replace the frame:
        // in a direct return, a conditional, a comma expression and a nested block.
        assertStringWithJavet(
                """
                        'use strict';
                        const log = [];
                        function value(tag) { log.push('call ' + tag); return tag; }
                        function resource(tag) { return { [Symbol.dispose]() { log.push('disposed ' + tag); } }; }
                        function direct() { using r = resource('direct'); return value('direct'); }
                        function conditional(c) { using r = resource('conditional'); return c ? value('then') : value('else'); }
                        function comma() { using r = resource('comma'); return (log.push('first'), value('comma')); }
                        function nested(c) {
                          using outer = resource('outer');
                          { using inner = resource('inner'); if (c) return value('nested'); }
                          return 0;
                        }
                        function beforeDeclaration(c) { { if (c) return value('early'); using r = resource('late'); } return 0; }
                        direct(); conditional(true); conditional(false); comma(); nested(true); beforeDeclaration(true);
                        log.join()""");
    }

    @Test
    public void testDeepRecursionAfterTryStatementStillUsesTailCalls() {
        // 100,000 frames would overflow without the tail call; V8 has no proper tail calls, so it is not compared.
        assertEvalJavaValue("""
                'use strict';
                function count(n) {
                  try {
                    if (n === 0) throw new Error('done');
                  } catch (e) {
                    return 'bottom';
                  }
                  return count(n - 1);
                }
                count(100000)""", "bottom");
    }

    @Test
    public void testDeepTailCallsAlternateRealms() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            context.getGlobalObject().set("away", foreign.eval("""
                    'use strict';
                    const tag = 'away';
                    function step(n, next) { return n === 0 ? tag : next(n - 1, step); }
                    step
                    """));
            assertEvalString("""
                    'use strict';
                    const tag = 'home';
                    function step(n, next) { return n === 0 ? tag : next(n - 1, step); }
                    [step(20001, away), step(20000, away), tag].join()
                    """, "away,home,home");
        }
    }

    @Test
    public void testReentrantTailCallsReturnToTheirOwnCaller() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            context.getGlobalObject().set("outer", foreign.eval("""
                    'use strict';
                    const tag = 'foreign';
                    function leaf() { return tag; }
                    function inner(callback) { return callback(leaf); }
                    function outer(callback, finish) {
                      const value = inner(callback);
                      return finish(value + ':' + tag);
                    }
                    outer
                    """));
            assertEvalString("""
                    'use strict';
                    const tag = 'home';
                    function callback(leaf) { return leaf(); }
                    function finish(value) { return value + ':' + tag; }
                    function start() { return outer(callback, finish); }
                    start()
                    """, "foreign:foreign:home");
        }
    }

    @Test
    public void testReturnsThatAreNotTailCalls() {
        // An optional call, a spread call and a bare return are not proper tail calls; each returns normally.
        assertStringWithJavet(
                """
                        'use strict';
                        function value(n) { return n + 1; }
                        function optional(o) { return o?.f(1); }
                        function spread(args) { return value(...args); }
                        function bare() { return; }
                        function conditional(c) { return c ? value(2) : 0; }
                        [optional({ f: value }), optional(undefined), spread([3]), bare(), conditional(true), conditional(false)].join()""");
    }

    @Test
    public void testTailCallInAConstructor() {
        // What a constructor returns depends on its this as well as on the result of the call.
        assertStringWithJavet(
                """
                        'use strict';
                        const other = { tag: 'other', none() {}, own() { return { own: 1 }; }, bad() { return 5; } };
                        class A { constructor(x, k) { this.x = x; return other[k](); } }
                        class B extends A { constructor(x, k) { super(x, 'none'); return other[k](); } }
                        class C extends A { constructor(x, k) { super(x, 'none'); return x ? other[k]() : (0, other.none)(); } }
                        class D extends B { constructor(x, k) { super(x, k); return (() => undefined)(); } }
                        const log = [];
                        for (const K of [A, B, C, D]) for (const k of ['none', 'own', 'bad']) for (const x of [0, 1]) {
                          try { const o = new K(x, k); log.push(JSON.stringify(o) + (o instanceof K)); } catch (e) { log.push(e.name); }
                        }
                        log.join()
                        """);
    }

    @Test
    public void testTailCallPreservesLexicalNewTarget() {
        assertStringWithJavet("""
                'use strict';
                function capture() { return () => new.target; }
                function Target() {}
                const arrow = Reflect.construct(capture, [], Target);
                function ordinary() { return new.target; }
                function forward(fn) { return fn(); }
                function fromConstructor(fn) { return forward(fn); }
                [forward(arrow) === Target, new fromConstructor(arrow) === Target,
                  forward(capture()) === undefined, forward(ordinary) === undefined].join()
                """);
    }

    @Test
    public void testTailCallsUseCalleeRealm() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            context.getGlobalObject().set("foreign", foreign.eval("""
                    var tag = 'foreign';
                    const lexical = 'foreign lexical';
                    function receiver() { return this; }
                    function raise() { throw new TypeError(tag); }
                    function capture() { return () => [new.target, tag]; }
                    ({ receiver, raise, arrow: new capture(), capture, global: globalThis, String,
                       read() { return [tag, lexical]; }, TypeError })
                    """));
            JSString pending = new JSString("pending in the foreign realm");
            foreign.setPendingException(pending);
            assertEvalString("""
                    'use strict';
                    var tag = 'caller';
                    const lexical = 'caller lexical';
                    function read() { return foreign.read(); }
                    function invoke(fn) { return fn(); }
                    function fail() { return foreign.raise(); }
                    String.prototype.receiver = foreign.receiver;
                    function boxed() { return 'value'.receiver(); }
                    const result = invoke(foreign.arrow);
                    let error;
                    try { fail(); } catch (e) { error = e; }
                    [read().join(), invoke(foreign.receiver) === foreign.global,
                      result[0] === foreign.capture, result[1], error instanceof foreign.TypeError,
                      error.message, boxed() instanceof foreign.String, tag, lexical].join('|')
                    """, "foreign,foreign lexical|true|true|foreign|true|foreign|true|caller|caller lexical");
            assertThat(foreign.getPendingException()).isSameAs(pending);
        }
    }

    @Test
    public void testTailEvalWithReplacedGlobalEval() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            context.getGlobalObject().set("evaluate", foreign.eval("""
                    var tag = 'foreign';
                    function Capture() {
                      return (n) => [tag, this instanceof Capture, new.target === Capture, n].join();
                    }
                    new Capture()
                    """));
            assertEvalString("""
                    'use strict';
                    var tag = 'caller';
                    function forward() { return eval(42); }
                    const original = globalThis.eval;
                    globalThis.eval = evaluate;
                    try { forward(); } finally { globalThis.eval = original; }
                    """, "foreign,true,true,42");
        }
    }
}
