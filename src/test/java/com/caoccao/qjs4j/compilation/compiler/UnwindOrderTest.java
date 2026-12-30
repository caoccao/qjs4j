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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code return}, {@code break} or {@code continue} leaves the blocks it crosses innermost first: a try block's catch
 * handler, a scope's {@code using} resources, a {@code finally} block, a loop's iterator or enumerator and a running
 * {@code finally} body are each handled where they nest, and a jump leaves nothing outside its target. Compared with
 * V8.
 */
public class UnwindOrderTest extends BaseJavetTest {
    @Test
    public void testACatchClauseWithoutAParameterLeavesNothingBehind() {
        assertStringWithJavet(
                """
                        const log = [];
                        const run = (f) => { try { log.push(f()); } catch (e) { log.push('threw ' + e); } };
                        run(() => { try { } finally { try { throw 1; } catch { } } return 'done'; });
                        run(() => { try { return 'returned'; } finally { try { throw 1; } catch { log.push('caught'); } } });
                        run(() => { try { throw 2; } catch (e) { return e; } finally { try { throw 1; } catch { } } });
                        run(() => { try { throw 3; } finally { try { throw 1; } catch { } } });
                        run(() => { for (const i of [1, 2, 3]) { try { } finally { try { throw i; } catch { if (i < 3) continue; } } return i; } });
                        run(() => { let n = 0; for (const key in { a: 1, b: 2 }) { try { throw key; } catch { n++; } } return n; });
                        run(() => { try { try { throw 4; } catch { throw 5; } } catch { } finally { try { throw 6; } catch { log.push(6); } } return 7; });
                        log.join()
                        """,
                """
                        const g = (function* () { try { yield 1; } finally { try { throw 2; } catch { yield 3; } yield 4; } })();
                        [g.next(), g.return(5), g.next(), g.next()].map(r => r.value + ':' + r.done).join()
                        """,
                "try { } finally { try { throw 1; } catch { } } 'value'", """
                        (async () => {
                          try { await null; } finally { try { await Promise.reject(1); } catch { } }
                          return 'async';
                        })()""");
    }

    @Test
    public void testAForOfIterationsResourceIsDisposedHoweverItEnds() {
        assertStringWithJavet(
                """
                        const log = [];
                        const r = name => ({ [Symbol.dispose]() { log.push(name); } });
                        const it = (...vals) => { let i = 0; return { [Symbol.iterator]() { return this; },
                          next() { return i < vals.length ? { value: vals[i++], done: false } : { done: true }; },
                          return() { log.push('return'); return {}; } }; };
                        const out = [];
                        const t = (label, fn) => { log.length = 0; try { fn(); } catch (e) { log.push('caught ' + e); } out.push(label + ': ' + log.join()); };
                        t('normal', () => { for (using x of [r('a'), r('b')]) log.push('body'); });
                        t('throw', () => { for (using x of [r('a'), r('b')]) throw 1; });
                        t('continue', () => { for (using x of [r('a'), r('b')]) { log.push('body'); continue; } });
                        t('break', () => { for (using x of [r('a'), r('b')]) { log.push('body'); break; } });
                        t('return', () => { (function () { for (using x of [r('a'), r('b')]) { log.push('body'); return; } })(); });
                        t('labeledContinue', () => { outer: for (let i = 0; i < 2; i++) { for (using x of [r('a' + i)]) { continue outer; } } });
                        t('calledThrow', () => { for (using x of [r('a')]) { (() => { throw 2; })(); } });
                        t('returnWithIterator', () => { (function () { for (using x of it(r('a'), r('b'))) { return; } })(); });
                        t('breakWithIterator', () => { for (using x of it(r('a'), r('b'))) { try { break; } finally { log.push('finally'); } } });
                        t('throwWithIterator', () => { for (using x of it(r('a'), r('b'))) { throw 3; } });
                        t('generatorReturnIterator', () => { const g = (function* () { for (using x of it(r('a'), r('b'))) yield 1; })(); g.next(); g.return(); });
                        t('nestedContinue', () => { for (using x of [r('a'), r('b')]) { for (using y of [r('y')]) { continue; } log.push('after'); } });
                        t('notDisposable', () => { for (using x of it(r('a'), 1, r('b'))) log.push('body'); });
                        t('nullResource', () => { for (using x of it(null, r('n'))) log.push('body'); });
                        out.join(' | ')""");
    }

