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
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Compiles assignment targets (destructuring assignment LHS) into bytecode. Dispatches to dedicated compilers for
 * Identifier, MemberExpression, ArrayExpression, and ObjectExpression targets.
 */
final class ExpressionDestructuringAssignmentCompiler {

    private ExpressionDestructuringAssignmentCompiler() {
    }

    private static void assignIdentifier(CompilerContext compilerContext, Identifier id) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // Stack: [value]
        // Assign value to identifier and pop value from stack
        String name = id.getName();
        WithReference reference = WithReference.find(compilerContext, name);
        if (reference != null) {
            reference.emitAssignment();
            return;
        }
        var slot = compilerContext.captureResolver.resolveSlot(name);
        if (slot == null) {
            emitter.emitOpcodeAtom(Opcode.MAKE_VAR_REF, name);
            emitter.emitOpcode(Opcode.ROT3L);
            emitter.emitOpcode(Opcode.PUT_REF_VALUE);
        } else if (slot.functionName()) {
            AssignmentExpressionCompiler.emitFunctionNameStore(compilerContext, slot, name, false);
        } else if (slot.immutable()) {
            slot.emitConstError(emitter, name);
        } else {
            slot.emitCheckedStore(emitter, false, compilerContext.tdzLocals.contains(name));
        }
    }

    static void compile(CompilerContext compilerContext, Expression target) {
        // Stack: [value]
        // Assign value to target and pop value from stack
        if (target instanceof Identifier id) {
            assignIdentifier(compilerContext, id);
        } else if (target instanceof MemberExpression memberExpression) {
            MemberReferenceCompiler.assignDestructured(compilerContext, memberExpression);
        } else if (target instanceof ArrayExpression nestedArray) {
            ArrayDestructuringCompiler.compile(compilerContext, nestedArray);
        } else if (target instanceof ObjectExpression nestedObject) {
            ObjectDestructuringCompiler.compile(compilerContext, nestedObject);
        } else {
            throw new JSSyntaxErrorException("Invalid destructuring assignment target", target.getLocation());
        }
    }

    static void compileFromPreEvaluated(CompilerContext compilerContext, Expression element, int depth) {
        Expression target = element;
        if (element instanceof AssignmentExpression assignment
                && assignment.getOperator() == AssignmentOperator.ASSIGN) {
            target = assignment.getLeft();
            PatternCompiler.emitDefaultValue(compilerContext, assignment.getNamingTarget(), assignment.getRight());
            compilerContext.callSiteNames.useDefaultValue(compilerContext, target, assignment.getRight());
        }
        if (depth == 0) {
            compile(compilerContext, target);
        } else if (target instanceof MemberExpression member) {
            MemberReferenceCompiler.store(compilerContext, member, true);
        } else if (target instanceof Identifier identifier) {
            WithReference.find(compilerContext, identifier.getName()).emitWrite(false);
        }
    }

    static void compileIterationTarget(CompilerContext compilerContext, Expression leftExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (leftExpression instanceof CallExpression) {
            emitter.emitOpcode(Opcode.DROP);
            compilerContext.compileExpression(leftExpression);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitThrowError("Invalid left-hand side in for-loop", BytecodeOperands.THROW_ERROR_REFERENCE);
            return;
        }
        compile(compilerContext, leftExpression);
    }

    /** Return the reference depth below a destructured value before stepping its iterator or reading its property. */
    static int prepare(CompilerContext compilerContext, Expression element) {
        Expression target = element;
        if (element instanceof AssignmentExpression assignment
                && assignment.getOperator() == AssignmentOperator.ASSIGN) {
            target = assignment.getLeft();
        }
        if (target instanceof Identifier identifier) {
            WithReference reference = WithReference.find(compilerContext, identifier.getName());
            if (reference == null) {
                return 0;
            }
            reference.emit();
            return 2;
        }
        return target instanceof MemberExpression member && !member.isOptional()
                ? MemberReferenceCompiler.prepare(compilerContext, member)
                : 0;
    }
}
