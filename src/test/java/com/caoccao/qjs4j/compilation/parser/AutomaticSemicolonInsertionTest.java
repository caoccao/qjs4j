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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Which line breaks end a statement: those between two tokens, not those inside a string or a template. */
public class AutomaticSemicolonInsertionTest extends BaseJavetTest {
    @Test
    public void testALineBreakAfterAMultilineLiteralEndsTheStatement() {
        assertStringWithJavet("""
                const a = 'a\\
                b'
                const c = `c
                d`
                a + c;""", """
                let x = 1
                const a = `a
                b`
                ++x
                a + x;""", """
                const a = 'a\\
                b' /*
                */ const c = `c
                d` // comment
                a + c;""", """
                class A {
                  'a\\
                b'
                  c = `c
                d`
                  static 'e\\
                f'
                  g = 'g'
                }
                Object.keys(new A()) + new A().c + Object.keys(A);""", """
                function f() { return `a
                b` }
                f();""", """
                const a = `a
                b`
                .length
                const c = 'c\\
                d'
                [1]
                a + c;""");
    }

    @Test
    public void testLineBreaksInALiteralDoNotEndAClassField() {
        assertErrorWithJavet("""
                class A { 'a\\
                b' c }""", """
                class A { 'a\\
                b' 'c' }""", """
                class A { static 'a\\
                b' static c }""", """
                class A { a = 'a\\
                b' c = 1 }""", """
                class A { a = `a
                b` c }""", """
                class A { static a = `a
                ${1}` c }""");
    }

    @Test
    public void testLineBreaksInALiteralDoNotEndAModuleDeclaration() {
        moduleMode = true;
        assertErrorWithJavet("""
                import 'a\\
                b' const c = 1;""", """
                import a from 'a\\
                b' const c = 1;""", """
                export * from 'a\\
                b' const c = 1;""", """
                export { a } from 'a\\
                b' const c = 1;""", """
                export default `a
                b` const c = 1;""", """
                export const a = 'a\\
                b' const c = 1;""", """
                await `a
                b` const c = 1;""");
    }

    @Test
    public void testLineBreaksInALiteralDoNotEndAStatement() {
        assertErrorWithJavet("""
                'a\\
                b' 1;""", """
                `a
                b` 1;""", """
                `a${1}
                b` { }""", """
                `${
                1}` !0;""", """
                `${'a\\
                b'}` this;""", """
                String.raw`a
                b` 1;""", """
                var a = 'a\\
                b' var c;""", """
                let a = `a
                b`, c = `c
                d` let e;""", """
                if (1) 'a\\
                b' else 2;""", """
                do `a
                b` while (0);""", """
                switch (1) { case 1: 'a\\
                b' 1; }""", """
                () => { throw `a
                b` 1 };""", """
                function f() { return 'a\\
                b' 1; }""", """
                function* g() { yield `a
                b` 1; }""");
    }

    @Test
    public void testNoKindOfLineBreakInALiteralEndsAStatement() {
        assertErrorWithJavet("'a\\\nb' 1;", "'a\\\rb' 1;", "'a\\\r\nb' 1;", "'a\\\u2028b' 1;", "'a\\\u2029b' 1;",
                "'\\\n\\\n' 1;", "`a\nb` 1;", "`a\rb` 1;", "`a\r\nb` 1;", "`a\u2028b` 1;", "`a\u2029b` 1;",
                "'a\u2028b' 1;", "`\n\n` 1;");
        assertStringWithJavet("'a\\\nb'\n'c';", "'a\\\rb'\r'c';", "'a\\\r\nb'\r\n'c';", "'a\\\u2028b'\u2028'c';",
                "'a\\\u2029b'\u2029'c';", "'a\u2028b'\n'c';", "`a\nb`\n'c';", "`a\rb`\r'c';", "`a\r\nb`\r\n'c';",
                "`a\u2028b`\u2028'c';", "`a\u2029b`\u2029'c';");
    }
}
