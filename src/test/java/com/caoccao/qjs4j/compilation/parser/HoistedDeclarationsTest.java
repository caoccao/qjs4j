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
import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The declarations a function body, class static block or program hoists — its {@code var} declarators and its Annex B
 * block-level functions — are recorded by the parser as it reads them, and the early errors and the compiler use that
 * record instead of walking the statements again.
 * <p>
 * Every behavioural case is compared against V8, except where Test262 requires otherwise.
 */
public class HoistedDeclarationsTest extends BaseJavetTest {
    @Test
    public void testArrowDirectiveMakesTheBodyStrict() {
        assertErrorWithJavet("(() => { 'use strict'; return 010; })()",
                "(() => { 'use strict'; var yield = 1; return yield; })()");
        assertStringWithJavet("(() => { 'use strict'; return function () { return typeof this; }(); })()",
                "String((() => { return 010; })())");
    }

    @Test
    public void testBlockFunctionsHoistPastBlocksBranchesLoopsAndLabels() {
        assertStringWithJavet("(function () { function t() { { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { { function g() {} { function f() {} } } return typeof f + typeof g; } return t(); })()",
                "(function () { function t() { { let x; function f() {} } { let y; } return typeof f; } return t(); })()",
                "(function () { function t() { switch (1) { default: function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { switch (1) { default: { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { switch (1) { case 0: let g; default: { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { for (var i of [1]) { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { for (let i of [1]) { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { var k; for (k in { a: 1 }) { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { var n = 0; while (n++ < 1) { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { try { throw 1; } catch (f) { { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { try { throw 1; } catch { { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { try { throw [1]; } catch ([a]) { { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { { function f() {} } switch (1) { default: let x; } return typeof f; } return t(); })()",
                "(function () { function t() { l: { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { let g = 1; { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { var k; for ([k] in { ab: 1 }) { function f() {} } return typeof f + k; } return t(); })()",
                "(function () { function t() { { { function f() {} } function g() {} } return typeof f + typeof g; } return t(); })()",
                "(function () { function t() { { { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { { var v; x: { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { { function g() {} function h() {} { function f() {} } } return typeof f + typeof g + typeof h; } return t(); })()",
                "(function () { function t() { { let x; let y; { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { let x; class B {} class C {} { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { function g() {} { function f() {} } return typeof f + typeof g; } return t(); })()",
                "(function () { function t() { { function f() {} } for (let i of []) {} try {} catch ([a]) {} return typeof f; } return t(); })()");
        // A function as the whole of an if branch or behind a label is sloppy-mode syntax; V8's strict-mode error is
        // compared as well.
        assertStringWithJavet(
                "(function () { function t() { if (true) function f() { return 'branch'; } return f(); } return t(); })()",
                "(function () { function t() { { l: function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { { l: function g() {} { function f() {} } } return typeof f + typeof g; } return t(); })()");
    }

