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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Template literal text that reads like an import or export declaration is text, not a declaration: the module scanner
 * masks it as it masks comments, and scans a template's substitutions as code. Compared with V8.
 */
public class JSModuleTemplateTextTest extends BaseJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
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
