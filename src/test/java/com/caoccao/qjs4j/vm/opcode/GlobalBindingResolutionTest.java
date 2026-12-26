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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code GET_VAR} and {@code PUT_VAR}: names that no enclosing function binds resolve through the global lexical
 * declarations and then the global object, compared with V8.
 * <p>
 * Only lexically enclosing frames are searched for a captured variable: the running function, and through a direct
 * {@code eval} the code that called it. A caller's captured variable of the same name is not in scope.
 */
public class GlobalBindingResolutionTest extends BaseJavetTest {
    @Test
    public void testACallersCapturedVariableIsNotVisible() {
        assertStringWithJavet("""
                function make() { var x = 'captured'; return function a(f) { x; return f(); }; }
                function viaTypeof() { return typeof x === 'undefined' ? 'no x' : x; }
                function viaRead() { try { return x; } catch (e) { return e.name; } }
                function viaArrow() { return (() => typeof x)(); }
                [make()(viaTypeof), make()(viaRead), make()(viaArrow)].join()""", """
                'use strict';
                function make() { let shared = 1; return function (f) { shared++; return f(); }; }
                function reader() { try { return shared; } catch (e) { return e.constructor.name + ': ' + e.message; } }
                make()(reader)""");
    }

    @Test
    public void testDirectEvalCodeSeesItsCallersCapturedVariables() {
        assertStringWithJavet("""
                var results;
                {
                  class C {
                    field = eval('C');
                    static staticField = eval('C');
                    arrow = () => eval('C');
                  }
                  var D = C;
                  results = [new C().field === C, C.staticField === C, new D().arrow() === D];
                }
                results.join()""", """
                function outer() {
                  var captured = 'outer';
                  return function inner() { return eval('eval("typeof captured + captured")'); };
                }
                outer()()""");
    }

    @Test
    public void testGlobalLexicalBindings() {
        assertStringWithJavet("""
                let counter = 0;
                const limit = 3;
                class Shape {}
                function bump() { counter = counter + 1; return counter < limit; }
                while (bump()) {}
                [counter, limit, typeof Shape, (() => counter * 2)()].join()""");
        assertErrorWithJavet("""
                function early() { return later; }
                early();
                let later = 1;""", """
                function assign() { fixed = 2; }
                const fixed = 1;
                assign();""", """
                typeof inTdz;
                let inTdz = 1;""", """
                function readClass() { return K; }
                readClass();
                class K {}""");
    }

    @Test
    public void testGlobalObjectBindings() {
        assertStringWithJavet("""
                var total = 0;
                function add(n) { total = total + n; return total; }
                add(2); add(3);
                globalThis.fromHost = 'host';
                [total, fromHost, typeof neverDeclared, (function () { return typeof Math.abs; })()].join()""");
        assertErrorWithJavet("""
                'use strict';
                function strictWrite() { undeclaredStrict = 1; }
                strictWrite();""", """
                function readMissing() { return missingEverywhere; }
                readMissing();""");
    }

    @Test
    public void testScriptsShareTheGlobalLexicalScope() {
        // Several scripts in one realm, so asserted directly; the expected values are V8's (node:vm, one context).
        context.eval("""
                function writeLater(v) { later = v; return 'wrote'; }
                function readLater() { return later; }
                function writeConst(v) { fixed = v; }
                function writeOpen(v) { open = v; return open; }""");
        assertThat(context.eval("""
                var r = [];
                try { writeLater(1); } catch (e) { r.push(e.name); }
                try { readLater(); } catch (e) { r.push(e.name); }
                r.join();
                let later = 0;""").toString()).isEqualTo("ReferenceError,ReferenceError");
        assertThat(context.eval("const fixed = 1; let open = 1; [writeOpen(5), open].join()").toString())
                .isEqualTo("5,5");
        assertThat(context.eval("try { writeConst(2); 'no error' } catch (e) { e.name + ': ' + e.message }").toString())
                .isEqualTo("TypeError: Assignment to constant variable.");
        assertThat(context.eval("writeLater(9); [later, readLater()].join()").toString()).isEqualTo("9,9");
    }

    @Test
    public void testScriptsShareTheGlobalLexicalScopeForCompoundAssignments() {
        // Logical assignment writes through PUT_VAR and compound assignment through a reference; V8's results
        // (node:vm, one context).
        context.eval("""
                function orLater(v) { later ||= v; return later; }
                function addLater(v) { later += v; return later; }
                function andFixed(v) { fixed &&= v; }
                function orOpen(v) { open ||= v; return open; }""");
        assertThat(context.eval("""
                var r = [];
                try { orLater(1); } catch (e) { r.push(e.name); }
                try { addLater(1); } catch (e) { r.push(e.name); }
                r.join();
                let later = 0;""").toString()).isEqualTo("ReferenceError,ReferenceError");
        assertThat(context.eval("const fixed = 1; let open = 0; [orOpen(5), open, orLater(7), addLater(1)].join()")
                .toString()).isEqualTo("5,5,7,8");
        assertThat(context.eval("try { andFixed(2); 'no error' } catch (e) { e.name + ': ' + e.message }").toString())
                .isEqualTo("TypeError: Assignment to constant variable.");
    }
}
