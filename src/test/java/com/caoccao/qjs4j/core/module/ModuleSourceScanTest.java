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

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.compilation.ast.ModuleExport;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class ModuleSourceScanTest extends BaseTest {
    @Test
    @SuppressWarnings("deprecation")
    public void testATokenLocationIsTheTokensOwnText() {
        String sourceCode = "import 'dep' /* note */;";
        var tokens = ModuleSourceScan.tokenize(context, sourceCode);
        assertThat(tokens).isNotNull();
        var location = ModuleSourceScan.moduleTokenLocation(tokens, 1);
        assertThat(sourceCode.substring(location.offset(), location.endOffset())).isEqualTo("'dep'");
        assertThat(ModuleSourceScan.moduleTokenLocation(tokens, 1, sourceCode)).isEqualTo(location);
    }

    @Test
    public void testExportedCodeEndsAtTheGrammarNotAtABracketCount() {
        // `export default /\\(/;` is balanced only if you know the parenthesis is inside a regular
        // expression literal, and `1 +` is balanced and goes on.
        Map<Integer, ModuleSourceScan.ExportedCode> code = new ModuleSourceScan(context, """
                export default /\\(/;
                globalThis.after = 1;
                export const a = 1 +
                    2; // trailing
                export function f({ b } = { b: '}' }) { return /}/; } f();
                """).exportedCode();
        assertThat(code).containsOnlyKeys(0, 2, 4);
        assertThat(code.get(0).text()).isEqualTo("/\\(/");
        assertThat(code.get(0).endLineIndex()).isZero();
        assertThat(code.get(0).trailingText()).isEqualTo(";");
        assertThat(code.get(2).text()).isEqualTo("const a = 1 +\n    2;");
        assertThat(code.get(2).endLineIndex()).isEqualTo(3);
        assertThat(code.get(2).trailingText()).isEqualTo(" // trailing");
        assertThat(code.get(4).text()).isEqualTo("function f({ b } = { b: '}' }) { return /}/; }");
        assertThat(code.get(4).trailingText()).isEqualTo(" f();");
    }

    @Test
    public void testExportedCodeTellsWhatIsExported() {
        Map<Integer, ModuleSourceScan.ExportedCode> code = new ModuleSourceScan(context, """
                export const { a, b: [c, ...d] } = {}, e = 1;
                export async function* f() {}
                export class g {}
                export { a as h };
                export default async function /* here */ () {}
                """).exportedCode();
        assertThat(code).containsOnlyKeys(0, 1, 2, 4);
        assertThat(code.get(0).export().kind()).isEqualTo(ModuleExport.Kind.VARIABLES);
        assertThat(code.get(0).export().names()).containsExactly("a", "c", "d", "e");
        assertThat(code.get(1).export().kind()).isEqualTo(ModuleExport.Kind.FUNCTION);
        assertThat(code.get(1).export().names()).containsExactly("f");
        assertThat(code.get(1).export().nameOffset()).isEqualTo(-1);
        assertThat(code.get(2).export().kind()).isEqualTo(ModuleExport.Kind.CLASS);
        assertThat(code.get(2).export().defaultExport()).isFalse();
        ModuleExport defaultExport = code.get(4).export();
        assertThat(defaultExport.kind()).isEqualTo(ModuleExport.Kind.FUNCTION);
        assertThat(defaultExport.defaultExport()).isTrue();
        assertThat(defaultExport.names()).isEmpty();
        assertThat(defaultExport.nameOffset() - defaultExport.start()).isEqualTo("async function".length());
        assertThat(new ModuleSourceScan(context, "export default class {}").exportedCode().get(0).export().kind())
                .as("a class without a name is named as a value is").isEqualTo(ModuleExport.Kind.VALUE);
        assertThat(new ModuleSourceScan(context, "export default 1 1").exportedCode()).isEmpty();
        assertThat(context.hasPendingException()).isFalse();
    }

    @Test
    public void testGeneratedNamePrefixAvoidsANameTheSourceSpells() {
        // The prefix has to be one the module's own source does not use, or the transformer's
        // bookkeeping binding silently replaces the author's.
        assertThat(new ModuleSourceScan(context, "const x = 1;").generatedModuleNamePrefix()).isEqualTo("__qjs4j");
        assertThat(new ModuleSourceScan(context, "const __qjs4jDefaultExport$0 = 1;").generatedModuleNamePrefix())
                .isNotEqualTo("__qjs4j");
        // …including when the source spells it with an escape, which a substring search misses.
        assertThat(new ModuleSourceScan(context, "const \\u005f\\u005fqjs4jModuleExports = 1;")
                .generatedModuleNamePrefix()).isNotEqualTo("__qjs4j");
    }

    @Test
    public void testMaskModuleCommentsBlanksCommentsAndKeepsLineStructure() {
        String sourceCode = "const a = 1; // export const fake = 1;\n/* export */ const b = 2;\n";
        String masked = ModuleSourceScan.maskModuleComments(sourceCode);
        assertThat(masked).hasSameSizeAs(sourceCode);
        assertThat(masked).doesNotContain("fake");
        assertThat(masked).contains("const a = 1;");
        assertThat(masked).contains("const b = 2;");
        // Line terminators survive, so a line index into the masked text is a line index into the
        // source.
        assertThat(masked.chars().filter(ch -> ch == '\n').count())
                .isEqualTo(sourceCode.chars().filter(ch -> ch == '\n').count());
    }

    @Test
    public void testMaskModuleCommentsKeepsStringsAndMasksTemplateText() {
        // A string cannot span a line, so a line-anchored pattern cannot match inside one, and its body is left
        // verbatim. A template's text can, so it is masked like a comment, with its substitutions kept as code.
        String sourceCode = "const s = '// not a comment';\nconst t = `export const fake = ${real};`;\n";
        String masked = ModuleSourceScan.maskModuleComments(sourceCode);
        assertThat(masked).contains("'// not a comment'");
        assertThat(masked).doesNotContain("export const fake").contains("${real}").hasSameSizeAs(sourceCode);
    }

    @Test
    public void testScanTopLevelModuleDeclarationsIgnoresDeclarationsInsideATemplate() {
        // Comment masking leaves template bodies verbatim, so this used to read as an export.
        ModuleSourceScan.ModuleDeclarationScan scan = new ModuleSourceScan(context,
                "const t = `\nexport const fake = 1;\n`;\n").scanTopLevelModuleDeclarations();
        assertThat(scan).isNotNull();
        assertThat(scan.hasExportDeclaration()).isFalse();
        assertThat(scan.hasImportDeclaration()).isFalse();
    }

    @Test
    public void testScanTopLevelModuleDeclarationsSeparatesImportsFromImportExpressions() {
        ModuleSourceScan.ModuleDeclarationScan declarationScan = new ModuleSourceScan(context,
                "import { a } from './m.mjs';\n").scanTopLevelModuleDeclarations();
        assertThat(declarationScan).isNotNull();
        assertThat(declarationScan.hasImportDeclaration()).isTrue();
        // `import(...)` and `import.meta` are expressions, not declarations.
        ModuleSourceScan.ModuleDeclarationScan expressionScan = new ModuleSourceScan(context,
                "const p = import('./m.mjs');\n").scanTopLevelModuleDeclarations();
        assertThat(expressionScan).isNotNull();
        assertThat(expressionScan.hasImportDeclaration()).isFalse();
        ModuleSourceScan.ModuleDeclarationScan metaScan = new ModuleSourceScan(context, "const u = import.meta.url;\n")
                .scanTopLevelModuleDeclarations();
        assertThat(metaScan).isNotNull();
        assertThat(metaScan.hasImportDeclaration()).isFalse();
    }

    @Test
    public void testTokenizingModuleSourceDropsTheTerminatingEof() {
        assertThat(new ModuleSourceScan(context, "const a = 1;").tokens()).isNotEmpty()
                .noneMatch(token -> token.type().name().equals("EOF"));
    }
}
