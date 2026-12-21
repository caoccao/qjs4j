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
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The interpreter loop: the inline cases, the operands they leave to the handlers, and the calls they make directly.
 */
public class InterpreterTest extends BaseJavetTest {
    @Test
    public void testBigIntLiteralArithmetic() {
        assertStringWithJavet("""
                (() => {
                  function calculate(x) {
                    return [x + 1n, x - 1n, x * 2147483647n, x / 3n, x % 7n,
                            (x * 3n + 1n) % 1000003n, ((x - 5n) / 3n & 255n) ^ 9n | 2n];
                  }
                  return [2147483647n, -2147483648n, 0n, 1n << 130n, -(1n << 130n)]
                    .map(calculate).join(';');
                })()""", """
                (x => [(x + 1n) ** 2n, (x * 5n) << 3n, x * 3n + 4n * 5n, x + 1n < 7n].join())(4n)""");
    }

    @Test
    public void testBigIntLiteralFallbacks() {
        assertStringWithJavet("""
                (() => {
                  let calls = 0;
                  function add(x) { return x + 3n + 1n; }
                  const obj = { valueOf() { calls++; return 4n; } };
                  const out = [add(4n), add('a'), add(obj), calls];
                  try { add(4); } catch (e) { out.push(e.name); }
                  try { add({ valueOf() { throw 'conversion'; } }); } catch (e) { out.push(e); }
                  return out.join();
                })()""", """
                (x => {
                  const out = [];
                  try { out.push(x / 0n); } catch (e) { out.push(e.name); }
                  try { out.push((x * 3n + 1n) % 0n); } catch (e) { out.push(e.name); }
                  try { out.push((x - 1n) / 0n); } catch (e) { out.push(e.name); }
                  return out.concat(x * 3n + 1n).join();
                })(7n)""");
    }

    @Test
    public void testBigIntLiteralPromotionWithinChain() {
        assertStringWithJavet("""
                (() => {
                  function calculate(x) {
                    return [
                      (x + 1n) * 2147483647n * 7n - 2n,
                      (x - 1n) * 2147483647n % 101n + 4n,
                      ((x * 3n + 2n) / 5n ^ 13n) & 255n,
                      ((x | 1n) - 7n) % 17n,
                      x * 2n + 1n < 10n
                    ].join();
                  }
                  return [-2147483648n, 2147483647n, 1n, -5n, -(1n << 63n), 1n << 100n]
                    .map(calculate).join(';');
                })()
                """);
    }

    @Test
    public void testBitwiseLiteralChains() {
        assertStringWithJavet("""
                (() => {
                  function calculate(x, y, z) {
                    return [(x + (y ^ (z >> 3))) | 0, (x - (y << 33)) & 255,
                            (x * (z ^ 17)) | 9, (x + (z >> 0)) | 0, (z >> 5) & 7,
                            1 + ((x + (y ^ 1)) & 255), ((x + (y >> 1)) | 2) & 15,
                            (x + (z ^ 3)) + 4, (x + (z ^ 5)) ^ 7,
                            x - (y * (z >> 2)), x | (y & (z ^ 3)), x << (y >> (z ^ -1)),
                            Object.is(x * (z >> 2), -0)];
                  }
                  return [[2147483647, 33, -1], [2147483648, -2147483648, 4294967297],
                          [9007199254740991, 23, 45], [-0, 0, -0], [-4.25, 1.5, 2.75],
                          [Infinity, NaN, -Infinity]].map(([x, y, z]) => calculate(x, y, z).join()).join(';');
                })()""", """
                (() => {
                  const log = [];
                  function masked(x, y) { return (x + (y >> 1)) & 255; }
                  const left = { valueOf() { log.push('left'); return 3; } };
                  const right = { valueOf() { log.push('right'); return 8; } };
                  log.push(masked(left, 4), masked(left, right), masked('1', 6));
                  try { masked(1n, 2); } catch (e) { log.push(e.name); }
                  try { masked(left, 1n); } catch (e) { log.push(e.name); }
                  log.push(masked(260, 3));
                  return log.join();
                })()""");
    }

