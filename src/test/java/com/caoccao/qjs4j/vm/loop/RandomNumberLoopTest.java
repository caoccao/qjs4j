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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.RandomNumbers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hot loops that draw random numbers or read the clock. The interpreter repeats an iteration that a plan gives up, so
 * the generator has to go back to where it was before. Each loop draws the same numbers as one whose generator is an
 * ordinary function, which no plan calls.
 */
public class RandomNumberLoopTest extends BaseTest {
    private RandomNumbers expected;
    private RandomNumbers generator;
    private JSValue ordinaryMath;

    /**
     * Compare what a function returns with the generator and with the ordinary function.
     *
     * @param source
     *            a function that takes the {@code Math} object
     */
    private JSBytecodeFunction assertSameNumbers(String source) {
        JSBytecodeFunction drawing = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSBytecodeFunction ordinary = (JSBytecodeFunction) context.eval("(" + source + ")");
        for (int i = 1; i < 6; i++) {
            generator.restore(i, 2);
            expected.restore(i, 2);
            JSValue result = drawing.call(context, JSUndefined.INSTANCE, context.eval("Math"));
            assertThat(context.hasPendingException()).isFalse();
            assertThat(result).as(source)
                    .hasToString(ordinary.call(context, JSUndefined.INSTANCE, ordinaryMath).toString());
            assertThat(generator.getFirst()).as(source).isEqualTo(expected.getFirst());
            assertThat(generator.getSecond()).as(source).isEqualTo(expected.getSecond());
        }
        return drawing;
    }

    /** Compare functions whose first loop has a plan that draws from the generator. */
    private void assertSameNumbersOfPlans(String... sources) {
        for (String source : sources) {
            JSBytecodeFunction loop = assertSameNumbers(source);
            assertThat(LoopPlans.find(loop)).as(source).isInstanceOfSatisfying(GeneralValueLoop.class,
                    plan -> assertThat(plan.generator).isSameAs(generator));
        }
    }

    @BeforeEach
    public void findGenerator() {
        JSNativeCallback.Pure random = ((JSNativeFunction) context.eval("Math.random")).getPureCallback(context,
                JSNativeCallback.Contract.DRAWING);
        generator = (RandomNumbers) random.numberFunction().operation();
        expected = new RandomNumbers(1, 2);
        JSFunction derive = (JSFunction) context.eval("(random) => Object.create(Math, { random: { value: random } })");
        ordinaryMath = derive.call(context, JSUndefined.INSTANCE, new JSNativeFunction(context, "random", 0,
                (context, thisArg, args) -> JSNumber.of(expected.getAsDouble())));
    }

    @Test
    public void testAnotherGenerator() {
        // The same code draws from the realm's own generator, a function of a script and the one of another realm.
        try (JSContext other = context.getRuntime().createContext()) {
            context.getGlobalObject().set("otherMath", other.eval("Math"));
            assertThat(context
                    .eval("""
                            const run = (source, n) => {
                              let inside = 0;
                              for (let i = 0; i < n; i++) { const x = source.random(); if (x >= 0 && x < 1) inside++; }
                              return inside;
                            };
                            const results = [];
                            for (let i = 0; i < 4; i++) {
                              results.push(run(Math, 5000), run({ random: () => 2 }, 5000), run(otherMath, 5000), run({ random: Date.now }, 5000));
                            }
                            results.join()
                            """))
                    .hasToString("5000,0,5000,0,5000,0,5000,0,5000,0,5000,0,5000,0,5000,0");
        }
    }

    @Test
    public void testCallbacks() {
        assertSameNumbers("""
                (Math) => {
                  const many = Array.from({ length: 3000 }, (_, i) => i);
                  return [many.map(i => i + Math.random()), many.filter(i => Math.random() < 0.3),
                    many.reduce((sum, i) => sum + Math.random() * i, 0), many.some(i => Math.random() < 0.001),
                    many.findIndex(i => Math.random() < 0.002), many.every(i => Math.random() < 0.999),
                    many.map(Math.random), Math.random()].join();
                }""");
        assertSameNumbers("""
                (Math) => {
                  const many = Array.from({ length: 3000 }, (_, i) => i);
                  const log = [];
                  many.forEach(i => { if (Math.random() < 0.01) log.push(i + '-' + Math.random()); });
                  try { many.forEach(i => { if (Math.random() < 0.001) throw i; }); } catch (e) { log.push(e); }
                  return log.join() + Math.random();
                }""");
    }

