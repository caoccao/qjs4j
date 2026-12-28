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
 * Whether an import or export declaration can follow other code, or other code can follow it, on the same line is what
 * automatic semicolon insertion says: a declaration that needs a semicolon and has neither one nor a line terminator
 * after it is a SyntaxError.
 */
public class JSModuleAutomaticSemicolonInsertionTest extends BaseJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
    }

    @Test
    public void testBlockBeforeAnExportIsSplitSafely() {
        assertModuleResultWithJavet("{ globalThis.__probe = 1; } export const v = 2; globalThis.result = String(v);");
    }

    @Test
    public void testClassDeclarationBeforeAnExportIsSplitSafely() {
        assertModuleResultWithJavet(
                "class K { m() { return 'k'; } } export const v = new K().m(); globalThis.result = v;");
    }

    @Test
    public void testExplicitSemicolonBeforeAnExportIsSplitSafely() {
        assertModuleResultWithJavet("const t = 'first'; export const v = 'second'; globalThis.result = t + ',' + v;");
    }

    @Test
    public void testExportClauseWithoutASemicolonBeforeMoreCodeIsRejected() {
        // The reproducer from the review. `export {}` needs a semicolon, and there is neither one
        // nor a line terminator in front of `let`.
        assertErrorWithJavet("export {} let x = 1;");
    }

    @Test
    public void testExportSeparatedByALineTerminatorStaysValid() {
        assertModuleResultWithJavet("export {}\nlet x = 'kept';\nglobalThis.result = x;");
    }

    @Test
    public void testExportSeparatedByASemicolonStaysValid() {
        assertModuleResultWithJavet("export {}; let x = 'kept'; globalThis.result = x;");
    }

    @Test
    public void testFunctionDeclarationBeforeAnExportIsSplitSafely() {
        // A function body's closing brace terminates the declaration without a semicolon, so a
        // break in front of the export cannot change the parse.
        assertModuleResultWithJavet("function f() { return 'called'; } export const v = f(); globalThis.result = v;");
    }

    @Test
    public void testImportWithoutASemicolonBeforeMoreCodeIsRejected() {
        assertErrorWithJavet("import { v } from './dep.mjs' let x = 1;");
    }

    @Test
    public void testObjectLiteralWithoutASemicolonBeforeAnExportIsRejected() {
        // The closing brace here ends an expression statement, which does need a semicolon —
        // unlike the block and class-body braces above. Telling those apart is the grammar's job,
        // which is why the source is parsed rather than scanned for this.
        assertErrorWithJavet("let o = { a: 1 } export const v = 2;");
    }

    @Test
    public void testRejectionNamesTheOffendingTokenTheWayTheGrammarDoes() {
        // The rejection comes from the parser, so the token is named by category — reserved word,
        // strict-mode reserved word, identifier, number, string — rather than quoted verbatim.
        // Module code is strict, so `let`, `static` and `yield` are reserved here.
        assertErrorWithJavet("export {} static", "export {} yield", "export {} enum", "export {} await",
                "export {} someIdentifier", "export {} 42", "export {} 'a string'", "export {} null",
                "export {} function f() {}", "export {} (x)", "export {} from");
    }

    @Test
    public void testSeveralExportDeclarationsOnOneLineStayValid() {
        assertModuleResultWithJavet(
                "export function a() { return 1; } export function b() { return 2; } globalThis.result = String(a() + b());");
    }

    @Test
    public void testStatementWithoutASemicolonBeforeAnExportIsRejected() {
        assertErrorWithJavet("const t = 1 export const v = 2;");
    }
}
