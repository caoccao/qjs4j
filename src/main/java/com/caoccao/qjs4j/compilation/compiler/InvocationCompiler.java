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
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

final class InvocationCompiler {
    private InvocationCompiler() {
    }

    static void compile(CompilerContext compilerContext, CallExpression callExpr) {
        boolean joinsOptionalChain = OptionalChainCompiler.consumeOptionalChainLink(compilerContext, callExpr);
        if (!joinsOptionalChain && callExpr.isPartOfOptionalChain()) {
            // The last link of an optional chain: every `?.` in it exits here.
            OptionalChainCompiler.compileOptionalChain(compilerContext, () -> compileCall(compilerContext, callExpr),
                    null);
        } else {
            compileCall(compilerContext, callExpr);
        }
    }

    static void compile(CompilerContext compilerContext, NewExpression newExpr) {
        boolean spread = newExpr.hasSpreadArgument();
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.compileExpression(newExpr.getCallee());
        if (spread) {
            emitter.emitOpcode(Opcode.DUP);
        }
        emitArguments(compilerContext, newExpr, spread);
        emitCallSourcePosition(compilerContext, newExpr);
        if (spread) {
            emitter.emitIntOperand(Opcode.APPLY, 1);
        } else {
            emitter.emitIntOperand(Opcode.CALL_CONSTRUCTOR, newExpr.getArguments().size());
        }
    }

