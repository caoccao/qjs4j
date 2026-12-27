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
package com.caoccao.qjs4j.core.json;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/** The errors of JSON.parse and JSON.rawJSON, which V8 reports with the position or the surrounding input. */
public class JSONParserTest extends BaseJavetTest {
    @Test
    public void testArraysAndObjects() {
        assertStringWithJavet(
                """
                        const inputs = ['[', '[1', '[1,', '[1,]', '[,1]', '[1 2]', '[1}', '{', '{,}', '{a: 1}', '{"a"', '{"a" 1}', '{"a":', '{"a": 1', '{"a": 1 "b": 2}', '{"a": 1,', '{"a": 1,}', '{"a": 1, b: 2}', '{"a": 1]'];
                        inputs.map(input => {
                            try { return JSON.stringify(JSON.parse(input)); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testCharacterAfterValue() {
        assertStringWithJavet("""
                const inputs = ['1 2', 'null,', '{} x', '"a""b"', '[1]\\n\\n  ]', 'true1'];
                inputs.map(input => {
                    try { return JSON.stringify(JSON.parse(input)); } catch (e) { return `${e.name}: ${e.message}`; }
                }).join('\\n')""");
    }

    @Test
    public void testEveryPrefix() {
        assertStringWithJavet("""
                const text = '{"a": [1.5e+3, -0, "x\\\\u0041\\\\n"],\\r\\n"b": {"c": null, "d": [true, false]}}';
                const messages = [];
                for (let length = 0; length < text.length; length++) {
                    try { messages.push(JSON.parse(text.slice(0, length))); } catch (e) { messages.push(e.message); }
                }
                messages.join('\\n')""");
    }

    @Test
    public void testEveryReplacedCharacter() {
        assertStringWithJavet(
                """
                        const text = '[{"a": -12.5E-1, "b": "\\\\u00e9\\\\/"}, null, true, []]';
                        const messages = [];
                        for (let index = 0; index < text.length; index++) {
                            for (const character of ['x', '"', '1', '-', ',', '}', ']', ':', ' ', '\\\\', '\\n', '\\u00ff', '\\u0100']) {
                                try {
                                    messages.push(JSON.stringify(JSON.parse(text.slice(0, index) + character + text.slice(index + 1))));
                                } catch (e) {
                                    messages.push(`${e.name}: ${e.message}`);
                                }
                            }
                        }
                        messages.join('|')""");
    }

    @Test
    public void testInputsThatAreNoText() {
        assertStringWithJavet(
                """
                        const inputs = [undefined, {}, NaN, Infinity, -Infinity, [], () => 1, new Date(NaN), { toString() { return '{'; } }];
                        inputs.map(input => {
                            try { return JSON.parse(input); } catch (e) { return e.message; }
                        }).join('\\n')""",
                """
                        try { JSON.parse(); } catch (e) { e.message }""", """
                        try { JSON.parse(Symbol('text')); } catch (e) { `${e.name}: ${e.message}` }""");
    }

    @Test
    public void testLinesAndColumns() {
        assertStringWithJavet(
                """
                        const inputs = ['[1,\\n2,\\n 3 4]', '[1,\\r\\n2,\\r\\n 3 4]', '[1,\\r2,\\r 3 4]', '{\\n\\r\\n\\r\\r\\n"a" 1}', '\\n\\n01', '"a\\r\\n"', '[1\\r', '[1\\r\\n', '\\u2028'];
                        inputs.map(input => {
                            try { return JSON.stringify(JSON.parse(input)); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testLiterals() {
        assertStringWithJavet(
                """
                        const inputs = ['tru', 'trux', 'true ', 'nul"', 'nul1', 'nul-', 'falsE', 'f', 'n ull', 'True', '\\u0660'];
                        inputs.map(input => {
                            try { return JSON.stringify(JSON.parse(input)); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testLongInputs() {
        assertStringWithJavet("""
                const messages = [];
                for (const length of [20, 21, 22, 40]) {
                    for (let position = 0; position < length; position++) {
                        const text = '['.repeat(position) + 'x' + '0'.repeat(length - position - 1);
                        try { JSON.parse(text); } catch (e) { messages.push(e.message); }
                    }
                }
                messages.join('\\n')""");
    }

    @Test
    public void testNumbers() {
        assertStringWithJavet(
                """
                        const inputs = ['-', '-a', '- 1', '-Infinity', '01', '-01', '00', '1.', '1.a', '1.e5', '1.5.5', '1e', '1e+', '1E-x', '1e5.5', '1e1e1', '+1', '.5', '0x10', '1_000', '1n', '1\\uff13', '1e400'];
                        inputs.map(input => {
                            try { return JSON.stringify(JSON.parse(input)); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testRawJSON() {
        assertStringWithJavet(
                """
                        const inputs = ['', ' ', ' 1', '1 ', '1 2', '\\n', '[]', '[1', '{}', '{', 'undefined', 'tru', 'truex', '01', '-', '"a', '"\\\\x"', 'x', '1,', 'null', '"a"', undefined, {}, []];
                        inputs.map(input => {
                            try { return JSON.rawJSON(input).rawJSON; } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""",
                """
                        try { JSON.rawJSON(); } catch (e) { e.message }""");
    }

    @Test
    public void testReviver() {
        assertStringWithJavet("""
                const inputs = ['[1,]', '{"a": 1,}', '[1, 2', '{"a": tru}', '"a', '[01]'];
                let calls = 0;
                const messages = inputs.map(input => {
                    try { return JSON.parse(input, () => calls++); } catch (e) { return e.message; }
                });
                [calls, ...messages].join('\\n')""");
    }

    @Test
    public void testReviverVisitsFunctions() {
        assertStringWithJavet("""
                const log = [];
                JSON.parse('{"a": 1, "b": 2}', function(key, value) {
                    log.push(`${key}:${typeof value}`);
                    if (key === 'a') {
                        this.b = Object.assign(() => 1, { inner: [3] });
                    }
                    return value;
                });
                log.join()""");
    }

    @Test
    public void testStrings() {
        assertStringWithJavet(
                """
                        const inputs = ['"', '"a', '"a\\\\', '"\\\\x41"', '"\\\\\\u00e9"', '"\\\\\\u6f22"', '"\\\\u', '"\\\\u12"', '"\\\\u123g"', '"\\\\u00', '"a\\tb"', '"a\\nb"', '"\\u0000"', '{"a\\nb": 1}', '{"a', '{"\\\\u00g0": 1}', '\\'a\\'', '"\\u2028"', '"\\\\ud83d"'];
                        inputs.map(input => {
                            try { return JSON.stringify(JSON.parse(input)); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }
}
