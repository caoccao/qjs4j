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

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.BytecodeOperands;
import com.caoccao.qjs4j.vm.Opcode;

/**
 * Handles compilation of assignment expressions.
 */
final class AssignmentExpressionCompiler {
    private AssignmentExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, AssignmentExpression assignExpr) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Expression left = assignExpr.getLeft();
        AssignmentOperator operator = assignExpr.getOperator();

        if (operator == AssignmentOperator.LOGICAL_AND_ASSIGN || operator == AssignmentOperator.LOGICAL_OR_ASSIGN
                || operator == AssignmentOperator.NULLISH_ASSIGN) {
            compileLogicalAssignment(compilerContext, assignExpr);
            return;
        }

        if (left instanceof CallExpression) {
            compilerContext.compileExpression(left);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitThrowError("invalid assignment left-hand side", BytecodeOperands.THROW_ERROR_REFERENCE);
            return;
        }

        if (left instanceof Identifier identifier) {
            compileIdentifierAssignmentExpression(compilerContext, assignExpr, identifier);
            return;
        }

        if (left instanceof MemberExpression member) {
            compileMemberAssignment(compilerContext, member, operator, assignExpr.getRight());
            return;
        }
        compilerContext.compileExpression(assignExpr.getRight());
        if (operator != AssignmentOperator.ASSIGN) {
            emitCompoundOperator(compilerContext, operator);
        }
        if (left instanceof ArrayExpression arrayExpr) {
            emitter.emitOpcode(Opcode.DUP);
            ArrayDestructuringCompiler.compile(compilerContext, arrayExpr);
        } else if (left instanceof ObjectExpression objExpr) {
            emitter.emitOpcode(Opcode.DUP);
            ObjectDestructuringCompiler.compile(compilerContext, objExpr);
        }
    }

    private static void compileAssignmentValue(CompilerContext compilerContext, AssignmentExpression assignExpr,
            String name) {
        AssignmentOperator operator = assignExpr.getOperator();
        if (operator == AssignmentOperator.ASSIGN && assignExpr.isLhsIdentifierRef()
                && assignExpr.getRight() instanceof ClassExpression classExpr && classExpr.getId() == null) {
            compilerContext.inferredClassName = name;
        }
        compilerContext.compileExpression(assignExpr.getRight());
        compilerContext.inferredClassName = null;
        finishAssignmentValue(compilerContext, assignExpr, name);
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
     * Stack: value
     */
    private static void compileDirectBindingAssignment(CompilerContext compilerContext, AssignmentExpression assignExpr,
            String name, CaptureResolver.CaptureSource slot, boolean keepValue) {
        // A local whose name no lexical binding of this function has is a var or a parameter, which has no temporal
        // dead zone: as a read of it is, the assignment is unchecked. A captured binding is always checked.
        boolean checked = !slot.isLocal() || compilerContext.tdzLocals.contains(name);
        if (assignExpr.getOperator() != AssignmentOperator.ASSIGN) {
            slot.emitRead(compilerContext.emitter, checked);
        }
        compileAssignmentValue(compilerContext, assignExpr, name);
        slot.emitCheckedStore(compilerContext.emitter, keepValue, checked);
    }

    /**
     * Compile an assignment whose value nobody reads, as an expression statement's is: an assignment to a binding the
     * compiler resolved to a slot then stores without keeping a copy of the value ({@code PUT_LOC}, not {@code SET_LOC}
     * and {@code DROP}).
     * <p>
     * Stack: (empty) -> (empty) when it returns true; nothing is emitted when it returns false
     *
     * @return true when compiled; false when the assignment is of another kind, for the caller to compile it and drop
     *         its value
     */
    static boolean compileForEffect(CompilerContext compilerContext, AssignmentExpression assignExpr) {
        AssignmentOperator operator = assignExpr.getOperator();
        if (operator == AssignmentOperator.LOGICAL_AND_ASSIGN || operator == AssignmentOperator.LOGICAL_OR_ASSIGN
                || operator == AssignmentOperator.NULLISH_ASSIGN
                || !(assignExpr.getLeft() instanceof Identifier identifier)) {
            return false;
        }
        String name = identifier.getName();
        var slot = compilerContext.captureResolver.resolveSlot(name);
        if (slot == null || slot.functionName() || slot.immutable() || compilerContext.mayContainDirectEval
                || compilerContext.withObjectManager.hasVisibleWithObject()) {
            return false;
        }
        compileDirectBindingAssignment(compilerContext, assignExpr, name, slot, false);
        return true;
    }

    private static void compileIdentifierAssignmentExpression(CompilerContext compilerContext,
            AssignmentExpression assignExpr, Identifier identifier) {
        BytecodeEmitter emitter = compilerContext.emitter;
        String name = identifier.getName();
        AssignmentOperator operator = assignExpr.getOperator();
        var slot = compilerContext.captureResolver.resolveSlot(name);
        if (slot != null && slot.functionName() && !compilerContext.withObjectManager.hasVisibleWithObject()) {
            if (operator != AssignmentOperator.ASSIGN) {
                slot.emitRead(emitter, false);
            }
            compilerContext.compileExpression(assignExpr.getRight());
            finishAssignmentValue(compilerContext, assignExpr, name);
            emitFunctionNameStore(compilerContext, slot, name, true);
            return;
        }
        if (slot != null && slot.immutable()) {
            if (operator != AssignmentOperator.ASSIGN) {
                slot.emitRead(emitter, true);
            }
            compilerContext.compileExpression(assignExpr.getRight());
            if (operator != AssignmentOperator.ASSIGN) {
                emitCompoundOperator(compilerContext, operator);
            }
            slot.emitConstError(emitter, name);
            return;
        }
        if (slot != null && !compilerContext.mayContainDirectEval
                && !compilerContext.withObjectManager.hasVisibleWithObject()) {
            compileDirectBindingAssignment(compilerContext, assignExpr, name, slot, true);
            return;
        }

        emitIdentifierReference(compilerContext, name);
        if (operator != AssignmentOperator.ASSIGN) {
            emitter.emitOpcode(Opcode.GET_REF_VALUE);
        }

        compileAssignmentValue(compilerContext, assignExpr, name);
        emitter.emitOpcode(Opcode.INSERT3);
        emitter.emitOpcode(Opcode.PUT_REF_VALUE);
    }

    private static void compileLogicalAssignment(CompilerContext compilerContext, AssignmentExpression assignExpr) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Expression left = assignExpr.getLeft();
        AssignmentOperator operator = assignExpr.getOperator();
        boolean privateMemberAssignment = false;

        int depthLvalue;
        if (left instanceof Identifier id) {
            depthLvalue = 0;
            String name = id.getName();
            Integer localIndex = compilerContext.scopeManager.findLocalInScopes(name);
            if (localIndex != null) {
                IdentifierCompiler.emitLocalRead(compilerContext, name, localIndex);
            } else {
                IdentifierCompiler.emitCapturedOrGlobalIdentifierLookup(compilerContext, name, Opcode.GET_VAR);
            }
        } else if (left instanceof MemberExpression member) {
            depthLvalue = MemberReferenceCompiler.readForAssignment(compilerContext, member, true);
            privateMemberAssignment = !member.getObject().isSuperIdentifier() && !member.isComputed()
                    && member.getProperty() instanceof PrivateIdentifier;
        } else {
            throw new JSCompilerException("Invalid left-hand side in logical assignment", assignExpr);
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
        compilerContext.compileExpression(assignExpr.getRight());
        if (left instanceof Identifier identifier && assignExpr.isLhsIdentifierRef()
                && assignExpr.getRight().isAnonymousFunction()) {
            emitter.emitOpcodeAtom(Opcode.SET_NAME, identifier.getName());
        }

        if (depthLvalue == 1) {
            emitter.emitOpcode(Opcode.SWAP);
        }
        if (privateMemberAssignment) {
            emitter.emitOpcode(Opcode.SWAP);
        }

        if (left instanceof Identifier id) {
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
        } else if (left instanceof MemberExpression memberExpr) {
            if (memberExpr.getObject().isSuperIdentifier()) {
                emitter.emitOpcode(Opcode.PUT_SUPER_VALUE);
            } else if (memberExpr.isComputed()) {
                emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
            } else if (privateMemberAssignment) {
                emitter.emitOpcode(Opcode.PUT_PRIVATE_FIELD);
            } else if (memberExpr.getProperty() instanceof Identifier propId) {
                emitter.emitOpcodeAtom(Opcode.PUT_FIELD, propId.getName());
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

    static void emitDirectIdentifierReference(CompilerContext compilerContext, String name) {
        var slot = compilerContext.captureResolver.resolveSlot(name);
        if (slot != null && slot.functionName()) {
            emitFunctionNameReference(compilerContext, slot, name);
            return;
        }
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

    /**
     * A reference to a sloppy named function expression's own name, as QuickJS's {@code scope_make_ref} makes for its
     * function variable: an object holding the function under the name, so a write through it leaves the binding alone.
     * Once a var of eval code has taken the name over, which the function's marker local says, it is a reference to
     * that var.
     * <p>
     * Stack: -> object name
     */
    private static void emitFunctionNameReference(CompilerContext compilerContext, CaptureResolver.CaptureSource slot,
            String name) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int jumpToEnd = -1;
        if (slot.varMarker()) {
            compilerContext.captureResolver.resolveSlot(JSBytecodeFunction.FUNCTION_NAME_VAR_LOCAL_PREFIX + name)
                    .emitRead(emitter, false);
            int jumpToImmutable = emitter.emitJump(Opcode.IF_FALSE);
            emitScopedReference(compilerContext, slot.isLocal() ? Opcode.MAKE_LOC_REF : Opcode.MAKE_VAR_REF_REF, name,
                    slot.index());
            jumpToEnd = emitter.emitJump(Opcode.GOTO);
            emitter.patchJumpToHere(jumpToImmutable);
        }
        emitter.emitOpcode(Opcode.OBJECT);
        slot.emitRead(emitter, false);
        emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, name);
        emitter.emitOpcodeAtom(Opcode.PUSH_ATOM_VALUE, name);
        if (jumpToEnd >= 0) {
            emitter.patchJumpToHere(jumpToEnd);
        }
    }

    /**
     * Store the value into a sloppy named function expression's own name, an immutable binding (ES2024 15.2.5): a write
     * leaves it alone, or throws a TypeError in strict code, which may be a function nested in a sloppy one. Once a var
     * of eval code has taken the name over, which the function's marker local says, the value is stored in that var.
     * <p>
     * Stack: value -> value when {@code keepValue}, value -> otherwise
     */
    static void emitFunctionNameStore(CompilerContext compilerContext, CaptureResolver.CaptureSource slot, String name,
            boolean keepValue) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int jumpToEnd = -1;
        if (slot.varMarker()) {
            compilerContext.captureResolver.resolveSlot(JSBytecodeFunction.FUNCTION_NAME_VAR_LOCAL_PREFIX + name)
                    .emitRead(emitter, false);
            int jumpToImmutable = emitter.emitJump(Opcode.IF_FALSE);
            slot.emitCheckedStore(emitter, keepValue, false);
            jumpToEnd = emitter.emitJump(Opcode.GOTO);
            emitter.patchJumpToHere(jumpToImmutable);
        }
        if (compilerContext.strictMode) {
            slot.emitConstError(emitter, name);
        } else if (!keepValue) {
            emitter.emitOpcode(Opcode.DROP);
        }
        if (jumpToEnd >= 0) {
            emitter.patchJumpToHere(jumpToEnd);
        }
    }

    static void emitIdentifierReference(CompilerContext compilerContext, String name) {
        if (compilerContext.withObjectManager.hasVisibleWithObject()) {
            WithBindingCompiler.REFERENCE.emitReference(compilerContext, name);
        } else {
            emitDirectIdentifierReference(compilerContext, name);
        }
    }

    private static void emitScopedReference(CompilerContext compilerContext, Opcode makeReferenceOpcode, String name,
            int referenceIndex) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitOpcode(makeReferenceOpcode);
        emitter.emitAtom(name);
        emitter.emitU16(referenceIndex);
    }

    private static void finishAssignmentValue(CompilerContext compilerContext, AssignmentExpression assignExpr,
            String name) {
        AssignmentOperator operator = assignExpr.getOperator();
        if (operator == AssignmentOperator.ASSIGN && assignExpr.isLhsIdentifierRef()
                && assignExpr.getRight().isAnonymousFunction()) {
            compilerContext.emitter.emitOpcodeAtom(Opcode.SET_NAME, name);
        }
        if (operator != AssignmentOperator.ASSIGN) {
            emitCompoundOperator(compilerContext, operator);
        }
    }

}
