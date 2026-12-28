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

import com.caoccao.qjs4j.compilation.ast.BinaryExpression;
import com.caoccao.qjs4j.compilation.ast.Expression;
import com.caoccao.qjs4j.compilation.ast.Identifier;
import com.caoccao.qjs4j.compilation.ast.Literal;
import com.caoccao.qjs4j.compilation.ast.TemplateLiteral;
import com.caoccao.qjs4j.compilation.ast.UnaryExpression;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.utils.regexp.RegExpLiteralValue;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;
import java.util.Objects;

final class TemplateLiteralCompiler {
    private TemplateLiteralCompiler() {
    }

    /**
     * Compile an untagged template as an addition of its parts, from left to right. An object converts to a string
     * rather than to a primitive with the default hint, and before the next substitution is evaluated. TO_PROPKEY does
     * that. It leaves a symbol alone, for which the addition throws the TypeError of the specification.
     */
    static void compile(CompilerContext compilerContext, TemplateLiteral templateLiteral) {
        List<String> quasis = templateLiteral.getQuasis();
        List<Expression> expressions = templateLiteral.getExpressions();
        if (quasis.stream().anyMatch(Objects::isNull)) {
            throw new JSCompilerException("Invalid escape sequence in untagged template literal", templateLiteral);
        }
        BytecodeEmitter emitter = compilerContext.emitter;
        String first = quasis.isEmpty() ? "" : quasis.get(0);
        // Text after the first substitution makes its addition a concatenation, so nothing has to come before it.
        boolean leading = !first.isEmpty() || quasis.size() < 2 || quasis.get(1).isEmpty();
        if (leading) {
            emitter.emitPushConstant(new JSString(first));
        }
        for (int i = 0; i < expressions.size(); i++) {
            Expression expression = expressions.get(i);
            compilerContext.compileExpression(expression);
            if (expression instanceof Identifier && (i > 0 || !first.isEmpty())) {
                // Reading a variable records no position, but converting its value can throw.
                emitter.emitSourcePosition(expression.getLocation());
            }
            if (!isPrimitive(expression)) {
                emitter.emitOpcode(Opcode.TO_PROPKEY);
            }
            if (leading || i > 0) {
                emitter.emitOpcode(Opcode.ADD);
            }
            String quasi = i + 1 < quasis.size() ? quasis.get(i + 1) : "";
            if (!quasi.isEmpty()) {
                emitter.emitPushConstant(new JSString(quasi));
                emitter.emitOpcode(Opcode.ADD);
            }
        }
    }

    /** Whether an expression never has an object as its value. */
    private static boolean isPrimitive(Expression expression) {
        return expression instanceof BinaryExpression binary && binary.getOperator().isEagerOperator()
                || expression instanceof Literal literal && !(literal.getValue() instanceof RegExpLiteralValue)
                || expression instanceof TemplateLiteral || expression instanceof UnaryExpression;
    }
}
