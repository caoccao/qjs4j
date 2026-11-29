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

import com.caoccao.qjs4j.compilation.ast.Identifier;
import com.caoccao.qjs4j.compilation.ast.MemberExpression;
import com.caoccao.qjs4j.compilation.ast.PrivateIdentifier;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.Opcode;
import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.core.JSSymbol;

/** Evaluates property references once and preserves the stack layout required by each write. */
final class MemberReferenceCompiler {
    private MemberReferenceCompiler() {
    }

    static void assignDestructured(CompilerContext compilerContext, MemberExpression memberExpr) {
        if (memberExpr.isOptional()) {
            throw new JSSyntaxErrorException("Invalid destructuring assignment target", memberExpr.getLocation());
        }
        prepare(compilerContext, memberExpr);
        store(compilerContext, memberExpr, false);
    }

    static int prepare(CompilerContext ctx, MemberExpression member) {
        if (member.getObject().isSuperIdentifier()) {
            MemberExpressionCompiler.emitSuperPropertyReference(ctx, member);
            return 3;
        }
        ctx.compileExpression(member.getObject());
        if (member.isComputed()) {
            ctx.compileExpression(member.getProperty());
            return 2;
        }
        return 1;
    }

    /** Leave the reference below its value and return the number of saved stack entries. */
    static int readForAssignment(CompilerContext compilerContext, MemberExpression member, boolean logical) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (member.getObject().isSuperIdentifier()) {
            MemberExpressionCompiler.emitSuperPropertyReference(compilerContext, member);
            emitter.emitOpcode(Opcode.TO_PROPKEY);
            emitter.emitOpcode(Opcode.DUP3);
            emitter.emitOpcode(Opcode.GET_SUPER_VALUE);
            return 3;
        }
        compilerContext.compileExpression(member.getObject());
        if (member.isComputed()) {
            compilerContext.compileExpression(member.getProperty());
            if (logical) {
                emitter.emitOpcode(Opcode.TO_PROPKEY);
                emitter.emitOpcode(Opcode.DUP2);
                emitter.emitOpcode(Opcode.GET_ARRAY_EL);
            } else {
                emitter.emitOpcode(Opcode.GET_ARRAY_EL3);
            }
            return 2;
        }
        if (member.getProperty() instanceof PrivateIdentifier id) {
            JSSymbol symbol = compilerContext.privateSymbol(id);
            if (logical) {
                if (symbol == null) {
                    throw new JSCompilerException("undefined private field '#" + id.getName() + "'", id);
                }
                emitter.emitPushConstant(symbol);
                emitter.emitOpcode(Opcode.DUP2);
            } else if (symbol != null) {
                emitter.emitOpcode(Opcode.DUP);
                emitter.emitPushConstant(symbol);
            } else {
                emitter.emitOpcode(Opcode.UNDEFINED);
                return 1;
            }
            emitter.emitOpcode(Opcode.GET_PRIVATE_FIELD);
            return logical ? 2 : 1;
        }
        if (member.getProperty() instanceof Identifier id) {
            emitter.emitOpcodeAtom(Opcode.GET_FIELD2, id.getName());
        }
        return 1;
    }

    /** A pre-evaluated reference is below the value. An ordinary destructuring target is evaluated above it. */
    static void store(CompilerContext compilerContext, MemberExpression member, boolean valueOnTop) {
        if (member.getObject().isSuperIdentifier()) {
            if (!valueOnTop) {
                compilerContext.emitter.emitOpcode(Opcode.ROT4L);
            }
            compilerContext.emitter.emitOpcode(Opcode.PUT_SUPER_VALUE);
        } else if (member.isComputed()) {
            if (!valueOnTop) {
                compilerContext.emitter.emitOpcode(Opcode.ROT3L);
            }
            compilerContext.emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
        } else if (member.getProperty() instanceof PrivateIdentifier id) {
            if (!valueOnTop) {
                compilerContext.emitter.emitOpcode(Opcode.SWAP);
            }
            MemberExpressionCompiler.emitPrivateSymbol(compilerContext, id);
            compilerContext.emitter.emitOpcode(Opcode.PUT_PRIVATE_FIELD);
        } else if (member.getProperty() instanceof Identifier id) {
            if (valueOnTop) {
                compilerContext.emitter.emitOpcode(Opcode.SWAP);
            }
            compilerContext.emitter.emitOpcodeAtom(Opcode.PUT_FIELD, id.getName());
        } else if (valueOnTop) {
            return;
        }
        compilerContext.emitter.emitOpcode(Opcode.DROP);
    }

    static void update(CompilerContext ctx, MemberExpression member, Opcode update, boolean prefix) {
        BytecodeEmitter emitter = ctx.emitter;
        if (member.getObject().isSuperIdentifier() || member.isComputed()) {
            int depth = readForAssignment(ctx, member, false);
            emitter.emitOpcode(update);
            if (!prefix) {
                emitter.emitOpcode(depth == 3 ? Opcode.PERM5 : Opcode.PERM4);
            }
            emitter.emitOpcode(depth == 3 ? Opcode.PUT_SUPER_VALUE : Opcode.PUT_ARRAY_EL);
            if (!prefix) {
                emitter.emitOpcode(Opcode.DROP);
            }
        } else if (member.getProperty() instanceof Identifier property) {
            ctx.compileExpression(member.getObject());
            emitter.emitOpcodeAtom(Opcode.GET_FIELD2, property.getName());
            emitter.emitOpcode(update);
            emitter.emitOpcode(prefix ? Opcode.SWAP : Opcode.ROT3L);
            emitter.emitOpcodeAtom(Opcode.PUT_FIELD, property.getName());
            if (!prefix) {
                emitter.emitOpcode(Opcode.DROP);
            }
        } else if (member.getProperty() instanceof PrivateIdentifier property) {
            JSSymbol symbol = ctx.privateSymbols.get(property.getName());
            if (symbol == null) {
                throw new JSCompilerException("Private field not found: #" + property.getName(), property);
            }
            ctx.compileExpression(member.getObject());
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitPushConstant(symbol);
            emitter.emitOpcode(Opcode.GET_PRIVATE_FIELD);
            emitter.emitOpcode(update);
            if (prefix) {
                emitter.emitPushConstant(symbol);
            } else {
                emitter.emitOpcode(Opcode.ROT3L);
                emitter.emitPushConstant(symbol);
                emitter.emitOpcode(Opcode.ROT3L);
                emitter.emitOpcode(Opcode.SWAP);
            }
            emitter.emitOpcode(Opcode.PUT_PRIVATE_FIELD);
        } else {
            throw new JSCompilerException("Invalid member expression property for increment/decrement", member);
        }
    }
}
