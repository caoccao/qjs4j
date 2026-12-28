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

package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.parser.Parser;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class UsingDeclarationTest {
    @Test
    public void testAwaitUsingDeclarationInModule() {
        Program program = new Parser(new Lexer("await using value = resource;"), true).parse();
        assertThat(program.getBody()).hasSize(1);
        VariableDeclaration declaration = (VariableDeclaration) program.getBody().get(0);
        assertThat(declaration.getKind()).isEqualTo(VariableKind.AWAIT_USING);
        assertThat(declaration.getDeclarations()).hasSize(1);
        assertThat(declaration.getDeclarations().get(0).getId()).isInstanceOf(Identifier.class);
        assertThat(((Identifier) declaration.getDeclarations().get(0).getId()).getName()).isEqualTo("value");
    }

    @Test
    public void testAwaitUsingInAsyncFunction() {
        FunctionDeclaration functionDeclaration = ParsedScript.statement("""
                async function f() {
                    for (await using item of items) {
                        item;
                    }
                }""", FunctionDeclaration.class);
        ForOfStatement forOfStatement = (ForOfStatement) functionDeclaration.getBody().getBody().get(0);
        assertThat(((VariableDeclaration) forOfStatement.getLeft()).getKind()).isEqualTo(VariableKind.AWAIT_USING);
        assertThat(forOfStatement.isAsync()).isFalse();
    }

    @Test
    public void testAwaitUsingRejectedInScript() {
        assertThatThrownBy(() -> new Parser(new Lexer("await using value = resource;")).parse())
                .isInstanceOf(JSSyntaxErrorException.class);
    }

    @Test
    public void testForOfUsingDeclaration() {
        ForOfStatement forOfStatement = ParsedScript.statement("""
                for (using item of items) {
                    item;
                }""", ForOfStatement.class);
        VariableDeclaration leftDeclaration = (VariableDeclaration) forOfStatement.getLeft();
        assertThat(leftDeclaration.getKind()).isEqualTo(VariableKind.USING);
        assertThat(leftDeclaration.getDeclarations()).hasSize(1);
        assertThat(leftDeclaration.getDeclarations().get(0).getId()).isInstanceOf(Identifier.class);
        assertThat(leftDeclaration.getDeclarations().get(0).getInitializer()).isNull();
    }

    @Test
    public void testUsingDeclarationRejectsPatterns() {
        assertThatThrownBy(() -> new Parser(new Lexer("using { x } = obj;"), true).parse())
                .isInstanceOf(JSSyntaxErrorException.class);
        ExpressionStatement expressionStatement = ParsedScript.statement("using [ y ] = arr;",
                ExpressionStatement.class);
        assertThat(expressionStatement.getExpression()).isInstanceOf(AssignmentExpression.class);
        AssignmentExpression assignmentExpression = (AssignmentExpression) expressionStatement.getExpression();
        assertThat(assignmentExpression.getLeft()).isInstanceOf(MemberExpression.class);
        assertThatThrownBy(() -> new Parser(new Lexer("using value = obj, { x } = obj;"), true).parse())
                .isInstanceOf(JSSyntaxErrorException.class);
    }

    @Test
    public void testUsingDeclarationsRejectedInScript() {
        assertThatThrownBy(() -> ParsedScript.parse("using value = resource;"))
                .isInstanceOf(JSSyntaxErrorException.class).hasMessageContaining("Unexpected identifier 'value'");
        assertThat(ParsedScript.statement("{ using value = resource; }", BlockStatement.class).getBody()).hasSize(1);
    }

    @Test
    public void testUsingDeclarationWithSimpleBinding() {
        Program program = new Parser(new Lexer("using value = resource;"), true).parse();
        VariableDeclaration declaration = ParsedScript.statement(program, VariableDeclaration.class);
        assertThat(declaration.getKind()).isEqualTo(VariableKind.USING);
        assertThat(declaration.getDeclarations()).hasSize(1);
        assertThat(declaration.getDeclarations().get(0).getId()).isInstanceOf(Identifier.class);
        assertThat(((Identifier) declaration.getDeclarations().get(0).getId()).getName()).isEqualTo("value");
        assertThat(declaration.getDeclarations().get(0).getInitializer()).isInstanceOf(Identifier.class);
    }

    @Test
    public void testUsingIdentifierExpressionIsNotDeclaration() {
        ExpressionStatement expressionStatement = ParsedScript.statement("using = 1;", ExpressionStatement.class);
        assertThat(expressionStatement.getExpression()).isInstanceOf(AssignmentExpression.class);
        AssignmentExpression assignmentExpression = (AssignmentExpression) expressionStatement.getExpression();
        assertThat(assignmentExpression.getLeft()).isInstanceOf(Identifier.class);
        assertThat(((Identifier) assignmentExpression.getLeft()).getName()).isEqualTo("using");
    }
}
