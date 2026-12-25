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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

/** The name {@code default} that an anonymous function or class gets as the default export of a module. */
public class JSModuleDefaultExportNameTest extends ModuleJavetTest {
    private void assertDefaultExport(String dependency) throws IOException {
        Files.writeString(moduleDirectory.resolve("dep.mjs"), dependency);
        assertModuleWithJavet("""
                import value from './dep.mjs';
                globalThis.result = [typeof value, String(value.name), value.n].join('|');""", "result");
    }

    @Test
    public void testClassHasItsNameWhileItsStaticPartsRun() throws IOException {
        assertDefaultExport("export default class { static n = this.name + String(this); }");
        assertDefaultExport("export default (class { static { this.n = this.name; } });");
        assertDefaultExport("""
                export default (
                  class {
                    static n = this.name;
                  }
                );
                export const other = 1;""");
        assertDefaultExport("""
                export default class extends (class { static p = '[' + this.name + ']'; }) {
                  static #q = '{';
                  static n = this.name + this.p + this.#q;
                }""");
        assertDefaultExport("export default class { static name() {} static n = typeof this.name; }");
        assertDefaultExport("export default class A { static n = this.name; }");
    }

    @Test
    public void testCodeAfterTheClass() throws IOException {
        assertDefaultExport("""
                export default class { static n = this.name; } // comment
                export const other = 1;""");
        assertDefaultExport("export default class { static n = this.name; } /* } */ // }");
        assertDefaultExport(
                "export default class { static #a = /}/; static n = this.name + this.#a; } globalThis.other = 1;");
        assertDefaultExport("""
                export default class // {
                { static n = this.name; }
                [1, 2].forEach(value => { globalThis.other = value; });""");
        assertDefaultExport("""
                export default class extends (class {}) /* { */ { static n = `${'}'}` + this.name; }
                (function () {})();""");
    }

    @Test
    public void testOnlyAnAnonymousDefinitionIsNamed() throws IOException {
        assertDefaultExport("export default () => 1;");
        assertDefaultExport("export default (function () {});");
        assertDefaultExport("export default function () {}");
        assertDefaultExport("export default (0, () => 1);");
        assertDefaultExport("export default [class { static n = '[' + this.name + ']'; }][0];");
        assertDefaultExport("export default (a => b => a)(1);");
        assertDefaultExport("""
                let f;
                export default f = () => 1;""");
    }
}
