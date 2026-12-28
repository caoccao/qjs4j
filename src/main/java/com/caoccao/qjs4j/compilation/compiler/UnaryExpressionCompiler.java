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
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Handles compilation of unary expressions including delete, typeof, increment/decrement, and standard unary operators.
 */
final class UnaryExpressionCompiler {
    private UnaryExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, UnaryExpression unaryExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // DELETE operator needs special handling - it doesn't evaluate the operand,
        // but instead emits object and property separately
        if (unaryExpression.getOperator() == UnaryExpression.UnaryOperator.DELETE) {
            Expression operand = unaryExpression.getOperand();

            if (operand instanceof MemberExpression memberExpression) {
                if (memberExpression.getObject().isSuperIdentifier()) {
                    // delete super.prop / delete super[expr]
                    // Per spec, the property expression must be evaluated for side effects,
                    // then a ReferenceError is thrown. Following QuickJS: emit super setup +
                    // property key evaluation, then THROW_ERROR instead of GET_SUPER_VALUE.
                    emitter.emitOpcode(Opcode.PUSH_THIS);
                    emitter.emitSuperBase();
                    MemberReferenceCompiler.emitSuperPropertyKey(compilerContext, memberExpression);
                    emitter.emitThrowError("", BytecodeOperands.THROW_ERROR_DELETE_SUPER);
                } else {
                    if (memberExpression.isPartOfOptionalChain()) {
                        compileDeleteOptionalMemberExpression(compilerContext, memberExpression);
                        return;
                    }
                    // delete obj.prop or delete obj[expr]
                    compilerContext.compileExpression(memberExpression.getObject());

                    if (memberExpression.isComputed()) {
                        // obj[expr]
                        compilerContext.compileExpression(memberExpression.getProperty());
                    } else if (memberExpression.getProperty() instanceof Identifier propertyId) {
                        // obj.prop
                        emitter.emitPushConstant(new JSString(propertyId.getName()));
                    }

                    emitter.emitOpcode(Opcode.DELETE);
                }
            } else if (operand instanceof Identifier id) {
                // Match QuickJS scope_delete_var lowering:
                // - local/arg/closure/implicit arguments bindings => false
                // - unresolved/global binding => DELETE_VAR runtime check, as eval code can declare a variable that
                // hides the global one
                String identifierName = id.getName();
                boolean fallsBackToNonDeletableBinding = compilerContext.scopeManager
                        .findLocalInScopes(identifierName) != null
                        || compilerContext.captureResolver.resolveCapturedBindingIndex(identifierName) != null
                        || (JSArguments.NAME.equals(identifierName) && !compilerContext.inGlobalScope);
                WithBindingCompiler.emitDelete(compilerContext, identifierName, fallsBackToNonDeletableBinding);
            } else {
                // delete non-reference expression => evaluate for side effects, then true
                compilerContext.compileExpression(operand);
                emitter.emitOpcode(Opcode.DROP);
                emitter.emitOpcode(Opcode.PUSH_TRUE);
            }
            return;
        }

        // INC and DEC operators - following QuickJS pattern:
        // 1. Compile get_lvalue (loads current value)
        // 2. Apply INC/DEC (prefix) or POST_INC/POST_DEC (postfix)
        // 3. Apply put_lvalue (stores with appropriate stack manipulation)
        if (unaryExpression.getOperator() == UnaryExpression.UnaryOperator.INC
                || unaryExpression.getOperator() == UnaryExpression.UnaryOperator.DEC) {
            Expression operand = unaryExpression.getOperand();
            boolean isInc = unaryExpression.getOperator() == UnaryExpression.UnaryOperator.INC;
            boolean isPrefix = unaryExpression.isPrefix();

            Opcode update = isPrefix ? (isInc ? Opcode.INC : Opcode.DEC) : (isInc ? Opcode.POST_INC : Opcode.POST_DEC);
            if (operand instanceof Identifier id) {
                updateIdentifier(compilerContext, id, update, isPrefix);
            } else if (operand instanceof MemberExpression member) {
                MemberReferenceCompiler.update(compilerContext, member, update, isPrefix);
            } else if (operand instanceof CallExpression) {
                // Annex B: CallExpression as increment/decrement target throws ReferenceError at runtime.
                compilerContext.compileExpression(operand);
                emitter.emitOpcode(Opcode.DROP);
                emitter.emitThrowError(
                        "Invalid left-hand side expression in " + (isPrefix ? "prefix" : "postfix") + " operation",
                        BytecodeOperands.THROW_ERROR_REFERENCE);
            } else {
                throw new JSCompilerException("Invalid operand for increment/decrement operator", operand);
            }
            return;
        }

        if (unaryExpression.getOperator() == UnaryExpression.UnaryOperator.TYPEOF
                && unaryExpression.getOperand() instanceof Identifier id) {
            IdentifierCompiler.compile(compilerContext, id, WithBindingCompiler.TYPEOF);
            emitter.emitOpcode(Opcode.TYPEOF);
            return;
        }

        compilerContext.compileExpression(unaryExpression.getOperand());

        Opcode opcode = switch (unaryExpression.getOperator()) {
            case BIT_NOT -> Opcode.NOT;
            case MINUS -> Opcode.NEG;
            case NOT -> Opcode.LNOT;
            case PLUS -> Opcode.PLUS;
            case TYPEOF -> Opcode.TYPEOF;
            case VOID -> {
                emitter.emitOpcode(Opcode.DROP);
                yield Opcode.UNDEFINED;
            }
            default -> throw new JSCompilerException("Unknown unary operator: " + unaryExpression.getOperator(),
                    unaryExpression);
        };

