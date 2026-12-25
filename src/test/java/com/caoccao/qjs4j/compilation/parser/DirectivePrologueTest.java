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
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** The directives at the start of scripts, modules and function bodies, and what is strict because of them. */
public class DirectivePrologueTest extends BaseJavetTest {
    /** Compare the results of scripts that the {@code 'use strict'} directive in front of them would change. */
    private void assertNonStrictWithJavet(String... scripts) {
        for (String script : scripts) {
            assertWithJavet(() -> v8Runtime.getExecutor(script).executeString(),
                    () -> resetContext().eval(script).toString());
        }
    }

    @Test
    public void testADirectiveIsAWholeStatement() {
        assertStringWithJavet("""
                (function () {
                  'use strict'
                  + 1
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  .length
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  ?.length
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  [0]
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  , 1
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  ? 1 : 2
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  in {}
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  instanceof Object
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  /a/ 1
                  return typeof this;
                  var a;
                })();""", """
                (function () {
                  ('use strict')
                  return typeof this;
                })();""", """
                (function () {
                  `use strict`
                  return typeof this;
                })();""", """
                (function () {
                  'use\\x20strict'
                  return typeof this;
                })();""", """
                (function () {
                  0
                  'use strict'
                  return typeof this;
                })();""", """
                (function () {
                  'a'.length
                  'use strict'
                  return typeof this;
                })();""");
        assertErrorWithJavet("'use strict'\n(1)", "'use strict'\n`a`", "'use strict'\n/a/", "'use strict' !0",
                "'use strict' { }", "'use strict' 'a'");
    }

    @Test
    public void testALineBreakEndsADirective() {
        assertStringWithJavet("""
                'use strict'
                !function () { globalThis.result = typeof this }()
                result;""", """
                'use strict'
                { function f() { } }
                typeof f;""", """
                (function () {
                  'use strict'
                  { }
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  ~0
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  async () => 0
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  void 0
                  return typeof this;
                })();""", """
                (function () {
                  'use strict'
                  1n
                  return typeof this;
                })();""", """
                (function (a) {
                  'use strict'
                  ++a
                  return typeof this + a;
                })(1);""", """
                (function (of) {
                  'use strict'
                  of = typeof this
                  return of;
                })();""", """
                (function () {
                  'use strict' // comment
                  { }
                  return typeof this;
                })();""", """
                (function () {
                  'use strict' /*
                  */ { }
                  return typeof this;
                })();""", """
                (function () {
                  'first'
                  'use strict'
                  { }
                  return typeof this;
                })();""", """
                (function () { 'use strict' })();
                (function () { 'use strict'; return typeof this; })();""");
        assertErrorWithJavet("'use strict'\n{ with ({}) ; }", "'use strict'\n!function () { with ({}) ; }",
                "'use strict'\nyield", "'use strict'\nasync (eval) => 0", "'a'\n'use strict'\n{ with ({}) ; }",
                "function f(a, a) { 'use strict'\n{ } }", "function f(a = 1) { 'use strict'\n{ } }",
                "function eval() { 'use strict'\n{ } }");
    }

    @Test
    public void testAnyFunctionBodyHasDirectives() {
        assertNonStrictWithJavet("""
                const texts = [];
                (() => { 'use strict'
                  !0
                  texts.push(function () { return typeof this }());
                })();
                with ({ text: 'after an arrow function' }) texts.push(text);
                ({ m() { 'use strict'
                  !0
                  texts.push(typeof this);
                } }).m.call(1);
                Object.getOwnPropertyDescriptor({ get x() { 'use strict'
                  !0
                  texts.push(typeof this);
                } }, 'x').get.call(1);
                [...(function* () { 'use strict'
                  !0
                  texts.push(typeof this);
                }).call(1)];
                (async function () { 'use strict'
                  !0
                  texts.push(typeof this);
                }).call(1);
                with ({ text: 'after other functions' }) texts.push(text);
                new Function("'use strict'\\n!0\\nthis.push(typeof this)").call(texts);
                new Function('texts', "'use strict'\\n!0\\ntexts.push(typeof this)").call(1, texts);
                texts.push((0, eval)("'use strict'\\n!0\\n;(function () { return typeof this })()"));
                texts.push(function () { return typeof this }());
                { 'use strict'
                  !0
                  texts.push(function () { return typeof this }());
                }
                texts.join();""");
    }

    @Test
    public void testCompletionValues() {
        assertStringWithJavet("eval(\"'a'\")", "eval(\"'use strict'\\n'a'\")", "eval(\"'use strict'\\n{ }\")",
                "eval(\"'a'\\n.length + 'b'\")", "eval(\"'a'; 'b' + 'c'\")", "eval(\"'a'; 'b'; ;\")");
    }

    @Test
    public void testOctalEscapes() {
        assertErrorWithJavet("'use strict'; '\\01';", "'use strict'; '\\01'.length;", "'use strict'\n'\\8' + 1;",
                "'use strict'; 'a' + '\\01';", "'\\01'; 'use strict';", "'\\8'\n'use strict'\n{ }",
                "function f() { '\\01'; 'use strict'; }", "function f() { 'use strict'; '\\9'.length; }",
                "const f = () => { 'use strict'; '\\01'.length; };");
        assertNonStrictWithJavet("""
                const texts = ['\\01'.length, '\\8'];
                texts.push((function () { return '\\01' + '\\9' })().length);
                (function () { '\\01'; return 1 })() + texts.join();""", """
                '\\101' + 'use strict';""", """
                '\\101'
                { function f() { } }
                typeof f;""", """
                (function () { 'use strict'; })();
                '\\101';""", """
                class A { static x = 1 }
                '\\101' + A.x;""");
    }

    @Test
    public void testOctalEscapesInCodeThatStartsOutStrict() {
        assertErrorWithJavet("(function () { 'use strict'; eval(\"'\\\\01'\"); })();",
                "(function () { 'use strict'; eval(\"'\\\\8'.length\"); })();",
                "(function () { 'use strict'; eval(\"'a'; '\\\\01'\"); })();",
                "class A { static x = eval(\"'\\\\01'\"); }");
        assertStringWithJavet(
                """
                        (function () { 'use strict'; return (0, eval)("'\\\\101'") + new Function("return '\\\\101'")(); })();""");
        moduleMode = true;
        assertErrorWithJavet("'\\01';", "'\\8'.length;", "'a'\n'\\01'\n{ }");
    }

    @Test
    public void testTheErrorIsWhereTheStringIs() {
        String source = """
                'a';
                  '\\01';
                'use strict';
                'b' + (() => {
                })();""";
        JSSyntaxErrorException error = catchThrowableOfType(JSSyntaxErrorException.class,
                () -> new Parser(new Lexer(source)).parse());
        assertThat(error.getSourceLocation()).isEqualTo(new SourceLocation(2, 3, 7));
    }

    @Test
    public void testTheStatementAfterTheDirectivesIsStrict() {
        assertStringWithJavet("""
                'use strict';
                'a' + function () { return typeof this }();""", """
                'use strict';
                'a' + (() => { { function f() { } } return typeof f; })();""", """
                'use strict';
                'a' + class { static x = typeof this; static { { function f() { } } this.x += typeof f; } }.x;""");
        assertErrorWithJavet("'use strict'; 'a' + function () { with ({}) ; };", "'use strict'; 'a' + ((b, b) => 1);",
                "'use strict'; 'a'.b = eval = 1;", "function f() { 'use strict'; 'a' + 010; }");
    }
}
