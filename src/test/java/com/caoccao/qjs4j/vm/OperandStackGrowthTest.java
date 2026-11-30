/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JavaScript that an opcode runs — a getter, a setter, a trap, a constructor, an iterator step — can grow the operand
 * stack into a new backing array. The opcode's result must land in that array. Each script grows a fresh context's
 * stack: a call with 9,000 literal arguments holds more operands than the initial array.
 */
public class OperandStackGrowthTest extends BaseJavetTest {
    @Test
    public void testAGeneratorResumesAboveTheDepthItWasSuspendedAt() {
        // The generator suspends with 60 arguments of its own on the stack and resumes about 8,150 slots deeper, so
        // its saved operands do not fit in the initial array.
        assertIntegerWithJavet("""
                var g = new Function('return function* () { return Math.max(' + '1,'.repeat(60) + '(yield 1)); }')();
                var it = g();
                it.next();
                var f = new Function('it', 'return Math.max(' + '1,'.repeat(8150) + 'it.next(7).value)');
                f(it)""");
    }

    @Test
    public void testAnOperandThatIsDuplicatedGrowsTheStack() {
        // Each argument `o?.b` loads o and duplicates it, so the duplicate is what first needs a slot past the initial
        // array, and it grows the array itself.
        assertIntegerWithJavet("""
                var o = { b: 1 };
                var f = new Function('o', 'return Math.max(' + Array(9000).fill('o?.b').join(', ') + ')');
                f(o)""");
    }

    @Test
    public void testCallsThatGrowTheStack() {
        assertStringWithJavet("""
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                function F() { this.v = grow(); }
                String(new F().v)""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var P = new Proxy(function () {}, { construct() { grow(); return { v: 42 }; } });
                String(new P().v)""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                function* g() { grow(); yield 42; }
                [1, ...g(), 3].join()""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var arr = new Proxy(['x'], { get(t, k) { if (k === '0') { grow(); return '40 + 2'; } return t[k]; } });
                String(eval(...arr))""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var Base = new Proxy(function () {}, { get(t, k) { grow(); return t[k]; } });
                class C extends Base { m() { return 42; } }
                [typeof C.prototype.m, Object.getOwnPropertyNames(Base).includes('m')].join()""",
                """
                        var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                        class A { constructor() { return new Proxy({}, { defineProperty(t, k, d) { grow(); return Reflect.defineProperty(t, k, d); } }); } }
                        class B extends A { x = 1; y = 2; }
                        var b = new B();
                        [b.x, b.y].join()""",
                """
                        var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                        var log = [];
                        var it = {
                          [Symbol.asyncIterator]() { return this; },
                          next() { return Promise.resolve({ done: false, value: 1 }); },
                          return() { log.push('return ' + grow()); return 5; }
                        };
                        (async () => { for await (const x of it) { break; } return 'completed'; })()
                          .then(v => log.join() + ' ' + v, e => log.join() + ' ' + e.message)""");
    }

    @Test
    public void testGettersAndSettersThatGrowTheStack() {
        assertStringWithJavet("""
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var obj = { get x() { return grow(); } };
                var key = 'x';
                String(obj[key])""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var obj = { get m() { grow(); return function () { return this === obj; }; } };
                var key = 'm';
                String(obj[key]())""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var obj = { set x(v) { grow(); } };
                var key = 'x';
                String(obj[key] = 42)""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var scope = { get x() { grow(); return 41; }, set x(v) { this.v = v; } };
                new Function('scope', 'with (scope) { x++; }')(scope);
                String(scope.v)""", """
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var calls = 0;
                var k = { toString() { calls++; grow(); return 'p'; } };
                var o = { [k]: 42 };
                [calls, o.p].join()""");
    }

    @Test
    public void testThePropertyKeyOfACompoundAssignmentIsConvertedOnce() {
        // test262 language/expressions/compound-assignment/S11.13.2_A7.*_T4 call ToPropertyKey once; V8 calls it
        // twice, so this is not compared with V8. A conversion that grows the stack must not make it twice either.
        assertThat(resetContext().eval("""
                var grow = new Function('return Math.max(' + '1,'.repeat(9000) + '42)');
                var calls = 0;
                var k = { toString() { calls++; grow(); return 'p'; } };
                var o = { p: 1 };
                o[k] += 41;
                [calls, o.p].join()""").toString()).isEqualTo("1,42");
    }
}
