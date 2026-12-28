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

package com.caoccao.qjs4j.builtins.text;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for StringPrototype methods.
 */
public class StringPrototypeTest extends BaseJavetTest {
    protected JSString string;

    @BeforeEach
    public void setUp() throws Exception {
        super.setUp();
        string = new JSString("hello world");
    }

    @Test
    public void testAnchor() {
        assertStringWithJavet("'test'.anchor('myAnchor')", "'hello'.anchor('link1')", "''.anchor('x')",
                "'text'.anchor('')");

        // Test quote escaping
        assertThat(callBuiltin(StringPrototype::anchor, "test", "my\"anchor")).isInstanceOfSatisfying(JSString.class,
                jsString -> assertThat(jsString.value()).isEqualTo("<a name=\"my&quot;anchor\">test</a>"));
    }

    @Test
    public void testArgumentConversionOrder() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const value = (name, result) => ({valueOf() { log.push(name); return result; }});
                  for (const method of ['slice', 'substring', 'substr', 'lastIndexOf', 'indexOf', 'at']) {
                    log.push(method, 'abcabc'[method](value('first', 1), value('second', 3)));
                  }
                  const fail = {valueOf() { log.push('fail'); throw 'stop'; }};
                  for (const method of ['slice', 'substring', 'substr']) {
                    try { 'abcabc'[method](fail, value('skipped', 3)); } catch (e) { log.push(method, e); }
                  }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testBig() {
        assertStringWithJavet("'test'.big()", "'hello'.big()", "''.big()");
    }

    @Test
    public void testBlink() {
        assertStringWithJavet("'test'.blink()", "'hello'.blink()", "''.blink()");
    }

    @Test
    public void testBold() {
        assertStringWithJavet("'test'.bold()", "'hello world'.bold()", "''.bold()");
    }

    @Test
    public void testCharacterAccessCalls() {
        assertStringWithJavet("""
                const s = '😀a';
                const log = [];
                for (const i of [NaN, -0, -0.5, 0, 1, 2.9, 3, -1, 2 ** 32, Infinity, -Infinity]) {
                    log.push(s.charCodeAt(i), s.charAt(i).charCodeAt(0), s.codePointAt(i));
                }
                log.push(s.charCodeAt(), ''.charCodeAt(0), s.charCodeAt(1, log.push('arg')));
                log.push(s.charCodeAt(2, 1, 2), s.charCodeAt(0, 1, 2, log.push('last')));
                JSON.stringify(log)
                """, """
                const log = [], original = String.prototype.charCodeAt;
                function read(s, i) { return s.charCodeAt(i); }
                const index = { valueOf() { log.push('index'); return 1; } };
                const receiver = { charCodeAt: original, toString() { log.push('receiver'); return 'abc'; } };
                log.push(read('xyz', 1), read(receiver, index), read(new String('abc'), '2'));
                receiver.toString = () => { throw 42; };
                try { read(receiver, 1n); } catch (e) { log.push(String(e)); }
                try { read(receiver, index); } catch (e) { log.push(String(e)); }
                try { read('xyz', 1n); } catch (e) { log.push(e.name); }
                try { read('abc', { valueOf() { throw 42; } }); } catch (e) { log.push(e); }
                try {
                    String.prototype.charCodeAt = function(i) { 'use strict'; return this + i; };
                    log.push(read('abc', 1));
                    String.prototype.charCodeAt = String.prototype.codePointAt;
                    log.push(read('😀', 0));
                } finally {
                    String.prototype.charCodeAt = original;
                }
                log.push(read('abc', 0));
                log.join()
                """);
    }

