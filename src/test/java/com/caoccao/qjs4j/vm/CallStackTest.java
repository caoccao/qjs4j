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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

/**
 * {@link CallStack} bounds and diagnostics. An underflow, an out-of-range stack top or an internal marker where a value
 * belongs is an engine invariant failure, reported as {@link JSEngineInvariantException} with the stack state; vacated
 * slots are cleared so the values they held become collectable; and exhausting the ceiling is the script-visible
 * {@code RangeError}.
 */
public class CallStackTest {

    @Test
    public void testACeilingThatIsNotAPowerOfTwoStepIsReachedInFull() {
        // Measured through recursion the depth also depends on the Java thread stack, which ends the recursion first on
        // some hosts. The stack itself must hold exactly its ceiling, whatever the ceiling is.
        for (int maxStackSize : new int[]{16_384, 20_000}) {
            CallStack stack = new CallStack(maxStackSize);
            for (int index = 0; index < maxStackSize; index++) {
                stack.push(JSNumber.of(index));
            }
            assertThat(stack.getStackTop()).isEqualTo(maxStackSize);
            assertThat(stack.peek(0)).isEqualTo(JSNumber.of(maxStackSize - 1));
            assertThatThrownBy(() -> stack.push(JSNumber.of(0))).isInstanceOf(JSRangeErrorException.class)
                    .hasMessage("Maximum call stack size exceeded");
            assertThat(stack.getStackTop()).isEqualTo(maxStackSize);
        }
    }

    @Test
    public void testDropClearsVacatedSlots() {
        CallStack stack = new CallStack();
        stack.push(JSNumber.of(1));
        stack.push(JSNumber.of(2));
        stack.push(JSNumber.of(3));
        stack.drop(2);
        assertThat(stack.getStackTop()).isEqualTo(1);
        assertThat(stack.stack[1]).isNull();
        assertThat(stack.stack[2]).isNull();
        assertThat(stack.peek(0)).isEqualTo(JSNumber.of(1));
    }

    @Test
    public void testDropOfZeroAndOfTheWholeStackAreAccepted() {
        CallStack stack = new CallStack();
        stack.push(JSNumber.of(1));
        stack.push(JSNumber.of(2));
        assertThatCode(() -> stack.drop(0)).doesNotThrowAnyException();
        assertThat(stack.getStackTop()).isEqualTo(2);
        assertThatCode(() -> stack.drop(2)).doesNotThrowAnyException();
        assertThat(stack.getStackTop()).isZero();
    }

    @Test
    public void testDropRejectsCountBeyondTheStackDepth() {
        CallStack stack = new CallStack();
        stack.push(JSNumber.of(1));
        assertThatThrownBy(() -> stack.drop(2)).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Stack underflow in drop");
        assertThatThrownBy(() -> stack.drop(-1)).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Stack underflow in drop");
        assertThat(stack.getStackTop()).as("a rejected drop must not move the stack top").isEqualTo(1);
    }

    @Test
    public void testEnsureCapacityKeepsTheLiveSlotsAndStopsAtTheCeiling() {
        CallStack stack = new CallStack(20_000);
        stack.push(JSNumber.of(1));
        stack.push(JSNumber.of(2));
        stack.ensureCapacity(10_000);
        assertThat(stack.stack.length).isGreaterThanOrEqualTo(10_000);
        assertThat(stack.peek(0)).isEqualTo(JSNumber.of(2));
        assertThat(stack.peek(1)).isEqualTo(JSNumber.of(1));
        stack.ensureCapacity(20_000);
        assertThat(stack.stack.length).isEqualTo(20_000);
        assertThatThrownBy(() -> stack.ensureCapacity(20_001)).isInstanceOf(JSRangeErrorException.class)
                .hasMessage("Maximum call stack size exceeded");
        assertThat(stack.getStackTop()).isEqualTo(2);
    }

