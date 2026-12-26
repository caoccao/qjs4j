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

/**
 * Import and export declarations in every form that the grammar allows: without white space, as minifiers write them,
 * with comments and line breaks between any two tokens, and with contextual keywords as names. Compared with V8.
 */
public class JSModuleDeclarationFormTest extends ModuleJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
        writeModule("dep.mjs", """
                export const q = 1, r = 2;
                export default 'default';
                export { q as 'a b', r as if };
                export function f() { return 'f'; }
                """);
    }

    @Test
    public void testAHashbangCanPrecedeDeclarations() throws IOException {
        assertModuleWithJavet("""
                #!/usr/bin/env node
                import { q } from './dep.mjs';
                export const twice = q * 2;
                globalThis.read = () => String(twice);
                """, "read()");
    }

    @Test
    public void testAnythingCanBeBetweenTheTokens() throws IOException {
        assertModuleWithJavet("""
                import/* a */d
                ,	{ // b
                  q
                    as
                      z
                  ,
                  'a b'/**/as/**/ab , }
                from
                './dep.mjs'
                globalThis.read = () => [d, z, ab].join()
                export
                {
                  z	as	y ,
                  d
                }
                export	*	from	'./dep.mjs'
                """, "read()");
        assertModuleWithJavet(
                "import\u2028{\u00a0q\ufeff}\u2029from\u000b'./dep.mjs'\u2028globalThis.read = () => String(q)",
                "read()");
        assertModuleWithJavet(
                "import {\r\n  q,\r\n  r\r\n} from './dep.mjs'\r\nglobalThis.read = () => q + '' + r;\r\n", "read()");
    }

    @Test
    public void testContextualKeywordsAreNames() throws IOException {
        assertModuleWithJavet("""
                import from from './dep.mjs';
                import { q as of } from './dep.mjs';
                import async from './dep.mjs';
                import defer, * as get from './dep.mjs';
                import { q as as, r as type } from './dep.mjs';
                import { if as set } from './dep.mjs';
                globalThis.read = () => [from, of, async, defer, get.r, as, type, set].join();
                """, "read()");
        assertModuleWithJavet("import as from './dep.mjs'; globalThis.read = () => as;", "read()");
        assertModuleWithJavet("import of,{q as from}from'./dep.mjs';globalThis.read=()=>of+from;", "read()");
    }

    @Test
    public void testDeclarationsNeedNoWhiteSpace() throws IOException {
        writeModule("minified.mjs",
                "import{q as a,f}from'./dep.mjs';import*as n from'./dep.mjs';import d from\"./dep.mjs\";"
                        + "let e=1;export{e,a as g};export{r}from'./dep.mjs';export*from'./dep.mjs';export*as m from'./dep.mjs';"
                        + "export{default}from'./dep.mjs';export const h=[f(),n.q,d].join()");
        assertModuleWithJavet(
                """
                        import{e,g,r,q,m,h}from'./minified.mjs';import x from'./minified.mjs';import'./minified.mjs';globalThis.read=()=>[e,g,r,q,m.f(),h,x].join('|')""",
                "read()");
        writeModule("defaults.mjs", "export default{a:1};export const b=2");
        assertModuleWithJavet("import o,{b}from'./defaults.mjs';globalThis.read=()=>o.a+''+b", "read()");
        writeModule("defaults.mjs", "export default[1,2]");
        assertModuleWithJavet("import o from'./defaults.mjs';globalThis.read=()=>o.join()", "read()");
        writeModule("defaults.mjs", "export default`t${1}`");
        assertModuleWithJavet("import o from'./defaults.mjs';globalThis.read=()=>o", "read()");
        writeModule("defaults.mjs", "export default(1,2)");
        assertModuleWithJavet("import o from'./defaults.mjs';globalThis.read=()=>String(o)", "read()");
        assertErrorWithJavet("export default/x/g;export default1");
    }

    @Test
    public void testSeveralDeclarationsCanShareALine() throws IOException {
        assertModuleWithJavet(
                """
                        const before = 1; import { q } from './dep.mjs'; const after = q + 1; export { after }; export { before as b }
                        globalThis.read = () => [before, after].join();
                        """,
                "read()");
        assertModuleWithJavet(
                """
                        export function f() { return q; } import { q } from './dep.mjs'; export class C {} globalThis.read = () => f() + C.name;
                        """,
                "read()");
    }
}
