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
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Handles compilation of assignment expressions.
 */
final class AssignmentExpressionCompiler {
    private AssignmentExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, AssignmentExpression assignmentExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Expression left = assignmentExpression.getLeft();
        AssignmentOperator operator = assignmentExpression.getOperator();

        if (operator == AssignmentOperator.LOGICAL_AND_ASSIGN || operator == AssignmentOperator.LOGICAL_OR_ASSIGN
                || operator == AssignmentOperator.NULLISH_ASSIGN) {
            compileLogicalAssignment(compilerContext, assignmentExpression);
            return;
        }

        if (left instanceof CallExpression) {
            compilerContext.compileExpression(left);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitThrowError("Invalid left-hand side in assignment", BytecodeOperands.THROW_ERROR_REFERENCE);
            // It never runs, but it can have early errors.
            compilerContext.compileExpression(assignmentExpression.getRight());
            return;
        }

        if (left instanceof Identifier identifier) {
            compileIdentifierAssignmentExpression(compilerContext, assignmentExpression, identifier, true);
            return;
        }

        if (left instanceof MemberExpression member) {
            compileMemberAssignment(compilerContext, member, operator, assignmentExpression.getRight());
            return;
        }
        if (left instanceof ArrayExpression arrayExpression) {
            compilerContext.callSiteNames.compileIterable(compilerContext, assignmentExpression.getRight(),
                    CallSiteNames.Role.ITERATION);
            emitter.emitOpcode(Opcode.DUP);
            compilerContext.arrayPatternSite = compilerContext.callSiteNames.describeAssignedArray(compilerContext,
                    assignmentExpression);
            ArrayDestructuringCompiler.compile(compilerContext, arrayExpression);
        } else if (left instanceof ObjectExpression objectExpression) {
            compilerContext.compileExpression(assignmentExpression.getRight());
            emitter.emitOpcode(Opcode.DUP);
            compilerContext.objectPatternSource = new CallSiteNames.PatternSource(
                    CallPrinter.print(assignmentExpression.getRight()), null, false);
            ObjectDestructuringCompiler.compile(compilerContext, objectExpression);
        }
    }

    /** Evaluate what is assigned. Stack: -> value, or, for a compound assignment, old value -> value */
    private static void compileAssignmentValue(CompilerContext compilerContext,
            AssignmentExpression assignmentExpression) {
        AssignmentOperator operator = assignmentExpression.getOperator();
        if (operator == AssignmentOperator.ASSIGN) {
            ExpressionCompiler.compileInitializer(compilerContext, assignmentExpression.getNamingTarget(),
                    assignmentExpression.getRight());
        } else {
            compilerContext.compileExpression(assignmentExpression.getRight());
            emitCompoundOperator(compilerContext, operator);
        }
    }

    /**
     * Assign to a local or captured binding directly, as QuickJS's {@code optimize_scope_make_ref} rewrites
     * {@code scope_make_ref ... put_ref_value} into {@code get_loc ... set_loc}.
     * <p>
     * Such an assignment builds no reference object — a {@code JSObject} with an accessor property backed by two new
     * native functions — and does not go through {@code GET_REF_VALUE}/{@code PUT_REF_VALUE}. Without a direct
     * {@code eval} or a {@code with} in scope, a binding the compiler resolved to a slot cannot be redirected while the
     * right-hand side runs, so the slot is read and written in place; the {@code _CHECK} forms keep the temporal dead
     * zone: a compound assignment fails reading, a plain one fails writing, after the right-hand side, as the
     * specification orders it. (A sloppy direct eval in the right-hand side can declare a nearer binding, and the
     * assignment must still go to the one resolved first, so code that may contain one keeps references.)
     * <p>
     * Stack: (empty) -> value if keepValue, otherwise (empty)
     */
    private static void compileDirectBindingAssignment(CompilerContext compilerContext,
            AssignmentExpression assignmentExpression, String name, CaptureResolver.CaptureSource slot,
            boolean keepValue) {
        // A local whose name no lexical binding of this function has is a var or a parameter, which has no temporal
        // dead zone: as a read of it is, the assignment is unchecked. A captured binding is always checked.
        boolean checked = !slot.isLocal() || compilerContext.tdzLocals.contains(name);
        if (assignmentExpression.getOperator() != AssignmentOperator.ASSIGN) {
            slot.emitRead(compilerContext.emitter, checked);
        }
        compileAssignmentValue(compilerContext, assignmentExpression);
        slot.emitCheckedStore(compilerContext.emitter, keepValue, checked);
    }

    /**
     * Compile an identifier assignment whose result is unused. Both direct stores and reference stores can consume the
     * assigned value without leaving a copy on the stack.
     * <p>
     * Stack: (empty) -> (empty) when it returns true; nothing is emitted when it returns false
     *
     * @return true when compiled; false when the assignment is of another kind, for the caller to compile it and drop
     *         its value
     */
    static boolean compileForEffect(CompilerContext compilerContext, AssignmentExpression assignmentExpression) {
        AssignmentOperator operator = assignmentExpression.getOperator();
        if (operator == AssignmentOperator.LOGICAL_AND_ASSIGN || operator == AssignmentOperator.LOGICAL_OR_ASSIGN
                || operator == AssignmentOperator.NULLISH_ASSIGN
                || !(assignmentExpression.getLeft() instanceof Identifier identifier)) {
            return false;
        }
        compileIdentifierAssignmentExpression(compilerContext, assignmentExpression, identifier, false);
        return true;
    }

    private static void compileIdentifierAssignmentExpression(CompilerContext compilerContext,
            AssignmentExpression assignmentExpression, Identifier identifier, boolean keepValue) {
        BytecodeEmitter emitter = compilerContext.emitter;
        String name = identifier.getName();
        AssignmentOperator operator = assignmentExpression.getOperator();
        WithReference reference = WithReference.find(compilerContext, name);
        if (reference != null) {
            reference.emit();
            if (operator != AssignmentOperator.ASSIGN) {
                reference.emitRead();
            }
            compileAssignmentValue(compilerContext, assignmentExpression);
            reference.emitWrite(keepValue);
            return;
        }
        var slot = compilerContext.captureResolver.resolveSlot(name);
        if (slot != null && slot.functionName()) {
            if (operator != AssignmentOperator.ASSIGN) {
                slot.emitRead(emitter, false);
            }
            compileAssignmentValue(compilerContext, assignmentExpression);
            emitFunctionNameStore(compilerContext, slot, name, keepValue);
            return;
        }
        if (slot != null && slot.immutable()) {
            if (operator != AssignmentOperator.ASSIGN) {
                slot.emitRead(emitter, true);
            }
            compileAssignmentValue(compilerContext, assignmentExpression);
            slot.emitConstError(emitter, name);
            return;
        }
        if (slot != null && !compilerContext.mayContainDirectEval) {
            compileDirectBindingAssignment(compilerContext, assignmentExpression, name, slot, keepValue);
            return;
        }

        emitIdentifierReference(compilerContext, name);
        if (operator != AssignmentOperator.ASSIGN) {
            emitter.emitOpcode(Opcode.GET_REF_VALUE);
        }

        compileAssignmentValue(compilerContext, assignmentExpression);
        // QuickJS folds INSERT3, PUT_REF_VALUE, DROP into PUT_REF_VALUE when the result is unused.
        if (keepValue) {
            emitter.emitOpcode(Opcode.INSERT3);
        }
        emitter.emitOpcode(Opcode.PUT_REF_VALUE);
    }

    private static void compileLogicalAssignment(CompilerContext compilerContext,
            AssignmentExpression assignmentExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Expression left = assignmentExpression.getLeft();
        AssignmentOperator operator = assignmentExpression.getOperator();
        boolean privateMemberAssignment = false;
        WithReference reference = left instanceof Identifier id
                ? WithReference.find(compilerContext, id.getName())
                : null;

        int depthLvalue;
        if (reference != null) {
            depthLvalue = 2;
            reference.emit();
            reference.emitRead();
        } else if (left instanceof Identifier id) {
            depthLvalue = 0;
            String name = id.getName();
            IdentifierCompiler.emitBindingRead(compilerContext, name, WithBindingCompiler.READ);
        } else if (left instanceof MemberExpression member) {
            depthLvalue = MemberReferenceCompiler.readForAssignment(compilerContext, member, true);
            privateMemberAssignment = !member.getObject().isSuperIdentifier() && !member.isComputed()
                    && member.getProperty() instanceof PrivateIdentifier;
        } else {
            throw new JSCompilerException("Invalid left-hand side in assignment", assignmentExpression);
        }

        emitter.emitOpcode(Opcode.DUP);

        int jumpToCleanup;
        if (operator == AssignmentOperator.NULLISH_ASSIGN) {
            emitter.emitOpcode(Opcode.IS_UNDEFINED_OR_NULL);
            jumpToCleanup = emitter.emitJump(Opcode.IF_FALSE);
        } else if (operator == AssignmentOperator.LOGICAL_OR_ASSIGN) {
            jumpToCleanup = emitter.emitJump(Opcode.IF_TRUE);
        } else {
            jumpToCleanup = emitter.emitJump(Opcode.IF_FALSE);
        }

        emitter.emitOpcode(Opcode.DROP);
        ExpressionCompiler.compileInitializer(compilerContext, assignmentExpression.getNamingTarget(),
                assignmentExpression.getRight());

        if (depthLvalue == 1) {
            emitter.emitOpcode(Opcode.SWAP);
        }
        if (privateMemberAssignment) {
            emitter.emitOpcode(Opcode.SWAP);
        }

        if (reference != null) {
            reference.emitWrite(true);
        } else if (left instanceof Identifier id) {
            String name = id.getName();
            var slot = compilerContext.captureResolver.resolveSlot(name);
            if (slot == null) {
                emitter.emitOpcode(Opcode.DUP);
                emitter.emitOpcodeAtom(Opcode.PUT_VAR, name);
            } else if (slot.functionName()) {
                emitFunctionNameStore(compilerContext, slot, name, true);
            } else if (slot.immutable()) {
                slot.emitConstError(emitter, name);
            } else {
                slot.emitCheckedStore(emitter, true, compilerContext.tdzLocals.contains(name));
            }
        } else if (left instanceof MemberExpression memberExpression) {
            if (memberExpression.getObject().isSuperIdentifier()) {
                emitter.emitOpcode(Opcode.PUT_SUPER_VALUE);
            } else if (memberExpression.isComputed()) {
                emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
            } else if (privateMemberAssignment) {
                emitter.emitOpcode(Opcode.PUT_PRIVATE_FIELD);
            } else if (memberExpression.getProperty() instanceof Identifier propertyId) {
                emitter.emitOpcodeAtom(Opcode.PUT_FIELD, propertyId.getName());
            }
        }

        int jumpToEnd = emitter.beginAlternate(jumpToCleanup);

        for (int i = 0; i < depthLvalue; i++) {
            emitter.emitOpcode(Opcode.NIP);
        }

        emitter.patchJumpToHere(jumpToEnd);
    }

    private static void compileMemberAssignment(CompilerContext compilerContext, MemberExpression member,
            AssignmentOperator operator, Expression right) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean compound = operator != AssignmentOperator.ASSIGN;
        boolean superProperty = member.getObject().isSuperIdentifier();
        if (compound) {
            MemberReferenceCompiler.readForAssignment(compilerContext, member, false);
        } else if (superProperty) {
            MemberReferenceCompiler.emitSuperPropertyReference(compilerContext, member);
        } else if (member.isComputed()) {
            compilerContext.compileExpression(member.getObject());
            compilerContext.compileExpression(member.getProperty());
        }
        compilerContext.compileExpression(right);
        if (compound) {
            emitCompoundOperator(compilerContext, operator);
        } else if (!superProperty && !member.isComputed()) {
            compilerContext.compileExpression(member.getObject());
        }
        if (superProperty) {
            emitter.emitOpcode(Opcode.PUT_SUPER_VALUE);
        } else if (member.isComputed()) {
            emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
        } else if (member.getProperty() instanceof PrivateIdentifier id) {
            if (!compound) {
                emitter.emitOpcode(Opcode.SWAP);
            }
            emitter.emitPushConstant(compilerContext.privateSymbol(id));
            emitter.emitOpcode(Opcode.PUT_PRIVATE_FIELD);
        } else if (member.getProperty() instanceof Identifier id) {
            if (compound) {
                emitter.emitOpcode(Opcode.SWAP);
            }
            emitter.emitOpcodeAtom(Opcode.PUT_FIELD, id.getName());
        }
    }

    /**
     * Apply a compound operator to the old value and the right operand. Logical assignments never get here: compile()
     * hands them to compileLogicalAssignment first.
     */
    private static void emitCompoundOperator(CompilerContext compilerContext, AssignmentOperator operator) {
        compilerContext.emitter.emitOpcode(operator.getOpcode());
    }

    /**
     * Store the value into a sloppy named function expression's own name, an immutable binding (ES2024 15.2.5): a write
     * leaves it alone, or throws a TypeError in strict code, which may be a function nested in a sloppy one.
     * <p>
     * Stack: value -> value when {@code keepValue}, value -> otherwise
     */
    static void emitFunctionNameStore(CompilerContext compilerContext, CaptureResolver.CaptureSource slot, String name,
            boolean keepValue) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (compilerContext.strictMode) {
            slot.emitConstError(emitter, name);
        } else if (!keepValue) {
            // Without the NOP, the target of an array pattern would look like a hole, for which no value is read.
            emitter.emitOpcode(Opcode.NOP);
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /**
     * A reference to the binding of a name that can change, or to a global variable, which can be missing.
     * <p>
     * Stack: -> object name
     */
    static void emitIdentifierReference(CompilerContext compilerContext, String name) {
        Integer localIndex = compilerContext.scopeManager.findLocalInScopes(name);
        if (localIndex != null) {
            emitScopedReference(compilerContext, Opcode.MAKE_LOC_REF, name, localIndex);
            return;
        }

        Integer capturedIndex = compilerContext.captureResolver.resolveCapturedBindingIndex(name);
        if (capturedIndex != null) {
            emitScopedReference(compilerContext, Opcode.MAKE_VAR_REF_REF, name, capturedIndex);
            return;
        }

        compilerContext.emitter.emitOpcodeAtom(Opcode.MAKE_VAR_REF, name);
    }

    private static void emitScopedReference(CompilerContext compilerContext, Opcode makeReferenceOpcode, String name,
            int referenceIndex) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitOpcode(makeReferenceOpcode);
        emitter.emitAtom(name);
        emitter.emitU16(referenceIndex);
    }
}
