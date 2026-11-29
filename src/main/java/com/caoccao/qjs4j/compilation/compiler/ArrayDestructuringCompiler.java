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
import com.caoccao.qjs4j.vm.Opcode;
import java.util.List;

/** Iterator destructuring shared by binding patterns and assignment expressions. */
final class ArrayDestructuringCompiler {
    private ArrayDestructuringCompiler() {
    }

    static void compile(CompilerContext ctx, ArrayExpression expression) {
        compile(ctx, expression.getElements(), true);
    }

    static void compile(CompilerContext ctx, ArrayPattern pattern) {
        compile(ctx, pattern.getElements(), false);
    }

    private static void compile(CompilerContext ctx, List<? extends Pattern> elements, boolean assignment) {
        int restIndex = 0;
        while (restIndex < elements.size()) {
            Pattern element = elements.get(restIndex);
            if (assignment ? element instanceof SpreadElement : element instanceof RestElement) {
                break;
            }
            restIndex++;
        }
        boolean hasRest = restIndex < elements.size();
        int doneLocal = IteratorCompiler.startArrayDestructuring(ctx,
                assignment ? "#arrayAssignIterDone" : "#arrayPatternIteratorDone", hasRest);
        for (int i = 0; i < restIndex; i++) {
            Pattern element = elements.get(i);
            // Resolve an assignment target before stepping the iterator.
            int depth = assignment ? ExpressionDestructuringAssignmentCompiler.prepare(ctx, (Expression) element) : 0;
            IteratorCompiler.emitNextDestructuringValue(ctx, depth, doneLocal);
            if (element == null) {
                ctx.emitter.emitOpcode(Opcode.DROP);
            } else if (assignment) {
                ExpressionDestructuringAssignmentCompiler.compileFromPreEvaluated(ctx, (Expression) element, depth);
            } else {
                ctx.compilePattern(element);
            }
        }
        if (!hasRest) {
            IteratorCompiler.emitIteratorCloseUnlessDone(ctx, doneLocal);
        } else if (assignment) {
            Expression target = ((SpreadElement) elements.get(restIndex)).getArgument();
            int depth = ExpressionDestructuringAssignmentCompiler.prepare(ctx, target);
            IteratorCompiler.emitIteratorRestArray(ctx, depth);
            // A throwing assignment must see the exhausted iterator already removed.
            emitDropIteratorStatePreservingTopValues(ctx, depth + 1);
            ExpressionDestructuringAssignmentCompiler.compileFromPreEvaluated(ctx, target, depth);
        } else {
            IteratorCompiler.emitIteratorRestArray(ctx, 0);
            ctx.compilePattern(((RestElement) elements.get(restIndex)).getArgument());
            ctx.emitter.emitDrops(3);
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
