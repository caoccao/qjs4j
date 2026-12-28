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

package com.caoccao.qjs4j.examples;

import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The README's quick start, compiled and run, so that an embedder copying it gets code that compiles: a context comes
 * from {@code runtime.createContext()}, since the {@code JSContext} constructor is not public.
 */
public class ReadmeQuickStartTest {
    @Test
    public void testTheQuickStartCompilesAndRuns() {
        // Kept identical to the README's Java block, apart from collecting what it prints.
        StringBuilder printed = new StringBuilder();
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            // Evaluate JavaScript code
            JSValue result = context.eval("2 + 2");
            printed.append(result).append('\n'); // 4

            // Work with objects
            JSValue object = context.eval("({ name: 'qjs4j', version: '1.0' })");
            if (object instanceof JSObject jsObject) {
                JSValue name = jsObject.get("name");
                printed.append(name).append('\n'); // qjs4j
            }

            // Use modern JavaScript features
            JSValue promise = context.eval("Promise.resolve(42)");
            // Process microtasks to settle promises
            context.processMicrotasks();
            assertThat(promise).isInstanceOf(JSObject.class);
        }
        assertThat(printed.toString()).isEqualTo("4\nqjs4j\n");
    }

    @Test
    public void testTheReadmeShowsThisCode() throws IOException {
        String readme = Files.readString(Path.of("README.md"));
        assertThat(readme)
                .contains("try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {")
                .doesNotContain("new JSContext(");
    }
}
