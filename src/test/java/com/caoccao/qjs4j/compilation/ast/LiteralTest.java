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

package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.lexer.Token;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class LiteralTest extends BaseJavetTest {
    private void assertBigIntToken(String source, String expected) {
        Token token = new Lexer(source).nextToken();
        assertThat(token.type()).isEqualTo(TokenType.BIGINT);
        assertThat(token.value()).isEqualTo(expected);
    }

    @Test
    public void testBinaryNumbers() {
        assertIntegerWithJavet("0b0", "0b1", "0b10", "0b1111", "0B0", "0B1010");
    }

    @Test
    public void testDecimalNumbers() {
        assertIntegerWithJavet("1.0");
        assertDoubleWithJavet("0.5", "123.456", "3.14159");
    }

    @Test
    public void testExponentNumbers() {
        assertIntegerWithJavet("1e3", "1.5e3", "1E3", "1e+3", "0.1e10");
        assertDoubleWithJavet("1e-3", "2.5E-2");
    }

    @Test
    public void testHexNumbers() {
        assertIntegerWithJavet("0x0", "0x1", "0xF", "0xFF", "0x123", "0xABC", "0xabc", "0X0", "0XFF");
    }

    @Test
    public void testIntegerNumbers() {
        assertIntegerWithJavet("0", "1", "42", "123", "999");
    }

    @Test
    public void testInvalidBinaryNumbers() {
        assertErrorWithJavet("0b", "0bn", "0b2", "0bg");
    }

    @Test
    public void testInvalidDecimalNumbers() {
        assertErrorWithJavet("1..", "1e", "1E", "1e+", "1e-");
    }

    @Test
    public void testInvalidHexNumbers() {
        assertErrorWithJavet("0x", "0xn", "0xg", "0xGG");
    }

    @Test
    public void testInvalidOctalNumbers() {
        assertErrorWithJavet("0o", "0on", "0o8", "0o9", "0og");
    }

    @Test
    public void testLegacyOctalValues() {
        assertIntegerWithJavet("070", "07", "00", "077", "001");
    }

    @Test
    public void testLexerBigInt() {
        assertBigIntToken("123n", "123");

        assertLongWithJavet("123n", "123.456n", "1abcn", "1en", "1e3n");
    }

    @Test
    public void testLexerBinaryBigInt() {
        assertBigIntToken("0b1111n", "0b1111");

        assertLongWithJavet("0b1010n", "0b123n", "0b1.0n", "0babcn", "0b1e1n");
    }

    @Test
    public void testLexerHexBigInt() {
        assertBigIntToken("0xFFn", "0xFF");

        assertLongWithJavet("0x1234n", "0x123n", "0x1.0n", "0xabcn", "0xABCn", "0xxyxn", "0x1e1n");
    }

    @Test
    public void testLexerOctalBigInt() {
        assertBigIntToken("0o77n", "0o77");

        assertLongWithJavet("0o1234n", "0o123n", "0o1.0n", "0oabcn", "0oABCn", "0oxyxn", "0o1e1n");
    }

    @Test
    public void testNegativeNumbers() {
        assertIntegerWithJavet("-1", "-1e3");
        assertDoubleWithJavet("-0.5", "-123.456", "-1.5e-2");
    }

    @Test
    public void testNumbersWithIdentifiers() {
        assertErrorWithJavet("123abc", "456xyz");
    }

    @Test
    public void testNumericSeparatorInLegacyOctal() {
        assertErrorWithJavet("00_0", "01_0", "07_0", "08_0", "09_0");
    }

    @Test
    public void testOctalNumbers() {
        assertIntegerWithJavet("0o0", "0o1", "0o7", "0o77", "0o123", "0o567", "0O0", "0O77");
    }

    @Test
    public void testParseBigIntLiteral() {
        Literal literal = ParsedScript.expression("123n", Literal.class);
        assertThat(literal.getValue()).isEqualTo(BigInteger.valueOf(123));
    }

    @Test
    public void testParseHexBigIntLiteral() {
        Literal literal = ParsedScript.expression("0xFFn", Literal.class);
        assertThat(literal.getValue()).isEqualTo(BigInteger.valueOf(255));
    }

    @Test
    public void testRegexBackslashLineTerminator() {
        assertErrorWithJavet("eval('/' + String.fromCharCode(92, 10) + '/')",
                "eval('/' + String.fromCharCode(92, 13) + '/')");
    }

    @Test
    public void testRegExpLiteralAfterAControlHeaderOrABlock() {
        // The lexer reads the slash after `)` or `}` as division and the parser rescans it as a regular expression;
        // the text after the slash is not lexed as code before that, so a backtick or quote in it is no error.
        assertIntegerWithJavet("""
                if (true) /`/.test("x");
                {} /`/.test("x");
                function g() {}
                /'/g;
                while (false) /"/;
                42""", """
                label: /`/;
                for (const x of []) /`/g;
                43""");
        assertBooleanWithJavet("""
                let r;
                if (true) r = /`/;
                r.source === '`'""");
    }

    @Test
    public void testRegExpLiteralUsesIntrinsicPrototype() {
        assertBooleanWithJavet("""
                var intrinsicRegExp = RegExp;
                RegExp = { prototype: { exec: 1 } };
                var regexp = /x/;
                typeof regexp.exec === 'function'
                    && Object.getPrototypeOf(regexp) === intrinsicRegExp.prototype
                    && 'axb'.split(regexp).join('') === 'ab';
                """);
    }

    @Test
    public void testStrictModeOctalLiterals() {
        assertErrorWithJavet("'use strict'; 010", "'use strict'; 01", "'use strict'; 07");
    }

    @Test
    public void testStrictModeOctalLiteralsInEval() {
        assertErrorWithJavet("'use strict'; eval('010')", "'use strict'; eval('01')");
    }

    @Test
    public void testUnexpectedTokenAfterAPropertyName() {
        // Where a shorthand property would end, the key is what cannot be there; otherwise the token after it.
        assertErrorWithJavet("({ [x] })", "({ [x], })", "({ [x] = 1 })", "({ [x] b })", "({ 'a' })", "({ 'a', })",
                "({ 'a' = 1 })", "({ 'a' b })", "({ 1 })", "({ 1n })", "({ 1 b })", "({ a b })", "({ a 'b' })",
                "({ a 1 })", "({ a [b] })", "({ a ; })", "({ a ) })", "({ a `t` })", "({ a",
                "async function f() { ({ a await }) }", """
                        ({ async
                          x() {} })""");
        assertStringWithJavet("""
                const o = { *g() { yield 1; }, async h() {}, async *i() {}, 'str': 2 };
                [o.g().next().value, o.h() instanceof Promise, typeof o.i().next, o.str].join()""");
    }

    @Test
    public void testUnicodeEscapedAsyncNotKeyword() {
        // \u0061sync is not the async keyword — it's just an identifier "async"
        assertIntegerWithJavet("var \\u0061sync = 42; \\u0061sync");
    }

    @Test
    public void testUnicodeEscapedContextualKeywordsAreOnlyNames() {
        // An escaped async, get, set or static is an identifier, never the modifier it spells, so the token after it
        // is the unexpected one, as V8 reports it.
        assertErrorWithJavet("({ \\u0067et x(){} })", "({ \\u0073et x(v){} })", "({ \\u0067et 'x'(){} })",
                "({ \\u0067et 1(){} })", "({ \\u0067et [x](){} })", "({ \\u0067et #x(){} })", "x = { \\u0067et x(){} }",
                "({ \\u0061sync x(){} })", "({ \\u0061sync *x(){} })", "({ \\u0061sync 'x'(){} })",
                "({ \\u0061sync [x](){} })", "class A { \\u0067et x(){} }", "class A { \\u0073et x(v){} }",
                "class A { \\u0067et 'x'(){} }", "class A { \\u0067et [x](){} }", "class A { \\u0067et #x(){} }",
                "class A { \\u0073tatic x(){} }", "class A { \\u0073tatic *x(){} }", "class A { \\u0073tatic #x(){} }",
                "class A { \\u0073tatic { } }", "var x = \\u0061sync function(){}", "(\\u0061sync function(){})",
                "\\u0061sync function* f(){}");
        assertBooleanWithJavet("class A { \\u0067et } 'get' in new A()", "class A { get } 'get' in new A()",
                "class A { static get } 'get' in A", "class A { \\u0073et = 1 } new A().set === 1",
                "class A { \\u0073tatic = 1 } new A().static === 1",
                "class A { \\u0073tatic\n  x(){} } typeof A.prototype.x === 'function' && 'static' in new A()",
                "({ \\u0067et: 1, \\u0073et: 2, \\u0061sync: 3 }).get === 1",
                "({ \\u0061sync(){ return 4; } }).async() === 4", "typeof ({ \\u0067et(){} }).get === 'function'");
    }

    @Test
    public void testUnicodeEscapedKeywordsAsStatements() {
        // ES2024 12.7.1: Keywords with Unicode escapes are identifiers, not keywords.
        // \u0061sync = async, \u0066or = for, \u0069f = if, \u0072eturn = return
        assertErrorWithJavet("\\u0061sync function f(){}", "\\u0066or (;;) {}", "\\u0069f (true) {}",
                "\\u0077hile (false) {}", "\\u0072eturn", "\\u0074hrow 1", "\\u0077ith ({}) {}", "\\u0077ith");
        // As a property name it is only a name.
        assertIntegerWithJavet("var o = { \\u0077ith: 1 }; o.with + o.\\u0077ith");
    }

    @Test
    public void testUnicodeEscapedKeywordsInExpressions() {
        // Escaped contextual keywords become plain identifiers in expressions
        assertErrorWithJavet("var \\u{69}f = 1", "var \\u{66}or = 1", "var \\u0074rue = 1", "var \\u006eull = 1");
    }

    @Test
    public void testUnicodeEscapedReservedWords() {
        assertErrorWithJavet("tru\\u{65}", "f\\u{61}lse", "n\\u{75}ll");
    }

    @Test
    public void testValidBigIntLiterals() {
        assertLongWithJavet("0n", "0b1111111111111111111111111111111n");
        assertBigIntegerWithJavet("999999999999999999999999999999n", "0o777777777777777777777777777n",
                "0xFFFFFFFFFFFFFFFFFFFFFFFFFFn");
    }

    @Test
    public void testZeroVariants() {
        assertIntegerWithJavet("0", "0x0", "0b0", "0o0", "0.0", "0e0");
    }
}
