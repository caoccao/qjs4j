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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.opcode.Opcode;

final class MemberReferenceCompiler {
    private MemberReferenceCompiler() {
    }

    static void assignDestructured(CompilerContext compilerContext, MemberExpression memberExpression) {
        if (memberExpression.isOptional()) {
            throw new JSSyntaxErrorException("Invalid destructuring assignment target", memberExpression.getLocation());
        }
        prepare(compilerContext, memberExpression);
        store(compilerContext, memberExpression, false);
    }

    static void compile(CompilerContext compilerContext, MemberExpression memberExpression) {
        boolean joinsOptionalChain = OptionalChainCompiler.consumeOptionalChainLink(compilerContext, memberExpression);
        if (memberExpression.getObject().isSuperIdentifier()) {
            emitGetSuperValue(compilerContext, memberExpression, false);
            return;
        }
        if (!joinsOptionalChain && memberExpression.isPartOfOptionalChain()) {
            // The last link of an optional chain: every `?.` in it exits here.
            OptionalChainCompiler.compileOptionalChain(compilerContext,
                    () -> compileLink(compilerContext, memberExpression, false, null, null), null);
        } else {
            compileLink(compilerContext, memberExpression, false, null, null);
        }
    }

    /**
     * Read a property that can be a link of an optional chain. Stack: -> value, or, with the receiver, -> receiver
     * value
     *
     * @param keepReceiver
     *            whether to keep the object, for a method call
     * @param call
     *            the call that the property is read for, or null
     * @param callee
     *            the name of the property in an error of that call, or null
     */
    static void compileLink(CompilerContext compilerContext, MemberExpression memberExpression, boolean keepReceiver,
            Expression call, String callee) {
        int start = compilerContext.emitter.currentOffset();
        OptionalChainCompiler.compileOptionalChainLinkTarget(compilerContext, memberExpression,
                memberExpression.getObject());
        if (!keepReceiver && !memberExpression.isOptional() && !memberExpression.isComputed()
                && memberExpression.getProperty() instanceof Identifier
                && memberExpression.getObject() instanceof MemberExpression index && index.isComputed()) {
            compilerContext.emitter.compactIndexedFieldRead(start);
        }
        if (memberExpression.isOptional()) {
            OptionalChainCompiler.emitOptionalChainTest(compilerContext, 1);
        }
        emitPropertyAccess(compilerContext, memberExpression, keepReceiver, call, callee);
    }

    static void emitGetSuperValue(CompilerContext compilerContext, MemberExpression member,
            boolean keepReceiverForCall) {
        emitSuperPropertyReference(compilerContext, member, keepReceiverForCall);
        compilerContext.emitter.emitOpcode(Opcode.GET_SUPER_VALUE);
    }

    static void emitPrivateSymbol(CompilerContext compilerContext, PrivateIdentifier privateIdentifier) {
        compilerContext.emitter.emitPushConstant(compilerContext.privateSymbol(privateIdentifier));
    }

