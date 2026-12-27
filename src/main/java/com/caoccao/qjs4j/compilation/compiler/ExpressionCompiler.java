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

    static void compile(CompilerContext compilerContext, Expression expr) {
        if (expr instanceof Literal literal) {
            LiteralCompiler.compile(compilerContext, literal);
        } else if (expr instanceof Identifier identifier) {
            IdentifierCompiler.compile(compilerContext, identifier);
        } else if (expr instanceof PrivateIdentifier privateIdentifier) {
            throw new JSCompilerException("undefined private field '#" + privateIdentifier.getName() + "'",
                    privateIdentifier);
        } else if (expr instanceof BinaryExpression binExpr) {
            BinaryExpressionCompiler.compile(compilerContext, binExpr);
        } else if (expr instanceof UnaryExpression unaryExpr) {
            UnaryExpressionCompiler.compile(compilerContext, unaryExpr);
        } else if (expr instanceof AssignmentExpression assignExpr) {
            AssignmentExpressionCompiler.compile(compilerContext, assignExpr);
        } else if (expr instanceof ConditionalExpression condExpr) {
            ConditionalCompiler.compile(compilerContext, condExpr);
        } else if (expr instanceof CallExpression callExpr) {
            InvocationCompiler.compile(compilerContext, callExpr);
        } else if (expr instanceof MemberExpression memberExpr) {
            MemberReferenceCompiler.compile(compilerContext, memberExpr);
        } else if (expr instanceof NewExpression newExpr) {
            InvocationCompiler.compile(compilerContext, newExpr);
        } else if (expr instanceof FunctionExpression functionExpression) {
            FunctionCompiler.compile(compilerContext, functionExpression, false);
        } else if (expr instanceof ArrowFunctionExpression arrowExpr) {
            ArrowFunctionExpressionCompiler.compile(compilerContext, arrowExpr);
        } else if (expr instanceof AwaitExpression awaitExpr) {
            AwaitExpressionCompiler.compile(compilerContext, awaitExpr);
        } else if (expr instanceof YieldExpression yieldExpr) {
            YieldExpressionCompiler.compile(compilerContext, yieldExpr);
        } else if (expr instanceof ArrayExpression arrayExpr) {
            ArrayExpressionCompiler.compile(compilerContext, arrayExpr);
        } else if (expr instanceof ObjectExpression objExpr) {
            ObjectExpressionCompiler.compile(compilerContext, objExpr);
        } else if (expr instanceof TemplateLiteral templateLiteral) {
            TemplateLiteralCompiler.compile(compilerContext, templateLiteral);
        } else if (expr instanceof TaggedTemplateExpression taggedTemplate) {
            TaggedTemplateExpressionCompiler.compile(compilerContext, taggedTemplate);
        } else if (expr instanceof ClassExpression classExpr) {
            ClassExpressionCompiler.compile(compilerContext, classExpr);
        } else if (expr instanceof SequenceExpression seqExpr) {
            SequenceExpressionCompiler.compile(compilerContext, seqExpr);
        } else if (expr instanceof ImportExpression importExpr) {
            ImportExpressionCompiler.compile(compilerContext, importExpr);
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
    static void compileForEffect(CompilerContext compilerContext, Expression expr) {
        if (expr instanceof AssignmentExpression assignment
                && AssignmentExpressionCompiler.compileForEffect(compilerContext, assignment)
                || expr instanceof UnaryExpression unary
                        && UnaryExpressionCompiler.compileUpdateForEffect(compilerContext, unary)) {
            return;
        }
        if (expr instanceof SequenceExpression sequence) {
            List<Expression> elements = sequence.getExpressions();
            for (int i = 0; i < elements.size(); i++) {
                if (i > 0) {
                    compilerContext.callSiteNames.setStatementPosition(elements.get(i));
                }
                compileForEffect(compilerContext, elements.get(i));
            }
            return;
        }
        compilerContext.compileExpression(expr);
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
        } else if (value instanceof ClassExpression classExpr) {
            ClassExpressionCompiler.compileNamed(compilerContext, classExpr, name);
        } else {
            compile(compilerContext, value);
            compilerContext.emitter.emitOpcodeAtom(Opcode.SET_NAME, name);
        }
    }

    /** {@link #compileNamed} for a property key that is only known when it is evaluated. Stack: key -> key value */
    static void compileNamedByKey(CompilerContext compilerContext, Expression value) {
        if (value instanceof ClassExpression classExpr && value.isAnonymousFunction()) {
            ClassExpressionCompiler.compileNamedByKey(compilerContext, classExpr);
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
