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
package com.caoccao.qjs4j.builtins.regexp;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The methods of a string with regular expressions that no script has changed, and with others. */
public class RegExpMatchingTest extends BaseJavetTest {
    @Test
    public void testChangedProtocol() {
        assertStringWithJavet(
                """
                        const log = [], flags = Object.getOwnPropertyDescriptor(RegExp.prototype, 'flags');
                        Object.defineProperty(RegExp.prototype, 'flags', { get() { log.push('flags'); return ''; }, configurable: true });
                        log.push('a1b2'.match(/\\d/g), 'a1b2'.replace(/\\d/g, '-'), 'a1b2'.split(/\\d/g));
                        Object.defineProperty(RegExp.prototype, 'flags', flags);
                        log.push('a1b2'.match(/\\d/g), 'a1b2'.replace(/\\d/g, '-'), 'a1b2'.split(/\\d/g));
                        JSON.stringify(log)""",
                """
                        const log = [], exec = RegExp.prototype.exec;
                        RegExp.prototype.exec = function (text) { log.push(this.flags + this.lastIndex); return exec.call(this, text); };
                        log.push('a1b2'.split(/\\d/), 'a1b2'.replace(/\\d/g, '-'), 'a1b2'.search(/\\d/), [...'a1'.matchAll(/\\d/g)]);
                        RegExp.prototype.exec = exec;
                        JSON.stringify(log)""",
                """
                        class Loud extends RegExp {
                          static log = [];
                          constructor(pattern, flags) { super(pattern, flags); Loud.log.push(String(pattern) + flags); }
                        }
                        const parts = 'a1b2'.split(new Loud('\\\\d'));
                        Loud.log.join() + parts.join('-')""", """
                        const log = [];
                        Object.defineProperty(RegExp, Symbol.species, { get() { log.push('species'); return this; } });
                        log.push('a1b2'.split(/\\d/), 'a1b2'.match(/\\d/g), [...'a1'.matchAll(/\\d/g)]);
                        JSON.stringify(log)""",
                """
                        const log = [], regexp = /\\d/g;
                        regexp.exec = () => null;
                        log.push('a1b2'.match(regexp), 'a1b2'.replace(regexp, '-'), 'a1b2'.search(regexp), 'a1b2'.split(regexp));
                        JSON.stringify(log)""",
                """
                        const log = [];
                        RegExp.prototype[Symbol.split] = function (text, limit) { return [text, limit, this.source]; };
                        RegExp.prototype[Symbol.replace] = undefined;
                        log.push('a1b2'.split(/\\d/, 5), 'a/1/b'.replace(/1/, '-'));
                        JSON.stringify(log)""",
                """
                        RegExp.prototype[Symbol.match] = undefined;
                        const log = [];
                        for (const call of [() => 'a'.matchAll(/a/), () => 'a'.match(/a/), () => 'a'.matchAll(/a/g).next().value[0], () => 'a'.split(/a/)]) {
                          try { log.push(String(call())); } catch (e) { log.push(e.name); }
                        }
                        log.join()""");
    }

    @Test
    public void testFunctions() {
        assertStringWithJavet("'a1b22'.replace(/\\d+/g, (match, index, text) => `<${match}@${index}${text}>`)",
                "'a1b2'.replace(/(\\w)(\\d)(x)?/g, (...all) => JSON.stringify(all))",
                "'a1b2'.replace(/(?<letter>\\w)(?<digit>\\d)/, (...all) => JSON.stringify(all))",
                "'a1b2'.replace(/\\d/g, () => '$&')", "'a1b2'.replace(/\\d/g, () => undefined)",
                """
                        const log = [], regexp = /\\d/g;
                        regexp.lastIndex = 3;
                        const result = 'a1b2'.replace(regexp, (match) => { log.push(regexp.lastIndex, RegExp.lastMatch); regexp.lastIndex = 7; return ''; });
                        [result, regexp.lastIndex, log].join()""",
                """
                        const log = [];
                        let result = 'none';
                        try { 'a1b2'.replace(/\\d/g, (match) => { log.push(match); throw new RangeError('stop'); }); } catch (e) { result = e.message; }
                        [result, log, RegExp.lastMatch].join()""",
                """
                        const regexp = /a/g;
                        [`${'aba'.replace(regexp, () => { regexp.compile('b', 'g'); return 'c'; })}`, regexp.source].join()""");
    }

    /** The index where a search starts, also as an object, and where the last one has ended. */
    @Test
    public void testLastIndex() {
        assertStringWithJavet(
                """
                        const log = [];
                        for (const flags of ['', 'g', 'y', 'gy']) {
                          for (const index of [0, 1, 5, -1, 1.5, NaN, '1', { valueOf: () => 1 }]) {
                            const regexp = new RegExp('a', flags);
                            const run = (name, call) => { regexp.lastIndex = index; log.push(name, String(call()), String(regexp.lastIndex)); };
                            run('match', () => 'bab a'.match(regexp));
                            run('replace', () => 'bab a'.replace(regexp, '-'));
                            run('function', () => 'bab a'.replace(regexp, () => '+'));
                            run('search', () => 'bab a'.search(regexp));
                            run('split', () => 'bab a'.split(regexp));
                            run('test', () => regexp.test('bab a'));
                            if (regexp.global) run('matchAll', () => [...'bab a'.matchAll(regexp)].map((match) => match.index));
                          }
                        }
                        log.join()""",
                """
                        const log = [];
                        for (const flags of ['', 'g', 'y']) {
                          const regexp = Object.freeze(new RegExp('a', flags));
                          for (const call of [() => 'a'.match(regexp), () => 'a'.replace(regexp, 'b'), () => 'a'.search(regexp), () => 'a'.split(regexp)]) {
                            try { log.push(String(call())); } catch (e) { log.push(e.name); }
                          }
                        }
                        log.join()""");
    }

