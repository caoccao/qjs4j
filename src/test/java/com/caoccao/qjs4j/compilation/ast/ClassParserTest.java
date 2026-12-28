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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test class declaration parsing including private fields and static blocks.
 */
public class ClassParserTest {

    @Test
    public void testClassWithExtends() {
        String source = "class Child extends Parent { }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        assertThat(classDeclaration.getId().getName()).isEqualTo("Child");
        assertThat(classDeclaration.getSuperClass()).isNotNull();
        assertThat(classDeclaration.getSuperClass()).isInstanceOf(Identifier.class);
        Identifier parent = (Identifier) classDeclaration.getSuperClass();
        assertThat(parent.getName()).isEqualTo("Parent");
    }

    @Test
    public void testClassWithMethod() {
        String source = "class Counter { increment() { this.count++; } }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        MethodDefinition method = onlyElement(classDeclaration, MethodDefinition.class);
        assertThat(method.getKey()).isInstanceOf(Identifier.class);
        assertThat(((Identifier) method.getKey()).getName()).isEqualTo("increment");
        assertThat(method.isStatic()).isFalse();
        assertThat(method.isPrivate()).isFalse();
    }

    @Test
    public void testClassWithMultipleElements() {
        String source = """
                class Example {
                    #private = 1;
                    public = 2;
                    static shared = 3;

                    constructor() {}

                    #privateMethod() {}

                    static staticMethod() {}

                    static {
                        console.log('init');
                    }
                }
                """;
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        assertThat(classDeclaration.getBody()).hasSize(7);

        // Verify types
        assertThat(classDeclaration.getBody().get(0)).isInstanceOf(PropertyDefinition.class);
        assertThat(classDeclaration.getBody().get(1)).isInstanceOf(PropertyDefinition.class);
        assertThat(classDeclaration.getBody().get(2)).isInstanceOf(PropertyDefinition.class);
        assertThat(classDeclaration.getBody().get(3)).isInstanceOf(MethodDefinition.class);
        assertThat(classDeclaration.getBody().get(4)).isInstanceOf(MethodDefinition.class);
        assertThat(classDeclaration.getBody().get(5)).isInstanceOf(MethodDefinition.class);
        assertThat(classDeclaration.getBody().get(6)).isInstanceOf(StaticBlock.class);
    }

    @Test
    public void testClassWithPrivateField() {
        String source = "class Counter { #count = 0; }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        PropertyDefinition field = onlyElement(classDeclaration, PropertyDefinition.class);
        assertThat(field.getKey()).isInstanceOf(PrivateIdentifier.class);
        assertThat(((PrivateIdentifier) field.getKey()).getName()).isEqualTo("count");
        assertThat(field.getValue()).isNotNull();
        assertThat(field.isStatic()).isFalse();
        assertThat(field.isPrivate()).isTrue();
    }

    @Test
    public void testClassWithPrivateInOperator() {
        String source = "class Counter { #count = 0; has(obj) { return #count in obj; } }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        assertThat(classDeclaration.getBody()).hasSize(2);

        MethodDefinition method = (MethodDefinition) classDeclaration.getBody().get(1);
        ReturnStatement returnStatement = (ReturnStatement) method.getValue().getBody().getBody().get(0);
        BinaryExpression binaryExpression = (BinaryExpression) returnStatement.getArgument();

        assertThat(binaryExpression.getOperator()).isEqualTo(BinaryOperator.IN);
        assertThat(binaryExpression.getLeft()).isInstanceOf(PrivateIdentifier.class);
        assertThat(((PrivateIdentifier) binaryExpression.getLeft()).getName()).isEqualTo("count");
        assertThat(binaryExpression.getRight()).isInstanceOf(Identifier.class);
        assertThat(((Identifier) binaryExpression.getRight()).getName()).isEqualTo("obj");
    }

    @Test
    public void testClassWithPrivateMethods() {
        String source = "class Counter { #inc() { return 1; } static #version() { return 2; } }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        assertThat(classDeclaration.getBody()).hasSize(2);

        MethodDefinition instanceMethod = (MethodDefinition) classDeclaration.getBody().get(0);
        assertThat(instanceMethod.getKey()).isInstanceOf(PrivateIdentifier.class);
        assertThat(((PrivateIdentifier) instanceMethod.getKey()).getName()).isEqualTo("inc");
        assertThat(instanceMethod.isPrivate()).isTrue();
        assertThat(instanceMethod.isStatic()).isFalse();

        MethodDefinition staticMethod = (MethodDefinition) classDeclaration.getBody().get(1);
        assertThat(staticMethod.getKey()).isInstanceOf(PrivateIdentifier.class);
        assertThat(((PrivateIdentifier) staticMethod.getKey()).getName()).isEqualTo("version");
        assertThat(staticMethod.isPrivate()).isTrue();
        assertThat(staticMethod.isStatic()).isTrue();
    }

    @Test
    public void testClassWithPublicField() {
        String source = "class Example { count = 0; }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        PropertyDefinition field = onlyElement(classDeclaration, PropertyDefinition.class);
        assertThat(field.getKey()).isInstanceOf(Identifier.class);
        assertThat(((Identifier) field.getKey()).getName()).isEqualTo("count");
        assertThat(field.getValue()).isNotNull();
        assertThat(field.isStatic()).isFalse();
        assertThat(field.isPrivate()).isFalse();
    }

    @Test
    public void testClassWithStaticBlock() {
        String source = "class Config { static { console.log('init'); } }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        StaticBlock staticBlock = onlyElement(classDeclaration, StaticBlock.class);
        assertThat(staticBlock.getBody()).isNotEmpty();
    }

    @Test
    public void testClassWithStaticField() {
        String source = "class Example { static version = 1; }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        assertThat(classDeclaration.getBody()).hasSize(1);

        PropertyDefinition field = (PropertyDefinition) classDeclaration.getBody().get(0);
        assertThat(((Identifier) field.getKey()).getName()).isEqualTo("version");
        assertThat(field.isStatic()).isTrue();
    }

    @Test
    public void testSimpleClassDeclaration() {
        String source = "class Point { }";
        ClassDeclaration classDeclaration = ParsedScript.statement(source, ClassDeclaration.class);
        assertThat(classDeclaration.getId()).isNotNull();
        assertThat(classDeclaration.getId().getName()).isEqualTo("Point");
        assertThat(classDeclaration.getSuperClass()).isNull();
        assertThat(classDeclaration.getBody()).isEmpty();
    }

    private static <T extends ClassElement> T onlyElement(ClassDeclaration declaration, Class<T> type) {
        assertThat(declaration.getBody()).hasSize(1);
        ClassElement element = declaration.getBody().get(0);
        assertThat(element).isInstanceOf(type);
        return type.cast(element);
    }

}
