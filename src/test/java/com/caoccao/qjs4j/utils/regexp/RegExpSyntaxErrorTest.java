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

package com.caoccao.qjs4j.utils.regexp;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Compares which patterns are syntax errors, and with which text, with V8. In the patterns, # is a backslash. */
public class RegExpSyntaxErrorTest extends BaseJavetTest {
    @Test
    public void testBackslashBeforeCInRanges() {
        // The backslash of an incomplete control escape is a character of its own, also at the end of a range.
        assertStringWithJavet(
                """
                        ['[+-#c]', '[+-#c-e]', '[A-#c!]', '[#c-d]', '[#c]', '[!-#cA]', '[a-#c]', '[A-#c1]', '[#c1-9]', '[^+-#c]'].map((pattern) => {
                          try {
                            const expression = new RegExp(pattern.replaceAll('#', String.fromCharCode(92)));
                            return Array.from({ length: 128 }, (_, code) => String.fromCharCode(code)).filter((text) => expression.test(text)).join('');
                          } catch (error) { return String(error); }
                        }).join('\\n');""");
    }

    @Test
    public void testCharactersInClasses() {
        assertStringWithJavet(
                """
                        const backslash = String.fromCharCode(92), characters = Array.from({ length: 95 }, (_, i) => String.fromCharCode(32 + i)), lines = [];
                        const patterns = [
                          (c) => `[${backslash}${c}]`, (c) => `[${c}]`, (c) => `[${c}${c}x]`, (c) => `[x${c}${c}]`, (c) => `[a${backslash}${c}-z]`, (c) => `${backslash}${c}`, (c) => `[${backslash}q{${backslash}${c}}]`, (c) => `[${backslash}q{${c}}]`, (c) => `[${backslash}q{${c}${c}}]`, (c) => `[^${backslash}q{${c}x}]`];
                        for (const pattern of patterns) {
                          for (const flags of ['', 'u', 'v']) {
                            for (const character of characters) {
                              try { lines.push(String(new RegExp(pattern(character), flags))); } catch (error) { lines.push(String(error)); }
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testClassStrings() {
        assertStringWithJavet(
                """
                        const search = (pattern, text, flags = 'v') => {
                          const match = new RegExp(pattern.replaceAll('#', String.fromCharCode(92)), flags).exec(text);
                          return match ? `[${match}]@${match.index}` : 'null';
                        };
                        [
                          search('^[#q{#n}]$', String.fromCharCode(10)), search('^[#q{#n}]$', 'n'), search('^[#q{#x41b}]$', 'Ab'), search('^[#q{#u0042#u{43}}]$', 'BC'), search('^[#q{#cA}]$', String.fromCharCode(1)), search('^[#q{#b}]$', String.fromCharCode(8)), search('^[#q{#&#-}]$', '&-'), search('^[#&#!#%]$', '!'),
                          search('x[#q{abc|ab|}]', 'xab'), search('x[#q{abc|ab|}]$', 'x'), search('(?:[#q{|a}])*b', 'aaab'), search('[#q{}]', 'a'), search('[#q{ab|}&&#q{|cd}]c', 'abc'), search('[#q{ab|}--#q{}]c', 'abc'), search('[#q{AB|}]c', 'abC', 'iv'), search('[[#q{a|}]b]$', 'xb'),
                          search('(?<=[#q{ab|c}])d', 'abd'), search('(?<=[#q{ab|c}])d', 'acd'), search('(?<=^[#q{abc|ab}]c?)d', 'abcd'), search('(?<=x[#q{ab|}])d', 'xd'), search('(?<=x[#q{ab|}])d', 'xabd'), search('(?<!x[#q{ab|c}])d', 'xabd'), search('(?<=[#q{ab}]*)d', 'ababd')].join('\\n');""");
    }

    @Test
    public void testErrors() {
        assertStringWithJavet(
                """
                        const patterns = [
                          '[a-z-9]', '[#d-]', '[#d-a]', '[a-#d]', '[[a]-b]', '[[a]--b]', '[a-', '[a-]', '[#d-', '[#p{L}-a]', '[#p{Foo}]', '[#p{Script=Foo}]', '[#p{gc=Foo}]', '[#p{L', '[#p', '#p{Foo}', '#p{Script=Foo}', '#p{', '#p', '#P{RGI_Emoji}', '[^#p{RGI_Emoji}]', '[#P{RGI_Emoji}]', '#p{Foo=Bar}',
                          '(?=a)*', '(?!a){2}', '(?<=a)?', '(?<!a)+', '((?=a))*', '^*', '$+', '#b?', '#B{2}', '#', '[#', '#k', '#k<', '#k<a', '#k<a>', '(?<a>)#k<b>', '(?<a>)#k', '#00', '[#00]', '#1', '(a)#2', '#8', '#c', '#c1', '[#c1]', '#x', '#x1', '#u', '#u{}', '#u{110000}', '#a', '[#a]', '#-',
                          '[b-a]', 'a{2,1}', '(', '(?', '(?a', '(?i', '(?ii:a)', '(?i-i:a)', '(?--:a)', '(?-:a)', '(?<', '(?<a', '(?<1>a)', '(?<a>)(?<a>)', '(?(?<n', '*(?<', ')', '{', 'a{', 'a{1', '}', ']', 'a**', '[#q{ab]', '[#q{', '[#q', '[#qa]', '[#q{a|', '[#q{a#', '[^#q{ab}]', '[^#q{a|b}]', '[^#q{|a}]', '[#q{a}-z]', '[#q{a&&b}]'];
                        patterns.flatMap((pattern) => ['', 'u', 'v'].map((flags) => {
                          try { return String(new RegExp(pattern.replaceAll('#', String.fromCharCode(92)), flags)); } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testNamesAndReferences() {
        assertStringWithJavet(
                """
                        const names = ['a', 'a' + String.fromCharCode(1), 'a' + String.fromCharCode(0xad), 'a' + String.fromCharCode(0x200c), '$', '_1', '1a', 'a-b', ''];
                        const references = [['(a)#4294967297', 'aa'], ['(a)#10', 'a' + String.fromCharCode(8)], ['(a)#99999999999999999999', 'a99999999999999999999'], ['(a)#1', 'aa']];
                        [
                          ...names.map((name) => { try { return new RegExp(`(?<${name}>x)`).source.length; } catch (error) { return String(error); } }),
                          ...references.map(([pattern, text]) => new RegExp(pattern.replaceAll('#', String.fromCharCode(92))).test(text))].join('\\n');""");
    }

    @Test
    public void testOrderOfErrors() {
        assertStringWithJavet(
                """
                        const patterns = ['(?=a){2,1}', '(?!a){', '(?<=a){1', '(?<!a){,2}', '(?<=a){2,1}', '(?=a){1}', '#k<a>{2,1}', '#k<a>{1', '#k<a>}', '#k<a>(', '(?<b>)#k<a>', '(?<#u>a)', '(?<a#u>a)', '(?<a#u{110000}>a)', '(?<#x>a)', '#k<#u>', '[+-[]', '[+-[a]]', '[a-[b--]]'];
                        patterns.flatMap((pattern) => ['', 'u', 'v'].map((flags) => {
                          try { return String(new RegExp(pattern.replaceAll('#', String.fromCharCode(92)), flags)); } catch (error) { return String(error); }
                        })).join('\\n');""");
    }
}
