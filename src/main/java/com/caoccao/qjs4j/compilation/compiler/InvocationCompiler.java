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
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

final class InvocationCompiler {
    private static final CallSite SUPER_CALL = new CallSite(JSKeyword.SUPER, CallSites.Kind.SUPER_CALL);

    private InvocationCompiler() {
    }

    static void compile(CompilerContext compilerContext, CallExpression callExpression) {
        boolean joinsOptionalChain = OptionalChainCompiler.consumeOptionalChainLink(compilerContext, callExpression);
        if (!joinsOptionalChain && callExpression.isPartOfOptionalChain()) {
            // The last link of an optional chain: every `?.` in it exits here.
            OptionalChainCompiler.compileOptionalChain(compilerContext,
                    () -> compileCall(compilerContext, callExpression), null);
        } else {
            compileCall(compilerContext, callExpression);
        }
    }

    static void compile(CompilerContext compilerContext, NewExpression newExpression) {
        boolean spread = newExpression.hasSpreadArgument();
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.compileExpression(newExpression.getCallee());
        if (spread) {
            emitter.emitOpcode(Opcode.DUP);
        }
        emitArguments(compilerContext, newExpression, spread);
        emitCallPosition(compilerContext, newExpression, CallPrinter.print(newExpression.getCallee()));
        if (spread) {
            emitter.emitIntOperand(Opcode.APPLY, 1);
        } else {
            emitter.emitIntOperand(Opcode.CALL_CONSTRUCTOR, newExpression.getArguments().size());
        }
    }

