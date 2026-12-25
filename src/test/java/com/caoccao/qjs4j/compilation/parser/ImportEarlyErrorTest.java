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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Import and export declarations that V8 rejects before any module is loaded. */
public class ImportEarlyErrorTest extends BaseJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
    }

    @Test
    public void testAnImportCannotBeDeclaredAgain() {
        assertErrorWithJavet("import a from 'x'; let a;", "import { a } from 'x'; const a = 1;",
                "import * as a from 'x'; class a {}", "import a from 'x'; function a() {}", "import a from 'x'; var a;",
                "import a from 'x'; { var a; }", "import a from 'x'; for (var a; ;) ;",
                "import a from 'x'; let [b, { c: a }] = [];", "let a; import a from 'x';", "import a, { a } from 'x';",
                "import a from 'x'; import { a } from 'y';", "import a from 'x'; export default function a() {}",
                "import a from 'x'; export class a {}");
    }

    @Test
    public void testDeclarationsThatDoNotEndOrBegin() {
        assertErrorWithJavet("import", "import {a", "import a from", "import 5 from 'x'", "import * from 'x'",
                "import a b from 'x'", "import { a, , b } from 'x'", "import { , } from 'x'", "import { a b } from 'x'",
                "import { a as 5 } from 'x'", "export", "export 5", "export a", "export *", "export * as a",
                "export { a", "export default", "export default const x = 1");
    }

    @Test
    public void testListsNeedTheirCommas() {
        assertErrorWithJavet("export { a b }; let a, b;", "export { , }", "export { , a }; let a;",
                "export { a,, }; let a;", "export { a,, b }; let a, b;", "export { a as b c }; let a, c;",
                "export { a b } from 'x'", "export { a as b as c }; let a;", "import { a b } from 'x'",
                "import { a,, } from 'x'", "import { , a } from 'x'", "import a { b } from 'x'",
                "export * as a, b from 'x'");
    }

    @Test
    public void testNamesThatVariablesCannotHave() {
        assertErrorWithJavet("import { if } from 'x'", "import { default } from 'x'", "import { 'a' } from 'x'",
                "import eval from 'x'", "import { arguments } from 'x'", "import * as eval from 'x'",
                "import { a as arguments } from 'x'", "export { if as x }",
                "export { default as x }; export default 1");
    }
}