    @Test
    public void testCachedMethodReceiverOrder() {
        assertStringWithJavet("""
                (() => {
                  const prototype = { f(n) { return this.value + n; } };
                  const a = Object.create(prototype);
                  a.value = 11;
                  function call(o, argument) { return o.f(argument()); }
                  const values = [call(a, () => 1), call(a, () => {
                    prototype.f = function(n) { return this.value - n; };
                    return 2;
                  }), call(a, () => 3)];
                  let gets = 0;
                  Object.defineProperty(prototype, 'f', {
                    get() { gets++; return function(n) { return this.value * n; }; }
                  });
                  values.push(call(a, () => 4), gets);
                  return values.join();
                })()""", """
                (() => {
                  const a = { value: 7, f(x) { return x * this.value; } };
                  function read(o) { return [o.f?.(2), o.f(...[3]), ++o.value, o.f(4)].join(); }
                  return [read(a), read(a), 'abc'.charAt(2)].join('/');
                })()""");
    }

    @Test
    public void testCachedMethodRequiresReceiverSlot() {
        // Catch marker, receiver and method need three stack slots even when the lookup hits the cache.
        for (int slots : new int[]{2, 3}) {
            try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(slots));
                    var limited = runtime.createContext()) {
                JSValue result = limited.eval("""
                        (() => {
                          const a = [];
                          try { return a.push(); }
                          catch (e) { return e.name; }
                        })()
                        """);
                if (slots == 2) {
                    assertThat(result.toJavaObject()).isEqualTo("RangeError");
                } else {
                    assertNumberValue(result, 0);
                }
            }
        }
    }

    @Test
    public void testCallsBetweenBytecodeFunctions() {
        // A direct call returns its value, throws to the caller's handler, and binds this as the callee's mode says.
        assertIntegerWithJavet("""
                (() => {
                  function fib(n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); }
                  return fib(20);
                })()""");
        assertStringWithJavet("""
                (() => {
                  function fail() { throw new RangeError('deep'); }
                  try {
                    fail();
                    return 'no error';
                  } catch (e) {
                    return e.name + ': ' + e.message;
                  }
                })()""", """
                (() => {
                  function sloppyThis() { return typeof this; }
                  const holder = { method: sloppyThis };
                  return sloppyThis() + ' ' + holder.method() + ' ' + sloppyThis.call('text');
                })()""", """
                (() => {
                  class Point {}
                  try {
                    Point();
                    return 'called';
                  } catch (e) {
                    return e.name;
                  }
                })()""");
    }

    @Test
    public void testCapturedArrayFieldNeedsIntermediateStackSpace() {
        for (int slots : new int[]{4, 5}) {
            try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(slots));
                    var limited = runtime.createContext()) {
                JSValue result = limited.eval("""
                        (() => {
                          const rows = [{x: 7}, {x: 8}];
                          return function read(i) {
                            try { return 1 + rows[i & 1].x; }
                            catch (e) { return e.name; }
                          };
                        })()(3)
                        """);
                if (slots == 4) {
                    assertThat(result.toJavaObject()).isEqualTo("RangeError");
                } else {
                    assertNumberValue(result, 9);
                }
            }
        }
    }

    @Test
    public void testCapturedVariableEvalDeclaredAgain() {
        // In sloppy code the eval declares a var of the inner function that the captured name then denotes.
        assertStringWithJavet("""
                (function outer() {
                  var x = 1;
                  const inner = (function () {
                    eval('var x = 2');
                    x++;
                    return x;
                  })();
                  return inner + ' ' + x;
                })()""");
    }

    @Test
    public void testCheckedLocalsInTheirTemporalDeadZone() {
        // The checked forms leave a binding in its temporal dead zone to the handler, which throws.
        assertStringWithJavet("""
                (() => {
                  const read = () => value;
                  let result;
                  try {
                    read();
                  } catch (e) {
                    result = e.name;
                  }
                  let value = 1;
                  return result + ' ' + read();
                })()""", """
                (() => {
                  const write = () => { value = 2; };
                  let result;
                  try {
                    write();
                  } catch (e) {
                    result = e.name;
                  }
                  let value = 1;
                  write();
                  return result + ' ' + value;
                })()""");
    }

    @Test
    public void testCountedLoopBounds() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  function append(n) {
                    const a = [];
                    for (let i = 0; i < n; i++) a.push(i);
                    return a.join();
                  }
                  log.push(append(4), append(0), append(2.5), append(NaN));
                  let calls = 0;
                  log.push(append({ valueOf() { calls++; return 3; } }), calls);
                  let limit = 5;
                  for (let i = 0; i < limit; i++) {
                    if (i === 1) limit = 2;
                    log.push(i);
                  }
                  for (let j = 0; j <= limit; j++) log.push(j);
                  for (let k = 0; k < 2; k++) log.push(k);
                  return log.join('|');
                })()""");
    }

    @Test
    public void testDenseReadRequiresSpaceForTheIndexLiteral() {
        // A catch marker, 1, the array and i fill four slots. PUSH_I32 still needs the fifth slot.
        for (int slots : new int[]{4, 5}) {
            try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(slots));
                    var limited = runtime.createContext()) {
                JSValue result = limited.eval("""
                        (() => {
                          const a = [7, 8], i = 1;
                          try { return 1 + a[i & 1]; }
                          catch (e) { return e.name; }
                        })()
                        """);
                if (slots == 4) {
                    assertThat(result.toJavaObject()).isEqualTo("RangeError");
                } else {
                    assertNumberValue(result, 9);
                }
            }
        }
    }

    @Test
    public void testDestructuringAssignmentToCheckedLocal() {
        assertIntegerWithJavet("""
                (() => {
                  const read = () => [first, second];
                  let first = 0;
                  let second = 0;
                  [first, second] = [3, 4];
                  return first * 10 + second + read().length;
                })()""");
    }

    @Test
    public void testLoopsThatBranchBackward() {
        // A backward branch that tests a value, and one that a comparison feeds.
        assertIntegerWithJavet("""
                (() => {
                  let n = 1000;
                  let count = 0;
                  do {
                    count++;
                  } while (--n);
                  return count;
                })()""", """
                (() => {
                  let i = 0;
                  do {
                    i++;
                  } while (i < 1000);
                  return i;
                })()""");
    }

    @Test
    public void testNestedCatchExits() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  for (let i = 0; i < 6; ++i) {
                    try {
                      try {
                        if (i & 1) throw i;
                        log.push('ok' + i);
                      } catch (e) {
                        log.push('inner' + e);
                      }
                      if (i === 2 || i === 3) throw i;
                    } catch (e) {
                      log.push('outer' + e);
                    } finally {
                      log.push('finally' + i);
                    }
                  }
                  return log.join();
                })()""", """
                (() => {
                  function* values() {
                    try {
                      try { yield 'open'; } catch (e) { yield 'caught'; }
                    } finally {
                      yield 'closed';
                    }
                  }
                  const it = values();
                  return [it.next().value, it.return('done').value, it.next().value].join();
                })()""");
    }

    @Test
    public void testNumericLiteralChains() {
        assertStringWithJavet("""
                (() => {
                  function calculate(x, y) {
                    return [x + 1, x - 1, x * 31, x - (y - 7), x * (y + 1),
                            (x + y) & 255, (x + y) | 0, (x + y) ^ 1, (x + y) * 2,
                            x + y * 0.125, x * 0.999 + y * 0.001, x | (y * 1.5), x << 33.25,
                            x + ((y * 31) ^ (y >> 3)), (x + (y ^ 255)) | 0,
                            x & (y | 1), x & (y << 1), x | (y >> 1), x - (y ^ 1), x * (y ^ 1),
                            x << (y ^ 31), x >> (y << 1), x >>> (y & 31), x >>> (y - 1), x >>> (y ^ 2)]
                      .map(n => Object.is(n, -0) ? '-0' : String(n)).join();
                  }
                  return [[2147483647, 33], [-2147483648, -1], [4294967297, 0],
                          [9007199254740991, 2147483647], [-0, 0], [-3.5, 2.75],
                          [Infinity, NaN], [NaN, -Infinity]].map(([x, y]) => calculate(x, y)).join(';');
                })()""");
    }

    @Test
    public void testNumericLiteralFallbacks() {
        assertStringWithJavet("""
                (() => {
                  function add(a, b) { return a + (b << 3); }
                  const log = [];
                  const left = { valueOf() { log.push('left'); return 4; } };
                  const right = { valueOf() { log.push('right'); return 2; } };
                  function scale(a, b) { return a + b * 0.125; }
                  log.push(scale(left, 2), scale('str', 2), scale(left, right));
                  log.push(add(5, 2), add(left, 2), add(left, right), add('str', 2));
                  try { add(1n, 2); } catch (e) { log.push(e.name); }
                  try { add(left, 2n); } catch (e) { log.push(e.name); }
                  try { add({ valueOf() { throw 'stop'; } }, 2); } catch (e) { log.push(e); }
                  return log.concat(add(1, 3)).join();
                })()""");
    }

    @Test
    public void testOperandStackGrowsWhenAPushFindsItFull() {
        // Each level keeps operands on the stack across the recursive call, so the stack outgrows its first
        // allocation in the middle of a push.
        assertIntegerWithJavet("""
                (() => {
                  function depth(n) {
                    return n === 0 ? 0 : 1 + (n + n - n - n + depth(n - 1));
                  }
                  return depth(3000);
                })()""");
    }

    @Test
    public void testOperandStackOverflowRaisesRangeError() {
        JSRuntimeOptions options = new JSRuntimeOptions().setMaxOperandStackSize(64);
        try (JSRuntime runtime = new JSRuntime(options); var context = runtime.createContext()) {
            JSValue value = context.eval("""
                    (() => {
                      function depth(n) { return n === 0 ? 0 : 1 + depth(n - 1); }
                      try {
                        return String(depth(100));
                      } catch (e) {
                        return e.name;
                      }
                    })()""");
            assertThat(value.toJavaObject()).isEqualTo("RangeError");
        }
    }

    @Test
    public void testProtectedNumericExpressions() {
        assertStringWithJavet("""
                (() => {
                  function update(x, y) {
                    try {
                      x = ((x + y) * 3) | 0;
                    } catch (e) {
                      return e.name;
                    }
                    return x;
                  }
                  let calls = 0;
                  const value = { valueOf() { ++calls; throw new RangeError(); } };
                  const results = [1, 2147483647, -2147483648, 1.5, Infinity, NaN, '3', 4n, value, 2]
                    .map(y => update(6, y));
                  return results.join() + ' ' + calls;
                })()""", """
                (() => {
                  let x = 1;
                  try {
                    x = x + 3;
                    throw x;
                  } catch (e) {
                    x += e;
                  } finally {
                    x *= 2;
                  }
                  return String(x);
                })()""", """
                (() => {
                  const log = [];
                  let x = 3;
                  try { x = x + y; } catch (e) { log.push(e.name); }
                  try { y = x * 2; } catch (e) { log.push(e.name); }
                  let y = 4;
                  return [x, y, ...log].join();
                })()""");
    }

    @Test
    public void testStringSwitchCases() {
        assertStringWithJavet("""
                (() => {
                  function choose(value) {
                    let result = '';
                    switch (value) {
                      case 'Aa': result += 'first'; break;
                      case 'BB': result += 'second';
                      default: result += 'default'; break;
                      case 'Aa': result += 'duplicate'; break;
                      case '': result += 'empty'; break;
                      case 'x\\0y': result += 'nul'; break;
                      case '😀': result += 'pair'; break;
                      case '\\uD800': result += 'single'; break;
                    }
                    return result;
                  }
                  return [['A', 'a'].join(''), 'BB', '', 'x\\0y', 'x\\0z', '😀', '\\uD800', '\\uD801',
                          new String('Aa'), Symbol('BB'), {toString() { throw 1; }}].map(choose).join();
                })()""");
    }

    @Test
    public void testStringSwitchComputedCases() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  function label(value) {
                    log.push(value);
                    if (value === 'throw') throw new Error(value);
                    return value;
                  }
                  for (const value of ['one', 'two', 'three', 1.5, 'four', 'five', 'other']) {
                    try {
                      switch (value) {
                        case 'one': log.push(1); break;
                        case 'two': log.push(2); break;
                        case 1.5: log.push('number'); break;
                        case label('three'): log.push(3); break;
                        case 'four': log.push(4); break;
                        case 'fi' + label('ve'): log.push(5); break;
                        case label('throw'): break;
                      }
                    } catch (e) { log.push(e.message); }
                  }
                  return log.join();
                })()""");
    }

    @Test
    public void testStringSwitchConcatenatedStrings() {
        assertStringWithJavet("""
                (() => {
                  const prefix = 'ab'.repeat(150);
                  const choose = new Function('s', `switch (s) {
                    case 'short': return 1;
                    case '${prefix}x': return 2;
                    case '${prefix}y': return 3;
                    default: return 4;
                  }`);
                  return ['x', 'y', 'z'].map(end => choose(prefix + end)).join();
                })()""");
    }

    @Test
    public void testStringSwitchRequiresSpaceForBothPushes() {
        // The catch marker and discriminant take two slots, then DUP and the case literal need one each.
        for (int slots : new int[]{2, 3, 4}) {
            try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(slots));
                    var limited = runtime.createContext()) {
                JSValue result = limited.eval("""
                        (() => {
                          try {
                            switch ('second') {
                              case 'first': return 'first';
                              case 'second': return 'second';
                            }
                          } catch (e) { return e.name; }
                        })()
                        """);
                assertThat(result.toJavaObject()).isEqualTo(slots < 4 ? "RangeError" : "second");
            }
        }
    }
}
