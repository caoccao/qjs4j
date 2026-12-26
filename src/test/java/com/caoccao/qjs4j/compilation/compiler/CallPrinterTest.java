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
}