    @Test
    public void testAGeneratorsReturnDisposesItsResources() {
        // return() at a yield disposes the resources of every scope it leaves, a disposer's error replacing the return
        // completion; the same in an async generator.
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          const resource = name => ({ [Symbol.dispose]() { log.push(name); } });
                          const failing = name => ({ [Symbol.dispose]() { log.push(name); throw new Error(name); } });
                          const out = [];
                          const run = (label, make) => {
                            log.length = 0;
                            const i = make();
                            i.next();
                            let r;
                            try { r = JSON.stringify(i.return(5)); } catch (e) { r = 'threw ' + e.constructor.name + ' ' + e.message; }
                            out.push(label + ': ' + log.join() + ' -> ' + r + ' ' + JSON.stringify(i.next()));
                          };
                          run('withFinally', () => (function* () { using a = resource('a'); try { yield 1; } finally { log.push('finally'); } })());
                          run('plain', () => (function* () { using a = resource('a'); yield 1; })());
                          run('block', () => (function* () { { using a = resource('a'); yield 1; } })());
                          run('nested', () => (function* () { using a = resource('a'); { using b = resource('b'); try { yield 1; } finally { log.push('finally'); } } })());
                          run('throwingDisposer', () => (function* () { using a = failing('a'); yield 1; })());
                          run('twoThrowing', () => (function* () { using a = failing('a'); using b = failing('b'); yield 1; })());
                          run('finallyThenThrowing', () => (function* () { using a = failing('a'); try { yield 1; } finally { log.push('finally'); } })());
                          run('catchSeesDisposerError', () => (function* () { try { using a = failing('a'); yield 1; } catch (e) { log.push('caught ' + e.message); } })());
                          run('forOfUsing', () => (function* () { for (using x of [resource('x')]) yield 1; })());
                          run('notYetDeclared', () => (function* () { yield 1; using a = resource('a'); })());
                          const arun = async (label, make) => {
                            log.length = 0;
                            const i = make();
                            await i.next();
                            let r;
                            try { r = JSON.stringify(await i.return(5)); } catch (e) { r = 'threw ' + e.message; }
                            out.push(label + ': ' + log.join() + ' -> ' + r);
                          };
                          await arun('asyncPlain', () => (async function* () { using a = resource('a'); yield 1; })());
                          await arun('asyncAwaitUsing', () => (async function* () {
                            await using a = { async [Symbol.asyncDispose]() { log.push('aa'); } };
                            try { yield 1; } finally { log.push('finally'); } })());
                          await arun('asyncThrowing', () => (async function* () { using a = failing('a'); yield 1; })());
                          return out.join(' | ');
                        })()""");
    }

    @Test
    public void testAJumpLeavesOnlyTheBlocksInsideItsTarget() {
        assertStringWithJavet(
                """
                        const log = [];
                        const resource = name => ({ [Symbol.dispose]() { log.push(name); } });
                        const it = () => ({ [Symbol.iterator]() { return this; }, next() { return { value: 1 }; },
                          return() { log.push('return'); return {}; } });
                        const cases = {
                          breakInTry() { try { while (true) { break; } log.push('after loop'); } finally { log.push('finally'); } },
                          breakLabel() { lbl: { using a = resource('a'); try { using b = resource('b'); break lbl; } finally { log.push('finally'); } } },
                          continueLoop() { for (let i = 0; i < 1; i++) { using a = resource('a'); try { using b = resource('b'); continue; } finally { log.push('finally'); } } },
                          breakOuterLoop() { outer: for (const x of it()) { for (const y of it()) { try { break outer; } finally { log.push('finally'); } } } },
                          switchBreak() { for (const x of it()) { switch (x) { case 1: { using a = resource('a'); try { break; } finally { log.push('finally'); } } } log.push('after switch'); break; } },
                          labeledContinue() { outer: for (let i = 0; i < 2; i++) { for (const x of it()) { using a = resource('a' + i); try { continue outer; } finally { log.push('f' + i); } } } },
                          breakInFinally() { try { log.push('try'); } finally { while (true) { log.push('loop'); break; } log.push('after'); } },
                          continueInFinally() { for (let i = 0; i < 2; i++) { try { log.push('t' + i); } finally { if (i === 0) continue; log.push('f' + i); } } },
                          breakOutOfFinally() { outer: for (const x of it()) { try { log.push('try'); } finally { using a = resource('a'); break outer; } } },
                        };
                        Object.entries(cases).map(([name, fn]) => { log.length = 0; fn(); return name + ': ' + log.join(); }).join(' | ')""");
    }

    @Test
    public void testAJumpOutOfAForInLoopDropsItsEnumerator() {
        assertStringWithJavet(
                """
                        const o = { a: 1, b: 2, c: 3 };
                        const log = [];
                        const run = (f) => { log.push('|'); try { log.push(f()); } catch (e) { log.push('threw ' + e); } };
                        run(() => { outer: for (const i in o) { for (const j in o) { log.push(i + j); continue outer; } } });
                        run(() => { outer: for (const i in o) { for (const j in o) { log.push(i + j); break outer; } } });
                        run(() => { outer: for (const i of [1, 2, 3]) { for (const j in o) { log.push(i + j); continue outer; } } });
                        run(() => { outer: for (const i in o) { for (const j of [1, 2]) { for (const k in o) { log.push(i + j + k); continue outer; } } } });
                        run(() => { block: { for (const j in o) { log.push(j); break block; } } return 'after'; });
                        run(() => { for (const i in o) { for (const j in o) return i + j; } });
                        run(() => { try { return 1; } finally { for (const j in o) return j; } });
                        run(() => { outer: for (const i in o) { try { log.push(i); } finally { for (const j in o) { log.push(j); continue outer; } } } });
                        run(() => { outer: for (const i of [1, 2]) { try { log.push(i); } finally { try { log.push('x'); } finally { for (const j in o) { log.push(j); break outer; } } } } });
                        run(() => { outer: for (const i in o) { for (const j in o) { try { log.push(i + j); continue outer; } finally { log.push('finally'); } } } });
                        run(() => { outer: for (const i in o) { try { for (const j in o) { log.push(i + j); continue outer; } } finally { log.push('finally'); } } });
                        run(() => { for (const i in o) { try { throw i; } catch { for (const j in o) { try { return i + j; } finally { log.push('finally'); } } } } });
                        run(() => { outer: for (const i in o) { switch (i) { case 'b': for (const j in o) { log.push(j); continue outer; } default: log.push(i); } } });
                        log.join()""",
                """
                        const o = { a: 1, b: 2 };
                        const g = (function* () { outer: for (const i in o) { for (const j in o) { yield i + j; continue outer; } } })();
                        [...g].join()""");
    }

    @Test
    public void testAJumpOutOfATryBlockLeavesItsCatchClauseBehind() {
        // What runs after a jump leaves a try block - a disposer, a finally block, an iterator's return(), or a later
        // statement of the function - is not caught by that block's catch clause.
        assertStringWithJavet(
                """
                        const log = [];
                        const it = name => ({ [Symbol.iterator]() { return this; }, next() { return { value: 1 }; },
                          return() { log.push(name + '.return'); throw new Error(name); } });
                        const cases = {
                          disposerAfterReturn: () => {
                            using a = { [Symbol.dispose]() { throw new Error('disposer'); } };
                            try { try { return 1; } catch (e) { log.push('inner ' + e.message); } } catch (e) { log.push('outer ' + e.message); }
                            return 2;
                          },
                          finallyAfterReturn() {
                            try { try { return 1; } catch (e) { log.push('caught ' + e.message); } } finally { log.push('finally'); throw new Error('finally'); }
                          },
                          finallyInsideTheTry() {
                            try { try { return 1; } finally { throw new Error('finally'); } } catch (e) { log.push('caught ' + e.message); }
                            return 2;
                          },
                          iteratorAfterReturn() { for (const x of it('return')) { try { return 1; } catch (e) { log.push('caught ' + e.message); } } },
                          iteratorAfterBreak() { outer: for (const x of it('break')) { for (;;) { try { break outer; } catch (e) { log.push('caught ' + e.message); } } } },
                          throwAfterBreak() { block: { try { break block; } catch (e) { return 'caught ' + e.message; } } throw new Error('after break'); },
                          throwAfterContinue() {
                            for (let i = 0; i < 2; i++) { try { if (i === 0) continue; break; } catch (e) { return 'caught ' + e.message; } }
                            throw new Error('after continue');
                          },
                          throwAfterSwitchBreak() { switch (1) { case 1: try { break; } catch (e) { return 'caught ' + e.message; } } throw new Error('after switch'); },
                          disposerInsideTheTry() {
                            try { using a = { [Symbol.dispose]() { throw new Error('disposer'); } }; try { return 1; } catch (e) { log.push('inner ' + e.message); } } catch (e) { return 'outer ' + e.message; }
                          },
                        };
                        Object.entries(cases).map(([name, fn]) => {
                          log.length = 0;
                          let r;
                          try { r = fn(); } catch (e) { r = 'threw ' + e.message; }
                          return name + ': ' + log.join() + ' -> ' + r;
                        }).join(' | ')""");
    }

    @Test
    public void testAnAsyncReturnLeavesEveryBlockInTheOrderTheyNest() {
        // The same in an async function, a for await loop, and an async generator whose return() finishes a yield*.
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          const resource = name => ({ [Symbol.dispose]() { log.push(name); } });
                          const asyncResource = name => ({ async [Symbol.asyncDispose]() { log.push(name); } });
                          const out = [];
                          const af = async () => { await using a = asyncResource('a'); try { await using b = asyncResource('b'); return 1; } finally { log.push('finally'); } };
                          await af(); out.push('asyncUsing: ' + log.join());
                          log.length = 0;
                          const ait = { [Symbol.asyncIterator]() { return this; }, next() { return Promise.resolve({ value: 1 }); },
                            return() { log.push('return'); return Promise.resolve({}); } };
                          const fa = async () => { try { for await (const x of ait) return 2; } finally { log.push('finally'); } };
                          await fa(); out.push('forAwaitInTry: ' + log.join());
                          log.length = 0;
                          async function* inner() { yield 1; yield 2; }
                          async function* delegating() { using r = resource('outer'); try { using q = resource('inner'); yield* inner(); } finally { log.push('finally'); } }
                          const g = delegating(); await g.next(); await g.return(7); out.push('delegation: ' + log.join());
                          log.length = 0;
                          async function* plain() { using r = resource('outer'); try { using q = resource('inner'); yield* { [Symbol.asyncIterator]() { return this; }, next() { return { value: 1 }; } }; } finally { log.push('finally'); } }
                          const g2 = plain(); await g2.next(); await g2.return(8); out.push('delegationWithoutReturn: ' + log.join());
                          return out.join(' | ');
                        })()""");
    }

    @Test
    public void testAnIterationLeavesNothingOnTheOperandStack() {
        // One value that stays behind in each iteration would fill the stack.
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(200));
                JSContext context = runtime.createContext()) {
            assertThat(context
                    .eval("""
                            const o = { a: 1, b: 2 };
                            let n = 0;
                            for (let i = 0; i < 1000; i++) { try { throw i; } catch { n++; } }
                            for (let i = 0; i < 1000; i++) { try { throw i; } catch { continue; } finally { n++; } }
                            for (let i = 0; i < 1000; i++) { try { } finally { try { throw i; } catch { n++; } } }
                            for (let i = 0; i < 1000; i++) { block: for (const key in o) { for (const other in o) { n++; break block; } } }
                            outer: for (let i = 0; i < 1000; i++) { for (const key in o) { n++; continue outer; } }
                            outer: for (let i = 0; i < 1000; i++) { for (const key in o) { for (const x of [1, 2]) { n++; continue outer; } } }
                            outer: for (let i = 0; i < 1000; i++) { try { } finally { for (const key in o) { n++; continue outer; } } }
                            outer: for (let i = 0; i < 1000; i++) { for (const key in o) { switch (key) { case 'a': n++; continue outer; } } }
                            n
                            """))
                    .hasToString("8000");
        }
    }

    @Test
    public void testAReturnLeavesEveryBlockInTheOrderTheyNest() {
        assertStringWithJavet(
                """
                        const log = [];
                        const resource = name => ({ [Symbol.dispose]() { log.push(name); } });
                        const it = () => ({ [Symbol.iterator]() { return this; }, next() { return { value: 1 }; },
                          return() { log.push('return'); return {}; } });
                        const cases = {
                          usingFinally() { using outer = resource('outer'); try { using inner = resource('inner'); return 1; } finally { log.push('finally'); } },
                          loopInTry() { try { for (const x of it()) return 2; } finally { log.push('finally'); } },
                          tryInLoop() { for (const x of it()) { try { return 3; } finally { log.push('finally'); } } },
                          mixed() { using a = resource('a'); for (const x of it()) { using b = resource('b'); try { using c = resource('c'); return 4; } finally { log.push('finally'); } } },
                          nestedFinally() { try { using a = resource('a'); try { return 5; } finally { log.push('inner finally'); } } finally { log.push('outer finally'); } },
                          returnInFinally() { try { using a = resource('a'); return 6; } finally { for (const x of it()) { using b = resource('b'); return 7; } } },
                          nestedTryInFinally() { try { return 8; } finally { try { log.push('inner try'); } finally { log.push('inner finally'); } log.push('outer finally'); } },
                        };
                        Object.entries(cases).map(([name, fn]) => { log.length = 0; const r = fn(); return name + ': ' + log.join() + ' -> ' + r; }).join(' | ')""");
    }
}
