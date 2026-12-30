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

import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Leaving blocks by a {@code return}, {@code break} or {@code continue}: each boundary the jump crosses is handled in
 * the order the boundaries nest, innermost first — a try block's catch handler is removed, a scope's {@code using}
 * resources are disposed, a {@code finally} block runs, a loop's iterator is closed, the enumerator of a
 * {@code for...in} loop is dropped, a {@code finally} body that is running as a subroutine is left. The values each
 * boundary keeps on the operand stack are then on top when it is handled, and the order is the specification's:
 * {@code using outer; try { using inner; return; } finally { ... }} disposes inner, runs the finally block, then
 * disposes outer. A boundary outside a try block runs after the block's catch handler is removed, so the catch clause
 * does not catch what it throws.
 */
final class UnwindCompiler {
    private UnwindCompiler() {
    }

    private static List<Boundary> collectBoundaries(CompilerContext compilerContext, int scopeDepth,
            LoopContext target) {
        int targetOrdinal = target == null ? -1 : target.unwindOrdinal;
        List<Boundary> boundaries = new ArrayList<>();
        for (CompilerScope scope : compilerContext.scopeManager) {
            if (scope.getScopeDepth() > scopeDepth
                    && (scope.getUsingStackLocalIndex() != null || scope.getUsingCatchJumpPosition() >= 0)) {
                boundaries.add(new Boundary(scope.getUnwindOrdinal(), () -> emitScopeExit(compilerContext, scope)));
            }
        }
        for (int catchOrdinal : compilerContext.catchHandlerOrdinals) {
            if (catchOrdinal > targetOrdinal) {
                boundaries.add(new Boundary(catchOrdinal, () -> emitCatchExit(compilerContext.emitter)));
            }
        }
        for (TryStatementCompiler.FinallyHandler handler : compilerContext.activeFinallyHandlers) {
            if (handler.unwindOrdinal > targetOrdinal) {
                boundaries.add(new Boundary(handler.unwindOrdinal,
                        () -> TryStatementCompiler.emitFinallyGosub(compilerContext, handler)));
            }
        }
        for (int subroutineOrdinal : compilerContext.finallySubroutineOrdinals) {
            if (subroutineOrdinal > targetOrdinal) {
                // A finally body runs as a subroutine above its completion value and GOSUB return address.
                boundaries.add(new Boundary(subroutineOrdinal, () -> compilerContext.emitter.emitDrops(2)));
            }
        }
        for (LoopContext loop : compilerContext.loopManager) {
            if (loop == target) {
                break;
            }
            if (loop.hasIterator) {
                boundaries.add(new Boundary(loop.unwindOrdinal,
                        () -> IteratorCompiler.emitLoopIteratorClose(compilerContext, loop)));
            } else if (loop.hasEnumerator && target != null) {
                // A return discards the operand stack in the end. Until then, an enumerator does no harm there.
                boundaries.add(new Boundary(loop.unwindOrdinal, () -> compilerContext.emitter.emitDrops(1)));
            }
        }
        return boundaries;
    }

    /** Remove the topmost catch handler and the values above it. Stack: catch ... -> (empty) */
    private static void emitCatchExit(BytecodeEmitter emitter) {
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitOpcode(Opcode.NIP_CATCH);
        emitter.emitOpcode(Opcode.DROP);
    }

    /** Leave a scope: remove the handler that disposes its resources on a throw, then dispose them. */
    private static void emitScopeExit(CompilerContext compilerContext, CompilerScope scope) {
        if (scope.getUsingCatchJumpPosition() >= 0) {
            emitCatchExit(compilerContext.emitter);
        }
        UsingScopeCompiler.emitScopeUsingDisposal(compilerContext, scope);
    }

    /**
     * Emit the unwinding of every boundary between the current position and {@code target}.
     *
     * @param compilerContext
     *            the function's compiler context
     * @param scopeDepth
     *            the depth of the scope the jump lands in; deeper scopes are left
     * @param target
     *            the loop or labeled statement the jump lands in, which is not left, or null for a {@code return},
     *            which leaves every boundary of the function
     */
    static void emitUnwind(CompilerContext compilerContext, int scopeDepth, LoopContext target) {
        List<Boundary> boundaries = collectBoundaries(compilerContext, scopeDepth, target);
        boundaries.sort(Comparator.comparingInt(Boundary::ordinal).reversed());
        for (Boundary boundary : boundaries) {
            boundary.emitter().run();
        }
    }

    /**
     * Whether a jump from the current position to {@code target} leaves any boundary: a {@code return} with none to
     * leave needs no code between computing its value and returning it.
     *
     * @param compilerContext
     *            the function's compiler context
     * @param scopeDepth
     *            the depth of the scope the jump lands in
     * @param target
     *            the loop or labeled statement the jump lands in, or null for a {@code return}
     * @return true when {@link #emitUnwind} would emit anything
     */
    static boolean hasBoundaries(CompilerContext compilerContext, int scopeDepth, LoopContext target) {
        return !collectBoundaries(compilerContext, scopeDepth, target).isEmpty();
    }

    private record Boundary(int ordinal, Runnable emitter) {
    }
}
