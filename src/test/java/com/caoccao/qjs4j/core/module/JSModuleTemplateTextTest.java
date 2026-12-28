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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

/**
 * Template literal text that reads like an import or export declaration is text, not a declaration, and a backtick or
 * quote inside a regular expression literal opens neither a template nor a string. Compared with V8.
 */
public class JSModuleTemplateTextTest extends ModuleJavetTest {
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
    public void testTemplateTextIsNotADeclaration() {
        assertModuleResultWithJavet("""
                const doc = `
                import x from 'pkg';
                export { y } from 'other';
                export default 1;
                `;
                export const lines = doc.trim().split('\\n').length;
                globalThis.result = lines + ':' + doc.includes("from 'pkg'");""", """
                const inner = 'v';
                const text = `first
                import a from 'nope';
                ${ `nested ${inner} {` + '}' + ({ k: '}' }).k }
                import b from 'never';
                `;
                export const lines = text.split('\\n').length;
                globalThis.result = lines + ':' + text.includes('nested v {}}');""", """
                const escaped = `a \\` b \\${not} import c from 'd'
                import e from 'f';`;
                export const length = escaped.length;
                globalThis.result = String(length);""");
    }
}
