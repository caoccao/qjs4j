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
import org.junit.jupiter.api.Test;

/** The comments that start with {@code <!--} anywhere and with {@code -->} at the start of a line, in scripts only. */
public class HtmlLikeCommentTest extends BaseJavetTest {
    @Test
    public void testCloseCommentsAreAtTheStartOfALine() {
        assertStringWithJavet("""
                --> comment
                'a';""", """
                /* comment */ --> comment
                'a';""", """

                 /* comment */ --> comment
                'a';""", """
                'a' /*
                */ --> comment""", """
                'a' // comment
                --> comment""", """
                let count = 3, text = '';
                while (count --> 0) text += count;
                text;""", """
                let count = 3, text = 'a\\
                '; while (count --> 0) text += `
                `.length; text;""");
        assertErrorWithJavet("let a; a++ --> comment");
    }

    @Test
    public void testModulesHaveNone() {
        moduleMode = true;
        assertErrorWithJavet("--> comment", "/* comment */ --> comment", "1;\n--> comment", "<!-- comment",
                "1; <!-- comment");
    }

    @Test
    public void testOpenCommentsAreAnywhere() {
        assertStringWithJavet("""
                <!-- comment
                let a = 'a' <!-- comment
                a;""", """
                let count = 3;
                String(1 < !--count);""");
    }
}