    @Test
    public void testBlockFunctionsInStrictCodeAreNotRecorded() {
        assertThat(parse("{ function f() {} }").getHoistedDeclarations().annexBFunctionNames()).containsExactly("f");
        assertThat(parse("'use strict'; { function f() {} }").getHoistedDeclarations())
                .isSameAs(HoistedDeclarations.EMPTY);
        assertThat(new Compiler("{ function f() {} }", "hoisted.mjs").parse(true).getHoistedDeclarations())
                .isSameAs(HoistedDeclarations.EMPTY);
        assertThat(functionBody(parse("function t() { 'use strict'; { function f() {} } }")).getHoistedDeclarations())
                .isSameAs(HoistedDeclarations.EMPTY);
        assertThat(functionBody(parse("'use strict'; function t() { { function f() {} } }")).getHoistedDeclarations())
                .isSameAs(HoistedDeclarations.EMPTY);
        assertThat(arrowBody(parse("(() => { { function f() {} } });")).getHoistedDeclarations().annexBFunctionNames())
                .containsExactly("f");
        assertThat(arrowBody(parse("(() => { 'use strict'; { function f() {} } });")).getHoistedDeclarations())
                .isSameAs(HoistedDeclarations.EMPTY);
        assertThat(functionBody(arrowBody(parse("(() => { 'use strict'; function t() { { function f() {} } } });")))
                .getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
        assertThat(functionBody(arrowBody(parse("(() => { function t() { { function f() {} } } });")))
                .getHoistedDeclarations().annexBFunctionNames()).containsExactly("f");
        ClassDeclaration declaration = (ClassDeclaration) parse("class C { static { { function f() {} } } }").getBody()
                .get(0);
        StaticBlock block = (StaticBlock) declaration.asExpression().getBody().get(0);
        assertThat(block.getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
    }

    @Test
    public void testDirectEvalBlockFunctions() {
        assertStringWithJavet("""
                (function () {
                  function t() { eval('{ function f() {} }'); return typeof f; }
                  return t();
                })()""", """
                (function () {
                  function t() { eval('{ function f() {} }'); }
                  t();
                  return typeof f;
                })()""");
        // A block-level function that a binding of the caller's stands in the way of gets no var binding, and its
        // evaluation leaves that binding alone; an explicit var is a SyntaxError.
        assertStringWithJavet(
                "(function () { let f = 12; eval('while (false) { function f() {} }'); return String(f); })()",
                "(function () { let f = 12; eval('{ function f() {} }'); return String(f); })()",
                "(function () { { let f = 12; eval('{ function f() {} }'); } return typeof f; })()",
                "(function () { { let f = 12; eval('{ function f() {} }'); return typeof f + f; } })()",
                "(function () { let f = 1, g = 2; eval('{ function f() {} function g() {} }'); return String(f + g); })()",
                "(function () { let f = 12; try { eval('var f;'); return 'none'; } catch (e) { return e.name; } })()");
    }

    @Test
    public void testFunctionBodyBindingsOfBlockFunctions() {
        // A block-level function's var binding shadows the name of a function expression, and the functions of the
        // body can capture it.
        assertStringWithJavet("(function f() { if (false) { function f() {} } return typeof f; })()",
                "(function f() { if (true) { function f() { return 2; } } return String(f()); })()",
                "(function () { function read() { return f; } { function f() {} } return typeof read(); })()");
    }

    @Test
    public void testGlobalBlockFunctionsAreNonConfigurableInSourceOrder() {
        assertStringWithJavet("""
                { function z() {} function a() {} }
                while (false) { function w() {} }
                do { function d() {} } while (false);
                for (let i of []) { function o() {} }
                try { { function t() {} } } catch (e) { { function c() {} } } finally { { function n() {} } }
                l: { function b() {} }
                switch (0) { default: { function s() {} } }
                with ({}) { function h() {} }
                if (true) { function i() {} }
                Object.getOwnPropertyNames(globalThis)
                  .filter(name => ['z', 'a', 'w', 'd', 'o', 't', 'c', 'n', 'b', 's', 'h', 'i'].includes(name))
                  .map(name => name + (Object.getOwnPropertyDescriptor(globalThis, name).configurable ? '?' : '!'))
                  .join()""", """
                { class f {} { function f() {} } }
                { async function g() {} { function g() {} } }
                switch (0) { case 1: class h {} default: { function h() {} } }
                switch (0) { case 1: function* i() {} default: { function i() {} } }
                for (let j of []) { function j() {} }
                try {} catch ([k]) { { function k() {} } }
                ['f', 'g', 'h', 'i', 'j', 'k'].filter(name => name in globalThis).join()""");
        // The var and function declarations come first, in source order, then the block-level functions.
        assertStringWithJavet("""
                var x1;
                { var x2; }
                function f1() {}
                var x3;
                { function b1() {} }
                function f1() {}
                var x1;
                Object.getOwnPropertyNames(globalThis).filter(name => /^[xfb][0-9]$/.test(name)).join()""", """
                function ordinaryTag() {}
                { function blockTag() {} }
                Object.getOwnPropertyNames(globalThis).filter(name => name.endsWith('Tag')).join()""");
        // Labelled function declarations are sloppy-mode syntax; V8's strict-mode error is compared as well.
        assertStringWithJavet("""
                { l: function f() {} }
                String(Object.getOwnPropertyDescriptor(globalThis, 'f').configurable)""", """
                l: function f() {}
                String(Object.getOwnPropertyDescriptor(globalThis, 'f').configurable)""", """
                var x1;
                l: function f1() {}
                var x2;
                { function b1() {} }
                Object.getOwnPropertyNames(globalThis).filter(name => /^[xfb][0-9]$/.test(name)).join()""");
    }

    @Test
    public void testLexicalDeclarationsStopBlockFunctionHoisting() {
        assertStringWithJavet(
                "(function () { function t() { { let f = 1; { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { { { let f = 1; { function f() {} } } } return typeof f; } return t(); })()",
                "(function () { function t() { switch (1) { case 0: let f; break; default: { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { for (let f of [1]) { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { try { throw [1]; } catch ([f]) { { function f() {} } } return typeof f; } return t(); })()",
                "(function () { function t() { { async function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { let f = 1; { function f() {} } return typeof f; } return t(); })()",
                "(function () { function t() { try { throw [1]; } catch ([a]) { var v = a; } return typeof v; } return t(); })()");
        // A class, async function or generator of an enclosing block or switch stops the inner function from getting
        // a var binding, so reading it throws.
        assertErrorWithJavet("(function () { { class f {} { function f() {} } } return f; })()",
                "(function () { { async function f() {} { function f() {} } } return f; })()",
                "(function () { { function* f() {} { function f() {} } } return f; })()",
                "(function () { switch (0) { case 1: class f {} default: { function f() {} } } return f; })()",
                "(function () { switch (0) { case 1: async function f() {} default: { function f() {} } } return f; })()",
                "(function () { switch (0) { case 1: function* f() {} default: { function f() {} } } return f; })()");
    }

    @Test
    public void testModuleVarDeclarationsNestedInBlocks() {
        moduleMode = true;
        assertModuleResultWithJavet("""
                if (false) { var binding; }
                export { binding };
                globalThis.result = String(binding);""", """
                try { var a = 1; } finally { for (var b of [2]) {} }
                export { a, b as c };
                globalThis.result = String(a + b);""", """
                (class X {});
                if (false) { var X; }
                export { X };
                globalThis.result = String(X);""");
        assertErrorWithJavet("let binding; if (false) { var binding; }", "{ var binding; } let binding;",
                "function f() {} { var f; }", "class C {} try {} finally { var C; }",
                "const [x] = [1]; switch (0) { default: var x; }", "export { binding };",
                "export default class X {} { var X; }", "import { x } from './dep.mjs'; if (false) { var x; }",
                "var x; import { x } from './dep.mjs';");
    }

    @Test
    public void testNestedFunctionShadowedByAnEnclosingBlockFunctionIsNotHoisted() {
        // Test262 (annexB/language/function-code/block-decl-nested-blocks-with-fun-decl.js) requires 1, which V8, by
        // returning 2, does not give: replacing the inner declaration by `var f` would clash with the outer block's
        // lexical `f`, so only the outer one assigns the function's binding.
        assertStringValue(resetContext().eval("""
                (function () {
                  { function f() { return 1; } { function f() { return 2; } } }
                  return String(f());
                })()"""), "1");
        HoistedDeclarations declarations = functionBody(parse("""
                function t() {
                  { function f() {} { function f() {} } }
                  { function g() {} { function g() {} } }
                  { async function h() {} { function h() {} } }
                }""")).getHoistedDeclarations();
        assertThat(declarations.varDeclarators()).isEmpty();
        assertThat(declarations.annexBFunctionNames()).containsExactly("f", "g");
    }

    @Test
    public void testStaticBlocksHoistTheirOwnDeclarations() {
        assertStringWithJavet("""
                let x = 'outer';
                class C { static { this.result = x; if (false) { var x; } } }
                String(C.result)""", """
                let x = 'outer';
                class C { static { this.result = [typeof x, x]; var x = 1; this.result.push(x); } }
                String(C.result)""", """
                class C { static { C.result = typeof f; function f() {} } }
                C.result""", """
                var y = 'outer';
                class C { static { const g = () => y; let y = 1; C.result = g(); } }
                String(C.result)""", """
                var y = 'outer';
                class C { static { const g = () => y; var y = 1; C.result = g(); } }
                String(C.result)""", """
                var y = 'outer';
                class C { static { const g = () => typeof y; class y {} C.result = g(); } }
                C.result""", """
                class C { static { try { C.result = y; } catch (e) { C.result = e.name; } let y = 1; } }
                C.result""", """
                class C { static { var x = 2; this.result = eval('x'); } }
                String(C.result)""", """
                class C { static { this.result = eval('x'); var x = 2; } }
                String(C.result)""", """
                class C { static { var C = 3; this.result = eval('C'); } }
                String(C.result)""");
        ClassDeclaration declaration = (ClassDeclaration) parse("class C { static { var a; { var b; } } }").getBody()
                .get(0);
        StaticBlock block = (StaticBlock) declaration.asExpression().getBody().get(0);
        assertThat(names(block.getHoistedDeclarations().varDeclarators())).containsExactly("a", "b");
    }

    @Test
    public void testTopLevelLabelledFunctionsAreTopLevelFunctions() {
        // Labelled function declarations are sloppy-mode syntax; V8's strict-mode error is compared as well.
        assertStringWithJavet("(function () { var r = typeof f; l: function f() {} return r; })()",
                "(function () { var r = typeof f; l: m: function f() {} return r; })()", """
                        var r = typeof f;
                        l: function f() {}
                        r""");
        assertThat(parse("l: function f() {}").getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
        assertThat(parse("l: function f() {}").getGlobalDeclarations().functionDeclarations()).containsExactly("f");
        // Test262 (language/global-code/script-decl-func-err-non-configurable.js) requires the TypeError of
        // CanDeclareGlobalFunction before the script runs, where V8 raises a SyntaxError.
        assertThatThrownBy(() -> resetContext().eval("label: function undefined() {} 'ran'"))
                .isInstanceOf(JSException.class)
                .hasMessage("TypeError: Identifier 'undefined' has already been declared");
    }

    @Test
    public void testTopLevelLexicalDeclarationsAfterTheBlockStopHoisting() {
        assertStringWithJavet("""
                (function () {
                  function t() {
                    try { { function f() {} } return typeof f; } catch (e) { return e.name; }
                    let f;
                  }
                  return t();
                })()""", """
                (function () {
                  function t() {
                    try { { function f() {} } return typeof f; } catch (e) { return e.name; }
                    class f {}
                  }
                  return t();
                })()""", """
                var r;
                try { { function f() {} } r = typeof f; } catch (e) { r = e.name; }
                let f = 1;
                r + ' ' + typeof globalThis.f""", """
                var r;
                try { { function f() {} } r = typeof f; } catch (e) { r = e.name; }
                class f {}
                r + ' ' + typeof globalThis.f""");
        assertThat(parse("let f; { function f() {} }").getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
    }

    @Test
    public void testVarDeclarationsConflictWithEnclosingLexicalNames() {
        assertErrorWithJavet("{ let x; { var x; } }", "switch (0) { case 0: let x; default: { var x; } }",
                "try {} catch ([x]) { { var x; } }", "for (let x of []) { { var x; } }", "for (let x = 0;;) { var x; }",
                "var x; let y; { var z; } let z;", "var z; let z;", "function f() { let x; if (1) { var x; } }",
                "class S { static { let x; { var x; } } }", "(() => { let x; while (0) { var x; } })");
        assertStringWithJavet("""
                { var a = 1; }
                { let a = 2; }
                switch (0) { case 0: var b = 3; }
                try { throw [4]; } catch ([c]) { var d = c; }
                for (let e of [5]) { var g = e; }
                var h; let i; { var j; } let k;
                '' + a + b + d + g""", """
                class S { static { for (let i of [1]) { S.v = i; } } }
                '' + S.v""");
    }

    @Test
    public void testVarDeclaratorsAndBlockFunctionsAreRecordedInSourceOrderPerScope() {
        Program program = parse("""
                var a;
                { var b; let notVar; }
                if (a) var c; else { var d; }
                for (var e = 0; e < 0; e++) { var f; }
                for (var g in {}) {}
                for (var h of []) {}
                while (0) var i;
                do var j; while (0);
                try { var k; } catch ({ l }) { var m; } finally { var n; }
                switch (0) { case 0: var o; default: var [p, q] = []; }
                label: var r;
                with ({}) var s;
                function inner() { var notOuter; }
                (() => { var notOuterEither; });
                class C { static { var notOuterAtAll; } }
                var t, { u } = {};
                1;
                2;
                3;""");
        assertThat(names(program.getHoistedDeclarations().varDeclarators())).containsExactly("a", "b", "c", "d", "e",
                "f", "g", "h", "i", "j", "k", "m", "n", "o", "p", "q", "r", "s", "t", "u");
        FunctionDeclaration inner = (FunctionDeclaration) program.getBody().get(12);
        assertThat(names(inner.getBody().getHoistedDeclarations().varDeclarators())).containsExactly("notOuter");
        assertThat(parse("{ function z() {} function a() {} } { function m() {} function z() {} }")
                .getHoistedDeclarations().annexBFunctionNames()).containsExactly("z", "a", "m");
        assertThat(parse("let a = 1; { const b = 2; }").getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
    }

    private static BlockStatement arrowBody(Program program) {
        ExpressionStatement statement = (ExpressionStatement) program.getBody().get(0);
        return (BlockStatement) ((ArrowFunctionExpression) statement.getExpression()).getBody();
    }

    private static BlockStatement functionBody(BlockStatement block) {
        return functionBody(block.getBody());
    }

    private static BlockStatement functionBody(List<Statement> statements) {
        for (Statement statement : statements) {
            if (statement instanceof FunctionDeclaration function) {
                return function.getBody();
            }
        }
        throw new AssertionError("no function declaration");
    }

    private static BlockStatement functionBody(Program program) {
        return functionBody(program.getBody());
    }

    private static List<String> names(List<VariableDeclarator> declarators) {
        List<String> names = new ArrayList<>();
        for (VariableDeclarator declarator : declarators) {
            declarator.collectBoundNames(names);
        }
        return names;
    }

    private static Program parse(String source) {
        return new Compiler(source, "hoisted.js").parse(false);
    }
}
