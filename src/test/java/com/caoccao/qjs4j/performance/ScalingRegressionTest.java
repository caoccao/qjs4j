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

package com.caoccao.qjs4j.performance;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Workloads whose cost must grow linearly with their size, and one whose constant factor was three orders of magnitude
 * off. A scaling case times the same complete script at size n and at size 4n and asserts that the larger run costs
 * less than eight times the smaller one: a linear workload lands near four, a quadratic one near sixteen. A ratio does
 * not depend on how fast the machine is, where an absolute bound would. Each run is the best of three, after one
 * warm-up run of the smaller script, so that JIT compilation is not charged to either side.
 */
@Tag("performance")
public class ScalingRegressionTest extends BaseTest {
    private static final double MAX_RATIO = 8.0;
    private static final int RUNS = 3;

    private void assertLinear(String smallScript, String largeScript, String expectedSmall, String expectedLarge) {
        assertThat(evalText(smallScript)).isEqualTo(expectedSmall);
        long small = bestOf(smallScript, expectedSmall);
        long large = bestOf(largeScript, expectedLarge);
        assertThat((double) large / small)
                .as("4x the work took %d ms against %d ms", large / 1_000_000, small / 1_000_000).isLessThan(MAX_RATIO);
    }

    private long bestOf(String script, String expected) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < RUNS; i++) {
            long start = System.nanoTime();
            String result = evalText(script);
            best = Math.min(best, System.nanoTime() - start);
            assertThat(result).isEqualTo(expected);
        }
        return Math.max(best, 1);
    }

    private String evalText(String script) {
        JSValue value = resetContext().eval(script);
        return value.toString();
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testClosuresKeepOnlyTheVariablesTheyCapture() {
        // A closure kept its creating frame's whole locals array alive, so these 3,000 closures pinned 3,000
        // uncaptured 800 KB arrays and the test JVM's 2 GB heap ended in an uncatchable OutOfMemoryError. V8
        // finishes the same script in 256 MB.
        JSValue value = resetContext().eval("""
                var fs = [];
                function make(i) {
                  var big = new Array(100000).fill(i);
                  var small = big.length + i;
                  return function () { return small; };
                }
                for (var i = 0; i < 3000; i++) fs.push(make(i));
                fs[2999]()""");
        assertThat(value.toString()).isEqualTo("102999");
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    public void testCompilingManyTopLevelFunctionsIsLinear() {
        // Every nested compiler context copied the script's set of top-level names, so compiling N functions
        // cost O(N^2): 40,000 functions took 18 s.
        StringBuilder small = new StringBuilder();
        StringBuilder large = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            String function = "function fn" + i + "(a, b) { var t = a + b + " + i + "; return t > 10 ? t * 2 : t; }\n";
            if (i < 5_000) {
                small.append(function);
            }
            large.append(function);
        }
        assertLinear(small + "fn4999(1, 2)", large + "fn19999(1, 2)", "10004", "40004");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testDrainingAQueueWithShiftMovesElementsInBulk() {
        // Array.prototype.shift ran the generic per-element algorithm on every array, allocating keys and
        // descriptors for each element moved: draining 80,000 elements took 528 s. A drain is O(n^2) element moves
        // in any engine that stores the array contiguously (QuickJS included), so this is a constant-factor
        // defect and the timeout is the assertion: the drain now takes well under a second, three orders of
        // magnitude below the bound.
        JSValue value = resetContext().eval("""
                var q = [];
                for (var i = 0; i < 80000; i++) q.push(i);
                var s = 0;
                while (q.length) s += q.shift();
                var u = [];
                for (var k = 0; k < 20000; k++) u.unshift(k);
                var p = [];
                for (var m = 0; m < 20000; m++) p.push(m);
                while (p.length) p.splice(0, 1);
                [s, u[0], u.length, p.length].join()""");
        assertThat(value.toString()).isEqualTo("3199960000,19999,20000,0");
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    public void testGlobalRegExpOperationsAreLinear() {
        // Each successful match copied the subject into RegExp.leftContext and RegExp.rightContext, so a global
        // replace over a subject with n matches copied O(n^2) characters.
        assertLinear("""
                var str = 'ab'.repeat(25000);
                var re = /a/g;
                var count = 0;
                while (re.exec(str)) count++;
                [str.replace(/a/g, 'X').length, str.split(/a/).length, count].join()""", """
                var str = 'ab'.repeat(100000);
                var re = /a/g;
                var count = 0;
                while (re.exec(str)) count++;
                [str.replace(/a/g, 'X').length, str.split(/a/).length, count].join()""", "50000,25001,25000",
                "200000,100001,100000");
    }
}
