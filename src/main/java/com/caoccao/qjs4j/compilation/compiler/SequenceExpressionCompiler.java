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

import com.caoccao.qjs4j.compilation.ast.Expression;
import com.caoccao.qjs4j.compilation.ast.SequenceExpression;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

final class SequenceExpressionCompiler {
    private SequenceExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, SequenceExpression sequenceExpression) {
        List<Expression> expressions = sequenceExpression.getExpressions();
        for (int i = 0; i < expressions.size(); i++) {
            if (i > 0) {
                compilerContext.callSiteNames.setStatementPosition(expressions.get(i));
            }
            if (i < expressions.size() - 1) {
                compilerContext.pushState();
                compilerContext.emitTailCalls = false;
                compilerContext.compileExpression(expressions.get(i));
                compilerContext.popState();
                compilerContext.emitter.emitOpcode(Opcode.DROP);
            } else {
                compilerContext.compileExpression(expressions.get(i));
            }
        }
    }
}
