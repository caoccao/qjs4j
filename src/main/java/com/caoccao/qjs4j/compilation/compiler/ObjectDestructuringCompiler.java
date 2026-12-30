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
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.math.BigInteger;
import java.util.List;

/** Key access and object-rest bytecode shared by binding and assignment patterns. */
final class ObjectDestructuringCompiler {
    private ObjectDestructuringCompiler() {
    }

    static void compile(CompilerContext compilerContext, ObjectExpression pattern) {
        BytecodeEmitter emitter = compilerContext.emitter;
        CallSiteNames.PatternSource patternSource = compilerContext.objectPatternSource;
        compilerContext.objectPatternSource = null;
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
        if (ordinaryCount == 0 || properties.get(0).isComputed()) {
            // Reading the first property checks the value otherwise.
            emitter.emitRequireObjectCoercible(CallSiteNames.describePattern(null, patternSource));
            if (ordinaryCount == 0 && restTarget == null) {
                emitter.emitOpcode(Opcode.DROP);
                return;
            }
        }

        int source = compilerContext.storeTemporary("#objectAssignSource");
        boolean hasExclusions = restTarget != null && ordinaryCount > 0;
        int exclusions = -1;
        if (hasExclusions) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE);
            exclusions = compilerContext.storeTemporary("#excludeList");
        }
        for (ObjectExpressionProperty property : properties) {
            if ("spread".equals(property.getKind())) {
                continue;
            }
            int keyLocal = saveComputedKey(compilerContext, property);
            int depth = ExpressionDestructuringAssignmentCompiler.prepare(compilerContext, property.getValue());
            emitter.emitGetLocal(source);
            String atom = prepareRead(compilerContext, property, keyLocal);
            compilerContext.callSiteNames.namePatternRead(property, patternSource);
            read(emitter, atom);
            CallSiteNames.useProperty(compilerContext, property.getValue(), patternSource, property);
            ExpressionDestructuringAssignmentCompiler.compileFromPreEvaluated(compilerContext, property.getValue(),
                    depth);
            if (hasExclusions) {
                emitter.emitGetLocal(exclusions);
                excludeKey(compilerContext, property, keyLocal);
            }
        }
        if (restTarget != null) {
            if (hasExclusions) {
                emitter.emitGetLocal(exclusions);
            }
            emitter.emitGetLocal(source);
            copyRest(compilerContext, hasExclusions, patternSource);
            ExpressionDestructuringAssignmentCompiler.compile(compilerContext, restTarget);
            finishRest(emitter, hasExclusions);
        }
    }

    static void compile(CompilerContext compilerContext, ObjectPattern pattern) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean hasRest = pattern.getRestElement() != null;
        CallSiteNames.PatternSource source = compilerContext.objectPatternSource;
        compilerContext.objectPatternSource = null;
        emitter.emitRequireObjectCoercible(CallSiteNames
                .describePattern(pattern.getProperties().isEmpty() ? null : pattern.getProperties().get(0), source));
        boolean hasExclusions = hasRest && !pattern.getProperties().isEmpty();
        if (hasExclusions) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE);
            emitter.emitOpcode(Opcode.SWAP);
        }
        for (ObjectPatternProperty property : pattern.getProperties()) {
            emitter.emitOpcode(Opcode.DUP);
            int keyLocal = hasRest ? saveComputedKey(compilerContext, property) : -1;
            String atom = prepareRead(compilerContext, property, keyLocal);
            WithReference reference = findVariableReference(compilerContext, property.getValue());
            if (reference == null) {
                compilerContext.callSiteNames.namePatternRead(property, source);
                read(emitter, atom);
                CallSiteNames.useProperty(compilerContext, property.getValue(), source, property);
                compilerContext.compilePattern(property.getValue());
            } else {
                // The variable is resolved before its value is read, but the operands of the read are on the stack.
                reference.emit();
                int name = compilerContext.storeTemporary("#referenceName");
                int object = compilerContext.storeTemporary("#referenceObject");
                compilerContext.callSiteNames.namePatternRead(property, source);
                read(emitter, atom);
                if (property.getValue() instanceof AssignmentPattern assignment) {
                    PatternCompiler.emitDefaultValue(compilerContext, assignment.getLeft(), assignment.getRight());
                }
                emitter.emitGetLocal(object);
                emitter.emitGetLocal(name);
                emitter.emitOpcode(Opcode.ROT3L);
                reference.emitWrite(false);
            }
            if (hasRest) {
                // Keep both the source and the exclusion list for the following properties.
                emitter.emitOpcode(Opcode.SWAP);
                emitter.emitOpcode(Opcode.DUP);
                excludeKey(compilerContext, property, keyLocal);
                emitter.emitOpcode(Opcode.SWAP);
            }
        }
        if (hasRest) {
            copyRest(compilerContext, hasExclusions, source);
            compilerContext.compilePattern(pattern.getRestElement().getArgument());
            finishRest(emitter, hasExclusions);
        } else {
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /** Stack before copy: [source] or [excludedKeys, source]. Leaves a fresh result on top. */
    private static void copyRest(CompilerContext compilerContext, boolean hasExclusions,
            CallSiteNames.PatternSource source) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitOpcode(Opcode.OBJECT);
        if (hasExclusions) {
            compilerContext.callSiteNames.namePatternRest(source);
            emitter.emitIntOperand(Opcode.COPY_DATA_PROPERTIES, BytecodeOperands.copyDataPropertiesMask(0, 1, 2));
        } else {
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitOpcode(Opcode.ROT3L);
            emitter.emitOpcode(Opcode.NULL);
            compilerContext.callSiteNames.namePatternRest(source);
            emitter.emitIntOperand(Opcode.COPY_DATA_PROPERTIES, BytecodeOperands.copyDataPropertiesMask(3, 1, 0));
            emitter.emitDrops(2);
        }
    }

    /** Consume the exclusion object, recording the key whose value was read. */
    private static void excludeKey(CompilerContext compilerContext, ObjectProperty<?> property, int keyLocal) {
        BytecodeEmitter emitter = compilerContext.emitter;
        String name = staticKey(property);
        if (name != null) {
            emitter.emitOpcode(Opcode.NULL);
            emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, name);
        } else {
            if (keyLocal >= 0) {
                emitter.emitGetLocal(keyLocal);
            } else {
                ExpressionCompiler.compilePropertyKey(compilerContext, property.getKey());
            }
            emitter.emitOpcode(Opcode.NULL);
            emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
        }
        emitter.emitOpcode(Opcode.DROP);
    }

    /** The reference that an element of a {@code var} declaration's pattern assigns through, or null. */
    private static WithReference findVariableReference(CompilerContext compilerContext, Pattern element) {
        Pattern target = element instanceof AssignmentPattern assignment ? assignment.getLeft() : element;
        return compilerContext.useExistingBindingInParentScopes && target instanceof Identifier identifier
                ? WithReference.find(compilerContext, identifier.getName())
                : null;
    }

    private static void finishRest(BytecodeEmitter emitter, boolean hasExclusions) {
        emitter.emitOpcode(Opcode.DROP);
        if (hasExclusions) {
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /** Emit a key operand if needed, or return the atom for a direct field access. */
    private static String prepareRead(CompilerContext compilerContext, ObjectProperty<?> property,
            int computedKeyLocal) {
        Expression key = property.getKey();
        if (computedKeyLocal >= 0) {
            compilerContext.emitter.emitGetLocal(computedKeyLocal);
        } else if (!property.isComputed() && key instanceof Literal literal
                && (literal.getValue() instanceof Integer || literal.getValue() instanceof Long)) {
            long index = ((Number) literal.getValue()).longValue();
            if (index == (int) index) {
                compilerContext.emitter.emitIntOperand(Opcode.PUSH_I32, (int) index);
            } else {
                compilerContext.emitter.emitPushConstant(JSNumber.of(index));
            }
        } else {
            String name = staticKey(property);
            if (name != null) {
                return name;
            }
            ExpressionCompiler.compilePropertyKey(compilerContext, key);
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

    private static int saveComputedKey(CompilerContext compilerContext, ObjectProperty<?> property) {
        if (!property.isComputed()) {
            return -1;
        }
        ExpressionCompiler.compilePropertyKey(compilerContext, property.getKey());
        return compilerContext.storeTemporary("#objectAssignKey");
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
