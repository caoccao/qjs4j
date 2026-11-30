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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Template literal text that reads like an import or export declaration is text, not a declaration: the module scanner
 * masks it as it masks comments, and scans a template's substitutions as code. A backtick or quote inside a regular
 * expression literal opens neither. Compared with V8.
 */
public class JSModuleTemplateTextTest extends BaseJavetTest {
    @TempDir
    Path moduleDirectory;

    /** Run main.mjs, which imports dep.mjs from the same directory, and compare the probe's result with V8. */
    private void assertModuleWithJavet(String source, String probe) throws IOException {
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

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
    }

    @Test
    public void testABacktickInARegularExpressionDoesNotHideAnImport() throws IOException {
        Files.writeString(moduleDirectory.resolve("dep.mjs"), "export const n = 42;");
        assertModuleWithJavet("""
                const marker = /`/;
                import { n } from './dep.mjs';
                globalThis.read = () => String(n);
                """, "read()");
        assertModuleWithJavet("""
                const marker = (/`/), quoted = /['"]/g, classed = /[/`]/;
                const text = `
                import { nope } from './missing.mjs';
                `;
                import { n } from './dep.mjs';
                globalThis.read = () => [n, text.trim().length, marker.source, quoted.flags, classed.source].join();
                """, "read()");
        assertModuleWithJavet("""
                const x = 10, y = 2, z = 5, o = { default: 4 };
                const divided = x / y / z, grouped = (x) / y, indexed = [x][0] / y, property = o.default / 2;
                function source() { return /`/.source; }
                const kind = typeof /`/, nested = `a${ /`/.source }b`;
                import { n } from './dep.mjs';
                globalThis.read = () => [n, divided, grouped, indexed, property, source(), kind, nested].join();
                """, "read()");
    }

    @Test
    public void testAByteOrderMarkEndsAWord() throws IOException {
        // U+FEFF is white space, so `return` before it still precedes a regular expression and the backtick in it
        // opens no template, and the flags of one end at it.
        Files.writeString(moduleDirectory.resolve("dep.mjs"), "export const n = 42;");
        assertModuleWithJavet("""
                const r = function () { return\uFEFF/`/g; };
                import { n } from './dep.mjs';
                const t = `t`;
                globalThis.read = () => [n, r().source, t].join();
                """, "read()");
        assertModuleWithJavet("""
                const z = /x/g\uFEFF/ 1;
                import { n } from './dep.mjs';
                globalThis.read = () => [z, n, `w`].join();
                """, "read()");
    }

    @Test
    public void testALineSeparatorEndsACommentBeforeAnImport() throws IOException {
        // U+2028 and U+2029 end a line comment, as CR and LF do, and a block comment containing one leaves the
        // import after it on the same line of code.
        Files.writeString(moduleDirectory.resolve("dep.mjs"), "export const n = 42;");
        for (String terminator : new String[]{"\u2028", "\u2029", "\r"}) {
            assertModuleWithJavet("const x = 0; // comment" + terminator + "import { n } from './dep.mjs';\n"
                    + "globalThis.read = () => String(n + x);\n", "read()");
            assertModuleWithJavet("const x = 0; /* a" + terminator + "b */ import { n } from './dep.mjs';\n"
                    + "globalThis.read = () => String(n + x);\n", "read()");
        }
    }

    @Test
    public void testAStatementAfterAControlHeaderOrABlockCanStartWithARegularExpression() throws IOException {
        // The `)` of an `if`, `while` or `for` header and the `}` of a block end no expression, so the slash after
        // one starts a regular expression and the backtick inside it opens no template.
        Files.writeString(moduleDirectory.resolve("dep.mjs"), "export const n = 42;");
        assertModuleWithJavet("""
                if (true) /[`]/.test('x');
                import { n } from './dep.mjs';
                globalThis.read = () => String(n);
                """, "read()");
        assertModuleWithJavet("""
                while (false) /[`]/.test('x');
                for (const k of []) /[`]/g;
                for await (const k of []) /[`]/g;
                import { n } from './dep.mjs';
                globalThis.read = () => String(n);
                """, "read()");
        assertModuleWithJavet("""
                { }
                /[`]/.test('x');
                function f() {}
                /[`]/.test('x');
                class C {}
                /[`]/.test('x');
                import { n } from './dep.mjs';
                globalThis.read = () => String(n);
                """, "read()");
        // A call's `)` and an object literal's `}` end an expression: the slash after one divides.
        assertModuleWithJavet("""
                const t = (8) / 2 + `/`.length;
                const v = {} / 2 + `/`.length;
                import { n } from './dep.mjs';
                globalThis.read = () => [n, t, v].join();
                """, "read()");
    }

