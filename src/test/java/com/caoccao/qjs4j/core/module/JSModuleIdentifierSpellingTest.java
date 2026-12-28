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
 * How a name is spelled is not what the name is: {@code café} is an identifier, {@code \\u0078} <em>is</em> {@code x},
 * and the {@code StringValue} of {@code "a\\u002db"} is {@code a-b}.
 * <p>
 * These are the cases expressible in a single module, so V8 can be the arbiter directly. The cross-module halves —
 * escaped specifiers, escaped arbitrary export names between two files — need a module graph on disk and live in
 * {@link JSModuleNameResolutionTest}.
 */
public class JSModuleIdentifierSpellingTest extends BaseJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
    }

    @Test
    public void testADefaultExportedUnicodeFunctionName() {
        assertModuleResultWithJavet("""
                export default function café() { return 42; }
                globalThis.result = String(café());""");
    }

    @Test
    public void testAnAstralIdentifierIsExported() {
        // Outside the BMP, so the name is two code units and a scan that walks chars must not split
        // it.
        assertModuleResultWithJavet("export const 𝑥 = 42;\nglobalThis.result = String(𝑥);");
    }

    @Test
    public void testAnAsyncUnicodeExportedFunctionName() {
        assertModuleResultWithJavet("""
                export async function café() { return 42; }
                globalThis.result = String(typeof café);""");
    }

    @Test
    public void testAnEscapedExportedClassName() {
        assertModuleResultWithJavet("export class \\u0043af\\u00e9 {}\nglobalThis.result = String(typeof Café);");
    }

    @Test
    public void testAnEscapedExportedConstName() {
        assertModuleResultWithJavet("export const \\u0078 = 42;\nglobalThis.result = String(x);");
    }

    @Test
    public void testAnEscapedExportedFunctionName() {
        assertModuleResultWithJavet("export function \\u0066oo() { return 42; }\nglobalThis.result = String(foo());");
    }

    @Test
    public void testAnEscapedIdentifierInALaterPosition() {
        assertModuleResultWithJavet("export const a\\u0062c = 42;\nglobalThis.result = String(abc);");
    }

    @Test
    public void testAnEscapedRenamedExportName() {
        assertModuleResultWithJavet("const x = 42;\nexport { x as \\u0079 };\nglobalThis.result = String(x);");
    }

    @Test
    public void testAStringExportNameWithAnEscape() {
        // ES2022 arbitrary module export names. The StringValue is `a-b`, not the eight characters
        // that spell it.
        assertModuleResultWithJavet("const x = 42;\nexport { x as \"a\\u002db\" };\nglobalThis.result = String(x);");
    }

    @Test
    public void testAUnicodeExportedClassName() {
        assertModuleResultWithJavet("export class Café {}\nglobalThis.result = String(typeof Café);");
    }

    @Test
    public void testAUnicodeExportedFunctionName() {
        // The review's reproduction, in one module.
        assertModuleResultWithJavet("export function café() { return 42; }\nglobalThis.result = String(café());");
    }

    @Test
    public void testAUnicodeExportedGeneratorName() {
        assertModuleResultWithJavet("""
                export function* genérateur() { yield 42; }
                globalThis.result = String(genérateur().next().value);""");
    }

    @Test
    public void testAUnicodeExportedLetAndDestructuredNames() {
        assertModuleResultWithJavet("""
                export let { á, b: é } = { á: 1, b: 2 };
                globalThis.result = String(á + é);""");
    }

    @Test
    public void testAUnicodeExportedNameIsAlsoTheExportedName() {
        assertModuleResultWithJavet("""
                export const módulo = 42;
                export function read() { return módulo; }
                globalThis.result = String(read());""");
    }

    @Test
    public void testAUnicodeExportedVarName() {
        assertModuleResultWithJavet("export var été = 42;\nglobalThis.result = String(été);");
    }
}
