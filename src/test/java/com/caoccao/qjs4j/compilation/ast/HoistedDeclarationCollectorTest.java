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
package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.compilation.compiler.BytecodeCompiler;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.vm.Bytecode;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program, function body or class static block built without the parser derives the declarations it hoists from its
 * statements with {@link HoistedDeclarationCollector#collect(List, boolean)}, which drives the collector over them in
 * the order the parser does, so it arrives at what the parser records.
 */
public class HoistedDeclarationCollectorTest extends BaseTest {
    private static final SourceLocation AT = new SourceLocation(1, 1, 0, 0);

    private Bytecode compile(Program program) {
        BytecodeCompiler compiler = new BytecodeCompiler();
        compiler.setContext(context);
        return compiler.compile(program);
    }

    @Test
    public void testBlockedBlockFunctionsGetNoVarBinding() {
        // A direct eval passes the names a binding of its caller's stands in the way of; nothing else blocks any.
        for (Set<String> blocked : Arrays.asList(Set.of("f"), null)) {
            resetContext();
            Compiler.CompileResult result = new Compiler("{ function f() {} }", "blocked.js").setContext(context)
                    .setBlockedAnnexBFunctionNames(blocked).compile(false);
            context.getVirtualMachine().execute(result.function(), context.getGlobalObject(), JSValue.NO_ARGS);
            assertThat(context.getGlobalObject().has(PropertyKey.fromString("f"))).isEqualTo(blocked == null);
        }
        BytecodeCompiler compiler = new BytecodeCompiler();
        compiler.setBlockedAnnexBFunctionNames(null);
        assertThat(compiler.compile(new Program(List.of(), false, false, AT)).getInstructions()).isNotEmpty();
    }

    @Test
    public void testCollectMatchesTheParser() {
        List<String> sources = List.of("""
                var a = 1, [b] = [2];
                { var c; let d; { function f() {} } class E {} }
                if (a) var g; else { function h() {} }
                if (a) function i() {}
                for (var j = 0; j < 0; j++) { function k() {} }
                for (let l = 0; l < 0; l++) { function l() {} function m() {} }
                for (var n in {}) { var o; }
                for (const p of []) { function p() {} }
                for (q in {}) { function q() {} }
                for (;;) break;
                while (0) { function r() {} }
                do { var s; } while (0);
                outer: inner: { function t() {} }
                lbl: function u() {}
                switch (a) { case 1: let v; function w() {} default: { function v() {} function w() {} } }
                try { var x; } catch ([y]) { { function y() {} function z() {} } } finally { var aa; }
                try {} catch (ab) { { function ab() {} } }
                try {} catch { function ac() {} }
                try {} finally { { function ad() {} } }
                with ({}) { function ae() {} }
                let af; { function af() {} }
                class ag {} { function ag() {} }
                { async function ah() {} function* ai() {} }
                """, """
                'use strict';
                var a; { var b; function c() {} }
                """, """
                function outer() {
                  var a;
                  { function b() {} { function b() {} } }
                  { let c; { function c() {} } }
                  switch (0) { case 0: async function d() {} default: { function d() {} } }
                  switch (0) { case 0: function e() {} default: { function e() {} } }
                }
                """);
        for (String source : sources) {
            Program parsed = new Compiler(source, "collect.js").parse(false);
            assertSameDeclarations(HoistedDeclarationCollector.collect(parsed.getBody(), parsed.isStrict()),
                    parsed.getHoistedDeclarations());
            for (Statement statement : parsed.getBody()) {
                if (statement instanceof FunctionDeclaration function) {
                    BlockStatement body = function.getBody();
                    assertSameDeclarations(HoistedDeclarationCollector.collect(body.getBody(), false),
                            body.getHoistedDeclarations());
                }
            }
        }
    }

    @Test
    public void testHandBuiltNodesDeriveTheirDeclarations() {
        // if (false) { var x; } x;
        Program program = new Program(List.of(
                new IfStatement(new Literal(false, AT),
                        new BlockStatement(List.of(variable(VariableKind.VAR, "x")), AT), null, AT),
                new ExpressionStatement(new Identifier("x", AT), AT)), false, false, AT);
        assertThat(names(program.getHoistedDeclarations().varDeclarators())).containsExactly("x");
        assertThat(program.getHoistedDeclarations()).isSameAs(program.getHoistedDeclarations());
        assertThat(program.getGlobalDeclarations().varDeclarations()).containsExactly("x");
        JSBytecodeFunction function = new JSBytecodeFunction(context, new BytecodeCompiler().compile(program),
                "<script>", 0, JSValue.NO_ARGS, null, true, false, false, false, false, null);
        function.setProgram(true);
        assertThat(
                context.getVirtualMachine().execute(function, context.getGlobalObject(), JSValue.NO_ARGS).isUndefined())
                .isTrue();

        // { function f() {} } in a function body, sloppy and then with a "use strict" directive.
        BlockStatement body = new BlockStatement(List.of(new BlockStatement(List.of(function("f")), AT)), AT);
        assertThat(body.getHoistedDeclarations().annexBFunctionNames()).containsExactly("f");
        BlockStatement strictBody = new BlockStatement(List.of(new BlockStatement(List.of(function("f")), AT)), AT);
        strictBody.setHasUseStrictDirective(true);
        assertThat(strictBody.getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
        // Declarations derived from the statements follow the directive; given ones stay as given.
        strictBody.setHasUseStrictDirective(false);
        assertThat(strictBody.getHoistedDeclarations().annexBFunctionNames()).containsExactly("f");
        BlockStatement givenBody = new BlockStatement(List.of(new BlockStatement(List.of(function("f")), AT)), AT,
                HoistedDeclarations.EMPTY);
        givenBody.setHasUseStrictDirective(false);
        assertThat(givenBody.getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);

        // A module is strict mode code however it is built.
        Program module = new Program(List.of(new BlockStatement(List.of(function("f")), AT)), true, false, AT);
        assertThat(module.isStrict()).isTrue();
        assertThat(module.getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);

        // Top-level functions take their place among the vars by source position: unknown is first. A nameless one
        // declares nothing.
        Program positioned = new Program(List.of(variable(VariableKind.VAR, "a"),
                new FunctionDeclaration(new Identifier("b", null), new FunctionParams(List.of(), List.of(), null),
                        new BlockStatement(List.of(), AT), false, false, false, null),
                new FunctionDeclaration(null, new FunctionParams(List.of(), List.of(), null),
                        new BlockStatement(List.of(), AT), false, false, false, AT),
                new LabeledStatement(new Identifier("l", AT), new BlockStatement(List.of(), AT), AT)), false, false,
                AT);
        assertThat(positioned.getGlobalDeclarations().varDeclarations()).containsExactly("b", "a");
        assertThat(positioned.getGlobalDeclarations().functionDeclarations()).containsExactly("b");

        // static { var a; { var b; function c() {} } }
        StaticBlock staticBlock = new StaticBlock(List.of(variable(VariableKind.VAR, "a"),
                new BlockStatement(List.of(variable(VariableKind.VAR, "b"), function("c")), AT)));
        assertThat(names(staticBlock.getHoistedDeclarations().varDeclarators())).containsExactly("a", "b");
        assertThat(staticBlock.getHoistedDeclarations().annexBFunctionNames()).isEmpty();
        assertThat(staticBlock.getHoistedDeclarations()).isSameAs(staticBlock.getHoistedDeclarations());

        assertThat(new BlockStatement(null, AT).getHoistedDeclarations()).isSameAs(HoistedDeclarations.EMPTY);
        assertThat(new Program(List.of(), false, false, AT).getHoistedDeclarations())
                .isSameAs(HoistedDeclarations.EMPTY);
    }

    @Test
    public void testProgramsRebuiltFromParsedStatementsCompileTheSame() {
        for (String source : List.of("""
                if (false) { var x; }
                { function f() {} }
                switch (0) { default: { function g() {} } }
                x;""", """
                let y = 1;
                for (var i of [1]) { var z = i; }
                y + z""")) {
            Program parsed = new Compiler(source, "rebuilt.js").parse(false);
            int[] directEvalCallOffsets = parsed.getDirectEvalCallOffsets();
            for (Program rebuilt : List.of(new Program(parsed.getBody(), false, false, parsed.getLocation()),
                    new Program(parsed.getBody(), false, false, parsed.getLocation(), directEvalCallOffsets),
                    new Program(parsed.getBody(), false, false, parsed.getLocation(), directEvalCallOffsets, null))) {
                assertSameDeclarations(rebuilt.getHoistedDeclarations(), parsed.getHoistedDeclarations());
                assertThat(rebuilt.getGlobalDeclarations()).isEqualTo(parsed.getGlobalDeclarations());
                Bytecode expected = compile(parsed);
                Bytecode actual = compile(rebuilt);
                assertThat(actual.getInstructions()).isEqualTo(expected.getInstructions());
                assertThat(actual.getLocalVarNames()).isEqualTo(expected.getLocalVarNames());
                assertThat(actual.getAtoms()).isEqualTo(expected.getAtoms());
            }
        }
    }

    @Test
    public void testRecordsAndStatementListsCannotBeChangedInPlace() {
        // A record keeps snapshots of the collections it is given.
        List<VariableDeclarator> declarators = new ArrayList<>(variable(VariableKind.VAR, "a").getDeclarations());
        Set<String> functionNames = new LinkedHashSet<>(List.of("z", "a"));
        HoistedDeclarations declarations = new HoistedDeclarations(declarators, functionNames);
        declarators.clear();
        functionNames.clear();
        assertThat(names(declarations.varDeclarators())).containsExactly("a");
        assertThat(declarations.annexBFunctionNames()).containsExactly("z", "a");
        assertThatThrownBy(() -> declarations.varDeclarators().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> declarations.annexBFunctionNames().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(new HoistedDeclarations(List.of(), new HashSet<>()).annexBFunctionNames()).isSameAs(Set.of());

        // The statement lists that decide what a scope hoists are read-only: a changed tree is a new tree.
        Program program = new Compiler("""
                var a;
                switch (a) { case 1: var b; }
                class C { static { var c; } }
                function f() { var d; }""", "lists.js").parse(false);
        SwitchStatement selection = (SwitchStatement) program.getBody().get(1);
        StaticBlock staticBlock = (StaticBlock) ((ClassDeclaration) program.getBody().get(2)).asExpression().getBody()
                .get(0);
        BlockStatement body = ((FunctionDeclaration) program.getBody().get(3)).getBody();
        Statement statement = program.getBody().get(0);
        assertThatThrownBy(() -> program.getBody().set(0, statement)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> body.getBody().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> staticBlock.getBody().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> selection.getCases().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> selection.getCases().get(0).getConsequent().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((VariableDeclaration) statement).getDeclarations().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(new Program(null, false, false, AT).getBody()).isNull();
        assertThat(new StaticBlock(null).getBody()).isNull();
        assertThat(new SwitchStatement(null, null, AT).getCases()).isNull();
        assertThat(new SwitchStatement.SwitchCase(null, null).getConsequent()).isNull();
        assertThat(new VariableDeclaration(null, VariableKind.VAR, AT).getDeclarations()).isNull();
        assertThat(new Program.GlobalDeclarations(Set.of(), Set.of(), Set.of(), Set.of()).annexBFunctionDeclarations())
                .isEmpty();
    }

    private static void assertSameDeclarations(HoistedDeclarations actual, HoistedDeclarations expected) {
        assertThat(actual.varDeclarators()).containsExactlyElementsOf(expected.varDeclarators());
        assertThat(actual.annexBFunctionNames()).containsExactlyElementsOf(expected.annexBFunctionNames());
    }

    private static FunctionDeclaration function(String name) {
        return new FunctionDeclaration(new Identifier(name, AT), new FunctionParams(List.of(), List.of(), null),
                new BlockStatement(List.of(), AT), false, false, false, AT);
    }

    private static List<String> names(List<VariableDeclarator> declarators) {
        List<String> names = new ArrayList<>();
        for (VariableDeclarator declarator : declarators) {
            declarator.collectBoundNames(names);
        }
        return names;
    }

    private static VariableDeclaration variable(VariableKind kind, String... names) {
        return new VariableDeclaration(
                Arrays.stream(names).map(name -> new VariableDeclarator(new Identifier(name, AT), null)).toList(), kind,
                AT);
    }
}
