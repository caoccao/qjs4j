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
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedMethod;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The operand stack, locals, arguments and property values are arrays of the value roots. From JDK 21 on, C2 does not
 * trust a declared interface type, so when those roots were interfaces every store into such an array carried a
 * run-time type check that speculated on the stored class, and the compiled interpreter loop was discarded each time a
 * store site met a class it had not seen: 40 {@code array_check} deoptimizations of {@code Interpreter.run} in this
 * workload on JDK 21 and 25. With the roots as classes a store needs no check. JDK 17 never produced the trap, so the
 * test is meaningful when the suite runs on a newer JDK ({@code -PtestJavaVersion=21} or {@code 25}).
 */
@Tag("performance")
public class InterpreterDeoptimizationTest extends BaseTest {
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    public void testStoresIntoValueArraysNeverDeoptimize() throws IOException {
        Path file = Files.createTempFile("qjs4j-deoptimization", ".jfr");
        try {
            try (Recording recording = new Recording()) {
                recording.enable("jdk.Deoptimization");
                recording.start();
                // Five workloads that each bring new value classes to the same store sites.
                assertThat(resetContext()
                        .eval("""
                                function series(fn, rounds) { var result; for (var r = 0; r < rounds; r++) { result = fn(); } return result; }
                                [series(function () { function fib(n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); } return fib(22); }, 10),
                                 series(function () { var o = {}; for (var i = 0; i < 1000; i++) o['k' + i] = i; var s = 0; for (var r = 0; r < 30; r++) for (var k in o) s += o[k]; return s; }, 10),
                                 series(function () { var s = 0; for (var i = 0; i < 20000; i++) { try { throw new Error('x'); } catch (e) { s++; } } return s; }, 10),
                                 series(function () { var o = { v: 0, inc: function (d) { this.v += d; return this.v; } }; for (var i = 0; i < 300000; i++) { o.inc(1); } return o.v; }, 6),
                                 series(function () { class P { constructor(x) { this.x = x; } get() { return this.x; } } var s = 0; for (var i = 0; i < 100000; i++) { s += new P(i).get(); } return s; }, 6)].join()""")
                        .toString()).isEqualTo("17711,14985000,20000,300000,4999950000");
                recording.stop();
                recording.dump(file);
            }
            List<String> arrayChecks = new ArrayList<>();
            for (RecordedEvent event : RecordingFile.readAllEvents(file)) {
                RecordedMethod method = event.getValue("method");
                if ("array_check".equals(event.getString("reason"))
                        && method.getType().getName().startsWith("com.caoccao.qjs4j.")) {
                    arrayChecks.add(
                            method.getType().getName() + "." + method.getName() + " at bci " + event.getInt("bci"));
                }
            }
            assertThat(arrayChecks).as("array-store deoptimizations on Java %s", System.getProperty("java.version"))
                    .isEmpty();
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
