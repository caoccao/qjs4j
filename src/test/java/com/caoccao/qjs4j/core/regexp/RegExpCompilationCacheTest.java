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

package com.caoccao.qjs4j.core.regexp;

import static org.assertj.core.api.Assertions.assertThat;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSRegExp;
import org.junit.jupiter.api.Test;

/** Regular expressions with the same source and flags share their compiled pattern and nothing else. */
public class RegExpCompilationCacheTest extends BaseJavetTest {
    private JSRegExp regExp(String code) {
        return (JSRegExp) context.eval(code);
    }

    @Test
    public void testALargePatternIsNotKept() {
        assertThat(regExp("/a{5}/").getEngine()).isSameAs(regExp("/a{5}/").getEngine());
        assertThat(regExp("/a{5461}/").getEngine()).isNotSameAs(regExp("/a{5461}/").getEngine());
        String source = "new RegExp('[' + 'a'.repeat(20000) + ']')";
        assertThat(regExp(source).getEngine()).isNotSameAs(regExp(source).getEngine());
        assertThat(regExp("/[^\\p{L}\\p{N}]/u").getEngine()).isSameAs(regExp("/[^\\p{L}\\p{N}]/u").getEngine());
    }

    @Test
    public void testAnotherBacktrackLimitNeedsAnotherEngine() {
        JSRegExp before = regExp("/a+b/");
        context.getRuntime().getOptions().setRegExpBacktrackLimit(17);
        assertThat(regExp("/a+b/").getEngine()).isNotSameAs(before.getEngine());
    }

    @Test
    public void testObjectsShareNoState() {
        assertStringWithJavet("""
                const make = () => /a(b)?/g;
                const first = make(), second = make();
                const log = [first === second, first.test('abab'), first.lastIndex, second.lastIndex];
                second.compile('c', 'y');
                log.push(String(first), String(second), String(make()), make().exec('ab'), make().lastIndex);
                first.extra = 1;
                log.push('extra' in make());
                for (const flags of ['yg', 'gy']) log.push(new RegExp('a', flags).flags);
                for (let i = 0; i < 2; i++) {
                    for (const [source, flags] of [['(', ''], ['a', 'gg'], ['a', 'q']]) {
                        try {
                            new RegExp(source, flags);
                        } catch (e) {
                            log.push(e.name + ': ' + e.message);
                        }
                    }
                }
                for (let i = 0; i < 300; i++) log.push(new RegExp('^' + i + '$').test(String(i)));
                JSON.stringify(log)""");
    }

    @Test
    public void testObjectsShareTheCompiledPattern() {
        JSRegExp literal = regExp("/(?<a>x)/gi");
        assertThat(regExp("new RegExp('(?<a>x)', 'gi')").getEngine()).isSameAs(literal.getEngine());
        assertThat(regExp("RegExp(/(?<a>x)/gi)").getEngine()).isSameAs(literal.getEngine());
        assertThat(regExp("/(?<a>x)/g").getEngine()).isNotSameAs(literal.getEngine());
        assertThat(regExp("/(?<a>X)/gi").getEngine()).isNotSameAs(literal.getEngine());
        context.getRegExpCompilationCache().release();
        assertThat(regExp("/(?<a>x)/gi").getEngine()).isNotSameAs(literal.getEngine());
    }
}
