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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.math.BigInteger;
import java.util.List;

/**
 * Compiles expression AST nodes into bytecode. Dispatches to specialized expression compilers.
 */
final class ExpressionCompiler {
    private ExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, Expression expression) {
        if (expression instanceof Literal literal) {
            LiteralCompiler.compile(compilerContext, literal);
        } else if (expression instanceof Identifier identifier) {
            IdentifierCompiler.compile(compilerContext, identifier);
        } else if (expression instanceof PrivateIdentifier privateIdentifier) {
            throw new JSCompilerException("undefined private field '#" + privateIdentifier.getName() + "'",
                    privateIdentifier);
        } else if (expression instanceof BinaryExpression binaryExpression) {
            BinaryExpressionCompiler.compile(compilerContext, binaryExpression);
        } else if (expression instanceof UnaryExpression unaryExpression) {
            UnaryExpressionCompiler.compile(compilerContext, unaryExpression);
        } else if (expression instanceof AssignmentExpression assignmentExpression) {
            AssignmentExpressionCompiler.compile(compilerContext, assignmentExpression);
        } else if (expression instanceof ConditionalExpression conditionalExpression) {
            ConditionalCompiler.compile(compilerContext, conditionalExpression);
        } else if (expression instanceof CallExpression callExpression) {
            InvocationCompiler.compile(compilerContext, callExpression);
        } else if (expression instanceof MemberExpression memberExpression) {
            MemberReferenceCompiler.compile(compilerContext, memberExpression);
        } else if (expression instanceof NewExpression newExpression) {
            InvocationCompiler.compile(compilerContext, newExpression);
        } else if (expression instanceof FunctionExpression functionExpression) {
            FunctionCompiler.compile(compilerContext, functionExpression, false);
        } else if (expression instanceof ArrowFunctionExpression arrowExpression) {
            ArrowFunctionExpressionCompiler.compile(compilerContext, arrowExpression);
        } else if (expression instanceof AwaitExpression awaitExpression) {
            AwaitExpressionCompiler.compile(compilerContext, awaitExpression);
        } else if (expression instanceof YieldExpression yieldExpression) {
            YieldExpressionCompiler.compile(compilerContext, yieldExpression);
        } else if (expression instanceof ArrayExpression arrayExpression) {
            ArrayExpressionCompiler.compile(compilerContext, arrayExpression);
        } else if (expression instanceof ObjectExpression objectExpression) {
            ObjectExpressionCompiler.compile(compilerContext, objectExpression);
        } else if (expression instanceof TemplateLiteral templateLiteral) {
            TemplateLiteralCompiler.compile(compilerContext, templateLiteral);
        } else if (expression instanceof TaggedTemplateExpression taggedTemplate) {
            TaggedTemplateExpressionCompiler.compile(compilerContext, taggedTemplate);
        } else if (expression instanceof ClassExpression classExpression) {
            ClassExpressionCompiler.compile(compilerContext, classExpression);
        } else if (expression instanceof SequenceExpression sequenceExpression) {
            SequenceExpressionCompiler.compile(compilerContext, sequenceExpression);
        } else if (expression instanceof ImportExpression importExpression) {
            ImportExpressionCompiler.compile(compilerContext, importExpression);
        }
    }

    /**
     * Compile an expression whose value nobody reads, as an expression statement's or a for loop's update and
     * initializer are. Simple and compound identifier assignments and updates to resolved slots can store without
     * keeping a copy of the value. Each element of a comma expression is compiled the same way. Other expressions are
     * compiled and their values dropped.
     * <p>
     * Stack: (empty) -> (empty)
     */
    static void compileForEffect(CompilerContext compilerContext, Expression expression) {
        if (expression instanceof AssignmentExpression assignment
                && AssignmentExpressionCompiler.compileForEffect(compilerContext, assignment)
                || expression instanceof UnaryExpression unary
                        && UnaryExpressionCompiler.compileUpdateForEffect(compilerContext, unary)) {
            return;
        }
        if (expression instanceof SequenceExpression sequence) {
            List<Expression> elements = sequence.getExpressions();
            for (int i = 0; i < elements.size(); i++) {
                if (i > 0) {
                    compilerContext.callSiteNames.setStatementPosition(elements.get(i));
                }
                compileForEffect(compilerContext, elements.get(i));
            }
            return;
        }
        compilerContext.compileExpression(expression);
        compilerContext.emitter.emitOpcode(Opcode.DROP);
    }

    /** Evaluate the value of a target, which gives an anonymous function its name when it is a variable, or null. */
    static void compileInitializer(CompilerContext compilerContext, Pattern target, Expression initializer) {
        if (target instanceof Identifier identifier) {
            compileNamed(compilerContext, initializer, identifier.getName());
        } else {
            compile(compilerContext, initializer);
        }
    }

    /**
     * Evaluate the value of a variable or property, whose name an anonymous function or class gets (ES2024
     * NamedEvaluation). A class has it before its static fields and blocks run.
     */
    static void compileNamed(CompilerContext compilerContext, Expression value, String name) {
        if (!value.isAnonymousFunction()) {
            compile(compilerContext, value);
        } else if (value instanceof ClassExpression classExpression) {
            ClassExpressionCompiler.compileNamed(compilerContext, classExpression, name);
        } else {
            compile(compilerContext, value);
            compilerContext.emitter.emitOpcodeAtom(Opcode.SET_NAME, name);
        }
    }

    /** {@link #compileNamed} for a property key that is only known when it is evaluated. Stack: key -> key value */
    static void compileNamedByKey(CompilerContext compilerContext, Expression value) {
        if (value instanceof ClassExpression classExpression && value.isAnonymousFunction()) {
            ClassExpressionCompiler.compileNamedByKey(compilerContext, classExpression);
            return;
        }
        compile(compilerContext, value);
        if (value.isAnonymousFunction()) {
            compilerContext.emitter.emitOpcode(Opcode.SET_NAME_COMPUTED);
        }
    }

    /** Evaluate a computed property name and perform ToPropertyKey before evaluating its value. */
    static void compilePropertyKey(CompilerContext compilerContext, Expression key) {
        compile(compilerContext, key);
        compilerContext.emitter.emitOpcode(Opcode.TO_PROPKEY);
    }

    /** The key of a property that is not computed: {@code a} and {@code "a"} are {@code a}, {@code 1e3} is 1000. */
    static String getPropertyName(Expression key) {
        if (key instanceof Identifier identifier) {
            return identifier.getName();
        }
        Object value = ((Literal) key).getValue();
        return value instanceof Number number && !(value instanceof BigInteger)
                ? JSNumber.of(number.doubleValue()).toString()
                : String.valueOf(value);
    }
}
