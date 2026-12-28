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

package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@code import.meta} used as a value: one null-prototype object per module, the same on every read. Compared with V8.
 */
public class JSModuleImportMetaTest extends BaseJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
    }

    @Test
    public void testASloppyFunctionCalledFromModuleCodeHasNoCaller() {
        assertModuleResultWithJavet("""
                const callee = new Function('return String(arguments.callee.caller)');
                export const result = callee();
                globalThis.result = result;""");
    }

    @Test
    public void testImportMetaAsAValue() {
        assertModuleResultWithJavet("""
                const meta = import.meta;
                export const kind = typeof meta + ':' + (meta === import.meta) + ':' + Object.getPrototypeOf(meta);
                globalThis.result = kind;""");
    }
}
