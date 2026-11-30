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

import com.caoccao.qjs4j.vm.BytecodeOperands;
import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.Opcode;

/**
 * Compiles assignment targets (destructuring assignment LHS) into bytecode. Dispatches to dedicated compilers for
 * Identifier, MemberExpression, ArrayExpression, and ObjectExpression targets.
 */
final class ExpressionDestructuringAssignmentCompiler {

    private ExpressionDestructuringAssignmentCompiler() {
    }

    static void compile(CompilerContext compilerContext, Expression target) {
        // Stack: [value]
        // Assign value to target and pop value from stack
        if (target instanceof Identifier id) {
            IdentifierDestructuringAssignmentCompiler.compile(compilerContext, id);
        } else if (target instanceof MemberExpression memberExpr) {
            MemberReferenceCompiler.assignDestructured(compilerContext, memberExpr);
        } else if (target instanceof ArrayExpression nestedArray) {
            ArrayDestructuringCompiler.compile(compilerContext, nestedArray);
        } else if (target instanceof ObjectExpression nestedObj) {
            ObjectExpressionDestructuringAssignmentCompiler.compile(compilerContext, nestedObj);
        } else {
            throw new JSSyntaxErrorException("Invalid destructuring assignment target", target.getLocation());
        }
    }

    static void compileFromPreEvaluated(CompilerContext compilerContext, Expression element, int depth) {
        Expression target = element;
        if (element instanceof AssignmentExpression assignment
                && assignment.getOperator() == AssignmentOperator.ASSIGN) {
            target = assignment.getLeft();
            PatternCompiler.emitDefaultValue(compilerContext, target instanceof Identifier id ? id.getName() : null,
                    assignment.getRight());
        }
        if (depth == 0) {
            compile(compilerContext, target);
        } else if (target instanceof MemberExpression member) {
            MemberReferenceCompiler.store(compilerContext, member, true);
        }
    }

    static void compileIterationTarget(CompilerContext compilerContext, Expression leftExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (leftExpression instanceof CallExpression) {
            emitter.emitOpcode(Opcode.DROP);
            compilerContext.compileExpression(leftExpression);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitThrowError("invalid assignment left-hand side", BytecodeOperands.THROW_ERROR_REFERENCE);
            return;
        }
        compile(compilerContext, leftExpression);
    }

    /** Return the reference depth below a destructured value before stepping its iterator or reading its property. */
    static int prepare(CompilerContext ctx, Expression element) {
        Expression target = element;
        if (element instanceof AssignmentExpression assignment
                && assignment.getOperator() == AssignmentOperator.ASSIGN) {
            target = assignment.getLeft();
        }
        return target instanceof MemberExpression member && !member.isOptional()
                ? MemberReferenceCompiler.prepare(ctx, member)
                : 0;
    }
}
