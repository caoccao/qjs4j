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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An array literal evaluates its leading elements on the operand stack and creates the array from them in one step. A
 * hole, a spread, the 33rd element or, after the third, an element with a call ends that prefix, and what follows is
 * defined at an index. An argument list built as an array does the same with its first three arguments. Each behaviour
 * is compared with V8.
 */
public class ArrayLiteralCompilationTest extends BaseJavetTest {
    /** The instructions that build the array in a function's body, with the element count of {@code ARRAY_FROM}. */
    private List<String> arrayInstructions(String source) {
        Bytecode bytecode = ((JSBytecodeFunction) resetContext().eval(source)).getBytecode();
        byte[] code = bytecode.getInstructions();
        List<String> instructions = new ArrayList<>();
        for (int pc = 0; pc < code.length;) {
            Opcode opcode = Opcode.fromInt(code[pc] & 0xFF);
            if (opcode == Opcode.ARRAY_FROM) {
                instructions.add(opcode + " " + bytecode.readU16(pc + 1));
            } else if (opcode == Opcode.DEFINE_ARRAY_EL || opcode == Opcode.APPEND || opcode == Opcode.PUT_FIELD) {
                instructions.add(opcode.toString());
            }
            pc += opcode.getSize();
        }
        return instructions;
    }

