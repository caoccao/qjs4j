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
package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.compilation.ast.ModuleEntries;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What the parser records of the import and export declarations of a module. */
public class ModuleEntriesTest extends BaseTest {
    @Test
    public void testAnExportedImportComesFromTheOtherModule() {
        ModuleEntries entries = parse("""
                export { a as b, ns, deferred, own };
                import { x as a } from './dep.mjs';
                import * as ns from './ns.mjs';
                import defer * as deferred from './deferred.mjs';
                let own;
                """);
        List<ModuleEntries.Export> exports = entries.exports();
        assertThat(exports).extracting(ModuleEntries.Export::exportedName).containsExactly("b", "ns", "deferred",
                "own");
        assertThat(exports).extracting(ModuleEntries.Export::localName).containsExactly(null, null, null, "own");
        assertThat(exports).extracting(ModuleEntries.Export::importedName).containsExactly("x", null, null, null);
        assertThat(exports.subList(0, 3)).extracting(export -> export.request().specifier())
                .containsExactly("./dep.mjs", "./ns.mjs", "./deferred.mjs");
        assertThat(exports.get(1).request().deferred()).isFalse();
        assertThat(exports.get(2).request().deferred()).isTrue();
        assertThat(exports.get(3).request()).isNull();
    }

    @Test
    public void testExports() {
        ModuleEntries entries = parse("""
                export const { a, b: [c, ...d] } = {}, e = 1;
                export async function* f() {}
                export class g {}
                export { a as h, a as "i j", };
                export default function named() {}
                export * from './star.mjs';
                export * as ns from './ns.mjs';
                export { x as y } from './dep.mjs';
                """);
        assertThat(entries.exports().stream().map(export -> export.exportedName() + '=' + export.localName() + '/'
                + (export.request() == null ? null : export.request().specifier()) + '/' + export.importedName()))
                .containsExactly("a=a/null/null", "c=c/null/null", "d=d/null/null", "e=e/null/null", "f=f/null/null",
                        "g=g/null/null", "h=a/null/null", "i j=a/null/null", "default=named/null/null",
                        "null=null/./star.mjs/null", "ns=null/./ns.mjs/null", "y=null/./dep.mjs/x");
        assertThat(entries.requests()).hasSize(3);
        assertThat(entries.imports()).isEmpty();
        for (String unnamed : new String[]{"export default 1", "export default class {}", "export default () => {}",
                "export default function () {}", "export default async function* () {}"}) {
            assertThat(parse(unnamed).exports()).as(unnamed).singleElement()
                    .satisfies(export -> assertThat(export.localName()).isEqualTo("default"));
        }
        assertThat(parse("export {}")).satisfies(empty -> {
            assertThat(empty.exports()).isEmpty();
            assertThat(empty.hasExportDeclaration()).isTrue();
        });
        assertThat(new Compiler("1", "script.js").parse(false).getModuleEntries()).isSameAs(ModuleEntries.NONE);
    }

    @Test
    public void testImportsAndWhereTheyAre() {
        String source = "import d,{x,\\u0061 as y,'s t'as z}from'./a.mjs'with{type:'t',if:'u',};import*as ns from\"./b.mjs\""
                + "\nimport './c.mjs'";
        ModuleEntries entries = parse(source);
        assertThat(entries.requests()).extracting(ModuleEntries.Request::specifier).containsExactly("./a.mjs",
                "./b.mjs", "./c.mjs");
        assertThat(entries.requests()).extracting(request -> textAt(source, request.location()))
                .containsExactly("'./a.mjs'", "\"./b.mjs\"", "'./c.mjs'");
        assertThat(entries.requests()).extracting(ModuleEntries.Request::attributes)
                .containsExactly(Map.of("type", "t", "if", "u"), Map.of(), Map.of());
        assertThat(entries.imports()).extracting(ModuleEntries.Import::localName).containsExactly("d", "x", "y", "z",
                "ns");
        assertThat(entries.imports()).extracting(ModuleEntries.Import::importedName).containsExactly("default", "x",
                "a", "s t", null);
        assertThat(entries.imports()).extracting(binding -> textAt(source, binding.location())).containsExactly("d",
                "x", "\\u0061", "'s t'", "*");
        assertThat(entries.imports().get(4).request()).isSameAs(entries.requests().get(1));
        assertThat(entries.importedNames()).containsExactlyInAnyOrder("d", "x", "y", "z", "ns");
    }

    private static ModuleEntries parse(String source) {
        return new Compiler(source, "entries.mjs").parse(true).getModuleEntries();
    }

    private static String textAt(String source, SourceLocation location) {
        return source.substring(location.offset(), location.endOffset());
    }
}