    private static void compileCall(CompilerContext compilerContext, CallExpression callExpr) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean hasSpread = callExpr.hasSpreadArgument();
        if (callExpr.isSuperCall()) {
            compilerContext.emitTailCalls = false;
            // The array form holds new.target, parent, array, index and one argument. Keep the direct
            // form (parent, arguments and count) within the same five-slot operand stack budget.
            // Async arrows can suspend in an argument and resume without a frame new.target.
            boolean useArray = hasSpread || callExpr.getArguments().size() > 3 || compilerContext.isInAsyncFunction;
            if (useArray) {
                emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET);
            }
            // Resolve the parent before arguments can change the constructor's prototype.
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_THIS_FUNC);
            emitter.emitOpcode(Opcode.GET_SUPER);
            emitArguments(compilerContext, callExpr, useArray);
            if (useArray) {
                emitter.emitCallDescription(JSKeyword.SUPER);
                emitter.emitIntOperand(Opcode.APPLY, 1);
            } else {
                // Stack: constructor args argc -> instance. INIT_CTOR gets new.target from the active frame.
                emitter.emitIntOperand(Opcode.PUSH_I32, callExpr.getArguments().size());
                emitter.emitCallDescription(JSKeyword.SUPER);
            }
            emitter.emitOpcode(Opcode.INIT_CTOR);
            emitInstanceInitialization(compilerContext);
            return;
        }
        boolean tail = compilerContext.emitTailCalls;
        compilerContext.emitTailCalls = false;
        if (callExpr.isDirectEvalCall()) {
            int flags = compilerContext.inClassFieldInitializer || compilerContext.classFieldEvalContext
                    ? BytecodeOperands.EVAL_FLAG_CLASS_FIELD_INITIALIZER
                    : 0;
            Identifier callee = (Identifier) callExpr.getCallee();
            if (WithBindingCompiler.hasNearerObject(compilerContext, callee.getName())) {
                // Stack: -> function receiver
                IdentifierCompiler.compile(compilerContext, callee, WithBindingCompiler.CALL);
                flags |= BytecodeOperands.EVAL_FLAG_RECEIVER;
            } else {
                compilerContext.compileExpression(callee);
            }
            emitArguments(compilerContext, callExpr, hasSpread);
            if (hasSpread) {
                emitter.emitDirectEvalScope(compilerContext.scopeManager, compilerContext.getEvalSurroundings());
                emitter.emitIntOperand(Opcode.APPLY_EVAL, flags);
            } else {
                emitCallSourcePosition(compilerContext, callExpr);
                emitter.emitDirectEvalScope(compilerContext.scopeManager, compilerContext.getEvalSurroundings());
                emitter.emitOpcode(Opcode.EVAL);
                emitter.emitU16(callExpr.getArguments().size());
                emitter.emitU16(tail ? flags | BytecodeOperands.EVAL_FLAG_TAIL_CALL : flags);
            }
            return;
        }
        boolean memberCall = callExpr.getCallee() instanceof MemberExpression;
        if (callExpr.getCallee() instanceof MemberExpression member) {
            emitMemberCalleeWithReceiver(compilerContext, member, callExpr.isPartOfOptionalChain());
            if (callExpr.isOptional()) {
                OptionalChainCompiler.emitOptionalChainTest(compilerContext, 2);
            }
        } else {
            emitCalleeWithReceiver(compilerContext, callExpr);
        }
        // APPLY expects receiver, function. Ordinary CALL expects function, receiver.
        if (memberCall != hasSpread) {
            emitter.emitOpcode(Opcode.SWAP);
        }
        emitArguments(compilerContext, callExpr, hasSpread);
        emitCallSourcePosition(compilerContext, callExpr);
        if (hasSpread) {
            emitter.emitIntOperand(Opcode.APPLY, 0);
        } else {
            Opcode op = memberCall
                    ? (tail ? Opcode.TAIL_CALL_METHOD : Opcode.CALL_METHOD)
                    : (tail ? Opcode.TAIL_CALL : Opcode.CALL);
            emitter.emitOpcodeU16(op, callExpr.getArguments().size());
        }
    }

    private static void emitArguments(CompilerContext ctx, InvocationExpression invocation, boolean useArray) {
        if (useArray) {
            ArrayExpressionCompiler.emitArray(ctx, invocation.getArguments(), true);
        } else {
            for (Expression argument : invocation.getArguments()) {
                ctx.compileExpression(argument);
            }
        }
    }

    /**
     * Emit a callee that is not a member expression, with the receiver the call passes. Stack: -> function receiver
     */
    private static void emitCalleeWithReceiver(CompilerContext compilerContext, CallExpression callExpr) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (callExpr.getCallee() instanceof Identifier calleeId
                && WithBindingCompiler.hasNearerObject(compilerContext, calleeId.getName())) {
            // Inside `with`, the receiver is the with object the name resolved on.
            WithBindingCompiler.CALL.emitLookup(compilerContext, calleeId.getName());
            if (callExpr.isOptional()) {
                emitter.emitOpcode(Opcode.SWAP);
                OptionalChainCompiler.emitOptionalChainTest(compilerContext, 2);
                emitter.emitOpcode(Opcode.SWAP);
            }
            return;
        }
        OptionalChainCompiler.compileOptionalChainLinkTarget(compilerContext, callExpr, callExpr.getCallee());
        if (callExpr.isOptional()) {
            OptionalChainCompiler.emitOptionalChainTest(compilerContext, 1);
        }
        emitter.emitOpcode(Opcode.UNDEFINED);
    }

    /**
     * Record the position a frame stopped at this call reports in a stack trace, as V8 does: the property name of a
     * {@code .name} method call, the callee of a plain call, otherwise — a computed method call included — the opening
     * parenthesis.
     */
    private static void emitCallSourcePosition(CompilerContext compilerContext, InvocationExpression callExpr) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Expression callee = callExpr.getCallee();
        emitter.emitCallDescription(CallPrinter.describeCallee(callee));
        if (callExpr instanceof NewExpression) {
            emitter.emitSourcePosition(callExpr.getLocation());
        } else if (callee instanceof MemberExpression memberExpr && !memberExpr.isComputed()) {
            emitter.emitSourcePosition(memberExpr.getProperty().getLocation());
        } else if (callee instanceof Identifier) {
            emitter.emitSourcePosition(callee.getLocation());
        } else {
            emitter.emitSourcePosition(callExpr.getLocation());
        }
    }

    /**
     * Add the fields and private methods of the class to a new instance: with the code itself in a constructor that
     * needs it nowhere else, or by calling the function that has it.
     * <p>
     * Stack: instance -> instance
     */
    static void emitInstanceInitialization(CompilerContext compilerContext) {
        if (compilerContext.instanceInitialization != null) {
            compilerContext.instanceInitialization.run();
        } else if (compilerContext.instanceInitializer != null) {
            BytecodeEmitter emitter = compilerContext.emitter;
            emitter.emitOpcode(Opcode.DUP);
            compilerContext.captureResolver.resolveSlot(compilerContext.instanceInitializer).emitRead(emitter, false);
            emitter.emitOpcode(Opcode.SWAP);
            emitter.emitIntOperand(Opcode.CALL, 0);
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /**
     * Emit a member expression being called, keeping its object as the receiver. Stack: -> receiver function
     * <p>
     * A callee that belongs to an optional chain the call does not belong to is one that parentheses ended:
     * {@code (a?.b)()}. When that chain short-circuits, the parentheses evaluate to {@code undefined} and the call is
     * still made — it throws a {@code TypeError} — so the chain is compiled on its own and its short-circuit path
     * supplies an {@code undefined} receiver beside the {@code undefined} function. The call is not skipped along with
     * the chain.
     *
     * @param memberExpr
     *            the callee
     * @param callIsPartOfOptionalChain
     *            whether the call itself belongs to an optional chain
     */
    static void emitMemberCalleeWithReceiver(CompilerContext compilerContext, MemberExpression memberExpr,
            boolean callIsPartOfOptionalChain) {
        if (memberExpr.getObject().isSuperIdentifier()) {
            MemberReferenceCompiler.emitGetSuperValue(compilerContext, memberExpr, true);
        } else if (memberExpr.isPartOfOptionalChain() && !callIsPartOfOptionalChain) {
            OptionalChainCompiler.compileOptionalChain(compilerContext,
                    () -> MemberReferenceCompiler.compileLink(compilerContext, memberExpr, true),
                    () -> compilerContext.emitter.emitOpcode(Opcode.UNDEFINED));
        } else {
            MemberReferenceCompiler.compileLink(compilerContext, memberExpr, true);
        }
    }
}
