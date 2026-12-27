package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Test cases for array destructuring assignment. Destructuring allows unpacking values from arrays into distinct
 * variables.
 */
public class ArrayDestructuringTest extends BaseJavetTest {

    @Test
    public void testArrayDestructuringWithRest() {
        assertIntegerWithJavet("""
                const [a, ...rest] = [1, 2, 3];
                rest.length""");
    }

    @Test
    public void testArrayDestructuringWithRestSum() {
        assertIntegerWithJavet("""
                const [first, ...rest] = [1, 2, 3, 4];
                first + rest.reduce((a, b) => a + b, 0)""");
    }

    @Test
    public void testArrayDestructuringWithSkip() {
        assertIntegerWithJavet("""
                const [a, , c] = [1, 2, 3];
                a + c""");
    }

    @Test
    public void testHolesReadNoValue() {
        assertStringWithJavet(
                """
                        const log = [], source = (length = 4) => {
                          let count = 0;
                          return { [Symbol.iterator]() { return this; }, next() { const index = count++; log.push(`n${index}`); return { get done() { log.push(`d${index}`); return index >= length; }, get value() { log.push(`v${index}`); return index; } }; }, return() { log.push('r'); return {}; } };
                        };
                        let a, b, c, d;
                        [a, , b] = source(); [, , ...c] = source(); [, ] = source(); [, , , , , d] = source(2);
                        const [e, , f = 9] = source(2), [, ...g] = source();
                        const h = (([, value]) => value)(source());
                        for (const [, value] of [source()]) { log.push(value); }
                        try { [, a] = { [Symbol.iterator]: () => ({ next: () => ({ get done() { throw 'done'; } }), return() { log.push('r'); } }) }; } catch (error) { log.push(error); }
                        try { [, , a] = { [Symbol.iterator]: () => ({ next: () => 1, return() { log.push('r'); } }) }; } catch (error) { log.push(error); }
                        const [, i, , j] = [1, 2, 3, 4], [, k] = 'ab', [, l] = new Set([1, 2]), [, m] = (function* () { yield 1; yield 2; })();
                        `${log} ${[a, b, c, d, e, f, g, h, i, j, k, l, m].join('|')}`;""");
    }

    @Test
    public void testNestedArrayDestructuring() {
        assertIntegerWithJavet("""
                const [a, [b, c]] = [1, [2, 3]];
                a + b + c""");
    }

    @Test
    public void testSimpleArrayDestructuring() {
        assertIntegerWithJavet("""
                const [a, b] = [1, 2];
                a + b""");
    }
}