    @Test
    public void testClock() {
        JSBytecodeFunction increasing = (JSBytecodeFunction) context.eval("""
                (n) => {
                  let last = 0, decreases = 0, log = 0;
                  for (let i = 0; i < n; i++) {
                    const now = Date.now();
                    if (now < last - 1000) decreases++;
                    last = now;
                    if ((i & 1023) === 0) log += last > 1e12 ? 1 : 0;
                  }
                  return decreases + ',' + log;
                }""");
        for (int i = 0; i < 3; i++) {
            assertThat(increasing.call(context, JSUndefined.INSTANCE, JSNumber.of(20_480))).hasToString("0,20");
        }
        assertThat(LoopPlans.find(increasing)).isNotNull();
        // Each iteration reads the clock, or this would never end.
        JSBytecodeFunction waiting = (JSBytecodeFunction) context.eval("""
                (duration) => {
                  const end = Date.now() + duration;
                  let n = 0;
                  while (Date.now() < end) n++;
                  return n > 0 && Date.now() >= end;
                }""");
        for (int i = 0; i < 3; i++) {
            assertThat(waiting.call(context, JSUndefined.INSTANCE, JSNumber.of(20))).isSameAs(JSBoolean.TRUE);
        }
        assertThat(LoopPlans.find(waiting)).isNotNull();
    }

    @Test
    public void testExits() {
        assertSameNumbersOfPlans("""
                (Math) => {
                  const lengths = [];
                  for (let k = 0; k < 20; k++) {
                    let n = 0;
                    while (true) { n++; if (Math.random() < 0.002) break; }
                    lengths.push(n);
                  }
                  return lengths.join();
                }""", """
                (Math) => {
                  let n = 0, s = 0;
                  while (Math.random() < 0.9995) { n++; s += Math.random() * n; }
                  return n + ',' + s;
                }""", """
                (Math) => {
                  let n = 0;
                  do { n++; } while (Math.random() + Math.random() < 1.98);
                  return n;
                }""");
    }

    @Test
    public void testGuardsThatFail() {
        // The path that a number leads to is one that the plan cannot follow.
        assertSameNumbersOfPlans("""
                (Math) => {
                  const mixed = [1, 2.5, 'text', 4, undefined, 6, 7, 8];
                  let s = 0, text = '';
                  for (let i = 0; i < 5000; i++) {
                    s += Math.random();
                    if (Math.random() < 0.01) { text += mixed[Math.random() * 8 | 0]; s += Math.random(); }
                  }
                  return s + text;
                }""", """
                (Math) => {
                  let s = 0, caught = 0;
                  for (let i = 0; i < 3000; i++) {
                    const x = Math.random();
                    try { if (x < 0.01) throw Math.random(); s += x; } catch (e) { caught += e; }
                  }
                  return s + ',' + caught;
                }""", """
                (Math) => {
                  let value = 1, s = 0;
                  for (let i = 0; i < 5000; i++) {
                    if (Math.random() < 0.002) value = value === 1 ? 'one' : 1;
                    s += value === 1 ? Math.random() : 2;
                  }
                  return s;
                }""");
    }

    @Test
    public void testNumbers() {
        assertSameNumbersOfPlans("""
                (Math) => {
                  let inside = 0;
                  for (let i = 0; i < 20000; i++) {
                    const x = Math.random(), y = Math.random();
                    if (x * x + y * y < 1) inside++;
                  }
                  return inside;
                }""", """
                (Math) => {
                  const roll = () => Math.floor(Math.random() * 6) + 1;
                  const counts = [0, 0, 0, 0, 0, 0, 0];
                  for (let i = 0; i < 20000; i++) counts[roll()]++;
                  return counts.join();
                }""", """
                (Math) => {
                  const list = Array.from({ length: 2000 }, (_, i) => i);
                  for (let i = list.length - 1; i > 0; i--) {
                    const j = Math.floor(Math.random() * (i + 1));
                    const value = list[i];
                    list[i] = list[j];
                    list[j] = value;
                  }
                  return list.join();
                }""", """
                (Math) => {
                  const list = [];
                  for (let i = 0; i < 5000; i++) list.push(Math.random(i, 'ignored'));
                  return list.join();
                }""", """
                (Math) => {
                  const o = { low: 1, high: 0 };
                  for (let i = 0; i < 5000; i++) {
                    const x = Math.random();
                    o.low = Math.min(o.low, x);
                    o.high = Math.max(o.high, x);
                  }
                  return o.low + ',' + o.high;
                }""");
    }
}