        compilerContext.callSiteNames.nameOperation(unaryExpression);
        emitter.emitOpcode(opcode);
    }

    private static void compileDeleteOptionalMemberExpression(CompilerContext compilerContext,
            MemberExpression memberExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // delete a?.b: a short-circuited chain deletes nothing and evaluates to true (QuickJS: drop, push_true).
        OptionalChainCompiler.compileOptionalChain(compilerContext, () -> {
            OptionalChainCompiler.compileOptionalChainLinkTarget(compilerContext, memberExpression,
                    memberExpression.getObject());
            if (memberExpression.isOptional()) {
                OptionalChainCompiler.emitOptionalChainTest(compilerContext, 1);
            }
            if (memberExpression.isComputed()) {
                compilerContext.compileExpression(memberExpression.getProperty());
            } else {
                // The parser rejects `delete a?.#x`, so a non-computed property is an identifier.
                emitter.emitPushConstant(new JSString(((Identifier) memberExpression.getProperty()).getName()));
            }
            emitter.emitOpcode(Opcode.DELETE);
        }, () -> {
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitOpcode(Opcode.PUSH_TRUE);
        });
    }

    /**
     * Compile {@code x++}, {@code x--}, {@code ++x} or {@code --x} whose value nobody reads, as an expression
     * statement's or a for loop's update is: the prefix and postfix forms then do the same, with no copy of the value
     * kept. A local outside every temporal dead zone of this function, in the first 256 slots, is updated in place by
     * {@code INC_LOC} or {@code DEC_LOC}, as QuickJS does.
     * <p>
     * Stack: (empty) -> (empty) when it returns true; nothing is emitted when it returns false
     *
     * @return true when compiled; false when the expression is not an update of a variable that can change, for the
     *         caller to compile it and drop its value
     */
    static boolean compileUpdateForEffect(CompilerContext compilerContext, UnaryExpression unaryExpression) {
        UnaryExpression.UnaryOperator operator = unaryExpression.getOperator();
        if (operator != UnaryExpression.UnaryOperator.INC && operator != UnaryExpression.UnaryOperator.DEC
                || !(unaryExpression.getOperand() instanceof Identifier id)
                || WithBindingCompiler.hasNearerObject(compilerContext, id.getName())) {
            return false;
        }
        var slot = compilerContext.captureResolver.resolveSlot(id.getName());
        if (slot != null && (slot.functionName() || slot.immutable())) {
            return false;
        }
        boolean increment = operator == UnaryExpression.UnaryOperator.INC;
        BytecodeEmitter emitter = compilerContext.emitter;
        if (slot == null) {
            AssignmentExpressionCompiler.emitIdentifierReference(compilerContext, id.getName());
            emitter.emitOpcode(Opcode.GET_REF_VALUE);
            emitter.emitOpcode(increment ? Opcode.INC : Opcode.DEC);
            emitter.emitOpcode(Opcode.PUT_REF_VALUE);
            return true;
        }
        if (slot.isLocal() && slot.index() <= 0xFF && !compilerContext.tdzLocals.contains(id.getName())) {
            emitter.emitOpcodeU8(increment ? Opcode.INC_LOC : Opcode.DEC_LOC, slot.index());
            return true;
        }
        compilerContext.compileExpression(id);
        emitter.emitOpcode(increment ? Opcode.INC : Opcode.DEC);
        emitter.emitOpcodeU16(slot.isLocal() ? Opcode.PUT_LOC : Opcode.PUT_VAR_REF, slot.index());
        return true;
    }

    private static void updateIdentifier(CompilerContext compilerContext, Identifier id, Opcode update,
            boolean isPrefix) {
        BytecodeEmitter emitter = compilerContext.emitter;
        WithReference reference = WithReference.find(compilerContext, id.getName());
        if (reference != null) {
            reference.emit();
            reference.emitRead();
            emitter.emitOpcode(update);
            if (!isPrefix) {
                // Stack: object name old new -> old object name new
                emitter.emitOpcode(Opcode.PERM4);
            }
            reference.emitWrite(isPrefix);
            return;
        }
        var slot = compilerContext.captureResolver.resolveSlot(id.getName());
        if (slot != null) {
            compilerContext.compileExpression(id);
            emitter.emitOpcode(update);
            if (slot.functionName()) {
                AssignmentExpressionCompiler.emitFunctionNameStore(compilerContext, slot, id.getName(), isPrefix);
            } else if (slot.immutable()) {
                slot.emitConstError(emitter, id.getName());
            } else if (slot.isLocal()) {
                emitter.emitOpcodeU16(isPrefix ? Opcode.SET_LOC : Opcode.PUT_LOC, slot.index());
            } else if (isPrefix && !compilerContext.mayContainDirectEval) {
                emitter.emitOpcodeU16(Opcode.SET_VAR_REF, slot.index());
            } else {
                // Unlike SET_VAR_REF, this finds a var that eval code declared under the name.
                if (isPrefix) {
                    emitter.emitOpcode(Opcode.DUP);
                }
                emitter.emitOpcodeU16(Opcode.PUT_VAR_REF, slot.index());
            }
            return;
        }
        // The reference determines the receiver before either reading or updating its value.
        AssignmentExpressionCompiler.emitIdentifierReference(compilerContext, id.getName());
        emitter.emitOpcode(Opcode.GET_REF_VALUE);
        emitter.emitOpcode(update);
        emitter.emitOpcode(isPrefix ? Opcode.INSERT3 : Opcode.PERM4);
        emitter.emitOpcode(Opcode.PUT_REF_VALUE);
    }
}
