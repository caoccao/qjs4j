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
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

/** Iterator destructuring shared by binding patterns and assignment expressions. */
final class ArrayDestructuringCompiler {
    private ArrayDestructuringCompiler() {
    }

    static void compile(CompilerContext compilerContext, ArrayExpression expression) {
        compile(compilerContext, expression.getElements(), true);
    }

    static void compile(CompilerContext compilerContext, ArrayPattern pattern) {
        compile(compilerContext, pattern.getElements(), false);
    }

    private static void compile(CompilerContext compilerContext, List<? extends Pattern> elements, boolean assignment) {
        int restIndex = 0;
        while (restIndex < elements.size()) {
            Pattern element = elements.get(restIndex);
            if (assignment ? element instanceof SpreadElement : element instanceof RestElement) {
                break;
            }
            restIndex++;
        }
        boolean hasRest = restIndex < elements.size();
        IteratorCompiler.startArrayDestructuring(compilerContext);
        for (int i = 0; i < restIndex; i++) {
            Pattern element = elements.get(i);
            // Resolve an assignment target before stepping the iterator.
            int depth = assignment
                    ? ExpressionDestructuringAssignmentCompiler.prepare(compilerContext, (Expression) element)
                    : 0;
            IteratorCompiler.emitNextDestructuringValue(compilerContext, depth);
            if (element == null) {
                compilerContext.emitter.emitOpcode(Opcode.DROP);
            } else if (assignment) {
                ExpressionDestructuringAssignmentCompiler.compileFromPreEvaluated(compilerContext, (Expression) element,
                        depth);
            } else {
                compilerContext.compilePattern(element);
            }
        }
        if (!hasRest) {
            // Closing the record of an iterator that is done only removes it.
            compilerContext.emitter.emitOpcode(Opcode.ITERATOR_CLOSE);
        } else if (assignment) {
            Expression target = ((SpreadElement) elements.get(restIndex)).getArgument();
            int depth = ExpressionDestructuringAssignmentCompiler.prepare(compilerContext, target);
            IteratorCompiler.emitIteratorRestArray(compilerContext, depth);
            // A throwing assignment must see the exhausted iterator already removed.
            emitDropIteratorStatePreservingTopValues(compilerContext, depth + 1);
            ExpressionDestructuringAssignmentCompiler.compileFromPreEvaluated(compilerContext, target, depth);
        } else {
            IteratorCompiler.emitIteratorRestArray(compilerContext, 0);
            compilerContext.compilePattern(((RestElement) elements.get(restIndex)).getArgument());
            compilerContext.emitter.emitDrops(3);
        }
    }

    private static void emitDropIteratorStatePreservingTopValues(CompilerContext compilerContext,
            int preservedValueCount) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int[] preservedLocalIndexes = new int[preservedValueCount];
        for (int valueIndex = preservedValueCount - 1; valueIndex >= 0; valueIndex--) {
            preservedLocalIndexes[valueIndex] = compilerContext.storeTemporary("#iter_preserve_" + valueIndex + "_");
        }

        compilerContext.emitter.emitDrops(3);

        for (int valueIndex = 0; valueIndex < preservedValueCount; valueIndex++) {
            emitter.emitGetLocal(preservedLocalIndexes[valueIndex]);
        }
    }
}
