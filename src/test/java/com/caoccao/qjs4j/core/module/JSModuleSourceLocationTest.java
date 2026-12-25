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

import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * The early errors of a module, those that the bytecode compiler raises included, have a position in the source that
 * the caller passed, or in that of the dependency that has the error.
 * <p>
 * These assertions are about {@link JSException#getSourceLocation()}, which is an embedder-facing Java API with no
 * JavaScript counterpart, so they cannot be made against V8. The messages themselves are compared with V8 in
 * {@link JSModuleAutomaticSemicolonInsertionTest} and the other Javet suites.
 */
public class JSModuleSourceLocationTest extends ModuleFileTest {

    /**
     * Assert that a module's compile error is reported where the caller can find it.
     *
     * @param source
     *            the module source
     * @param filename
     *            the name to evaluate it under
     * @param expectedLine
     *            the 1-based line the error is on
     * @param expectedColumn
     *            the 1-based column the error is on
     */
    private void assertModuleErrorIsInTheCallersSource(String source, String filename, int expectedLine,
            int expectedColumn) {
        SourceLocation location = moduleErrorLocation(source, filename);
        assertThat(location).as("the error carries a location").isNotNull();
        assertThat(location.line()).as("line of: " + source).isEqualTo(expectedLine);
        assertThat(location.column()).as("column of: " + source).isEqualTo(expectedColumn);
        assertThat(location.offset()).as("start offset of: " + source).isBetween(0, source.length());
        assertThat(location.endOffset()).as("end offset of: " + source).isBetween(location.offset(), source.length());
        assertThat(location).as("the reported location matches compiling the untouched source")
                .isEqualTo(untouchedCompilationLocation(source));
    }

    /**
     * Evaluate a module and return the location of the error it raises.
     *
     * @param source
     *            the module source, exactly as an embedder would pass it
     * @param filename
     *            the name to evaluate it under
     * @return the reported location
     */
    private SourceLocation moduleErrorLocation(String source, String filename) {
        try {
            context.eval(source, filename, true);
        } catch (JSException jsException) {
            return jsException.getSourceLocation();
        }
        return fail("Expected " + filename + " to fail to compile");
    }

    @Test
    public void testAMultiLineModuleKeepsItsOwnLineNumbers() {
        String source = "export const a = 1;\n" + "const b = 2;\n" + "const o = { __proto__: null, __proto__: {} };\n";
        assertModuleErrorIsInTheCallersSource(source, "multi-line.js", 3, 30);
    }

    @Test
    public void testAnErrorInADependencyIsReportedInThatDependencysSource() throws IOException {
        String dependencySource = "export const o = { __proto__: null, __proto__: {} };\n";
        Path dependency = moduleDirectory.resolve("bad_dep.mjs");
        Files.writeString(dependency, dependencySource);
        Path entry = moduleDirectory.resolve("main.mjs");
        String entrySource = "import { o } from './bad_dep.mjs';\nglobalThis.result = o;\n";
        Files.writeString(entry, entrySource);

        SourceLocation location = moduleErrorLocation(entrySource, entry.toString());
        assertThat(location).isNotNull();
        assertThat(location.line()).isEqualTo(1);
        assertThat(location.column()).isEqualTo(37);
        assertThat(location.offset()).as("the offset names a character of the dependency").isBetween(0,
                dependencySource.length());
        assertThat(location).isEqualTo(untouchedCompilationLocation(dependencySource));
    }

    @Test
    public void testAValidModuleStillEvaluates() {
        context.eval("export const v = 'ok'; globalThis.result = v;", "valid.js", true);
        assertThat(context.eval("globalThis.result", "check.js", false).toString()).isEqualTo("ok");
    }

    @Test
    public void testDuplicateDeclarationIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource("export {}; let dup = 1; let dup = 2;", "duplicate.js", 1, 37);
    }

    @Test
    public void testDuplicateProtoAfterAOneLineExportIsReportedInTheCallersSource() {
        // The review's reproducer. Sixty characters in, the offset used to be 119.
        assertModuleErrorIsInTheCallersSource("export {}; const value = { __proto__: null, __proto__: {} };",
                "one-line.js", 1, 45);
    }

    @Test
    public void testDuplicateProtoAfterAOneLineImportIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource(
                "import { v } from './dep.mjs'; const o = { __proto__: 1, __proto__: 2 };", "import.js", 1, 58);
    }

    @Test
    public void testDuplicateProtoBeforeAOneLineExportIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource("const value = { __proto__: null, __proto__: {} }; export {};",
                "before.js", 1, 34);
    }

    @Test
    public void testIllegalBreakIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource("export {}; function f() { break; }", "break.js", 1, 27);
    }

    @Test
    public void testInvalidRegExpLiteralIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource("export {}; const r = /(/;", "regexp.js", 1, 22);
    }

    @Test
    public void testUndefinedBreakTargetIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource("export {}; outer: { } break inner;", "label.js", 1, 23);
    }

    @Test
    public void testUnresolvableExportIsReportedInTheCallersSource() {
        assertModuleErrorIsInTheCallersSource("export { missing };", "export.js", 1, 20);
    }

    /**
     * The location the compiler reports for the same source with nothing done to it.
     *
     * @param source
     *            the module source
     * @return the reported location
     */
    private SourceLocation untouchedCompilationLocation(String source) {
        try {
            new Compiler(source, "untouched.js").setContext(context).compile(true);
        } catch (JSException jsException) {
            return jsException.getSourceLocation();
        } catch (JSErrorException errorException) {
            return errorException.getSourceLocation();
        } catch (JSCompilerException compilerException) {
            return compilerException.getSourceLocation();
        }
        return fail("Expected the untouched source to fail to compile");
    }
}