    @Test
    public void testMaskingKeepsLineTerminatorsAndJudgesEachClosingBracket() {
        // Every line terminator survives masking and ends a line comment.
        assertThat(ModuleSourceScan.maskModuleComments("a // b\u2028c /* d\u2029e */ f"))
                .isEqualTo("a     \u2028c     \u2029     f");
        // After a control header's `)` and a block's `}`, a slash starts a regular expression and keeps its text.
        for (String statement : new String[]{"if (a) ", "while (a) ", "for (;;) ", "for await (x of y) ", "with (o) ",
                "{} ", "if (a) {} else {} ", "do {} while (a) ", "class A {} ", "function f(a) {} ", "l: {} ",
                "{ l: {} ", "x => {}\n", "{ {} ", "{} {} "}) {
            assertThat(ModuleSourceScan.maskModuleComments(statement + "/`/g; `t`")).as(statement)
                    .isEqualTo(statement + "/`/g; ` `");
        }
        // After a call's `)`, an object literal's `}` or an unmatched bracket, a slash divides.
        for (String expression : new String[]{"f(a) ", "x.if (a) ", "await (a) ", "if x, (a) ", "x = {} ", "return {} ",
                "x = { a: {} ", ") ", "`${ {} ", "`${ c ? 1 : {} ", "a\u00A0", "a\uFEFF"}) {
            String masked = ModuleSourceScan.maskModuleComments(expression + "/ `t`.length / 2");
            assertThat(masked).as(expression).endsWith("/ ` `.length / 2");
        }
    }

    @Test
    public void testMaskingKeepsOffsetsAndScansSubstitutionsAsCode() {
        String source = "a`x\nimport y from 'z';${ {k: `in${1}`}.k }w` /* c */ b // d\n`\\``'q`'\"r`\"";
        String masked = ModuleSourceScan.maskModuleComments(source);
        assertThat(masked).hasSameSizeAs(source);
        assertThat(masked.split("\n", -1)).hasSize(source.split("\n", -1).length);
        assertThat(masked).doesNotContain("import").contains("${ {k: `  ${1}`}.k }").contains("b").contains("'q`'")
                .contains("\"r`\"");
        assertThat(ModuleSourceScan.maskModuleComments("no templates or comments"))
                .isEqualTo("no templates or comments");
        assertThat(ModuleSourceScan.maskModuleComments("`unterminated\nimport a from 'b'")).doesNotContain("import");
        assertThat(ModuleSourceScan.maskModuleComments("x /* unterminated\nimport a from 'b'"))
                .doesNotContain("import");
        assertThat(ModuleSourceScan.maskModuleComments("`${ unterminated")).isEqualTo("`${ unterminated");
        assertThat(ModuleSourceScan.maskModuleComments("`ends with escape\\")).isEqualTo("`" + " ".repeat(17));
        assertThat(ModuleSourceScan.maskModuleComments("x = 1 / 2")).isEqualTo("x = 1 / 2");
        assertThat(ModuleSourceScan.maskModuleComments(null)).isEmpty();
        // An unbalanced brace outside any substitution, a line comment ended by CR or by the end of the source, and
        // a dollar sign that does not open a substitution.
        assertThat(ModuleSourceScan.maskModuleComments("a } b // c\rimport x from 'y'"))
                .isEqualTo("a } b     \rimport x from 'y'");
        assertThat(ModuleSourceScan.maskModuleComments("x // tail")).isEqualTo("x        ");
        assertThat(ModuleSourceScan.maskModuleComments("`a$b`")).isEqualTo("`   `");
        assertThat(ModuleSourceScan.maskModuleComments("`$")).isEqualTo("` ");
        // A regular expression keeps its text; a slash after a value is division; a slash with no closing slash on its
        // line is not a regular expression.
        assertThat(ModuleSourceScan.maskModuleComments("r = /`[/`]\\/`/g; `t`")).isEqualTo("r = /`[/`]\\/`/g; ` `");
        assertThat(ModuleSourceScan.maskModuleComments("a / b / `t`")).isEqualTo("a / b / ` `");
        assertThat(ModuleSourceScan.maskModuleComments("return /`/; x.return / `t`"))
                .isEqualTo("return /`/; x.return / ` `");
        assertThat(ModuleSourceScan.maskModuleComments("x = (/ `t`\n)")).isEqualTo("x = (/ ` `\n)");
        // Any line terminator ends a would-be regular expression, as does the end of the source; a slash or a
        // regular expression's flags can end the source.
        for (String terminator : new String[]{"\r", "\u2028", "\u2029"}) {
            assertThat(ModuleSourceScan.maskModuleComments("x = (/a" + terminator + "`t`)"))
                    .isEqualTo("x = (/a" + terminator + "` `)");
        }
        assertThat(ModuleSourceScan.maskModuleComments("x = /abc")).isEqualTo("x = /abc");
        assertThat(ModuleSourceScan.maskModuleComments("x = /a`/g")).isEqualTo("x = /a`/g");
        assertThat(ModuleSourceScan.maskModuleComments("a /")).isEqualTo("a /");
    }

    @Test
    public void testTemplateTextIsNotADeclaration() {
        assertStringWithJavet("""
                const doc = `
                import x from 'pkg';
                export { y } from 'other';
                export default 1;
                `;
                export const lines = doc.trim().split('\\n').length;
                lines + ':' + doc.includes("from 'pkg'");""", """
                const inner = 'v';
                const text = `first
                import a from 'nope';
                ${ `nested ${inner} {` + '}' + ({ k: '}' }).k }
                import b from 'never';
                `;
                export const lines = text.split('\\n').length;
                lines + ':' + text.includes('nested v {}}');""", """
                const escaped = `a \\` b \\${not} import c from 'd'
                import e from 'f';`;
                export const length = escaped.length;
                String(length);""");
    }
}
