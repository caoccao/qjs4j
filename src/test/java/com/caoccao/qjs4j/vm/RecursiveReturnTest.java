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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class RecursiveReturnTest extends BaseJavetTest {
    @Test
    public void testBaseCaseCountsAgainstCallDepth() {
        context.setMaxCallDepth(2);
        assertEvalString("""
                function down(n) {
                    if (n <= 0) return 7;
                    return down(n - 1);
                }
                try { down(1); } catch (e) { e.name; }
                """, "RangeError");
        context.setMaxCallDepth(3);
        assertEvalNumber("down(1)", 7);
    }

    @Test
    public void testCapturedCalleeCanChange() {
        assertStringWithJavet("""
                (() => {
                    function f(n) { return n < 2 ? n : f(n - 1) + other(n - 2); }
                    let other = f;
                    const log = [f(6)];
                    other = n => { log.push(n); return n * 2; };
                    log.push(f(5));
                    other = n => { log.push(n); throw 'stop'; };
                    try { f(4); } catch (e) { log.push(e); }
                    other = f;
                    log.push(f(6));
                    return log.join();
                })()
                """);
    }

    @Test
    public void testCoercionAndSideEffectsRunOnce() {
        assertStringWithJavet("""
                var log = [];
                var key = { valueOf() { log.push('convert'); return 0; } };
                function lookup(n) {
                    if (n < 1) return n;
                    return lookup(key);
                }
                function sum(n) {
                    if (n <= 0) return 10 + log.push('base');
                    return n + sum(n - 1);
                }
                [lookup(1) === key, sum(3), log.join('/')].join()
                """);
        assertStringWithJavet("""
                function descend(n) {
                    return n > 0 ? descend({ valueOf() { throw 'stop'; } }) : n;
                }
                try { descend(1); } catch (e) { String(e); }
                """);
    }

    @Test
    public void testDecodedRecursionUsesCurrentClosure() {
        assertStringWithJavet("""
                (() => {
                    function make(offset) {
                        function f(n) { return n <= 0 ? 1 : f(n - 1) + next(n - 1); }
                        let next = f;
                        return [f, () => { next = n => offset + n; }];
                    }
                    const [a, changeA] = make(10);
                    const [b, changeB] = make(20);
                    const results = [a(6), b(5)];
                    changeB();
                    results.push(b(4), a(4));
                    changeA();
                    return results.concat(a(3), b(3)).join();
                })()
                """);
    }

    @Test
    public void testIfTrueAndNonReturningIntegerLoad() {
        // if (n > 0) return true; else return 100000 + n;
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitter.emitOpcode(Opcode.GT);
        int branch = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitIntOperand(Opcode.PUSH_I32, 100000);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitOpcode(Opcode.RETURN);
        emitter.patchJump(branch, emitter.currentOffset());
        emitter.emitOpcode(Opcode.PUSH_TRUE);
        emitter.emitOpcode(Opcode.RETURN);
        JSBytecodeFunction function = new JSBytecodeFunction(context, emitter.build(1), "select", 1, JSValue.NO_ARGS,
                null, false, false, false, false, true, "function select(n) { return n > 0 ? true : 100000 + n; }");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
        assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, new JSValue[]{JSNumber.of(0)}, 1)).isNull();
        assertThat(virtualMachine.interruptCounter).isEqualTo(VirtualMachine.INTERRUPT_CHECK_INTERVAL);
        assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, new JSValue[]{JSNumber.of(1)}, 1))
                .isSameAs(JSBoolean.TRUE);
    }

    @Test
    public void testInterruptBudgetAndStackSpace() {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                function first(n, limit) { return n >= limit ? n : first(n + 1, limit); }
                first
                """);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int cost = 1 + function.getBytecode().getInstructions().length / Interpreter.CODE_BYTES_PER_COUNT;
        JSValue[] args = {JSNumber.of(4), JSNumber.of(3)};
        virtualMachine.interruptCounter = 2 * cost;
        assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 1)).isNull();
        assertThat(virtualMachine.interruptCounter).isEqualTo(2 * cost);
        int top = virtualMachine.valueStack.stackTop;
        virtualMachine.valueStack.stack[top] = function;
        virtualMachine.valueStack.stack[top + 1] = context.createJSObject();
        assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 2)).isSameAs(args[0]);
        assertThat(virtualMachine.valueStack.stack[top]).isNull();
        assertThat(virtualMachine.valueStack.stack[top + 1]).isNull();
        assertThat(virtualMachine.valueStack.stackTop).isEqualTo(top);
        assertThat(virtualMachine.interruptCounter).isEqualTo(cost);
        // Hitting the poll boundary must run the full entry path, even for this same base case.
        assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 2)).isNull();
        assertThat(virtualMachine.interruptCounter).isEqualTo(cost);
        virtualMachine.interruptCounter = 2 * cost;
        virtualMachine.valueStack.setStackTop(virtualMachine.valueStack.stack.length - 1);
        try {
            assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 2)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(2 * cost);
        } finally {
            virtualMachine.valueStack.setStackTop(top);
        }
    }

    @Test
    public void testNestedArithmetic() {
        assertStringWithJavet("""
                (() => {
                    function product(n) { return n <= 0 ? 1000000000 : n * product(n - 1); }
                    function up(n) { return n >= 3 ? n : up(n + 1) - n; }
                    function combine(n) { return n < 2 ? n : combine(n - 1) * 2 - combine(n - 2); }
                    function bits(n) { return n < 1 ? 1 : bits(n - 1) << 6; }
                    function down(n) { return n <= 0 ? 0 : 1 + down(n - 1); }
                    return [product(5), up(-2), combine(8), bits(6), down(100)].join();
                })()
                """, """
                (() => {
                    function signed(n) { return n <= 0 ? n : signed(n - 1) * -1; }
                    function pow(n) { return n < 1 ? 1n : pow(n - 1) * 2n; }
                    function special(n) { return n > 0 ? special(n - 1) + n : n; }
                    return [Object.is(signed(3), -0), pow(12), Number.isNaN(special(NaN)),
                            special(-Infinity), special(2.5)].join();
                })()
                """);
    }

    @Test
    public void testNestedCallLimitsAndRollback() {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                (() => {
                    function fib(n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); }
                    return fib;
                })()
                """);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        JSValue[] args = {JSNumber.of(4)};
        int cost = 1 + function.getBytecode().getInstructions().length / Interpreter.CODE_BYTES_PER_COUNT;
        // fib(4) takes nine calls, four levels and six slots including the left result of each pending addition.
        int budget = 9 * cost;
        int top = virtualMachine.valueStack.getStackTop();
        int originalBudget = virtualMachine.interruptCounter;
        int originalLimit = context.getMaxCallDepth();
        StackFrame caller = virtualMachine.currentFrame;
        virtualMachine.currentFrame = new StackFrame(function, JSUndefined.INSTANCE, args, 1, caller,
                JSUndefined.INSTANCE, top);
        try {
            context.setMaxCallDepth(virtualMachine.currentFrame.getFrameDepth() + 4);
            virtualMachine.interruptCounter = budget;
            assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 1)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(budget);

            virtualMachine.interruptCounter = budget + 1;
            context.setMaxCallDepth(virtualMachine.currentFrame.getFrameDepth() + 3);
            assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 1)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(budget + 1);

            context.setMaxCallDepth(virtualMachine.currentFrame.getFrameDepth() + 4);
            virtualMachine.valueStack.setStackTop(virtualMachine.valueStack.stack.length - 5);
            assertThat(virtualMachine.interpreter.tryRecursiveReturn(function, args, 1)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(budget + 1);
            assertThat(virtualMachine.valueStack.getStackTop()).isEqualTo(virtualMachine.valueStack.stack.length - 5);

            virtualMachine.valueStack.setStackTop(virtualMachine.valueStack.stack.length - 6);
            assertNumberValue(virtualMachine.interpreter.tryRecursiveReturn(function, args, 1), 3);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertThat(virtualMachine.valueStack.getStackTop()).isEqualTo(virtualMachine.valueStack.stack.length - 6);
        } finally {
            virtualMachine.currentFrame = caller;
            virtualMachine.interruptCounter = originalBudget;
            context.setMaxCallDepth(originalLimit);
            virtualMachine.valueStack.setStackTop(top);
        }
    }

    @Test
    public void testNestedCallsInSuspendingFunctions() {
        JSPromise promise = (JSPromise) context.eval("""
                function sum(n) { return n <= 0 ? 0 : n + sum(n - 1); }
                function* values(n) {
                    yield sum(n);
                    if (n > 0) yield* values(n - 1);
                }
                (async function() {
                    const before = sum(3);
                    await 0;
                    return [before, sum(4), ...values(3)].join();
                })()
                """);
        assertThat(awaitPromise(promise)).isTrue();
        assertThat(promise.getState()).isEqualTo(JSPromise.PromiseState.FULFILLED);
        assertStringValue(promise.getResult(), "6,10,6,3,1,0");
    }

    @Test
    public void testNestedDepthErrorRestoresCaller() {
        context.setMaxCallDepth(5);
        assertEvalString("""
                const read = (() => {
                    function sum(n) { return n <= 0 ? 0 : n + sum(n - 1); }
                    return sum;
                })();
                let error;
                try { read(4); } catch (e) { error = e.name; }
                error + ':' + read(3)
                """, "RangeError:6");
    }

    @Test
    public void testParameterBindings() {
        assertStringWithJavet("""
                function missing(n, value) { return n < 1 ? value : missing(n - 1); }
                function extra(n) {
                    var x;
                    return n < 1 ? x : extra(n - 1, 'extra');
                }
                var calls = 0;
                function defaults(n, x = ++calls) {
                    return n < 1 ? x : defaults(n - 1);
                }
                [typeof missing(1, 42), typeof extra(1), defaults(2), calls].join()
                """);
    }

    @Test
    public void testRecursiveBranches() {
        assertIntegerWithJavet("""
                function fib(k) { return k < 2 ? k : fib(k - 1) + fib(k - 2); }
                fib(20)
                """);
        assertStringWithJavet("""
                function identity(n, limit, value) {
                    if (n >= limit) return value;
                    return identity(n + 1, limit, value);
                }
                function count(n) { return n > 0 ? 1 + count(n - 1) : 0; }
                function positive(n) { return n <= 0 ? false : positive(n - 1); }
                var obj = {};
                [identity(1, 3, obj) === obj, count(5), positive(3)].join()
                """);
    }

    @Test
    public void testSpecialNumbersAndBigInt() {
        assertStringWithJavet("""
                function up(n, x) { return n < 0 ? up(x, x) : n; }
                function down(n, x) { return n > 0 ? down(x, x) : n; }
                [Object.is(down(1, -0), -0), Number.isNaN(up(-1, NaN)),
                 up(-1, Infinity), down(1, -Infinity), typeof down(1, 0n)].join()
                """);
    }

    @Test
    public void testUnsupportedRecursiveOperators() {
        assertStringWithJavet("""
                (() => {
                    function halve(n) { return n <= 0 ? 1 : halve(n - 1) / 2; }
                    function split(n) { return n < 1 ? n : 1 + split(n / 2); }
                    return [halve(5), split(8)].join();
                })()
                """);
    }
}
