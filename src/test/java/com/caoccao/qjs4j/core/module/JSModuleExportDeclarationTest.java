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

/** Where the declaration of an export ends, what it is called, and that its source text is the author's. */
public class JSModuleExportDeclarationTest extends ModuleJavetTest {
    private void assertExports(String dependency) throws IOException {
        Files.writeString(moduleDirectory.resolve("dep.mjs"), dependency);
        assertModuleWithJavet("""
                import * as dep from './dep.mjs';
                const describe = value => typeof value === 'function'
                    ? [String(value), value.name, value.length].join('#') : JSON.stringify(value);
                globalThis.result = Object.keys(dep).map(key => key + ':' + describe(dep[key])).join('|')
                    + (globalThis.after ?? '');""", "result");
    }

    @Test
    public void testAnonymousDefaultFunction() throws IOException {
        assertExports("export default function () {}");
        assertExports("export default function(){}");
        assertExports("export default function (a, b) { return a; }");
        assertExports("export default function* () {}");
        assertExports("export default function  *  () {}");
        assertExports("export default async function () {}");
        assertExports("export default async function*(){}");
        assertExports("export default async  function  (a = 1) { return a; }");
        assertExports("export default /* a */ function /* b */ () { /* c */ } // d");
        assertExports("export default async /* a */ function /* b */ * /* c */ () {}");
        assertExports("""
                export default function // {
                (
                )
                { return 1; }""");
        assertExports("""
                export
                default
                function () {}""");
        assertExports("export default function ({ a } = { a: '}' }, ...[b]) { return /}/; } export const other = 1;");
        assertExports("""
                export default function () {}
                (function () { globalThis.after = 1; })();""");
        assertExports("export default function () {} (globalThis.after = 2);");
        assertExports("export default function () { return `${'function'} () {}`; }; globalThis.after = 3;");
    }

    @Test
    public void testDefaultFunctionInAStackTrace() throws IOException {
        Files.writeString(moduleDirectory.resolve("dep.mjs"), "export default function () { throw new Error('x'); }");
        assertModuleWithJavet("""
                import fail from './dep.mjs';
                try { fail(); } catch (e) { globalThis.result = e.stack.split('\\n')[1].trim().split(' ')[1]; }""",
                "result");
    }

    @Test
    public void testNamedDeclarations() throws IOException {
        assertExports("export function f({ a }) { return a; }");
        assertExports("export function f({ a } = {}, [b] = [], c = '}') { return b; } globalThis.after = 1;");
        assertExports("export async function f({ a }) {} export function* g(a = {}, b) {}");
        assertExports("export function f() { return /}/; } export class g { static x = /}/; } globalThis.after = 2;");
        assertExports("export function f() { return `}${'{'}`; } // }");
        assertExports("export class f extends (class {}) { static { this.a = '}'; } m({ b }) { return b; } }");
        assertExports("export default function f({ a }, ...b) { return a; } f.x = 1;");
        assertExports("export default class f { static x = /}/; } globalThis.after = typeof f;");
        assertExports("export default class f extends (class {}) {}");
        assertExports("""
                export /* a */ async /* b */ function
                f() {}
                export
                class g
                {}""");
    }

    @Test
    public void testVariables() throws IOException {
        assertExports("export const a = 1, b = 2; export let c; export var d = [3];");
        assertExports("""
                export const {
                  a, // a, z
                  b: [c, ...d],
                  ...e
                } = { a: 1, b: [2, 3, 4], f: 5 };""");
        assertExports("""
                export const a = 1,
                  b = { c: 1,
                    d: 2 },
                  e = `f = 1, g`;
                globalThis.after = b.c;""");
        assertExports("""
                export
                const a = () => 1;
                export let
                b = class {}; globalThis.after = b.name;""");
        assertExports("export /* a */ const f = function () {}, { g = () => {} } = {};");
        assertExports("export const \\u0061b = 1;");
    }

    @Test
    public void testWhiteSpaceAfterTheKeyword() throws IOException {
        assertExports("const b = 0;\nexport\tconst a = 1;\nexport\tdefault\tfunction\t() {}");
        assertExports("const b = 0;\nexport\fconst a = 1;\nexport\fdefault\ffunction\f() {}");
        assertExports("const b = 0;\nexport\u00A0const a = 1;\nexport\u00A0default\u00A0function\u00A0() {}");
        assertExports("const b = 0;\nexport\uFEFFconst a = 1;\nexport\uFEFFdefault\uFEFFfunction\uFEFF() {}");
        assertExports("const b = 0;\nexport\u2028const a = 1;\nexport\u2028default\u2028function\u2028() {}");
        assertExports("const b = 0;\nexport\r\nconst a = 1;\nexport\r\ndefault\r\nfunction\r\n() {}");
        assertExports("\uFEFFexport const a = 1;");
        assertExports("export const a = 1;\r\nexport default function () {\r\n  return 1;\r\n}\r\n");
    }
}