    @Test
    public void testLimits() {
        assertStringWithJavet(
                """
                        const log = [];
                        for (const limit of [0, 1, 2, 3, 4, 100, -1, 2 ** 32, 2 ** 32 + 1, 1.9, NaN, undefined, null, '2']) {
                          log.push('a1b2c'.split(/(\\d)/, limit), 'a1b2c'.split(/\\d/, limit), 'a,b,c'.split(',', limit), 'abc'.split('', limit));
                        }
                        JSON.stringify(log)""",
                """
                        const regexp = /1/, log = ['a1b2'.split(regexp, { valueOf() { regexp.compile('b'); return 5; } })];
                        log.push('a1b2'.split(regexp));
                        JSON.stringify(log)""");
    }

    /** The search for one match goes through the whole text, and compares most of the rest at each index. */
    @Test
    public void testLongSearches() {
        assertIntegerWithJavet("'a'.repeat(6000).split(/\\w+z;/).length",
                "('x;' + 'a'.repeat(6000)).split(/x|\\w+z;/, 5).length",
                "'lorem ipsum dolor sit amet '.repeat(222).split(/.*,;/).length");
    }

    /** The search for a text without operators does not keep a host from stopping the script. */
    @Test
    @Timeout(60)
    public void testLongTexts() {
        context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() + 100);
        assertThatThrownBy(() -> context.eval("'a'.repeat(1000000).search(new RegExp('a'.repeat(300000) + 'b'))"))
                .isInstanceOf(JSTerminationException.class);
    }

    /** A pattern that takes too long ends the call, and the matches before it stay recorded. */
    @Test
    public void testResourceLimit() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setRegExpBacktrackLimit(1000));
                JSContext context = runtime.createContext()) {
            for (String call : new String[]{"text.match(regexp)", "text.replace(regexp, '')",
                    "text.replace(regexp, () => '')", "text.split(regexp)"}) {
                assertThat(context.eval("""
                        var text = 'x' + 'a'.repeat(40) + 'b', regexp = /x|(a+)+$/g, result = 'none';
                        try { %s; } catch (e) { result = e.name; }
                        [result, RegExp.lastMatch, regexp.lastIndex].join()""".formatted(call))).as(call)
                        .hasToString(call.contains("split") ? "RangeError,x,0" : "RangeError,x,1");
            }
        }
    }

    @Test
    public void testSearch() {
        assertStringWithJavet(
                """
                        const log = [], texts = ['', 'a', 'b a', 'aab', '\\u{1F600}a\\u{1F600}', '\\ud83da', 'A\\na'];
                        for (const text of texts) {
                          for (const regexp of [/a/, /a/i, /(a)|(b)/, /^a/m, /(?:)/, /(?:)/u, /$/, /\\b/, /[^]/u, /(?=a)/, /(?<=a)/, /a*?/, /\\s*/, /x*/v]) {
                            const all = new RegExp(regexp.source, regexp.flags + 'g');
                            log.push(text.split(regexp), text.match(regexp), text.match(all), text.search(regexp),
                                text.replace(regexp, '-'), text.replace(all, '-'), text.replaceAll(all, '[$&]'),
                                [...text.matchAll(all)].map((match) => match.index), RegExp.lastMatch, RegExp.leftContext.length);
                          }
                        }
                        JSON.stringify(log)""",
                """
                        const long = 'ab, '.repeat(3000);
                        [long.split(/, /).length, long.split(', ').length, long.match(/b/g).length, long.replace(/, /g, '').length,
                            long.replace(/, /g, '$&$&').length, long.replaceAll('b', '$`').length, long.search(/x/),
                            long.replace(/a/g, () => 'cc').length].join()""",
                """
                        const text = new String('a b'), number = 1212;
                        [text.split(/ /), text.replace(/ /, '-'), String.prototype.split.call(number, /1/),
                            String.prototype.replace.call(number, /2/g, '0'), String.prototype.search.call(number, /2/)].join('|')""");
    }

    @Test
    public void testTemplates() {
        assertStringWithJavet(
                """
                        const log = [];
                        const templates = ['', '$', '$$', '$$$', '$&', '$`', "$'", '$0', '$1', '$2', '$3', '$01', '$02', '$10', '$11', '$12',
                            '$1$2', 'a$1b$2c', '$<x>', '$<y', '$<z>', '$<', '$a', 'x$', '$$1', '$1$', '$&$&', '-', '$00', '$100'];
                        for (const template of templates) {
                          for (const regexp of [/b/, /(b)/, /(b)(c)?/, /(?<x>b)/, /(?<x>b)|(?<y>d)/, /(?:(?<x>a)|(?<x>b))/g,
                              /(.)(.)(.)(.)(.)(.)(.)(.)(.)(.)(.)/]) {
                            log.push('abcdefghijkl'.replace(regexp, template));
                          }
                          log.push('abcbd'.replace('b', template), 'abcbd'.replaceAll('b', template), 'abc'.replaceAll('', template));
                        }
                        JSON.stringify(log)""");
    }
}
