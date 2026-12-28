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

import com.caoccao.qjs4j.compilation.ast.ArrayExpression;
import com.caoccao.qjs4j.compilation.ast.Expression;
import com.caoccao.qjs4j.compilation.ast.InvocationExpression;
import com.caoccao.qjs4j.compilation.ast.SpreadElement;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

final class ArrayExpressionCompiler {
    /**
     * Operand stack slots an element takes when it is defined at an index: the array, the index and the element itself.
     * That many leading elements can go on the stack without making it deeper. An argument list never puts more there,
     * and neither does an element with a call: the elements below it stay on the stack while the call runs, once for
     * each activation of a recursive function, and would use up the operand stack before the call depth.
     */
    private static final int INDEXED_ELEMENT_SLOTS = 3;
    /**
     * Leading elements of a literal evaluated on the operand stack before {@code ARRAY_FROM} creates the array, as in
     * QuickJS.
     */
    private static final int MAX_STACK_ELEMENTS = 32;

    private ArrayExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, ArrayExpression expression) {
        emitArray(compilerContext, expression.getElements(), null);
    }

    /**
     * Array literals and spread argument lists use the same instructions. The leading elements go into the array
     * together, when it is created: those before the first hole, spread or element that should not wait on the operand
     * stack. The others are defined at an index. A spread that finds a value not iterable reports V8's message: the
     * expression in an array literal, a fixed text in an argument list.
     *
     * @param call
     *            the call that the elements are the arguments of, or null
     */
    static void emitArray(CompilerContext compilerContext, List<Expression> elements, InvocationExpression call) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int size = elements.size();
        int created = 0;
        while (created < size && staysOnStack(elements.get(created), created, call != null)) {
            compilerContext.compileExpression(elements.get(created));
            created++;
        }
        emitter.emitIntOperand(Opcode.ARRAY_FROM, created);
        if (created == size) {
            return;
        }
        int next = created;
        while (next < size && elements.get(next) == null) {
            next++;
        }
        if (next == size) {
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitIntOperand(Opcode.PUSH_I32, size);
            emitter.emitOpcode(Opcode.SWAP);
            emitter.emitOpcodeAtom(Opcode.PUT_FIELD, "length");
        } else {
            emitter.emitIntOperand(Opcode.PUSH_I32, next);
            // Only an element extends the array. A hole does not, nor does a spread after it that has no elements.
            boolean endsInHole = next > created;
            for (var iterator = elements.listIterator(next); iterator.hasNext();) {
                Expression element = iterator.next();
                if (element == null) {
                    emitter.emitOpcode(Opcode.INC);
                    endsInHole = true;
                } else if (element instanceof SpreadElement spread) {
                    Expression iterable = spread.getArgument();
                    if (call != null) {
                        boolean passed = !InvocationCompiler.passesArray(call);
                        compilerContext.compileExpression(iterable);
                        emitter.emitSourcePosition((passed ? call : iterable).getLocation());
                        compilerContext.callSiteNames.nameSpreadArgument(iterable, passed);
                    } else {
                        compilerContext.callSiteNames.compileIterable(compilerContext, iterable,
                                CallSiteNames.Role.ITERATION);
                        emitter.emitSourcePosition(iterable.getLocation());
                        emitter.emitCallSite(
                                CallPrinter.printIterable(iterable, ExpressionPositions.of(iterable), false));
                    }
                    emitter.emitOpcode(Opcode.APPEND);
                } else {
                    compilerContext.compileExpression(element);
                    emitter.emitArrayElement();
                    endsInHole = false;
                }
            }
            if (endsInHole) {
                emitter.emitOpcode(Opcode.DUP1);
                emitter.emitOpcodeAtom(Opcode.PUT_FIELD, "length");
            }
        }
        emitter.emitOpcode(Opcode.DROP);
    }

    /** Whether an element that follows {@code index} others can be evaluated on top of them. */
    private static boolean staysOnStack(Expression element, int index, boolean arguments) {
        if (element == null || element instanceof SpreadElement) {
            return false;
        }
        return index < INDEXED_ELEMENT_SLOTS || index < MAX_STACK_ELEMENTS && !arguments && !element.containsCall();
    }
}
