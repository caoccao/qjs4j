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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A nonrecursive function run under every operand-stack ceiling from one slot up: below the depth it needs it raises
 * {@code RangeError}, from that depth on it returns its value. Each script exercises opcodes that grow the stack: local
 * loads, closures, empty array literals, the DUP and INSERT families, and reference reads.
 */
public class OperandStackLimitTest {
    private static final String RANGE_ERROR = "RangeError: Maximum call stack size exceeded";

    @Test
    public void testBigIntLiteralStillNeedsItsOperandSlot() {
        assertThat(outcomesByCeiling("(function () { return 7n * 3n + 1n; })")).containsExactly(RANGE_ERROR, "22", "22",
                "22");
    }

    @Test
    public void testBitwiseLiteralStillNeedsItsOperandSlot() {
        assertThat(outcomesByCeiling("(function (a) { return a | 2; })")).containsExactly(RANGE_ERROR, "3", "3", "3");
        assertThat(outcomesByCeiling("(function (a) { return a & 1; })")).containsExactly(RANGE_ERROR, "1", "1", "1");
    }

    @Test
    public void testElementsBeforeACallAddNoSlotsToARecursion() {
        // Each activation holds the call and at most two slots of the literal, whatever its length.
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(1024));
                JSContext context = runtime.createContext()) {
            assertThat(context.eval("""
                    function last(n) { return n === 0 ? 0 : [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, last(n - 1)].length; }
                    function nested(n) { return n === 0 ? 0 : [1, 2, 3, 4, 5, 6, 7, [8, { v: nested(n - 1) }]].length; }
                    function created(n) { this.v = n === 0 ? 0 : [1, 2, 3, 4, 5, 6, 7, 8, new created(n - 1)].length; }
                    function tag(strings, n) { return tagged(n); }
                    function tagged(n) { return n === 0 ? 0 : [1, 2, 3, 4, 5, 6, 7, 8, tag`${n - 1}`].length; }
                    [last(120), nested(120), new created(120).v, tagged(80)].join()
                    """).toString()).isEqualTo("12,8,9,9");
        }
    }

    @Test
    public void testEveryCeilingGivesTheValueOrARangeError() {
        String[][] cases = {{"(function (a) { var x = a, y = a, z = a; return x + (y + z); })", "3"},
                {"(function (a) { let x = a; function g() { return x; } return x + g() + (() => x)(); })", "3"},
                {"(function (a) { return [a, [], [[]]].length + [a, , ].length; })", "5"},
                {"(function (a) { var o = { b: { c: a } }; return o?.b?.c; })", "1"},
                {"(function (a) { return a?.b; })", "undefined"},
                {"(function (a) { var o = {}, k = 'x'; o[k] ||= a; o[k] += a; o[k]++; return o[k]; })", "3"},
                {"(function (a) { var o = { x: a }; with (o) { x++; ++x; } return o.x; })", "3"},
                {"(function (a) { var o = { __proto__: { v: a }, m() { super.v += a; return this.v; } }; return o.m(); })",
                        "2"}};
        for (String[] testCase : cases) {
            List<String> outcomes = outcomesByCeiling(testCase[0]);
            int firstValue = outcomes.indexOf(testCase[1]);
            assertThat(firstValue).as("%s: %s", testCase[0], outcomes).isPositive();
            assertThat(outcomes.subList(0, firstValue)).as(testCase[0]).containsOnly(RANGE_ERROR);
            assertThat(outcomes.subList(firstValue, outcomes.size())).as(testCase[0]).containsOnly(testCase[1]);
        }
    }

    @Test
    public void testForOfLocalBindingStillNeedsBothStepSlots() {
        // The iterator record takes three slots. FOR_OF_NEXT needs two more even when its consumers are fused.
        assertThat(outcomesByCeiling("(function (a) { for (const v of [a]) return v; })")).containsExactly(RANGE_ERROR,
                RANGE_ERROR, RANGE_ERROR, RANGE_ERROR, "1", "1", "1");
    }

    @Test
    public void testLocalLoadsAtTheirOwnDepth() {
        // x + (y + z) holds three locals at once.
        assertThat(outcomesByCeiling("(function (a) { var x = a, y = a, z = a; return x + (y + z); })"))
                .containsExactly(RANGE_ERROR, RANGE_ERROR, "3", "3", "3");
    }

    @Test
    public void testNumericLiteralChainStillNeedsAllOperands() {
        assertThat(outcomesByCeiling("(function (a) { return (a + (a ^ (a >> 1))) & 3; })"))
                .containsExactly(RANGE_ERROR, RANGE_ERROR, RANGE_ERROR, "2", "2", "2");
        assertThat(outcomesByCeiling("(function (a) { return a + a * 0.5; })")).containsExactly(RANGE_ERROR,
                RANGE_ERROR, "1.5", "1.5", "1.5");
        assertThat(outcomesByCeiling("(function (a) { return (a + a) & 3; })")).containsExactly(RANGE_ERROR, "2", "2",
                "2");
        assertThat(outcomesByCeiling("(function (a) { return a - (a ^ (a >> 1)); })")).containsExactly(RANGE_ERROR,
                RANGE_ERROR, RANGE_ERROR, "0", "0", "0");
    }

    @Test
    public void testProtectedExpressionStillNeedsMarkerAndBothOperands() {
        assertThat(outcomesByCeiling("""
                (function (a) {
                  try { a = (a + a) | 0; } catch (e) { throw e; }
                  return a;
                })""")).containsExactly(RANGE_ERROR, RANGE_ERROR, "2", "2", "2");
    }

    @Test
    public void testSuperArgumentListFitsInBoundedSpace() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(8));
                JSContext context = runtime.createContext()) {
            assertThat(context.eval("""
                    class Base { constructor(...args) { this.length = args.length; } }
                    class Child extends Base { constructor() { super(1, 2, 3, 4, 5, 6, 7, 8, 9); } }
                    new Child().length
                    """).toString()).isEqualTo("9");
        }
    }

    /**
     * Call the function the script evaluates to with the argument 1, under each ceiling from one slot up, until it has
     * returned under three consecutive ceilings.
     */
    private static List<String> outcomesByCeiling(String functionSource) {
        List<String> outcomes = new ArrayList<>();
        int successes = 0;
        for (int maxOperandStackSize = 1; successes < 3; maxOperandStackSize++) {
            assertThat(maxOperandStackSize).as("ceiling for %s", functionSource).isLessThan(64);
            JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(maxOperandStackSize));
            try (JSContext context = runtime.createContext()) {
                JSFunction function = (JSFunction) context.eval(functionSource);
                String outcome;
                try {
                    outcome = function.call(context, JSUndefined.INSTANCE, new JSValue[]{JSNumber.of(1)}).toString();
                    successes++;
                } catch (JSVirtualMachineException e) {
                    JSError error = e.getJsError();
                    outcome = error == null
                            ? e.toString()
                            : error.getName().value() + ": " + error.getMessage().value();
                }
                outcomes.add(outcome);
            } finally {
                runtime.close();
            }
        }
        return outcomes;
    }
}