    @Test
    public void testGrowingBeyondTheMaximumRaisesRangeError() {
        CallStack stack = new CallStack();
        // The capacity check must come before the doubling loop; the loop used to overflow to a
        // negative int and spin forever instead of reaching the guard. The error is a RangeError
        // with V8's wording, matching what the VM's own frame-depth limit reports — the same
        // condition used to reach scripts under two different names.
        assertThatThrownBy(() -> {
            for (int index = 0; index <= 65536; index++) {
                stack.push(JSNumber.of(index));
            }
        }).isInstanceOf(JSRangeErrorException.class).hasMessage("Maximum call stack size exceeded");
    }

    @Test
    public void testPeekAndPopUnderflowRaiseEngineInvariantFailures() {
        CallStack stack = new CallStack();
        assertThatThrownBy(stack::pop).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Stack underflow in pop");
        assertThatThrownBy(stack::popStackValue).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Stack underflow in popStackValue");
        assertThatThrownBy(() -> stack.peek(0)).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Stack underflow in peek");
        assertThatThrownBy(() -> stack.set(0, JSNumber.of(1))).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Stack underflow in set");
    }

    @Test
    public void testPopOfAnInternalMarkerIsDiagnosable() {
        CallStack stack = new CallStack();
        stack.pushStackValue(new JSCatchOffset(42, false));
        assertThatThrownBy(stack::pop).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Internal engine error").hasMessageContaining("JSCatchOffset");
    }

    @Test
    public void testPushAndPopRoundTrip() {
        CallStack stack = new CallStack();
        stack.push(JSNumber.of(1));
        stack.push(JSNumber.of(2));
        assertThat(stack.getStackTop()).isEqualTo(2);
        assertThat(stack.peek(0)).isEqualTo(JSNumber.of(2));
        assertThat(stack.peek(1)).isEqualTo(JSNumber.of(1));
        assertThat(stack.pop()).isEqualTo(JSNumber.of(2));
        assertThat(stack.pop()).isEqualTo(JSNumber.of(1));
        assertThat(stack.getStackTop()).isZero();
    }

    @Test
    public void testSetStackTopClearsVacatedSlotsWhenShrinking() {
        CallStack stack = new CallStack();
        for (int index = 0; index < 5; index++) {
            stack.push(JSNumber.of(index));
        }
        stack.setStackTop(2);
        assertThat(stack.getStackTop()).isEqualTo(2);
        for (int index = 2; index < 5; index++) {
            assertThat(stack.stack[index]).as("slot %d", index).isNull();
        }
        assertThat(stack.peek(0)).isEqualTo(JSNumber.of(1));
    }

    @Test
    public void testSetStackTopRejectsAnOutOfRangeTop() {
        CallStack stack = new CallStack();
        assertThatThrownBy(() -> stack.setStackTop(-1)).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Invalid stack top");
        assertThatThrownBy(() -> stack.setStackTop(Integer.MAX_VALUE)).isInstanceOf(JSEngineInvariantException.class)
                .hasMessageContaining("Invalid stack top");
    }

    @Test
    public void testTheOperandStackCeilingIsARuntimeOption() {
        JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(512));
        try (JSContext small = runtime.createContext()) {
            // Generated code has its operands in the frames of the JVM.
            small.getVirtualMachine().codeRealm = null;
            assertThat(runtime.getOptions().getMaxOperandStackSize()).isEqualTo(512);
            assertThat(small.eval("""
                    function deep(n) { return n === 0 ? 0 : 1 + deep(n - 1); }
                    var outcome;
                    try { deep(2000); outcome = 'completed'; } catch (e) { outcome = e.name + ': ' + e.message; }
                    outcome""").toString()).isEqualTo("RangeError: Maximum call stack size exceeded");
        } finally {
            runtime.close();
        }
        JSRuntime defaultRuntime = new JSRuntime(new JSRuntimeOptions());
        try (JSContext roomy = defaultRuntime.createContext()) {
            assertThat(roomy.eval("""
                    function deep(n) { return n === 0 ? 0 : 1 + deep(n - 1); }
                    deep(2000)""").toString()).isEqualTo("2000");
        } finally {
            defaultRuntime.close();
        }
        assertThat(new JSRuntimeOptions().getMaxOperandStackSize())
                .isEqualTo(JSRuntimeOptions.DEFAULT_MAX_OPERAND_STACK_SIZE);
        assertThatThrownBy(() -> new JSRuntimeOptions().setMaxOperandStackSize(0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
