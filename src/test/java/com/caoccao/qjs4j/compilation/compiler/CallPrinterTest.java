package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** How errors name the expression that is called, constructed or taken apart. */
public class CallPrinterTest extends BaseJavetTest {
    @Test
    public void testConstants() {
        assertStringWithJavet(
                """
                        const calls = [
                            () => (1 + 2)(), () => (7 % 2)(), () => (1 / 3)(), () => (2 ** 3)(), () => (1 << 3)(), () => (-1 >>> 28)(), () => (6 & 3)(), () => (6 | 3)(),
                            () => (6 ^ 3)(), () => ('a' + 'b')(), () => ('a' + 1)(), () => (1 + 'a')(), () => (!'a')(), () => (!'')(), () => (!0)(), () => (!null)(),
                            () => (~5)(), () => (- -5)(), () => (+1)(), () => (-'a')(), () => (typeof 1)(), () => (void 0)(), () => (1n)(), () => (!0n)(), () => (/a/g)(),
                            () => null(), () => true(), () => `text`(), () => (1 < 2)()];
                        calls.map(call => { try { return call(); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testDelegationsBesideOtherExpressions() {
        assertStringWithJavet(
                """
                        const codes = ['for (const [a = yield* []] of [[]]) {}', 'return { a: [], [yield* []]: 1 }', 'switch ([]) { case yield* []: }', 'var a = yield* [], b = yield* [1], c = yield* 2, d', 'let a = [], b = [yield* 1], c, d = 2', 'const { a = yield* 1 } = {}', 'var [a = yield* 1] = []'];
                        codes.push('var ' + Array.from({ length: 3000 }, (_, i) => `a${i} = yield* []`).join() + ', z = yield* 1');
                        codes.map((code) => { try { return JSON.stringify([...Function(`return function* () { ${code} }`)()()]); } catch (error) { return String(error); } }).join('\\n')""");
    }

    @Test
    public void testDelegationsInOtherExpressions() {
        // The position in effect decides what V8 finds: the yield*, an iteration around it, a call of its value, or
        // nothing.
        assertStringWithJavet(
                """
                        const values = [
                          'yield* o', 'yield* yield* o', '[...yield* o]', '[yield* o]', '[1, yield* o]', '[...[...yield* o]]', '(0, yield* o)', '(0, 1, yield* o)', '(o, yield* o)', '({ a: yield* o }).a', '(yield* o).x', '(yield* o)[0]', '-(yield* o)', '(yield* o) + 1', '1 + (yield* o)', '(yield* o) || 1',
                          '(yield* o) ? 1 : 2', '`${yield* o}`', '`a${yield* o}`', 'f(yield* o)', 'f(...yield* o)', 'new f(yield* o)', 'new (yield* o)()', '(yield* o)()', '(yield* o).x()', 'a = yield* o', 'q.a = yield* o', 'q[yield* o]', '(yield* o, 1)', '(class extends (yield* o) {})', '(class { [yield* o] = 1 })',
                          'yield yield* o', 'yield* (0, yield* o)', 'yield* [...yield* o]', 'yield* (yield* o).x', 'yield* q.o', '[...yield* q.o]', '(0, yield* q.o)'];
                        const statements = [
                          (v) => `${v};`, (v) => `for (const x of ${v});`, (v) => `for (const x in ${v});`, (v) => `[...${v}];`, (v) => `[a] = ${v};`, (v) => `const [b] = ${v};`, (v) => `let [b] = [${v}];`, (v) => `const { b } = ${v};`, (v) => `f(...${v}, 1);`, (v) => `return ${v};`, (v) => `if (${v});`,
                          (v) => `0, ${v};`, (v) => `q.x = ${v};`, (v) => `const b = 1, [c] = ${v};`, (v) => `for (const [x] of [[1]]) { ${v}; }`];
                        const lines = [];
                        for (const statement of statements) {
                          for (const value of values) {
                            const generator = Function('const f = () => 1, q = { o: 1 }; let a; return function* () { const o = 1; ' + statement(value) + ' }')();
                            try { [...generator()]; lines.push('none'); } catch (error) { lines.push(String(error)); }
                          }
                        }
                        lines.join('\\n')""");
    }

    @Test
    public void testLiteralsAndFunctions() {
        assertStringWithJavet(
                """
                        const o = { f() { return o; } }, F = class { };
                        const calls = [
                            () => [1, , 'a', ...[2]].x(), () => [].x(), () => ({ a: 1, b: 2 }).x(), () => ({}).x(), () => `a${o}b${1}`.x(), () => /a/g.x(),
                            () => o.f`a`.x(), () => o.f`a``b`(), () => (function() { }).x(), () => (function() { 1; let b; function c() { } })(1).x(),
                            () => (function() { 1; let b; function c() { } }).x(), () => (function(a = 1) { 1; }).x(), () => (function*() { 1; }).x(), () => (() => { 1; 2; }).x(),
                            () => (class { a() { } get b() { return 1; } constructor() { } static c() { } d = 1; }).x(), () => (class extends F { a() { } }).x(),
                            () => new F().x(), () => (new F).x(), () => new (class { }).x, () => o[1n](), () => o[/a/](), () => o[[1, 2]](),
                            () => o['a' + 'b'](), () => o[o.a = 'x'](), () => o[1 + 1](), () => o[-1]()];
                        calls.map(call => { try { return String(call()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testOperators() {
        assertStringWithJavet(
                """
                        let a = 1, b = 2, o = {};
                        const calls = [
                            () => (a + b)(), () => (a + b + a)(), () => (a + 1 + 2)(), () => (1 + 2 + a)(), () => (a + 'x' + 'y')(), () => (a - (1 - 2))(),
                            () => (a * b + a)(), () => (a ** 2 ** 2)(), () => (a && b && 1)(), () => (0 || a || b)(), () => (a ?? b)(), () => (null ?? null ?? a)(),
                            () => (a != b)(), () => (a !== b)(), () => (a instanceof Object)(), () => ('x' in o)(), () => (a, b)(), () => (a, b, a)(),
                            () => (a = 3)(), () => (a += 3)(), () => (o.x = 3)(), () => (o[a] ??= 3)(), () => (a++)(), () => (--a)(), () => (o.x++)(),
                            () => (delete o.y)(), () => (-a)(), () => (!a)(), () => (a ? 1 : 2)(), () => (a ? 1 : b ? 2 : 3)(), () => (a ? 1 : (b ? 2 : 3))()];
                        calls.map(call => { try { return call(); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testOptionalChains() {
        assertStringWithJavet(
                """
                        const o = { a: { b: 1 }, f: () => 1 };
                        const calls = [
                            () => o?.a.b(), () => o.a?.b(), () => o.a.b?.(), () => (o?.a)(), () => (o?.a.b)(), () => (o?.a).b(), () => (o?.a)?.(), () => (o?.a)?.b(),
                            () => (o?.f())(), () => new (o?.a)(), () => o?.['a'].b(), () => (0, o?.a)(), () => (o?.a || 1)(), () => `${o?.f}`.x(), () => o?.f?.()()];
                        calls.map(call => { try { return call(); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testPositions() {
        assertStringWithJavet(
                """
                        const o = { f() { return o; }, if: { } };
                        let a;
                        const calls = [
                            () => (a)(), () => a(), () => o.a(), () => (o.a)(), () => o.delete(), () => o['a'](), () => o.f().a(), () => o.f().a.b, () => o.a.b, () => o?.a.b,
                            () => o.f(1).a.b.c, () => o.f`a`.a.b, () => a`b`, () => o.a`b`, () => o.f(...a), () => new a, () => o.if.a.b, () => (0, o.a)()];
                        calls.map(call => {
                            try { return call(); } catch (e) { return `${e.message} ${/:(\\d+:\\d+)/.exec(e.stack)[1]}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testReflectedCalls() {
        assertStringWithJavet(
                """
                        const values = [undefined, null, 1, 'text', {}, [1], Symbol('s'), 1n, class { }];
                        const calls = [
                            value => value(1, ...[2], 3), value => value(...[1], ...[2]), value => ({ value }).value(...[1], 2), value => new value(1, ...[2], 3),
                            value => new value(...[1], 2), value => value(...[1]), value => new value(...[1])];
                        values.flatMap(value => calls.map(call => {
                            try { return typeof call(value); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

    @Test
    public void testSequencesOfTheSameVariable() {
        // V8 reads a local variable that no closure has only once in a row.
        assertStringWithJavet(
                """
                        const shared = 1;
                        const functions = [
                            () => { let a, o = 1; [a] = (o, o); }, () => { let a, o = 1; [a] = (shared, shared); }, () => { let a, o = 1, p = 1; [a] = (o, p); }, () => { let a, o = 1; [a] = (o, 1, o); }, () => { let a, o = 1; [a] = (0, o); },
                            () => { let a, o = 1; [a] = (o, o, o); }, () => { let a, o = 1; const read = () => o; [a] = (o, o); }, () => { let o = 1; const [a] = (o, o); }, () => { let o = 1; [...(o, o)]; }, () => { let o = 1; (o, o)(); }, () => { let o = 1; (o, o).x(); },
                            () => { let o = 1; for (const a of (o, o)); }, () => { let o = 1; new (o, o)(); }, () => { let o; (o, o).x; }, (o) => { const [a] = (o, o); }, (o) => { o = 1; const [a] = (o, o); }, () => { try { throw 1; } catch (o) { const [a] = (o, o); } },
                            () => { var o = 1; const [a] = (o, o); }, () => { const o = 1; const [a] = (o, o); }, function o() { const [a] = (o, o); }, () => { let o = { p: 1 }; const [a] = (o, o.p); }, () => { let o = { p: 1 }; const [a] = (o.p, o.p); }];
                        functions.map((callee) => { try { return String(callee()); } catch (error) { return String(error); } }).join('\\n')""");
    }

    @Test
    public void testValuesOfAsyncDelegations() {
        assertStringWithJavet(
                """
                        const o = 1, q = { o }, x = { *[Symbol.iterator]() { return undefined; } }, lines = [];
                        const generators = [
                            async function* () { (yield* x).y; }, async function* () { (yield* x).y(); }, async function* () { (yield* x)(); }, async function* () { [...yield* x]; }, async function* () { const [a] = yield* x; }, async function* () { yield* o; }, async function* () { yield* q.o; },
                            async function* () { (yield* q.o).y; }, async function* () { yield* q.o; q(); }, async function* () { return yield* q.o; }, async function* () { for await (const a of yield* x); }, async function* () { (await o).y.z; }, async function* () { (await o)(); }];
                        (async () => {
                          for (const generator of generators) {
                            try { for await (const value of generator()) lines.push(value); lines.push('none'); } catch (error) { lines.push(String(error)); }
                          }
                          return lines.join('\\n');
                        })()""");
    }

    @Test
    public void testValuesOfDelegations() {
        // V8 names the value of a yield* that is used by what follows the delegation.
        assertStringWithJavet(
                """
                        const o = 1, f = () => o, q = { o, f }, x = { *[Symbol.iterator]() { return undefined; } };
                        const generators = [
                            function* () { (yield* x).y; }, function* () { (yield* x).y.z; }, function* () { (yield* x).y(); }, function* () { (yield* x)(); }, function* () { (yield* x)[o]; }, function* () { new (yield* x)(); }, function* () { [...yield* x]; },
                            function* () { const [a] = yield* x; }, function* () { const { a } = yield* x; }, function* () { let a; [a] = yield* x; }, function* () { for (const a of yield* x); }, function* () { f((yield* x).y); }, function* () { return (yield* x).y; },
                            function* () { yield* o; }, function* () { yield* q.o; }, function* () { yield* f(); }, function* () { (yield* o).y; }, function* () { (yield* q.o).y; }, function* () { (yield* q.o).y(); }, function* () { yield* yield* o; }, function* () { yield* (yield* x); },
                            function* () { yield* o; 1; }, function* () { yield* q.o; f(); }, function* () { const r = yield* q.o, s = 2; }, function* () { q.y = yield* q.o; }, function* () { f(yield* q.o); }, function* () { throw yield* q.o; }, function* () { if (o) { yield* q.o; } else f(); },
                            function* () { try { yield* q.o; } finally { f(); } }, function* () { while (o) { yield* q.o; } }, function* () { `${yield* q.o}`; }, function* () { ({ a: yield* q.o }); }, function* () { (yield* q.o) + 1; }, function* () { (yield* q.o) ? 1 : 2; }, function* () { (yield* x)`a`; }];
                        generators.map((generator) => { try { return String([...generator()]); } catch (error) { return String(error); } }).join('\\n')""");
    }
}