    @Test
    public void testCharacterAccessConvention() {
        JSNativeFunction code = (JSNativeFunction) context.eval("String.prototype.charCodeAt");
        JSNumber index = JSNumber.of(1);
        assertNumberValue(code.tryCallUnary(context, string, index), 101);
        assertThat(code.tryCallUnary(context, string, new JSString("1"))).isNull();
        assertThat(code.tryCallUnary(context, index, index)).isNull();
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(code.tryCallUnary(foreign, string, index)).isNull();
        }
        try {
            context.setPendingException(index);
            assertThat(code.tryCallUnary(context, string, index)).isNull();
            assertThat(context.getPendingException()).isSameAs(index);
        } finally {
            context.clearPendingException();
        }
        try {
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> code.tryCallUnary(context, string, index))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
        JSNativeFunction host = new JSNativeFunction(context, "charCodeAt", 1, StringPrototype::charCodeAt);
        assertThat(host.getCallingConvention()).isEqualTo(CallingConvention.CALLBACK);
        assertThat(host.tryCallUnary(context, string, index)).isNull();
    }

    @Test
    public void testCharAt() {
        // Normal case
        BuiltinAssertions charAt = builtin(StringPrototype::charAt, string);
        charAt.expectString("h", 0);

        charAt.expectString("o", 4);

        // Default index 0
        charAt.expectString("h");

        // Out of bounds
        charAt.expectString("", -1);

        charAt.expectString("", 20);

        // Non-integer index
        charAt.expectString("e", "1");

        // Empty string
        JSString empty = new JSString("");
        var charAtMethod = nativeMethod(StringPrototype::charAt);
        assertStringValue(charAtMethod.call(empty, 0), "");

        // Non-string thisArg
        assertStringValue(charAtMethod.call(42, 0), "4");
    }

    @Test
    public void testCharCodeAt() {
        // Normal case
        BuiltinAssertions charCodeAt = builtin(StringPrototype::charCodeAt, string);
        charCodeAt.expectNumber(104.0, 0);

        charCodeAt.expectNumber(111.0, 4);

        // Default index 0
        charCodeAt.expectNumber(104.0);

        // Out of bounds
        charCodeAt.expectNaN(-1);

        charCodeAt.expectNaN(20);

        // Empty string
        JSString empty = new JSString("");
        assertThat(callBuiltin(StringPrototype::charCodeAt, empty, 0)).isInstanceOfSatisfying(JSNumber.class,
                jsNumber -> assertThat(jsNumber.value()).isNaN());
    }

    @Test
    public void testCodePointAt() {
        // Normal case
        BuiltinAssertions codePointAt = builtin(StringPrototype::codePointAt, string);
        codePointAt.expectNumber(104.0, 0);

        // Surrogate pair (if applicable)
        JSString surrogate = new JSString("😀");
        assertNumberValue(callBuiltin(StringPrototype::codePointAt, surrogate, 0), 128512.0);

        // Out of bounds
        codePointAt.expectValue(JSUndefined.INSTANCE, -1);

        codePointAt.expectValue(JSUndefined.INSTANCE, 20);
    }

    @Test
    public void testConcat() {
        // Normal case
        BuiltinAssertions concat = builtin(StringPrototype::concat, string);
        concat.expectString("hello world test", " test");

        // Multiple args
        concat.expectString("hello world test", " ", "test");

        // No args
        concat.expectString("hello world");

        // Non-string args
        concat.expectString("hello world42", 42);

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::concat, empty, string), "hello world");
    }

    @Test
    public void testConstructor() {
        assertStringWithJavet("'123'.constructor.name", "'123'.substring(1).constructor.name",
                "'123'.constructor.name.constructor.name");
    }

    @Test
    public void testEndsWith() {
        // Normal case
        BuiltinAssertions endsWith = builtin(StringPrototype::endsWith, string);
        endsWith.expectValue(JSBoolean.TRUE, "world");

        endsWith.expectValue(JSBoolean.FALSE, "hello");

        // With position
        endsWith.expectValue(JSBoolean.TRUE, "lo", 5);

        // Position beyond length
        endsWith.expectValue(JSBoolean.TRUE, "world", 50);

        // Position 0
        endsWith.expectValue(JSBoolean.FALSE, "world", 0);

        // Empty search string
        endsWith.expectValue(JSBoolean.TRUE, "");

        // Empty string
        JSString empty = new JSString("");
        assertThat(callBuiltin(StringPrototype::endsWith, empty, "")).isEqualTo(JSBoolean.TRUE);
    }

    @Test
    public void testEquals() {
        assertBooleanWithJavet(
                // Verify that loose equality passes between primitive and primitive
                "'hello' == 'hello'", "'hello' == 'world'", "'hello' == String('hello')", "'hello' == String('world')",
                // Verify that strict equality passes between primitive and primitive
                "'hello' === 'hello'", "'hello' === 'world'", "'hello' === String('hello')",
                "'hello' === String('world')",
                // Verify that loose equality passes between primitive and primitive
                "String('hello') == String('hello')", "String('hello') == String('world')",
                "String('hello') == 'hello'", "String('hello') == 'world'",
                // Verify that loose equality passes between primitive and object
                "'hello' == new String('hello')", "'hello' == new String('world')",
                "String('hello') == new String('hello')", "String('hello') == new String('world')",
                // Verify that loose equality fails between object and object
                "new String('hello') == new String('hello')",
                // Verify that strict equality fails between primitive and object
                "'hello' === new String('hello')",
                // Verify that strict equality fails between object and object
                "new String('hello') === new String('hello')");
    }

    @Test
    public void testFixed() {
        assertStringWithJavet("'test'.fixed()", "'hello'.fixed()", "''.fixed()");
    }

    @Test
    public void testFontcolor() {
        assertStringWithJavet("'test'.fontcolor('red')", "'hello'.fontcolor('#FF0000')", "''.fontcolor('blue')",
                "'text'.fontcolor('')");

        // Test quote escaping
        assertThat(callBuiltin(StringPrototype::fontcolor, "test", "\"red\"")).isInstanceOfSatisfying(JSString.class,
                jsString -> assertThat(jsString.value()).isEqualTo("<font color=\"&quot;red&quot;\">test</font>"));
    }

    @Test
    public void testFontsize() {
        assertStringWithJavet("'test'.fontsize('5')", "'hello'.fontsize('3')", "''.fontsize('7')",
                "'text'.fontsize('1')");
    }

    @Test
    public void testFullLowercaseMappingAlongsideFinalSigma() {
        assertStringWithJavet("'İΟΣ'.toLowerCase()", "'İΟΣ'.toLocaleLowerCase('en')");
    }

    @Test
    public void testGetLength() {
        // ASCII string
        assertThat(string.value().length()).isEqualTo(11);

        // Chinese characters
        assertThat(new JSString("你好世界").value().length()).isEqualTo(4);

        // Emoji characters
        assertThat(new JSString("😀🌟🚀").value().length()).isEqualTo(6); // Each emoji is 2 code units

        // Mixed
        assertThat(new JSString("Hello 你好 😀").value().length()).isEqualTo(11); // H e l l o 你 好 😀 (2 for 😀)

        // Empty string
        assertThat(new JSString("").value().length()).isEqualTo(0);

        JSValue nonString = new JSNumber(123);
        assertThat(callBuiltin(StringPrototype::getLength, nonString).asNumber().map(JSNumber::value).orElseThrow())
                .isEqualTo(0.0);

        assertIntegerWithJavet("'hello world'.length", "'你好世界'.length", "'😀🌟🚀'.length", "'Hello 你好 😀'.length",
                "''.length");

        assertErrorWithJavet("String.prototype.length.call({})", "String.prototype.length.call(123)",
                "String.prototype.length.call(true)", "String.prototype.length.call('abc')",
                "String['prototype'].length.call('abc')", "String.prototype.length.call(null)",
                "String.prototype.length.call(undefined)");
    }

    @Test
    public void testHtmlMethodsWithoutArgument() {
        callFunction(StringPrototype::blink);
        assertPendingException();

        assertStringWithJavet("'x'.anchor()", "'x'.fontcolor()", "'x'.fontsize(undefined)", "'x'.link(null)",
                "'x'.anchor('\"')");
    }

    @Test
    public void testIncludes() {
        // Normal case
        BuiltinAssertions includes = builtin(StringPrototype::includes, string);
        includes.expectValue(JSBoolean.TRUE, "world");

        includes.expectValue(JSBoolean.FALSE, "test");

        // With position
        includes.expectValue(JSBoolean.TRUE, "world", 6);

        includes.expectValue(JSBoolean.FALSE, "world", 7);

        // Empty search string
        includes.expectValue(JSBoolean.TRUE, "");

        // Empty string
        JSString empty = new JSString("");
        assertThat(callBuiltin(StringPrototype::includes, empty, "test")).isEqualTo(JSBoolean.FALSE);
    }

    @Test
    public void testIndexOf() {
        // Normal case
        BuiltinAssertions indexOf = builtin(StringPrototype::indexOf, string);
        indexOf.expectNumber(6.0, "world");

        indexOf.expectNumber(-1.0, "test");

        // With position
        indexOf.expectNumber(7.0, "o", 5);

        // Position beyond length
        indexOf.expectNumber(-1.0, "world", 50);

        // Empty search string
        indexOf.expectNumber(0.0, "");

        // Empty string
        JSString empty = new JSString("");
        assertNumberValue(callBuiltin(StringPrototype::indexOf, empty, "test"), -1.0);
    }

    @Test
    public void testInvalidPatterns() {
        assertStringWithJavet(
                """
                        const errors = [];
                        for (const search of [() => 'a'.match('('), () => 'a'.search('['), () => 'a'.matchAll('*'), () => 'a'.match({ toString() { return '(?<a'; } }), () => 'a'.match(Symbol())]) {
                          try { search(); } catch (e) { errors.push(e.name + ': ' + e.message); }
                        }
                        errors.join()""");
    }

    @Test
    public void testIsWellFormed() {
        assertBooleanWithJavet("'hello'.isWellFormed()", "''.isWellFormed()", "'test string'.isWellFormed()",
                "'abc123'.isWellFormed()",
                // Test with valid surrogate pairs (emoji)
                "'\\uD83D\\uDE00'.isWellFormed()", // 😀 emoji
                "'hello\\uD83D\\uDE00world'.isWellFormed()");

        // Test unpaired surrogates
        var isWellFormed = nativeMethod(StringPrototype::isWellFormed);
        assertThat(isWellFormed.call("hello\uD800world")).isInstanceOfSatisfying(JSBoolean.class,
                jsBoolean -> assertThat(jsBoolean.value()).isFalse());

        assertThat(isWellFormed.call("\uDFFFtest")).isInstanceOfSatisfying(JSBoolean.class,
                jsBoolean -> assertThat(jsBoolean.value()).isFalse());
    }

    @Test
    public void testItalics() {
        assertStringWithJavet("'test'.italics()", "'hello world'.italics()", "''.italics()");
    }

    @Test
    public void testLastIndexOf() {
        // Normal case
        BuiltinAssertions lastIndexOf = builtin(StringPrototype::lastIndexOf, string);
        lastIndexOf.expectNumber(7.0, "o");

        lastIndexOf.expectNumber(-1.0, "test");

        // With position
        lastIndexOf.expectNumber(4.0, "o", 5);

        // Position 0
        lastIndexOf.expectNumber(0.0, "h", 0);

        // Empty search string
        lastIndexOf.expectNumber(11.0, "");

        // Empty string
        JSString empty = new JSString("");
        assertNumberValue(callBuiltin(StringPrototype::lastIndexOf, empty, "test"), -1.0);
    }

    @Test
    public void testLink() {
        assertStringWithJavet("'test'.link('http://example.com')", "'click here'.link('https://google.com')",
                "''.link('url')", "'text'.link('')");

        // Test quote escaping
        assertThat(StringPrototype.link(context, new JSString("test"), stringArgs("http://example.com?q=\"hello\"")))
                .isInstanceOfSatisfying(JSString.class, jsString -> assertThat(jsString.value())
                        .isEqualTo("<a href=\"http://example.com?q=&quot;hello&quot;\">test</a>"));
    }

    @Test
    public void testLithuanianSoftDottedUppercase() {
        assertStringWithJavet("""
                ['i\\u0307', 'j\\u0307', 'a\\u0307', 'i\\u0307b', 'I\\u0301'].map(
                    text => text.toLocaleUpperCase('lt')).join('|')
                """);
    }

    @Test
    public void testLocaleCompare() {
        assertIntegerWithJavet(
                // Test basic string comparison
                "'a'.localeCompare('b')", "'b'.localeCompare('a')", "'hello'.localeCompare('hello')",
                "'apple'.localeCompare('banana')", "'zebra'.localeCompare('apple')",
                // Test with different lengths
                "'abc'.localeCompare('ab')", "'ab'.localeCompare('abc')",
                // Test with empty strings
                "''.localeCompare('')", "'a'.localeCompare('')", "''.localeCompare('a')",
                // Test case sensitivity
                "'A'.localeCompare('a')", "'a'.localeCompare('A')",
                // Test with numbers in strings
                "'1'.localeCompare('2')", "'10'.localeCompare('2')",
                // Test with special characters
                "'hello world'.localeCompare('hello world')", "'test!'.localeCompare('test?')");
    }

    @Test
    public void testMatch() {
        assertStringWithJavet(
                // Match with string
                "JSON.stringify('hello world'.match('world'))", "JSON.stringify('hello world'.match('test'))",
                "JSON.stringify('hello world'.match('o'))",
                // Match with non-global regex
                "JSON.stringify('hello world'.match(/o/))", "JSON.stringify('hello world'.match(/world/))",
                "JSON.stringify('hello world'.match(/(\\w+) (\\w+)/))",
                // Match with global regex
                "JSON.stringify('hello world'.match(/o/g))", "JSON.stringify('hello world'.match(/l/g))",
                "JSON.stringify('hello world'.match(/xyz/g))",
                // No match cases
                "JSON.stringify('hello world'.match('xyz'))", "JSON.stringify('hello world'.match(/xyz/))",
                // Edge cases
                "JSON.stringify(''.match('test'))", "JSON.stringify('hello world'.match(''))");
    }

    @Test
    public void testMatchAll() {
        assertStringWithJavet(
                // MatchAll with global regex - convert to array for comparison
                "JSON.stringify(Array.from('hello world'.matchAll(/o/g)).map(m => m[0]))",
                "JSON.stringify(Array.from('hello world'.matchAll(/l/g)).map(m => m[0]))",
                "JSON.stringify(Array.from('hello world'.matchAll(/(\\w)(\\w)/g)).map(m => [m[0], m[1], m[2]]))",
                // MatchAll with string (auto-converted to global regex)
                "JSON.stringify(Array.from('hello world'.matchAll('o')).map(m => m[0]))",
                "JSON.stringify(Array.from('hello world'.matchAll('l')).map(m => m[0]))",
                // No matches
                "JSON.stringify(Array.from('hello world'.matchAll(/xyz/g)).map(m => m[0]))",
                // Test non-global regex throws error
                "try { 'hello world'.matchAll(/o/); 'no error'; } catch(e) { e.message; }");
    }

    @Test
    public void testMethodDescriptorsAndAliases() {
        assertBooleanWithJavet("!Object.getOwnPropertyDescriptor(String.prototype, 'blink').enumerable",
                "!Object.getOwnPropertyDescriptor(String.prototype, 'substr').enumerable",
                "!Object.getOwnPropertyDescriptor(String.prototype, 'trimLeft').enumerable",
                "!Object.getOwnPropertyDescriptor(String.prototype, 'trimRight').enumerable",
                "String.prototype.trimLeft === String.prototype.trimStart",
                "String.prototype.trimRight === String.prototype.trimEnd");

        assertStringWithJavet("String.prototype.trimLeft.name", "String.prototype.trimRight.name");
    }

    @Test
    public void testNormalize() {
        assertStringWithJavet(
                // Test default (NFC)
                "'hello'.normalize()", "'test'.normalize()", "''.normalize()",
                // Test NFC - basic ASCII should remain unchanged
                "'abc'.normalize('NFC')",
                // Test NFD - basic ASCII should remain unchanged
                "'abc'.normalize('NFD')",
                // Test NFKC
                "'abc'.normalize('NFKC')",
                // Test NFKD
                "'abc'.normalize('NFKD')");

        // Test that Angstrom sign normalizes correctly
        var normalizeMethod = nativeMethod(StringPrototype::normalize);
        assertThat(normalizeMethod.call("\u212B", "NFC")).isInstanceOfSatisfying(JSString.class, jsString -> {
            // Both \u212B (Angstrom) and \u00C5 (A with ring) normalize to \u00C5 in NFC
            assertThat(jsString.value()).isEqualTo("\u00C5");
        });

        // Test NFD produces decomposed form
        assertThat(normalizeMethod.call("\u00C5", "NFD")).isInstanceOfSatisfying(JSString.class, jsString -> {
            // \u00C5 decomposes to A (\u0041) + combining ring above (\u030A)
            assertThat(jsString.value()).isEqualTo("\u0041\u030A");
        });

        // Test undefined form defaults to NFC
        JSValue result1 = normalizeMethod.call("\u212B", JSUndefined.INSTANCE);
        JSValue result2 = normalizeMethod.call("\u212B", "NFC");
        assertThat(result1).isInstanceOfSatisfying(JSString.class,
                jsString1 -> assertThat(result2).isInstanceOfSatisfying(JSString.class,
                        jsString2 -> assertThat(jsString1.value()).isEqualTo(jsString2.value())));

        // Test invalid form
        assertErrorWithJavet("'test'.normalize('INVALID')", "'test'.normalize('nfc')", "'test'.normalize('ABC')");
    }

    @Test
    public void testOptionalUndefinedArguments() {
        assertStringWithJavet("'a'.substr(0, undefined)", "'abc'.slice(1, undefined)", "'abc'.substring(1, undefined)",
                "'abc'.padStart(5, undefined)", "'abc'.padEnd(5, undefined)", "JSON.stringify('abc'.match())",
                "JSON.stringify(Array.from('abc'.matchAll()).map(v => v[0]))");

        assertIntegerWithJavet("'abc'.search()", "'abc'.lastIndexOf('', undefined)");

        assertBooleanWithJavet("'abc'.endsWith('abc', undefined)");
    }

    @Test
    public void testPadEnd() {
        // Normal case
        BuiltinAssertions padEnd = builtin(StringPrototype::padEnd, string);
        padEnd.expectString("hello world****", 15, "*");

        // Shorter target length
        padEnd.expectString("hello world", 5);

        // Default filler
        padEnd.expectString("hello world    ", 15);

        // Empty filler
        padEnd.expectString("hello world", 15, "");

        // Long filler
        padEnd.expectString("hello worldabca", 15, "abc");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::padEnd, empty, 5, "*"), "*****");
    }

    @Test
    public void testPadStart() {
        // Normal case
        BuiltinAssertions padStart = builtin(StringPrototype::padStart, string);
        padStart.expectString("****hello world", 15, "*");

        // Shorter target length
        padStart.expectString("hello world", 5);

        // Default filler
        padStart.expectString("    hello world", 15);

        // Empty filler
        padStart.expectString("hello world", 15, "");

        // Long filler
        padStart.expectString("abcahello world", 15, "abc");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::padStart, empty, 5, "*"), "*****");
    }

    @Test
    public void testPrototype() {
        assertObjectWithJavet("Object.getOwnPropertyNames(String.prototype).sort()");
    }

    @Test
    public void testRangeConvention() {
        JSNativeFunction slice = (JSNativeFunction) context.eval("String.prototype.slice");
        JSNativeCallback.Pure range = slice.getPureCallback(context);
        JSNumber two = JSNumber.of(2);
        JSString text = new JSString("hello");
        assertThat(range.evaluate(context, text, 1, two, JSUndefined.INSTANCE)).hasToString("llo");
        assertThat(range.evaluate(context, text, 2, -4.0, 4.9)).hasToString("ell");
        assertThat(range.evaluate(context, text, 0, 9.0, 9.0)).isSameAs(text);
        assertThat(range.evaluate(context, text, 2, Double.NaN, Double.POSITIVE_INFINITY)).isSameAs(text);
        assertThat(range.evaluate(context, text, 2, 3.0, 1.0)).isSameAs(JSString.EMPTY);
        assertThat(range.evaluate(context, text, 2, 1.0, 2.0)).isSameAs(JSString.of('e'));
        assertThat(range.evaluate(context, text, 1, new JSString("2"), JSUndefined.INSTANCE)).isNull();
        assertThat(range.evaluate(context, two, 1, two, JSUndefined.INSTANCE)).isNull();
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(slice.getPureCallback(foreign)).isNull();
        }
        assertStringWithJavet("""
                (() => {
                  const ends = [undefined, null, 0, -0, 1, 2.9, -1, -2.5, 5, 6, NaN, Infinity, -Infinity, '2', true];
                  const log = [];
                  for (const method of ['slice', 'substring', 'substr']) {
                    log.push('hello'[method]());
                    for (const a of ends) {
                      log.push('hello'[method](a));
                      for (const b of ends) log.push('hello'[method](a, b));
                    }
                  }
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testRepeat() {
        // Normal case
        BuiltinAssertions repeat = builtin(StringPrototype::repeat, string);
        repeat.expectString("hello worldhello world", 2);

        // Zero count
        repeat.expectString("", 0);

        // One count
        repeat.expectString("hello world", 1);

        // Negative count
        var repeatMethod = nativeMethod(StringPrototype::repeat);
        repeatMethod.call(string, -1);
        assertPendingException();

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(repeatMethod.call(empty, 3), "");
    }

    @Test
    public void testReplace() {
        // Normal case
        BuiltinAssertions replace = builtin(StringPrototype::replace, string);
        replace.expectString("hello universe", "world", "universe");

        // No match
        replace.expectString("hello world", "test", "universe");

        // Replace with function (simplified, assuming string replacement)
        replace.expectString("hellx world", "o", "x");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::replace, empty, "", "test"), "test");
    }

    @Test
    public void testReplaceAll() {
        // Normal case
        var replaceAll = nativeMethod(StringPrototype::replaceAll);
        assertStringValue(replaceAll.call(string, "o", "x"), "hellx wxrld");

        // No match
        assertStringValue(replaceAll.call(string, "test", "universe"), "hello world");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(replaceAll.call(empty, "", "test"), "test");
    }

    @Test
    public void testReplaceAllWithRegExp() {
        assertStringWithJavet(
                // ReplaceAll with string
                "'hello world'.replaceAll('o', 'x')", "'hello world'.replaceAll('l', 'L')",
                "'hello world'.replaceAll('test', 'xyz')",
                // ReplaceAll with global regex
                "'hello world'.replaceAll(/o/g, 'x')", "'hello world'.replaceAll(/l/g, 'L')",
                "'hello world'.replaceAll(/[aeiou]/g, 'X')",
                // ReplaceAll with capture groups
                "'hello world, hello universe'.replaceAll(/(\\w+)/g, '[$1]')",
                "'abc123def456'.replaceAll(/(\\d+)/g, '($1)')",
                // Edge cases
                "''.replaceAll('test', 'xyz')", "''.replaceAll('', 'xyz')", "'hello world'.replaceAll('', 'X')",
                // Test non-global regex throws error
                "try { 'hello world'.replaceAll(/o/, 'x'); 'no error'; } catch(e) { e.message; }");
    }

    @Test
    public void testReplacementLiteralRuns() {
        assertStringWithJavet("""
                (() => {
                  const literal = 'xyz'.repeat(1000);
                  const templates = ['', literal, literal + '$', literal + '$1' + literal,
                    '$$' + literal + '$&' + literal + '$<word>' + literal + '$q'];
                  return JSON.stringify(templates.map(template => [
                    'xay'.replace('a', template),
                    'xayaz'.replaceAll('a', template),
                    'xayaz'.replace(/(?<word>a)/g, template)
                  ]));
                })()
                """);
    }

    @Test
    public void testReplacementNamedGroupAccessOrder() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const groups = {
                    get word() {
                      log.push('get');
                      return { toString() { log.push('string'); return 'A'; } };
                    },
                    get unused() { throw new Error('must stay lazy'); }
                  };
                  const re = /a/;
                  re.exec = () => Object.assign(['a'], { index: 1, groups });
                  const result = 'xay'.replace(re, '$<word>:$<missing>:$<word>:$<unterminated');
                  return result + '|' + log.join(',');
                })()
                """, """
                (() => {
                  const log = [];
                  const marker = {};
                  const groups = {
                    get first() {
                      log.push('get');
                      return { toString() { log.push('string'); throw marker; } };
                    },
                    get later() { log.push('later'); return 'bad'; }
                  };
                  const re = /a/;
                  re.exec = () => Object.assign(['a'], { index: 0, groups });
                  try { 'a'.replace(re, '$<first>$<later>'); }
                  catch (e) { return (e === marker) + '|' + log.join(','); }
                  return 'missing exception';
                })()
                """);
    }

    @Test
    public void testReplacementTokens() {
        assertStringWithJavet("\"xaby\".replace('ab', \"$$:$&:$`:$':$0:$01:$10:$99:$<word>:$<$&>:$\")",
                "\"xabyab\".replaceAll('ab', \"$$:$&:$`:$':$0:$01:$10:$99:$<word>:$<$&>:$\")",
                "\"xaby\".replace(/(?<word>a)(b)?/, \"$$:$&:$`:$':$0:$01:$10:$99:$<word>:$<missing>:$\")",
                "\"xay\".replace(/(?<word>a)(b)?/, \"$2:$02:$20:$<word>:$<missing>:$<unterminated\")",
                "\"abcdefghij\".replace(/(a)(b)(c)(d)(e)(f)(g)(h)(i)(j)/, '$01:$10:$11:$99')");
    }

    @Test
    public void testReplaceWithRegExp() {
        assertStringWithJavet(
                // Replace with string
                "'hello world'.replace('world', 'universe')", "'hello world'.replace('o', 'x')",
                "'hello world'.replace('test', 'xyz')",
                // Replace with regex
                "'hello world'.replace(/world/, 'universe')", "'hello world'.replace(/o/, 'x')",
                "'hello world'.replace(/O/i, 'x')",
                // Replace with capture groups
                "'hello world'.replace(/(\\w+) (\\w+)/, '$2 $1')", "'hello world'.replace(/(\\w+)/, '[$1]')",
                "'hello world'.replace(/(o)/g, '($1)')",
                // Replace with $& (full match)
                "'hello world'.replace(/world/, '[$&]')",
                // Edge cases
                "''.replace('test', 'xyz')", "'hello world'.replace('', 'X')");
    }

    @Test
    public void testSearch() {
        assertIntegerWithJavet(
                // Search with string
                "'hello world'.search('world')", "'hello world'.search('o')", "'hello world'.search('test')",
                "'hello world'.search('xyz')",
                // Search with regex
                "'hello world'.search(/world/)", "'hello world'.search(/w\\w+/)", "'hello world'.search(/[aeiou]/)",
                "'hello world'.search(/xyz/)",
                // Search with case-insensitive regex
                "'hello world'.search(/WORLD/i)", "'hello world'.search(/W/i)",
                // Edge cases
                "''.search('test')", "'hello world'.search('')");
    }

    @Test
    public void testSlice() {
        // Normal case
        BuiltinAssertions slice = builtin(StringPrototype::slice, string);
        slice.expectString("world", 6);

        slice.expectString("hello", 0, 5);

        // Negative indices
        slice.expectString("world", -5);

        slice.expectString("hello", 0, -6);

        // Out of bounds
        slice.expectString("", 50);

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::slice, empty, 0), "");
    }

    @Test
    public void testSmall() {
        assertStringWithJavet("'test'.small()", "'hello'.small()", "''.small()");
    }

    @Test
    public void testSplit() {
        // Normal case
        var split = nativeMethod(StringPrototype::split);
        JSValue result = split.call(string, " ");
        JSArray array = result.asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(2);
        assertStringElements(array, 0, "hello", "world");

        // No separator
        array = split.call(string).asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(1);
        assertStringValue(array.get(0), "hello world");

        // Empty separator
        array = split.call(string, "").asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(11); // "h","e","l","l","o"," ","w","o","r","l","d"

        // Limit
        result = split.call(string, " ", 1);
        array = result.asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(1);
        assertStringValue(array.get(0), "hello");

        // Empty string
        JSString empty = new JSString("");
        array = split.call(empty, " ").asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(1);
        assertStringValue(array.get(0), "");
    }

    @Test
    public void testSplitWithRegExp() {
        assertStringWithJavet(
                // Split with string
                "JSON.stringify('hello world'.split(' '))", "JSON.stringify('a,b,c'.split(','))",
                "JSON.stringify('hello world'.split('o'))",
                // Split with regex
                "JSON.stringify('hello world'.split(/\\s+/))", "JSON.stringify('a1b2c3'.split(/\\d/))",
                "JSON.stringify('hello  world'.split(/\\s+/))",
                // Split with capture groups
                "JSON.stringify('a1b2c3'.split(/(\\d)/))",
                // Split with limit
                "JSON.stringify('hello world'.split(' ', 1))", "JSON.stringify('a,b,c,d'.split(',', 2))",
                "JSON.stringify('hello world'.split(/\\s+/, 1))",
                // Edge cases
                "JSON.stringify('hello world'.split(''))", "JSON.stringify(''.split(' '))",
                "JSON.stringify('hello world'.split())");
    }

    @Test
    public void testStartsEndsIncludesIsRegExpSemantics() {
        assertBooleanWithJavet(
                "(() => { const o = { [Symbol.match]: false, toString() { return 'a'; } }; return 'ab'.includes(o); })()",
                "(() => { const o = { [Symbol.match]: false, toString() { return 'a'; } }; return 'ab'.startsWith(o); })()",
                "(() => { const o = { [Symbol.match]: false, toString() { return 'b'; } }; return 'ab'.endsWith(o); })()",
                "(() => { const re = /a/; re[Symbol.match] = false; return 'ab'.includes(re) === false; })()",
                "(() => { const o = { [Symbol.match]: true, toString() { return 'a'; } }; try { 'ab'.includes(o); return false; } catch (e) { return e instanceof TypeError; } })()",
                "(() => { const o = { [Symbol.match]: true, toString() { return 'a'; } }; try { 'ab'.startsWith(o); return false; } catch (e) { return e instanceof TypeError; } })()",
                "(() => { const o = { [Symbol.match]: true, toString() { return 'b'; } }; try { 'ab'.endsWith(o); return false; } catch (e) { return e instanceof TypeError; } })()");
    }

    @Test
    public void testStartsWith() {
        // Normal case
        BuiltinAssertions startsWith = builtin(StringPrototype::startsWith, string);
        startsWith.expectValue(JSBoolean.TRUE, "hello");

        startsWith.expectValue(JSBoolean.FALSE, "world");

        // With position
        startsWith.expectValue(JSBoolean.TRUE, "world", 6);

        // Position beyond length
        startsWith.expectValue(JSBoolean.FALSE, "hello", 50);

        // Empty search string
        startsWith.expectValue(JSBoolean.TRUE, "");

        // Empty string
        JSString empty = new JSString("");
        assertThat(callBuiltin(StringPrototype::startsWith, empty, "")).isEqualTo(JSBoolean.TRUE);
    }

    @Test
    public void testStrike() {
        assertStringWithJavet("'test'.strike()", "'hello world'.strike()", "''.strike()");
    }

    @Test
    public void testStringMatchProtocolsAcceptCallableProxy() {
        assertStringWithJavet("""
                (() => {
                    const receiver = {toString() { throw new Error('unexpected coercion'); }};
                    const pattern = {[Symbol.match]: new Proxy(function (input) {
                        return input === receiver && this === pattern ? 'matched' : 'wrong receiver';
                    }, {})};
                    return String.prototype.match.call(receiver, pattern);
                })()
                """, """
                (() => {
                    const receiver = {toString() { throw new Error('unexpected coercion'); }};
                    const pattern = {[Symbol.search]: new Proxy(function (input) {
                        return input === receiver && this === pattern ? 'matched' : 'wrong receiver';
                    }, {})};
                    return String.prototype.search.call(receiver, pattern);
                })()
                """, """
                (() => {
                    const receiver = {toString() { throw new Error('unexpected coercion'); }};
                    const pattern = {[Symbol.matchAll]: new Proxy(function (input) {
                        return input === receiver && this === pattern ? 'matched' : 'wrong receiver';
                    }, {})};
                    return String.prototype.matchAll.call(receiver, pattern);
                })()
                """);
    }

    @Test
    public void testSub() {
        assertStringWithJavet("'test'.sub()", "'H2O'.sub()", "''.sub()");
    }

    @Test
    public void testSubstr() {
        // Normal case
        BuiltinAssertions substr = builtin(StringPrototype::substr, string);
        substr.expectString("world", 6, 5);

        // No length
        substr.expectString("world", 6);

        // Negative start
        substr.expectString("world", -5, 5);

        // Negative length
        substr.expectString("", 0, -1);

        // Out of bounds
        substr.expectString("", 50);

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::substr, empty, 0), "");

        // Chinese characters
        JSString chinese = new JSString("你好世界");
        var substrMethod = builtin(StringPrototype::substr, chinese);
        assertStringValue(substrMethod.call(0, 2), "你好");

        assertStringValue(substrMethod.call(1, 2), "好世");

        // Emoji characters
        JSString emoji = new JSString("😀🌟🚀");
        assertStringValue(callBuiltin(StringPrototype::substr, emoji, 0, 2), "😀");

        assertStringValue(callBuiltin(StringPrototype::substr, emoji, 2, 2), "🌟");
    }

    @Test
    public void testSubstrAbruptConversions() {
        int[] lengthCallCount = new int[]{0};
        JSObject lengthValueOf = context.createJSObject();
        lengthValueOf.set("valueOf", new JSNativeFunction(context, "valueOf", 0, (context, thisArg, args) -> {
            lengthCallCount[0]++;
            return new JSNumber(1);
        }));

        var substr = nativeMethod(StringPrototype::substr);
        substr.call("", new JSSymbol("x"), lengthValueOf);
        assertThat(lengthCallCount[0]).isEqualTo(0);
        assertPendingException();

        lengthCallCount[0] = 0;
        JSObject startValueOf = context.createJSObject();
        startValueOf.set("valueOf",
                new JSNativeFunction(context, "valueOf", 0, (context, thisArg, args) -> context.throwError("x")));

        substr.call("", startValueOf, lengthValueOf);
        assertThat(lengthCallCount[0]).isEqualTo(0);
        assertPendingException();

        substr.call("", 0, new JSSymbol("x"));
        assertPendingException();
    }

    @Test
    public void testSubstring() {
        // Normal case
        BuiltinAssertions substring = builtin(StringPrototype::substring, string);
        substring.expectString("world", 6);

        substring.expectString("hello", 0, 5);

        // Swapped indices
        substring.expectString("hello", 5, 0);

        // Negative indices
        substring.expectString("hello world", -5);

        // Out of bounds
        substring.expectString("", 50);

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(callBuiltin(StringPrototype::substring, empty, 0), "");

        // Chinese characters
        JSString chinese = new JSString("你好世界");
        var substringMethod = builtin(StringPrototype::substring, chinese);
        assertStringValue(substringMethod.call(0, 2), "你好");

        assertStringValue(substringMethod.call(1, 3), "好世");

        // Emoji characters
        JSString emoji = new JSString("😀🌟🚀");
        assertStringValue(callBuiltin(StringPrototype::substring, emoji, 0, 2), "😀");

        assertStringValue(callBuiltin(StringPrototype::substring, emoji, 2, 4), "🌟");
    }

    @Test
    public void testSup() {
        assertStringWithJavet("'test'.sup()", "'x2'.sup()", "''.sup()");
    }

    @Test
    public void testSupplementalUnicodeCasePairs() {
        // Recent Latin, Cyrillic, Glagolitic, Vithkuqi and Garay letters on the Java 17 Unicode tables.
        assertStringWithJavet("""
                (() => {
                    const pairs = [[0xA7DC,0x019B], [0xA7CB,0x0264], [0x1C89,0x1C8A],
                        [0xA7CC,0xA7CD], [0xA7D0,0xA7D1], [0xA7D6,0xA7D7], [0xA7D8,0xA7D9],
                        [0xA7DA,0xA7DB], [0x2C2F,0x2C5F], [0xA7C0,0xA7C1], [0xA7CE,0xA7CF],
                        [0xA7D2,0xA7D3], [0xA7D4,0xA7D5], [0x10570,0x10597], [0x10D50,0x10D70]];
                    return pairs.map(([u,l]) => {
                        const upper = String.fromCodePoint(u), lower = String.fromCodePoint(l);
                        return [upper.toLowerCase().codePointAt(0), lower.toUpperCase().codePointAt(0),
                            new RegExp(upper, 'iu').test(lower)].join(':');
                    }).join(',');
                })()
                """);
    }

    @Test
    public void testSymbolMethodDispatch() {
        assertStringWithJavet("'abc'.split({ [Symbol.split](s, l) { return 'split:' + s + ':' + l; } }, 2)",
                "'abc'.match({ [Symbol.match](s) { return 'match:' + s; } })",
                "'abc'.replace({ [Symbol.replace](s, r) { return 'replace:' + s + ':' + r; } }, 'x')",
                "'abc'.replaceAll({ [Symbol.replace](s, r) { return 'replaceAll:' + s + ':' + r; } }, 'x')",
                "'abc'.matchAll({ [Symbol.matchAll](s) { return 'matchAll:' + s; } })");

        assertIntegerWithJavet("'abc'.search({ [Symbol.search](s) { return 7; } })");
    }

    @Test
    public void testToLocaleLowerCase() {
        assertStringWithJavet("'HELLO'.toLocaleLowerCase()", "'WORLD'.toLocaleLowerCase()",
                "'TeSt'.toLocaleLowerCase()", "''.toLocaleLowerCase()", "'abc'.toLocaleLowerCase()",
                "'ABC123'.toLocaleLowerCase()");

        // Test with locale parameter (currently ignored, but should work)
        assertStringValue(callBuiltin(StringPrototype::toLocaleLowerCase, "HELLO", "en-US"), "hello");
    }

    @Test
    public void testToLocaleUpperCase() {
        assertStringWithJavet("'hello'.toLocaleUpperCase()", "'world'.toLocaleUpperCase()",
                "'TeSt'.toLocaleUpperCase()", "''.toLocaleUpperCase()", "'ABC'.toLocaleUpperCase()",
                "'abc123'.toLocaleUpperCase()");

        // Test with locale parameter (currently ignored, but should work)
        assertStringValue(callBuiltin(StringPrototype::toLocaleUpperCase, "hello", "en-US"), "HELLO");
    }

    @Test
    public void testToLowerCase() {
        JSString upper = new JSString("HELLO WORLD");
        var toLowerCase = nativeMethod(StringPrototype::toLowerCase);
        assertStringValue(toLowerCase.call(upper), "hello world");

        // Already lower
        assertStringValue(toLowerCase.call(string), "hello world");

        // Mixed
        JSString mixed = new JSString("HeLLo WoRLd");
        assertStringValue(toLowerCase.call(mixed), "hello world");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(toLowerCase.call(empty), "");
    }

    @Test
    public void testToString() {
        // Normal case
        var toString_ = nativeMethod(StringPrototype::toString_);
        assertStringValue(toString_.call(string), "hello world");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(toString_.call(empty), "");

        // Non-string thisArg
        try {
            toString_.call(42);
        } catch (Exception e) {
            assertThat(e.getMessage())
                    .isEqualTo("TypeError: String.prototype.toString requires that 'this' be a String");
        }
        assertErrorWithJavet("String.prototype.toString.call(123)");
    }

    @Test
    public void testToUpperCase() {
        var toUpperCase = nativeMethod(StringPrototype::toUpperCase);
        assertStringValue(toUpperCase.call(string), "HELLO WORLD");

        // Already upper
        JSString upper = new JSString("HELLO WORLD");
        assertStringValue(toUpperCase.call(upper), "HELLO WORLD");

        // Mixed
        JSString mixed = new JSString("HeLLo WoRLd");
        assertStringValue(toUpperCase.call(mixed), "HELLO WORLD");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(toUpperCase.call(empty), "");
    }

    @Test
    public void testToWellFormed() {
        assertStringWithJavet("'hello'.toWellFormed()", "''.toWellFormed()", "'test string'.toWellFormed()",
                // Test with valid surrogate pairs
                "'\\uD83D\\uDE00'.toWellFormed()", // 😀 emoji
                "'hello\\uD83D\\uDE00world'.toWellFormed()");

        // Test unpaired surrogates get replaced with U+FFFD
        var toWellFormed = nativeMethod(StringPrototype::toWellFormed);
        assertStringValue(toWellFormed.call("hello\uD800world"), "hello\uFFFDworld");

        assertStringValue(toWellFormed.call("\uDFFFtest"), "\uFFFDtest");

        // Already well-formed should return same string
        JSString wellFormed = new JSString("hello");
        assertThat(toWellFormed.call(wellFormed)).isSameAs(wellFormed);
    }

    @Test
    public void testTrim() {
        JSString spaced = new JSString("  hello world  ");
        var trim = nativeMethod(StringPrototype::trim);
        assertStringValue(trim.call(spaced), "hello world");

        // No spaces
        assertStringValue(trim.call(string), "hello world");

        // Only spaces
        JSString spaces = new JSString("   ");
        assertStringValue(trim.call(spaces), "");

        // Empty string
        JSString empty = new JSString("");
        assertStringValue(trim.call(empty), "");
    }

    @Test
    public void testTrimAliases() {
        // Test that trimLeft and trimRight work together
        assertStringWithJavet("'  hello  '.trimLeft().trimRight()", "'  hello  '.trimRight().trimLeft()",
                "'\\t\\nhello\\t\\n'.trimLeft().trimRight()");

        // Test combined trimming equals trim()
        assertBooleanWithJavet("'  test  '.trimLeft().trimRight() === '  test  '.trim()",
                "'\\t\\ntest\\t\\n'.trimLeft().trimRight() === '\\t\\ntest\\t\\n'.trim()");
    }

    @Test
    public void testTrimLeft() {
        // Test trimLeft as alias for trimStart
        assertStringWithJavet("'  hello'.trimLeft()", "'\\t\\nhello'.trimLeft()", "'hello  '.trimLeft()",
                "'  hello  '.trimLeft()", "'hello'.trimLeft()", "'   '.trimLeft()", "''.trimLeft()");

        // Verify it's identical to trimStart
        assertBooleanWithJavet("'  test  '.trimLeft() === '  test  '.trimStart()");
    }

    @Test
    public void testTrimRight() {
        // Test trimRight as alias for trimEnd
        assertStringWithJavet("'hello  '.trimRight()", "'hello\\t\\n'.trimRight()", "'  hello'.trimRight()",
                "'  hello  '.trimRight()", "'hello'.trimRight()", "'   '.trimRight()", "''.trimRight()");

        // Verify it's identical to trimEnd
        assertBooleanWithJavet("'  test  '.trimRight() === '  test  '.trimEnd()");
    }
}
