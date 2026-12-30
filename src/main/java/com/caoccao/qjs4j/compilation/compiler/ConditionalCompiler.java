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

import com.caoccao.qjs4j.compilation.ast.ASTNode;
import com.caoccao.qjs4j.compilation.ast.BinaryExpression;
import com.caoccao.qjs4j.compilation.ast.BinaryOperator;
import com.caoccao.qjs4j.compilation.ast.ConditionalExpression;
import com.caoccao.qjs4j.compilation.ast.Expression;
import com.caoccao.qjs4j.compilation.ast.FunctionDeclaration;
import com.caoccao.qjs4j.compilation.ast.IfStatement;
import com.caoccao.qjs4j.compilation.ast.Literal;
import com.caoccao.qjs4j.compilation.ast.Statement;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.math.BigInteger;

/**
 * Compiles conditional expressions and statements.
 */
final class ConditionalCompiler {
    private ConditionalCompiler() {
    }

    static void compile(CompilerContext compilerContext, ConditionalExpression conditionalExpression) {
        compilerContext.pushState();
        compilerContext.emitTailCalls = false;
        int other = compileJumpIfFalse(compilerContext, conditionalExpression.getTest());
        compilerContext.popState();
        compileBranches(compilerContext, other, conditionalExpression.getConsequent(),
                conditionalExpression.getAlternate());
    }

    static void compile(CompilerContext compilerContext, IfStatement ifStatement) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // In strict mode, function declarations are not allowed as direct body of if/else
        // (they must be at top level or inside a block). Per ES2024 B.3.3 Note.
        if (compilerContext.strictMode) {
            if (ifStatement.getConsequent() instanceof FunctionDeclaration
                    || ifStatement.getAlternate() instanceof FunctionDeclaration) {
                throw new JSSyntaxErrorException(
                        "In strict mode code, functions can only be declared at top level or inside a block.",
                        ifStatement.getLocation());
            }
        }

        if (compilerContext.evalReturnLocalIndex >= 0) {
            // IfStatement completion defaults to undefined before branch evaluation.
            // Branch statements that produce a completion value overwrite this slot.
            emitter.emitUndefinedLocal(compilerContext.evalReturnLocalIndex);
        }

        int other = compileJumpIfFalse(compilerContext, ifStatement.getTest());
        compileBranches(compilerContext, other, ifStatement.getConsequent(), ifStatement.getAlternate());
    }

    private static void compileBranch(CompilerContext compilerContext, ASTNode branch) {
        if (branch instanceof Statement statement) {
            compileImplicitBlockStatement(compilerContext, statement);
        } else {
            compilerContext.compileExpression((Expression) branch);
        }
    }

    private static void compileBranches(CompilerContext compilerContext, int other, ASTNode consequent,
            ASTNode alternate) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compileBranch(compilerContext, consequent);
        if (alternate != null) {
            other = emitter.beginAlternate(other);
            compileBranch(compilerContext, alternate);
        }
        emitter.patchJumpToHere(other);
    }

    /**
     * Compile a statement that may be a bare function declaration in sloppy mode. Per ES2024 B.3.3, function
     * declarations in if-statement positions are treated as if wrapped in a block. This ensures the function binding is
     * block-scoped and does not overwrite outer let/const bindings when Annex B is skipped.
     */
    private static void compileImplicitBlockStatement(CompilerContext compilerContext, Statement statement) {
        if (statement instanceof FunctionDeclaration functionDeclaration && functionDeclaration.getId() != null) {
            // Per ES2024 B.3.3, function declarations in if-statement positions
            // are treated as if wrapped in a block scope.
            compilerContext.scopeManager.enterScope();
            StatementCompiler.declareBlockFunctionName(compilerContext, functionDeclaration.getId().getName());
            FunctionDeclarationCompiler.compile(compilerContext, functionDeclaration);
            UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
            compilerContext.scopeManager.exitScope();
        } else {
            StatementCompiler.compileNestedStatement(compilerContext, statement);
        }
    }

    /** Emit the test once, returning the jump to patch to the false branch. */
    static int compileJumpIfFalse(CompilerContext compilerContext, Expression test) {
        if (test instanceof BinaryExpression comparison
                && (comparison.getOperator() == BinaryOperator.STRICT_EQ
                        || comparison.getOperator() == BinaryOperator.STRICT_NE)
                && isZero(comparison.getRight()) && comparison.getLeft() instanceof BinaryExpression operation
                && producesInteger(operation)) {
            // The only falsy integer is zero. Keep the operation itself, including all conversions and errors.
            compilerContext.compileExpression(operation);
            return compilerContext.emitter
                    .emitJump(comparison.getOperator() == BinaryOperator.STRICT_EQ ? Opcode.IF_TRUE : Opcode.IF_FALSE);
        }
        compilerContext.compileExpression(test);
        return compilerContext.emitter.emitJump(Opcode.IF_FALSE);
    }

    private static boolean isZero(Expression expression) {
        Number number = numberLiteral(expression);
        return number != null && number.doubleValue() == 0;
    }

    private static Number numberLiteral(Expression expression) {
        return expression instanceof Literal literal && literal.getValue() instanceof Number number
                && !(number instanceof BigInteger) ? number : null;
    }

    private static boolean producesInteger(BinaryExpression operation) {
        // With a Number operand, a bitwise operation returns an integer Number or throws, even for mixed BigInts.
        return switch (operation.getOperator()) {
            case BIT_AND, BIT_OR, BIT_XOR, LSHIFT, RSHIFT ->
                numberLiteral(operation.getLeft()) != null || numberLiteral(operation.getRight()) != null;
            case URSHIFT -> true;
            default -> false;
        };
    }
}
