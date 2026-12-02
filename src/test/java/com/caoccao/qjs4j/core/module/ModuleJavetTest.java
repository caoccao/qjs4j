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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

abstract class ModuleJavetTest extends BaseJavetTest {
    @TempDir
    Path moduleDirectory;

    /** Run main.mjs, which imports dep.mjs from the same directory, and compare the probe's result with V8. */
    protected void assertModuleWithJavet(String source, String probe) throws IOException {
        Path entry = moduleDirectory.resolve("main.mjs");
        Files.writeString(entry, source);
        assertWithJavet(() -> {
            v8Runtime.resetContext();
            v8Runtime.setV8ModuleResolver((runtime, name, referrer) -> {
                Path path = moduleDirectory.resolve(name).normalize();
                try {
                    return runtime.getExecutor(Files.readString(path)).setResourceName(path.toString())
                            .compileV8Module();
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
            });
            v8Runtime.getExecutor(source).setResourceName(entry.toString()).setModule(true).executeVoid();
            v8Runtime.await();
            try {
                return v8Runtime.getExecutor(probe).executeString();
            } finally {
                v8Runtime.removeV8Modules(true);
            }
        }, () -> {
            resetContext().eval(source, entry.toString(), true);
            context.processMicrotasks();
            return context.eval(probe).toString();
        });
    }
}
