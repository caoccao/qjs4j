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
import org.junit.jupiter.api.Test;

import java.util.List;

/** What comes before {@code in} and {@code of}, or before the first semicolon, in the head of a for loop. */
public class ForHeadTargetTest extends BaseJavetTest {
    @Test
    public void testAwaitUsingNeedsAsyncCode() {
        assertErrorWithJavet("for (await using x of []) ;", "for (await using x = null; ;) break;",
                "for (await using of of []) ;", "function f() { for (await using x of []) ; }",
                "function* f() { for (await using x of []) ; }", "() => { for (await using x of []) ; }",
                "async function f() { function g() { for (await using x of []) ; } }",
                "async () => { () => { for (await using x of []) ; } }",
                "class A { static { for (await using x of []) ; } }",
                "async function f() { class A { x = () => { for (await using x of []) ; } } }", "await using x = null;",
                "function f() { await using x = null; }", "class A { static { await using x = null; } }",
                "async function f() { for (aw\\u0061it using x of []) ; }");
        assertStringWithJavet("""
                const texts = [];
                const resource = name => ({ [Symbol.asyncDispose]() { texts.push('disposed ' + name); } });
                (async () => {
                  for (await using x of [resource('a'), resource('b')]) texts.push('body');
                  for (await using of of [resource('of')]) texts.push(typeof of);
                  for (await using x = resource('c'); ;) break;
                  return texts.join();
                })();""", """
                var await, texts = [];
                for (await of [1, 2]) texts.push(await);
                for (await in { key: 1 }) texts.push(await);
                for (await = 5; await < 7; await++) texts.push(await);
                await = {};
                for (await.using of [3]) texts.push(await.using);
                texts.join();""");
    }

    @Test
    public void testAwaitUsingNeedsTheTopLevelOfAModule() {
        moduleMode = true;
        assertErrorWithJavet("function f() { for (await using x of []) ; }", "() => { for (await using x of []) ; }",
                "class A { static { for (await using x of []) ; } }",
                "async () => { function g() { for (await using x of []) ; } }");
        assertUndefinedWithJavet("for (await using x of [null]) ;", "for (await using x = null; ;) break;",
                "for await (await using x of [null]) ;", "let using; for await (using of [1]) ;");
    }

    @Test
    public void testEscapedUsingIsAName() {
        assertErrorWithJavet("for (us\\u0069ng x of []) ;", "{ us\\u0069ng x = null; }",
                "async function f() { for (await us\\u0069ng x of []) ; }",
                "async function f() { await us\\u0069ng x = null; }");
        assertStringWithJavet("""
                var using, texts = [];
                for (us\\u0069ng of ['a']) texts.push(using);
                for (using o\\u0066 of [null]) texts.push(typeof of);
                texts.join();""");
    }

    @Test
    public void testEverySemicolonIsWritten() {
        assertErrorWithJavet("var a, b; for (a\nb; a) ;", "var a; for (a\n) ;", "for (0; 0\n0) ;", "for (;\n) ;",
                "for (let a\nb; ;) ;", "for (var a\nb; ;) ;", "for (0 }");
        assertStringWithJavet("""
                var i, texts = [];
                for (i = 0
                  ; i < 3
                  ; i++
                ) texts.push(i);
                for (
                  ;
                  ;
                ) break;
                texts.join();""");
    }

    @Test
    public void testForAwaitNeedsOf() {
        assertErrorWithJavet("async function f() { for await (; ;) ; }", "async function f() { for await (a; ;) ; }",
                "async function f() { for await (let a; ;) ; }", "async function f() { for await (var a; ;) ; }",
                "async function f() { for await (a in {}) ; }", "async function f() { for await (let a in {}) ; }",
                "async function f() { for await (a) ; }", "async function f() { for await (let of []) ; }",
                "function f() { for await (a of []) ; }");
    }

    @Test
    public void testInIsNoOperator() {
        assertErrorWithJavet("var a, b, c; for (a, b in c;;) break;", "var a, b; for ([a] in b;;) break;",
                "var a, b, c; for ([a] + b in c;;) break;", "var a, b; for (a in b;;) break;",
                "var a, b; for ({ a } in b;;) break;");
        assertStringWithJavet("""
                (() => {
                  const o = { a: 1 }, log = [];
                  let a, i = 0;
                  for (a = ('a' in o), i = 1; i < 2; i++) log.push(a);
                  for ([a] = ['a' in o]; i < 3; i++) log.push(a);
                  for ({ b: a } = { b: 'a' in o }; i < 4; i++) log.push(a);
                  return log.join();
                })()""");
    }

    @Test
    public void testLetAndAsyncBeforeOf() {
        assertErrorWithJavet("for (let of []) ;", "for (async of []) ;");
        // Strict mode reserves the word itself.
        for (String code : List.of("for (let.x of []) ;", "for (let().x of []) ;",
                "async function f() { for await (let.x of []) ; }")) {
            assertWithJavet(() -> v8Runtime.getExecutor(code).executeString(),
                    () -> resetContext().eval(code).toString());
        }
        assertStringWithJavet("""
                var let = {}, async = {}, texts = [];
                for (let.x in { a: 1 }) texts.push(let.x);
                for (async.x of ['b']) texts.push(async.x);
                for ((async) of ['c']) texts.push(async);
                (async () => {
                  for await (async of ['d']) texts.push(async);
                  return texts.join();
                })();""");
    }

    @Test
    public void testPatternTarget() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  let a, b;
                  for ([a] in { xy: 1 }) log.push(a);
                  for ([a, b] in 0, { pq: 1 }) log.push(a, b);
                  for ({ length: a } in { abc: 1 }, { de: 1 }) log.push(a);
                  for ([a] in 'k' in {} ? {} : { z: 1 }) log.push(a);
                  for ([a = 'k' in { k: 1 }] of [[]]) log.push(a);
                  return log.join();
                })()""");
        assertErrorWithJavet("var a; for ([a] of [], []) ;", "for ([1] in {}) ;", "for (([a]) of []) ;",
                "for ({ m() {} } of []) ;");
    }

    @Test
    public void testUsingBeforeOfIsTheTarget() {
        assertStringWithJavet("""
                var using, of = [3, 4], texts = [];
                for (using of [1, 2]) texts.push(using);
                for (using of of) texts.push(using);
                for (using of (of)) texts.push(using);
                for (using of 'ab') texts.push(using);
                for (using of `c${using}`) texts.push(using);
                for (using of /d'/g.source) texts.push(using);
                for (using of +1 ? [5] : []) texts.push(using);
                for (using
                  of [6]) texts.push(using);
                for (using in { key: 1 }) texts.push(using);
                using = {};
                for (using.x of [7]) texts.push(using.x);
                (async () => {
                  for await (using of [8]) texts.push(using);
                  return texts.join();
                })();""", """
                const texts = [];
                const resource = name => ({ [Symbol.dispose]() { texts.push('disposed ' + name); } });
                for (using of = resource('of'), x = resource('x'); ;) {
                  texts.push(typeof of);
                  break;
                }
                for (using x of [resource('a'), resource('b')]) texts.push('body');
                texts.join();""", """
                (() => {
                  let using = 0;
                  const functions = [];
                  for (using of [1, 2]) functions.push(() => using);
                  return functions.map(f => f()).join();
                })();""");
        assertErrorWithJavet("const using = 0; for (using of [1]) ;", "for (using of; ;) ;", "for (using of, x; ;) ;",
                "for (using of in {}) ;", "for (using of of of []) ;", "for (using of = null of []) ;",
                "for (using of [], []) ;");
    }
}
