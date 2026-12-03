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
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.vm.Opcode;
import com.caoccao.qjs4j.compilation.ast.*;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.List;

/** Key access and object-rest bytecode shared by binding and assignment patterns. */
final class ObjectDestructuringCompiler {
    private ObjectDestructuringCompiler() {
    }

    static void compile(CompilerContext context, ObjectExpression pattern) {
        BytecodeEmitter emitter = context.emitter;
        List<ObjectExpressionProperty> properties = pattern.getProperties();
        // Keep accepting hand-built trees containing spread before the end: visit their ordinary
        // properties in order, and assign the rest to the last spread target.
        Expression restTarget = null;
        int ordinaryCount = 0;
        for (ObjectExpressionProperty property : properties) {
            if ("spread".equals(property.getKind())) {
                restTarget = property.getValue();
            } else {
                ordinaryCount++;
            }
        }
        if (ordinaryCount == 0) {
            if (restTarget == null) {
                emitter.emitOpcode(Opcode.TO_OBJECT);
                emitter.emitOpcode(Opcode.DROP);
                return;
            }
            emitter.emitRequireObjectCoercible();
        }

        int source = context.storeTemporary("#objectAssignSource");
        boolean hasExclusions = restTarget != null && ordinaryCount > 0;
        int exclusions = -1;
        if (hasExclusions) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE);
            exclusions = context.storeTemporary("#excludeList");
        }
        for (ObjectExpressionProperty property : properties) {
            if ("spread".equals(property.getKind())) {
                continue;
            }
            int keyLocal = saveComputedKey(context, property);
            int depth = ExpressionDestructuringAssignmentCompiler.prepare(context, property.getValue());
            emitter.emitGetLocal(source);
            read(emitter, prepareRead(context, property, keyLocal));
            ExpressionDestructuringAssignmentCompiler.compileFromPreEvaluated(context, property.getValue(), depth);
            if (hasExclusions) {
                emitter.emitGetLocal(exclusions);
                excludeKey(context, property, keyLocal);
            }
        }
        if (restTarget != null) {
            if (hasExclusions) {
                emitter.emitGetLocal(exclusions);
            }
            emitter.emitGetLocal(source);
            copyRest(emitter, hasExclusions);
            ExpressionDestructuringAssignmentCompiler.compile(context, restTarget);
            finishRest(emitter, hasExclusions);
        }
    }

    static void compile(CompilerContext context, ObjectPattern pattern) {
        BytecodeEmitter emitter = context.emitter;
        boolean hasRest = pattern.getRestElement() != null;
        String source = context.objectPatternSource;
        context.objectPatternSource = null;
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitCallDescription(CallPrinter.describeNotDestructurable(pattern, source));
        emitter.emitOpcode(Opcode.TO_OBJECT);
        emitter.emitOpcode(Opcode.DROP);
        boolean hasExclusions = hasRest && !pattern.getProperties().isEmpty();
        if (hasExclusions) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE);
            emitter.emitOpcode(Opcode.SWAP);
        }
        for (ObjectPatternProperty property : pattern.getProperties()) {
            emitter.emitOpcode(Opcode.DUP);
            int keyLocal = hasRest ? saveComputedKey(context, property) : -1;
            String atom = prepareRead(context, property, keyLocal);
            maybePreResolveBindingIdentifierReference(context, getBindingIdentifierForPreResolve(property.getValue()));
            read(emitter, atom);
            context.compilePattern(property.getValue());
            if (hasRest) {
                // Keep both the source and the exclusion list for the following properties.
                emitter.emitOpcode(Opcode.SWAP);
                emitter.emitOpcode(Opcode.DUP);
                excludeKey(context, property, keyLocal);
                emitter.emitOpcode(Opcode.SWAP);
            }
        }
        if (hasRest) {
            copyRest(emitter, hasExclusions);
            context.compilePattern(pattern.getRestElement().getArgument());
            finishRest(emitter, hasExclusions);
        } else {
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /** Stack before copy: [source] or [excludedKeys, source]. Leaves a fresh result on top. */
    private static void copyRest(BytecodeEmitter emitter, boolean hasExclusions) {
        emitter.emitOpcode(Opcode.OBJECT);
        if (hasExclusions) {
            emitter.emitIntOperand(Opcode.COPY_DATA_PROPERTIES, BytecodeOperands.copyDataPropertiesMask(0, 1, 2));
        } else {
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitOpcode(Opcode.ROT3L);
            emitter.emitOpcode(Opcode.NULL);
            emitter.emitIntOperand(Opcode.COPY_DATA_PROPERTIES, BytecodeOperands.copyDataPropertiesMask(3, 1, 0));
            emitter.emitDrops(2);
        }
    }

    /** Consume the exclusion object, recording the key whose value was read. */
    private static void excludeKey(CompilerContext context, ObjectProperty<?> property, int keyLocal) {
        BytecodeEmitter emitter = context.emitter;
        String name = staticKey(property);
        if (name != null) {
            emitter.emitOpcode(Opcode.NULL);
            emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, name);
        } else {
            if (keyLocal >= 0) {
                emitter.emitGetLocal(keyLocal);
            } else {
                ExpressionCompiler.compilePropertyKey(context, property.getKey());
            }
            emitter.emitOpcode(Opcode.NULL);
            emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
        }
        emitter.emitOpcode(Opcode.DROP);
    }

    private static void finishRest(BytecodeEmitter emitter, boolean hasExclusions) {
        emitter.emitOpcode(Opcode.DROP);
        if (hasExclusions) {
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    private static Identifier getBindingIdentifierForPreResolve(Pattern pattern) {
        if (pattern instanceof Identifier identifier) {
            return identifier;
        }
        if (pattern instanceof AssignmentPattern assignmentPattern
                && assignmentPattern.getLeft() instanceof Identifier identifier) {
            return identifier;
        }
        return null;
    }

    private static void maybePreResolveBindingIdentifierReference(CompilerContext compilerContext,
            Identifier bindingIdentifier) {
        if (!compilerContext.useExistingBindingInParentScopes || bindingIdentifier == null) {
            return;
        }

        if (!compilerContext.withObjectManager.hasActiveWithObject()) {
            IdentifierCompiler.compile(compilerContext, bindingIdentifier);
            compilerContext.emitter.emitOpcode(Opcode.DROP);
            return;
        }

        String bindingName = bindingIdentifier.getName();
        AssignmentExpressionCompiler.emitIdentifierReference(compilerContext, bindingName);

        int propertyLocalIndex = compilerContext.storeTemporary("#preResolvedRefProp");

        int objectLocalIndex = compilerContext.storeTemporary("#preResolvedRefObj");

        compilerContext.preResolvedBindingReferences.computeIfAbsent(bindingName, ignored -> new ArrayDeque<>())
                .addLast(new CompilerContext.PreResolvedReference(objectLocalIndex, propertyLocalIndex));
    }

    /** Emit a key operand if needed, or return the atom for a direct field access. */
    private static String prepareRead(CompilerContext context, ObjectProperty<?> property, int computedKeyLocal) {
        Expression key = property.getKey();
        if (computedKeyLocal >= 0) {
            context.emitter.emitGetLocal(computedKeyLocal);
        } else if (!property.isComputed() && key instanceof Literal literal
                && (literal.getValue() instanceof Integer || literal.getValue() instanceof Long)) {
            long index = ((Number) literal.getValue()).longValue();
            if (index == (int) index) {
                context.emitter.emitIntOperand(Opcode.PUSH_I32, (int) index);
            } else {
                context.emitter.emitPushConstant(JSNumber.of(index));
            }
        } else {
            String name = staticKey(property);
            if (name != null) {
                return name;
            }
            ExpressionCompiler.compilePropertyKey(context, key);
        }
        return null;
    }

    private static void read(BytecodeEmitter emitter, String atom) {
        if (atom == null) {
            emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        } else {
            emitter.emitOpcodeAtom(Opcode.GET_FIELD, atom);
        }
    }

    private static int saveComputedKey(CompilerContext context, ObjectProperty<?> property) {
        if (!property.isComputed()) {
            return -1;
        }
        ExpressionCompiler.compilePropertyKey(context, property.getKey());
        return context.storeTemporary("#objectAssignKey");
    }

    private static String staticKey(ObjectProperty<?> property) {
        if (!property.isComputed()) {
            if (property.getKey() instanceof Identifier identifier) {
                return identifier.getName();
            }
            if (property.getKey() instanceof Literal literal) {
                Object value = literal.getValue();
                if (value instanceof String || value instanceof Integer || value instanceof Long
                        || value instanceof BigInteger) {
                    return value.toString();
                }
            }
        }
        return null;
    }
}