    private static void compileCall(CompilerContext compilerContext, CallExpression callExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean hasSpread = callExpression.hasSpreadArgument();
        if (callExpression.isSuperCall()) {
            compilerContext.emitTailCalls = false;
            // The array form holds new.target, parent, array, index and one argument. Keep the direct
            // form (parent, arguments and count) within the same five-slot operand stack budget.
            // Async arrows can suspend in an argument and resume without a frame new.target.
            boolean useArray = hasSpread || callExpression.getArguments().size() > 3
                    || compilerContext.isInAsyncFunction;
            if (useArray) {
                emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET);
            }
            // Resolve the parent before arguments can change the constructor's prototype.
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_THIS_FUNCTION);
            emitter.emitOpcode(Opcode.GET_SUPER);
            emitArguments(compilerContext, callExpression, useArray);
            if (useArray) {
                emitter.emitCallSite(SUPER_CALL);
                emitter.emitIntOperand(Opcode.APPLY, 1);
            } else {
                // Stack: constructor args argc -> instance. INIT_CTOR gets new.target from the active frame.
                emitter.emitIntOperand(Opcode.PUSH_I32, callExpression.getArguments().size());
                emitter.emitCallSite(SUPER_CALL);
            }
            emitter.emitOpcode(Opcode.INIT_CTOR);
            emitInstanceInitialization(compilerContext);
            return;
        }
        boolean tail = compilerContext.emitTailCalls;
        compilerContext.emitTailCalls = false;
        if (callExpression.isDirectEvalCall()) {
            int flags = compilerContext.inClassFieldInitializer || compilerContext.classFieldEvalContext
                    ? BytecodeOperands.EVAL_FLAG_CLASS_FIELD_INITIALIZER
                    : 0;
            Identifier callee = (Identifier) callExpression.getCallee();
            if (WithBindingCompiler.hasNearerObject(compilerContext, callee.getName())) {
                // Stack: -> function receiver
                IdentifierCompiler.compile(compilerContext, callee, WithBindingCompiler.CALL);
                flags |= BytecodeOperands.EVAL_FLAG_RECEIVER;
            } else {
                compilerContext.compileExpression(callee);
            }
            emitArguments(compilerContext, callExpression, hasSpread);
            emitCallPosition(compilerContext, callExpression, callee.getName());
            if (hasSpread) {
                emitter.emitDirectEvalScope(compilerContext.scopeManager, compilerContext.getEvalSurroundings());
                emitter.emitIntOperand(Opcode.APPLY_EVAL, flags);
            } else {
                emitter.emitDirectEvalScope(compilerContext.scopeManager, compilerContext.getEvalSurroundings());
                emitter.emitOpcode(Opcode.EVAL);
                emitter.emitU16(callExpression.getArguments().size());
                emitter.emitU16(tail ? flags | BytecodeOperands.EVAL_FLAG_TAIL_CALL : flags);
            }
            return;
        }
        boolean memberCall = callExpression.getCallee() instanceof MemberExpression;
        String callee = CallPrinter.print(callExpression.getCallee(), callExpression.continuesOptionalChain());
        if (callExpression.getCallee() instanceof MemberExpression member) {
            emitMemberCalleeWithReceiver(compilerContext, member, callExpression.isPartOfOptionalChain(),
                    callExpression, callee);
            if (callExpression.isOptional()) {
                OptionalChainCompiler.emitOptionalChainTest(compilerContext, 2);
            }
        } else {
            CallSite site = callExpression.getCallee() instanceof Identifier
                    ? compilerContext.callSiteNames.describeLookup(callExpression, callee)
                    : null;
            emitter.setLookupSite(site);
            emitCalleeWithReceiver(compilerContext, callExpression);
            emitter.setLookupSite(null);
        }
        // APPLY expects receiver, function. Ordinary CALL expects function, receiver.
        if (memberCall != hasSpread) {
            emitter.emitOpcode(Opcode.SWAP);
        }
        emitArguments(compilerContext, callExpression, hasSpread);
        emitCallPosition(compilerContext, callExpression, callee);
        if (hasSpread) {
            emitter.emitIntOperand(Opcode.APPLY, 0);
        } else {
            Opcode opcode = memberCall
                    ? (tail ? Opcode.TAIL_CALL_METHOD : Opcode.CALL_METHOD)
                    : (tail ? Opcode.TAIL_CALL : Opcode.CALL);
            emitter.emitOpcodeU16(opcode, callExpression.getArguments().size());
        }
    }

    private static void emitArguments(CompilerContext compilerContext, InvocationExpression invocation,
            boolean useArray) {
        if (useArray) {
            ArrayExpressionCompiler.emitArray(compilerContext, invocation.getArguments(), invocation);
        } else {
            for (Expression argument : invocation.getArguments()) {
                compilerContext.compileExpression(argument);
            }
        }
    }

    /**
     * Emit a callee that is not a member expression, with the receiver the call passes. Stack: -> function receiver
     */
    private static void emitCalleeWithReceiver(CompilerContext compilerContext, CallExpression callExpression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (callExpression.getCallee() instanceof Identifier calleeId
                && WithBindingCompiler.hasNearerObject(compilerContext, calleeId.getName())) {
            // Inside `with`, the receiver is the with object the name resolved on.
            WithBindingCompiler.CALL.emitLookup(compilerContext, calleeId.getName());
            if (callExpression.isOptional()) {
                emitter.emitOpcode(Opcode.SWAP);
                OptionalChainCompiler.emitOptionalChainTest(compilerContext, 2);
                emitter.emitOpcode(Opcode.SWAP);
            }
            return;
        }
        OptionalChainCompiler.compileOptionalChainLinkTarget(compilerContext, callExpression,
                callExpression.getCallee());
        if (callExpression.isOptional()) {
            OptionalChainCompiler.emitOptionalChainTest(compilerContext, 1);
        }
        emitter.emitOpcode(Opcode.UNDEFINED);
    }

    /**
     * Record the position that a frame stopped at this call reports in a stack trace, and what an error of it names.
     */
    private static void emitCallPosition(CompilerContext compilerContext, InvocationExpression call, String callee) {
        compilerContext.emitter.emitSourcePosition(call.getLocation());
        compilerContext.callSiteNames.nameCall(call, callee,
                passesArray(call) ? CallSites.Kind.ARRAY_CALL : CallSites.Kind.CALL);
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
     * @param memberExpression
     *            the callee
     * @param callIsPartOfOptionalChain
     *            whether the call itself belongs to an optional chain
     * @param call
     *            the call, or null for a tagged template
     * @param name
     *            the name of the callee in an error
     */
    static void emitMemberCalleeWithReceiver(CompilerContext compilerContext, MemberExpression memberExpression,
            boolean callIsPartOfOptionalChain, Expression call, String name) {
        if (memberExpression.getObject().isSuperIdentifier()) {
            MemberReferenceCompiler.emitGetSuperValue(compilerContext, memberExpression, true);
        } else if (memberExpression.isPartOfOptionalChain() && !callIsPartOfOptionalChain) {
            OptionalChainCompiler.compileOptionalChain(compilerContext,
                    () -> MemberReferenceCompiler.compileLink(compilerContext, memberExpression, true, call, name),
                    () -> compilerContext.emitter.emitOpcode(Opcode.UNDEFINED));
        } else {
            MemberReferenceCompiler.compileLink(compilerContext, memberExpression, true, call, name);
        }
    }

    /**
     * Whether V8 makes an array of the arguments and calls {@code Reflect.apply} or {@code Reflect.construct} with it.
     * It does with a spread, unless the call has only one, which is its last argument.
     */
    static boolean passesArray(InvocationExpression call) {
        List<Expression> arguments = call.getArguments();
        int last = arguments.size() - 1;
        for (int i = 0; i <= last; i++) {
            if (arguments.get(i) instanceof SpreadElement) {
                return i < last || call instanceof CallExpression callExpression && callExpression.isDirectEvalCall();
            }
        }
        return false;
    }
}
