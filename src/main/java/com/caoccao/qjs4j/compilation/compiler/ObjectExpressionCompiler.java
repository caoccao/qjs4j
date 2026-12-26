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

import com.caoccao.qjs4j.compilation.ast.FunctionExpression;
import com.caoccao.qjs4j.compilation.ast.Identifier;
import com.caoccao.qjs4j.compilation.ast.ObjectExpression;
import com.caoccao.qjs4j.compilation.ast.ObjectExpressionProperty;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

final class ObjectExpressionCompiler {
    private ObjectExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, ObjectExpression objExpr) {
        int protoDataPropertyCount = 0;
        for (ObjectExpressionProperty property : objExpr.getProperties()) {
            if (property.isProtoDataProperty()) {
                protoDataPropertyCount++;
                if (protoDataPropertyCount > 1) {
                    throw new JSCompilerException("Duplicate __proto__ fields are not allowed in object literals",
                            property);
                }
            }
        }

        compilerContext.emitter.emitOpcode(Opcode.OBJECT);

        for (ObjectExpressionProperty prop : objExpr.getProperties()) {
            String kind = prop.getKind();

            if ("spread".equals(kind)) {
                // Object spread: {...expr}
                // Stack: obj -> obj expr null -> obj (via COPY_DATA_PROPERTIES)
                compilerContext.compileExpression(prop.getValue());
                compilerContext.emitter.emitOpcode(Opcode.NULL);
                compilerContext.emitter.emitCallSite(CallSiteNames.describeLeftover(prop.getValue()));
                compilerContext.emitter.emitIntOperand(Opcode.COPY_DATA_PROPERTIES,
                        BytecodeOperands.copyDataPropertiesMask(2, 1, 0));
                compilerContext.emitter.emitDrops(2);
                continue;
            }

            if (JSKeyword.GET.equals(kind) || JSKeyword.SET.equals(kind)) {
                // Getter/setter property: use DEFINE_METHOD_COMPUTED
                // Stack: obj -> obj key method -> obj
                emitMethodKey(compilerContext, prop);

                // Compile the getter/setter function (not constructable per ES spec)
                FunctionCompiler.compile(compilerContext, (FunctionExpression) prop.getValue(), true);

                // DEFINE_METHOD_COMPUTED with flags: kind (1=get, 2=set) | enumerable (4)
                int methodKind = JSKeyword.GET.equals(kind) ? 1 : 2;
                int flags = methodKind | 4; // enumerable = true for object literal properties
                compilerContext.emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED, flags);
            } else {
                // Regular property: key: value
                // ES2015 B.3.1: __proto__ in object literal sets prototype
                if (prop.isProtoDataProperty()) {
                    // Stack: obj -> obj proto -> obj
                    compilerContext.compileExpression(prop.getValue());
                    compilerContext.emitter.emitOpcode(Opcode.SET_PROTO);
                } else {
                    // Push value
                    if (prop.isMethod() && prop.getValue() instanceof FunctionExpression methodFunc) {
                        emitMethodKey(compilerContext, prop);
                        // Concise methods are not constructors per ES spec
                        FunctionCompiler.compile(compilerContext, methodFunc, true);
                        // Object literal methods are enumerable.
                        compilerContext.emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED, 4);
                    } else if (prop.getKey() instanceof Identifier id && !prop.isComputed()) {
                        // Non-computed identifier key: use DEFINE_FIELD with atom
                        ExpressionCompiler.compileNamed(compilerContext, prop.getValue(), id.getName());
                        compilerContext.emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, id.getName());
                    } else {
                        // Computed or non-identifier key: define own data property directly.
                        // Stack: [obj] -> [obj, key, value] -> [obj]
                        ExpressionCompiler.compilePropertyKey(compilerContext, prop.getKey());
                        if (prop.isComputed()) {
                            ExpressionCompiler.compileNamedByKey(compilerContext, prop.getValue());
                        } else {
                            ExpressionCompiler.compileNamed(compilerContext, prop.getValue(),
                                    ExpressionCompiler.getPropertyName(prop.getKey()));
                        }
                        compilerContext.emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED,
                                BytecodeOperands.DEFINE_VALUE);
                    }
                }
            }
        }
    }

    private static void emitMethodKey(CompilerContext compilerContext, ObjectExpressionProperty property) {
        if (!property.isComputed() && property.getKey() instanceof Identifier id) {
            compilerContext.emitter.emitPushConstant(new JSString(id.getName()));
        } else {
            ExpressionCompiler.compilePropertyKey(compilerContext, property.getKey());
        }
    }
}
