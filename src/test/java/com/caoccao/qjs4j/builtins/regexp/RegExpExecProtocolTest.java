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

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * RegExpExec through {@code test}, {@code search}, {@code match}, {@code split} and {@code replace}. These never return
 * the array that exec makes, and a script must not be able to tell whether it was made.
 */
public class RegExpExecProtocolTest extends BaseJavetTest {
    @Test
    public void testAnExecFunctionOfTheScriptIsCalledForEveryMatch() {
        assertStringWithJavet(
                """
                        const log = [];
                        const original = RegExp.prototype.exec;
                        const run = (re) => {
                            log.push(re.test('a1b2'), 'a1b2'.search(re), 'a1b2'.match(re), 'a1b2'.split(re), 'a1b2'.replace(re, '<$&$1>'));
                        };
                        const own = /(\\d)/g;
                        own.exec = function (s) {
                            log.push('own');
                            return original.call(this, s);
                        };
                        run(own);
                        class Derived extends RegExp {
                            exec(s) {
                                log.push('derived');
                                return super.exec(s);
                            }
                        }
                        run(new Derived('(\\\\d)', 'g'));
                        class Plain extends RegExp {}
                        run(new Plain('(\\\\d)', 'g'));
                        run(/(\\d)/g);
                        RegExp.prototype.exec = function (s) {
                            log.push('patched');
                            return original.call(this, s);
                        };
                        run(/(\\d)/g);
                        run(new Plain('(\\\\d)', 'g'));
                        RegExp.prototype.exec = undefined;
                        run(/(\\d)/g);
                        RegExp.prototype.exec = original;
                        run(/(\\d)/g);
                        JSON.stringify(log)""");
    }

    @Test
    public void testEveryOperationRecordsTheMatch() {
        assertStringWithJavet("""
                const seen = () => [RegExp.input, RegExp.lastMatch, RegExp.lastParen, RegExp.leftContext,
                    RegExp.rightContext, RegExp.$1, RegExp.$2, RegExp.$9];
                JSON.stringify([
                    /(b)(x)?/.test('abc'), seen(), 'xyz'.search(/(y)/), seen(), 'k1k2'.match(/k(\\d)/g), seen(),
                    'p,q'.split(/(,)/), seen(), 'mno'.replace(/n(o)/, (...a) => a.join() + seen().join()), seen(),
                    /(q)/.test('abc'), seen(), '12'.replace(/(\\d)/g, () => RegExp.$1 + RegExp.leftContext), seen()
                ])""");
    }

    @Test
    public void testLastIndexIsReadAndWrittenInOrder() {
        assertStringWithJavet("""
                const log = [];
                const attempt = (name, f) => {
                    try {
                        log.push(name, f());
                    } catch (e) {
                        log.push(name, e.name);
                    }
                };
                for (const flags of ['', 'g', 'y']) {
                    const re = new RegExp('a', flags);
                    re.lastIndex = {valueOf() { log.push('valueOf'); return 1; }};
                    attempt('test', () => re.test('aaa'));
                    log.push(typeof re.lastIndex, Number(re.lastIndex));
                    re.lastIndex = 5;
                    attempt('beyond', () => [re.test('aaa'), re.lastIndex]);
                    re.lastIndex = {valueOf() { throw new RangeError(); }};
                    attempt('throws', () => re.test('aaa'));
                    re.lastIndex = {valueOf() { re.compile('b', flags); return 0; }};
                    attempt('recompiled', () => re.test('aaa'));
                    const frozen = Object.freeze(new RegExp('a', flags));
                    attempt('match', () => frozen.test('aaa'));
                    attempt('no match', () => frozen.test('b'));
                    attempt('search', () => 'ba'.search(frozen));
                    attempt('replace', () => 'ba'.replace(frozen, 'c'));
                    attempt('split', () => 'ba'.split(frozen));
                }
                JSON.stringify(log)""");
    }

    @Test
    public void testNamedGroupsReachTheReplacement() {
        assertStringWithJavet(
                """
                        const re = /(?<k>\\w)=(?<v>\\d)?/g;
                        JSON.stringify([
                            'a=1,b='.replace(re, '$<v>$<k>'), 'a=1,b='.replace(re, (...a) => JSON.stringify(a.at(-1)) + a.length),
                            'x'.replace(/(?:(?<n>x)|(?<n>y))/, (...a) => Object.keys(a.at(-1)) + a.at(-1).n),
                            'x'.replace(/(?:(?<n>y)|(?<n>x))/, '[$<n>]'), 'a=1'.split(re), 'a=1'.search(re)
                        ])""");
    }

    @Test
    public void testOnlyTheExecPropertyIsReadBeforeAMatch() {
        assertStringWithJavet("""
                const log = [];
                const watched = (re) => new Proxy(re, {
                    get(target, key) {
                        log.push(String(key));
                        const value = Reflect.get(target, key, target);
                        return typeof value === 'function' ? value.bind(target) : value;
                    },
                    set(target, key, value) {
                        log.push('set ' + String(key));
                        return Reflect.set(target, key, value);
                    }
                });
                log.push(RegExp.prototype.test.call(watched(/a/g), 'ba'));
                let reads = 0;
                const counted = /a/g;
                Object.defineProperty(counted, 'exec', {get() { reads++; return RegExp.prototype.exec; }});
                log.push('aba'.replace(counted, 'x'), reads, 'aba'.match(counted), reads, counted.test('a'), reads);
                JSON.stringify(log)""");
    }

    @Test
    @Timeout(60)
    public void testTheHostCanStopALoopOverManyShortMatches() {
        for (String code : new String[]{"'a'.repeat(1e8).split(/b|c/)", "'a'.repeat(1e8).match(/a|b/g)",
                "'a'.repeat(1e8).replace(/a|b/g, '')"}) {
            try (JSRuntime runtime = new JSRuntime(); JSContext stopped = runtime.createContext()) {
                stopped.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() + 300);
                assertThatThrownBy(() -> stopped.eval(code)).as(code).isInstanceOf(JSTerminationException.class);
            }
        }
    }
}