    /** A method call keeps the receiver below its function on the operand stack. */
    private static void emitPropertyAccess(CompilerContext compilerContext, MemberExpression memberExpression,
            boolean keepReceiver, Expression call, String callee) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // A failing access reports the position of the property in a stack trace, as V8 does.
        if (keepReceiver) {
            emitter.emitSourcePosition(memberExpression.getLocation());
        }
        if (memberExpression.isComputed() || memberExpression.getProperty() instanceof PrivateIdentifier) {
            if (keepReceiver) {
                emitter.emitOpcode(Opcode.DUP);
            }
            Opcode read;
            if (memberExpression.isComputed()) {
                int key = emitter.currentOffset();
                compilerContext.compileExpression(memberExpression.getProperty());
                if (memberExpression.getProperty() instanceof BinaryExpression binary
                        && binary.getOperator() == BinaryOperator.BIT_AND) {
                    emitter.compactOffsetIndex(key);
                }
                read = Opcode.GET_ARRAY_EL;
            } else {
                emitter.emitPushConstant(
                        compilerContext.privateSymbol((PrivateIdentifier) memberExpression.getProperty()));
                read = Opcode.GET_PRIVATE_FIELD;
            }
            if (!keepReceiver) {
                emitter.emitSourcePosition(memberExpression.getLocation());
            }
            compilerContext.callSiteNames.nameRead(memberExpression, call, callee);
            emitter.emitOpcode(read);
        } else if (memberExpression.getProperty() instanceof Identifier id) {
            if (!keepReceiver) {
                emitter.emitSourcePosition(memberExpression.getLocation());
            }
            compilerContext.callSiteNames.nameRead(memberExpression, call, callee);
            emitter.emitOpcodeAtom(keepReceiver ? Opcode.GET_FIELD2 : Opcode.GET_FIELD, id.getName());
        }
    }

    static void emitSuperPropertyKey(CompilerContext compilerContext, MemberExpression memberExpression) {
        if (memberExpression.isComputed()) {
            compilerContext.compileExpression(memberExpression.getProperty());
        } else if (memberExpression.getProperty() instanceof Identifier propertyId) {
            compilerContext.emitter.emitPushConstant(new JSString(propertyId.getName()));
        } else if (memberExpression.getProperty() instanceof PrivateIdentifier privateIdentifier) {
            throw new JSSyntaxErrorException("Unexpected private field", privateIdentifier.getLocation());
        } else {
            compilerContext.compileExpression(memberExpression.getProperty());
        }
    }

    /** Stack: ... -> ... this superBase propertyKey. Computed keys are evaluated before GetSuperBase. */
    static void emitSuperPropertyReference(CompilerContext compilerContext, MemberExpression member) {
        emitSuperPropertyReference(compilerContext, member, false);
    }

    private static void emitSuperPropertyReference(CompilerContext compilerContext, MemberExpression member,
            boolean keepReceiverForCall) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitOpcode(Opcode.PUSH_THIS);
        if (keepReceiverForCall) {
            emitter.emitOpcode(Opcode.DUP);
        }
        if (member.isComputed()) {
            emitSuperPropertyKey(compilerContext, member);
        }
        emitter.emitSuperBase();
        if (member.isComputed()) {
            emitter.emitOpcode(Opcode.SWAP);
        } else {
            emitSuperPropertyKey(compilerContext, member);
        }
    }

    static int prepare(CompilerContext compilerContext, MemberExpression member) {
        if (member.getObject().isSuperIdentifier()) {
            emitSuperPropertyReference(compilerContext, member);
            return 3;
        }
        compilerContext.compileExpression(member.getObject());
        if (member.isComputed()) {
            compilerContext.compileExpression(member.getProperty());
            return 2;
        }
        return 1;
    }

    /** Leave the reference below its value and return the number of saved stack entries. */
    static int readForAssignment(CompilerContext compilerContext, MemberExpression member, boolean logical) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int depth = prepare(compilerContext, member);
        if (depth == 3) {
            emitter.emitOpcode(Opcode.TO_PROPKEY);
            emitter.emitOpcode(Opcode.DUP3);
            emitter.emitOpcode(Opcode.GET_SUPER_VALUE);
            return depth;
        }
        if (member.isComputed()) {
            // Converts the key once for the read and the write, after it has made sure that there is an object.
            compilerContext.callSiteNames.nameUpdatedRead(member);
            emitter.emitOpcode(Opcode.GET_ARRAY_EL3);
            return 2;
        }
        if (member.getProperty() instanceof PrivateIdentifier id) {
            JSSymbol symbol = compilerContext.privateSymbol(id);
            if (logical) {
                emitter.emitPushConstant(symbol);
                emitter.emitOpcode(Opcode.DUP2);
            } else {
                emitter.emitOpcode(Opcode.DUP);
                emitter.emitPushConstant(symbol);
            }
            emitter.emitOpcode(Opcode.GET_PRIVATE_FIELD);
            return logical ? 2 : 1;
        }
        if (member.getProperty() instanceof Identifier id) {
            compilerContext.callSiteNames.nameUpdatedRead(member);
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
            emitPrivateSymbol(compilerContext, id);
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

    static void update(CompilerContext compilerContext, MemberExpression member, Opcode update, boolean prefix) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // A non-logical read leaves precisely the reference the write below consumes.
        int depth = readForAssignment(compilerContext, member, false);
        if (member.getObject().isSuperIdentifier() || member.isComputed()) {
            emitter.emitOpcode(update);
            if (!prefix) {
                emitter.emitOpcode(depth == 3 ? Opcode.PERM5 : Opcode.PERM4);
            }
            emitter.emitOpcode(depth == 3 ? Opcode.PUT_SUPER_VALUE : Opcode.PUT_ARRAY_EL);
        } else if (member.getProperty() instanceof Identifier property) {
            emitter.emitOpcode(update);
            emitter.emitOpcode(prefix ? Opcode.SWAP : Opcode.ROT3L);
            emitter.emitOpcodeAtom(Opcode.PUT_FIELD, property.getName());
        } else if (member.getProperty() instanceof PrivateIdentifier property) {
            JSSymbol symbol = compilerContext.privateSymbol(property);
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
        if (!prefix) {
            emitter.emitOpcode(Opcode.DROP);
        }
    }
}