    @Test
    public void testAnErrorInAnElementDiscardsTheElementsBeforeIt() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const fail = (name) => { log.push(name); throw new Error(name); };
                  for (let i = 0; i < 300; i++) {
                    try {
                      log.push([i, 'a', [i, fail('inner')], fail('outer')]);
                    } catch (error) {
                      if (log.length > 5) log.length = 0;
                      log.push(error.message);
                    }
                  }
                  return [1, log.join(), [2, 3]].join('|');
                })()""", """
                (() => {
                  const log = [];
                  outer: for (let i = 0; i < 5; i++) {
                    for (const v of [i, i + 1]) {
                      try {
                        log.push([v, [v, null.x]]);
                      } catch (error) {
                        log.push([v, error.name].join());
                        if (v > 2) break outer;
                      } finally {
                        log.push([i]);
                      }
                    }
                  }
                  return JSON.stringify(log);
                })()""");
    }

    @Test
    public void testArgumentListsBuiltAsArrays() {
        assertStringWithJavet("""
                (() => {
                  const list = (...args) => JSON.stringify(args) + args.length;
                  const o = { list, name: 'o', m(...args) { return this.name + list(...args); } };
                  class Base { constructor(...args) { this.args = args; } }
                  class Child extends Base {
                    constructor(a, b) { super(a, b, a + b, [a], ...[b], 'tail', b); }
                  }
                  class Plain extends Base {
                    constructor(a) { super(a, a + 1, a + 2, a + 3, a + 4); }
                  }
                  return [list(1, ...[2]), list(1, 2, ...[]), list(1, 2, 3, ...'ab'), list(1, 2, 3, 4, ...[5], 6),
                          list(...[], 1, 2, 3, 4), o.m('x', 'y', ...[1]), new Base(1, 'b', ...[{}, null]).args,
                          new Child(1, 2).args, new Plain(1).args].map((v) => JSON.stringify(v)).join('|');
                })()""", """
                (() => {
                  // Arguments are evaluated from left to right, before a later one fails.
                  const log = [];
                  const see = (value) => { log.push(value); return value; };
                  try {
                    see(see(1), see(2), ...see([3]), see(4), ...see(null));
                  } catch (error) {
                    log.push(error.name);
                  }
                  return JSON.stringify(log);
                })()""");
    }

    @Test
    public void testAwaitAndYieldBetweenElements() {
        assertStringWithJavet("""
                (() => {
                  function* values() {
                    const received = [yield 1, 'x', [yield 2, yield 3], ...(yield 4), yield 5];
                    return received;
                  }
                  const iterator = values();
                  const yielded = [iterator.next().value, iterator.next('a').value, iterator.next('b').value,
                                   iterator.next('c').value, iterator.next(['d', 'e']).value];
                  return JSON.stringify([yielded, iterator.next({ f: 1 }).value]);
                })()""", """
                (() => {
                  function* values() {
                    try {
                      return [1, yield 'suspended', 3];
                    } finally {
                      yield 'closing';
                    }
                  }
                  const iterator = values();
                  return JSON.stringify([iterator.next(), iterator.return('early'), iterator.next()]);
                })()""", """
                (async () => {
                  const later = (value) => Promise.resolve(value);
                  const settled = [await later(1), 2, [await later({ x: 3 }), await later(-0)], ...await later([4, 5])];
                  let failed;
                  try {
                    failed = [await later(1), await Promise.reject(new Error('no')), await later(3)];
                  } catch (error) {
                    failed = [error.message];
                  }
                  return JSON.stringify([settled, Object.is(settled[2][1], -0), failed]);
                })()""");
    }

    @Test
    public void testElementsAreEvaluatedInOrderAndIndependently() {
        assertStringWithJavet("""
                (() => {
                  let n = 0;
                  const next = () => ++n;
                  const a = [next(), next(), next() + next(), n = 10, n++, n, , next(), ...[next(), n], next()];
                  return JSON.stringify([a, a.length, 6 in a]);
                })()""", """
                (() => {
                  // Evaluating a later element can change the variables and objects earlier elements came from.
                  let x = 1;
                  const box = { v: 1 };
                  const a = [x, box, box.v, (x = 2, box.v = 3, x), x, box.v];
                  return JSON.stringify(a);
                })()""", """
                (() => {
                  // A literal in a loop is a new array each time.
                  const all = [];
                  for (let i = 0; i < 40; i++) {
                    const a = [i, [i, i + 0.5]];
                    a[1].push('p' + i);
                    a.extra = i;
                    all.push(a);
                  }
                  return JSON.stringify([all[0], all[39], all[7].extra, new Set(all).size]);
                })()""");
    }

    @Test
    public void testElementsDefineOwnPropertiesWhateverThePrototypeHas() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  for (const index of [0, 1, 32, 34]) {
                    Object.defineProperty(Array.prototype, index, {
                      configurable: true,
                      get() { return 'inherited' + index; },
                      set(value) { log.push(index, value); },
                    });
                  }
                  try {
                    const short = ['a', 'b'];
                    const holes = [, 'b'];
                    const long = [
                      0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26,
                      27, 28, 29, 30, 31, 32, 33, , 35];
                    const own = (array, index) => Object.hasOwn(array, index) + ':' + array[index];
                    return [own(short, 0), own(short, 1), own(holes, 0), own(holes, 1), own(long, 1), own(long, 32),
                            own(long, 34), long.length, log.length].join();
                  } finally {
                    for (const index of [0, 1, 32, 34]) delete Array.prototype[index];
                  }
                })()""");
    }

    @Test
    public void testLeadingElementsAreCreatedTogether() {
        assertThat(arrayInstructions("(function () { return []; })")).containsExactly("ARRAY_FROM 0");
        assertThat(arrayInstructions("(function (a, b) { return [a, b, a + b]; })")).containsExactly("ARRAY_FROM 3");
        assertThat(arrayInstructions("(function (a, b) { return [a, b,]; })")).containsExactly("ARRAY_FROM 2");
        assertThat(arrayInstructions("(function (a, b) { [a, b] = [b, a]; })")).containsExactly("ARRAY_FROM 2");
        assertThat(arrayInstructions("(function (a) { return [a, [a, a], 1]; })")).containsExactly("ARRAY_FROM 2",
                "ARRAY_FROM 3");
        assertThat(arrayInstructions("(function (f, a, b) { return f(a, b, ...b); })")).containsExactly("ARRAY_FROM 2",
                "APPEND");
        assertThat(arrayInstructions("(function (f, a) { return f(a, a, a, a, ...a); })"))
                .containsExactly("ARRAY_FROM 3", "DEFINE_ARRAY_EL", "APPEND");
        assertThat(arrayInstructions("(function (a) { return [a, ...a, a, a]; })")).containsExactly("ARRAY_FROM 1",
                "APPEND", "DEFINE_ARRAY_EL", "DEFINE_ARRAY_EL");
        assertThat(arrayInstructions("(function (a) { return [a, a, , a]; })")).containsExactly("ARRAY_FROM 2",
                "DEFINE_ARRAY_EL");
        assertThat(arrayInstructions("(function (a) { return [, a]; })")).containsExactly("ARRAY_FROM 0",
                "DEFINE_ARRAY_EL");
        assertThat(arrayInstructions("(function (a) { return [a, , ,]; })")).containsExactly("ARRAY_FROM 1",
                "PUT_FIELD");
        assertThat(arrayInstructions("(function (a) { return [a, , ...a, ,]; })")).containsExactly("ARRAY_FROM 1",
                "APPEND", "PUT_FIELD");
        // From the fourth element on, one with a call is defined at an index, as is everything after it.
        assertThat(arrayInstructions("(function (f) { return [f(), f(), f(), 1]; })")).containsExactly("ARRAY_FROM 4");
        assertThat(arrayInstructions("(function (f) { return [1, 2, 3, f(), 5]; })")).containsExactly("ARRAY_FROM 3",
                "DEFINE_ARRAY_EL", "DEFINE_ARRAY_EL");
        assertThat(arrayInstructions("(function (f) { return [1, 2, 3, 4, { a: [new f] }]; })"))
                .containsExactly("ARRAY_FROM 4", "ARRAY_FROM 1", "DEFINE_ARRAY_EL");
        assertThat(arrayInstructions("(function (f) { return [1, 2, 3, 4, f`x`]; })")).containsExactly("ARRAY_FROM 4",
                "DEFINE_ARRAY_EL");
        assertThat(arrayInstructions("(function (f) { return [1, 2, 3, 4, () => f(), f.x + 1]; })"))
                .containsExactly("ARRAY_FROM 6");
        for (int size : new int[]{31, 32, 33, 70}) {
            String elements = IntStream.range(0, size).mapToObj(Integer::toString).collect(Collectors.joining(","));
            List<String> expected = new ArrayList<>(List.of("ARRAY_FROM " + Math.min(size, 32)));
            for (int i = 32; i < size; i++) {
                expected.add("DEFINE_ARRAY_EL");
            }
            assertThat(arrayInstructions("(function () { return [" + elements + "]; })")).isEqualTo(expected);
        }
    }

    @Test
    public void testLengthsAndHolesAroundTheOperandStackLimit() {
        assertStringWithJavet("""
                JSON.stringify([
                  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,
                   28, 29, 30],
                  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,
                   28, 29, 30, 31],
                  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,
                   28, 29, 30, 31, 32],
                  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,
                   28, 29, 30, 31, 'text', { a: 1 }, [35], , ...[37, 38], , ],
                  [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,
                   28, 29, 30, 31, , , ]].map((a) => [a.length, a, Object.keys(a).length]))""", """
                JSON.stringify([[], [,], [, ,], [1, ,], [1, , 2], [, 1], [1, 2, , ,], [...[]], [...[], ,], [, ...[1]]]
                  .map((a) => [a.length, Object.keys(a)]))""",
                """
                        // A hole counts even when nothing but empty spreads follows it.
                        JSON.stringify([[1, , ...[]], [, ...[]], [...[], , ...[], ...''], [, , ...[], ,], [1, , ...[], 2], [, ...[1]],
                          [1, , ...[2], ...[]], [...[1], , ...new Set()]].map((a) => [a.length, Object.keys(a)]))""",
                """
                        (() => {
                          // Any value can start or end the prefix.
                          const o = {};
                          const s = Symbol('s');
                          const a = [NaN, -0, 1.5, 2n, 'x', null, undefined, true, s, o, () => 1, /r/g, `t${1}`, -1, 1e300];
                          return a.map((v) => typeof v).join() + Object.is(a[1], -0) + (a[8] === s) + (a[9] === o) + a.length;
                        })()""");
    }
}
