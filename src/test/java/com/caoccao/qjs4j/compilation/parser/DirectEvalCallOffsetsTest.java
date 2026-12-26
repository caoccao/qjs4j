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
import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parser records where the program's direct eval calls are, and the compiler compiles a function with the
 * eval-aware binding paths only when one lies inside it — not whenever the function's text contains the letters
 * {@code eval} or a {@code \\u} escape. Every spelling of a direct eval the grammar allows is found, and the program
 * behaves as in V8.
 */
public class DirectEvalCallOffsetsTest extends BaseJavetTest {
    @Test
    public void testEverySpellingOfADirectEvalIsFound() {
        assertStringWithJavet("""
                globalThis.x = 'global';
                function outer() {
                  var results = [];
                  results.push((function () { var x = 'escaped'; return \\u0065val('x'); })());
                  results.push((function () { var x = 'spaced'; return eval /* comment */
                    ('x'); })());
                  results.push(`${(function () { var x = 'template'; return eval('x'); })()}`);
                  results.push((function () { var x = 'optional'; return eval?.('x'); })());
                  results.push((function () { var x = 'nested'; return eval('eval("x")'); })());
                  results.push((function () { var x = 'parenthesized'; return (eval)('x'); })());
                  results.push((function () {
                    var x = 'many';
                    eval('1'); eval('2'); eval('3'); eval('4'); eval('5');
                    return eval('x');
                  })());
                  results.push((function () { var x = 'member'; var o = { eval }; return o.eval('x'); })());
                  return results.join();
                }
                outer()""", """
                function counters() {
                  var count = 0;
                  function retrieval() { count = count + 1; /* evaluated later */ return 'evaluate'; }
                  function withEval(code) { count = count + 10; return eval(code); }
                  retrieval(); retrieval();
                  return [withEval('count = count + 100; count'), count].join();
                }
                counters()""");
    }

    @Test
    public void testOffsetsAreThoseOfDirectEvalCalls() {
        String source = "eval('a'); f(evaluate); obj.eval('b'); eval?.('c'); `${eval('d')}`; (eval)('e');";
        assertThat(offsets(source)).containsExactly(source.indexOf("eval('a')"), source.indexOf("eval('d')"),
                source.indexOf("('e')"));
        assertThat(offsets("var retrieval = 'eval'; // eval(x)")).isEmpty();
        assertThat(offsets("eval(eval(eval(1)))")).containsExactly(0, 5, 10);
        Program built = new Program(List.of(), false, false, null);
        assertThat(built.getDirectEvalCallOffsets()).isNull();
    }

    private static int[] offsets(String source) {
        return new Parser(new Lexer(source)).parse().getDirectEvalCallOffsets();
    }
}
