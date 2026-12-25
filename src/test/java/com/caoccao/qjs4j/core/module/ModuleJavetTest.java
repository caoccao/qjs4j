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

package com.caoccao.qjs4j.core.module;

import com.caoccao.javet.interop.V8Scope;
import com.caoccao.javet.interop.callback.IV8ModuleResolver;
import com.caoccao.javet.values.reference.IV8Module;
import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

abstract class ModuleJavetTest extends BaseJavetTest {
    @TempDir
    Path moduleDirectory;

    /** Run main.mjs, which imports dep.mjs from the same directory, and compare the probe's result with V8. */
    protected void assertModuleWithJavet(String source, String probe) throws IOException {
        Path entry = moduleDirectory.resolve("main.mjs");
        Files.writeString(entry, source);
        assertWithJavet(() -> {
            v8Runtime.resetContext();
            IV8ModuleResolver previousResolver = v8Runtime.getV8ModuleResolver();
            try (V8Scope modules = v8Runtime.getV8Scope()) {
                Map<Path, IV8Module> compiled = new HashMap<>();
                v8Runtime.setV8ModuleResolver((runtime, name, referrer) -> {
                    Path path = moduleDirectory.resolve(name).normalize();
                    // A module that several others import, or that imports itself, is one module.
                    IV8Module module = compiled.get(path);
                    if (module == null) {
                        try {
                            module = modules.add(runtime.getExecutor(Files.readString(path))
                                    .setResourceName(path.toString()).compileV8Module());
                        } catch (IOException error) {
                            throw new UncheckedIOException(error);
                        }
                        compiled.put(path, module);
                    }
                    return module;
                });
                v8Runtime.getExecutor(source).setResourceName(entry.toString()).setModule(true).executeVoid();
                v8Runtime.await();
                return v8Runtime.getExecutor(probe).executeString();
            } finally {
                v8Runtime.setV8ModuleResolver(previousResolver);
            }
        }, () -> {
            resetContext().eval(source, entry.toString(), true);
            context.processMicrotasks();
            return context.eval(probe).toString();
        });
        assertThat(v8Runtime.getV8ModuleCount()).as("V8 module count").isZero();
    }

    protected void writeModule(String name, String source) throws IOException {
        Files.writeString(moduleDirectory.resolve(name), source);
    }
}
