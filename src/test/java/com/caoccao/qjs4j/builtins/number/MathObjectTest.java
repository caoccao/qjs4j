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

package com.caoccao.qjs4j.builtins.number;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

/**
 * Unit tests for Math object methods.
 */
public class MathObjectTest extends BaseJavetTest {

    private void assertMath(JSNativeCallback operation, double expected, double... inputs) {
        JSValue value = callFunction(operation, numberArgs(inputs));
        if (Double.isNaN(expected)) {
            assertThat(value.asNumber().orElseThrow().value()).isNaN();
        } else {
            assertNumberValue(value, expected);
        }
    }

    private void assertMathClose(JSNativeCallback operation, double expected, double... inputs) {
        assertThat(callFunction(operation, numberArgs(inputs)).asNumber().map(JSNumber::value).orElseThrow())
                .isCloseTo(expected, offset(1e-10));
    }

    @Test
    public void testAbs() {
        // Normal case: positive number
        assertMath(MathObject::abs, 5.5, 5.5);

        // Normal case: negative number
        assertMath(MathObject::abs, 3.7, -3.7);

        // Normal case: zero
        assertMath(MathObject::abs, 0.0, 0);

        // Normal case: NaN
        assertMath(MathObject::abs, Double.NaN, Double.NaN);

        // Normal case: Infinity
        assertMath(MathObject::abs, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY);

        // Edge case: no arguments
        assertMath(MathObject::abs, Double.NaN);

        // Edge case: string coercion
        assertNumberValue(callFunction(MathObject::abs, "-42"), 42.0);
    }

    @Test
    public void testAdd() {
        assertIntegerWithJavet("1 + 1", "var a = 1; var b = 2; a + b");
        assertDoubleWithJavet("2**32 + 2**32");
    }

    @Test
    public void testCbrt() {
        // Normal case: perfect cube
        assertMath(MathObject::cbrt, 2.0, 8);

        // Normal case: negative perfect cube
        assertMath(MathObject::cbrt, -2.0, -8);

        // Normal case: non-perfect cube
        assertMath(MathObject::cbrt, Math.cbrt(3), 3);

        // Edge case: no arguments
        assertMath(MathObject::cbrt, Double.NaN);
    }

    @Test
    public void testCeil() {
        // Normal case: positive number
        assertMath(MathObject::ceil, 5.0, 4.2);

        // Normal case: negative number
        assertMath(MathObject::ceil, -4.0, -4.2);

        // Normal case: integer
        assertMath(MathObject::ceil, 3.0, 3.0);

        // Normal case: NaN
        assertMath(MathObject::ceil, Double.NaN, Double.NaN);

        // Edge case: no arguments
        assertMath(MathObject::ceil, Double.NaN);
    }

    @Test
    public void testConstants() {
        // Test that constants are accessible (though they're not methods, they're static fields)
        // These would typically be tested through property access on the Math object,
        // but we can verify they exist and have correct values
        assertThat(MathObject.E).isCloseTo(Math.E, offset(1e-15));
        assertThat(MathObject.PI).isCloseTo(Math.PI, offset(1e-15));
        assertThat(MathObject.SQRT2).isCloseTo(Math.sqrt(2), offset(1e-15));
        assertThat(MathObject.SQRT1_2).isCloseTo(Math.sqrt(0.5), offset(1e-15));
    }

    @Test
    public void testDivide() {
        assertIntegerWithJavet("1 / 1");
        assertDoubleWithJavet("var a = 1; var b = 2; a / b", "-2 / -3", "1 / 0", "Infinity / -Infinity");
    }

    @Test
    public void testExponentialAndLogarithmicFunctions() {
        // Test exp, log, log10, log2
        assertMathClose(MathObject::exp, 1.0, 0);

        assertMathClose(MathObject::log, 0.0, 1);

        assertMathClose(MathObject::log10, 1.0, 10);

        assertMathClose(MathObject::log2, 1.0, 2);

        // Test expm1, log1p
        assertMathClose(MathObject::expm1, 0.0, 0);

        assertMathClose(MathObject::log1p, 0.0, 0);

        // Edge case: no arguments
        assertMath(MathObject::exp, Double.NaN);
    }

    @Test
    public void testF16Round() {
        assertEvalJavaValue("typeof Math.f16round", "function");
        assertEvalJavaValue("Math.f16round.length", 1.0);
        assertEvalJavaValue("Math.f16round(1.337)", 1.3369140625);
        assertEvalJavaValue("Object.is(Math.f16round(-0), -0)", true);
        assertEvalJavaValue("Math.f16round(Infinity)", Double.POSITIVE_INFINITY);
    }

    @Test
    public void testFloor() {
        // Normal case: positive number
        assertMath(MathObject::floor, 4.0, 4.9);

        // Normal case: negative number
        assertMath(MathObject::floor, -5.0, -4.1);

        // Normal case: integer
        assertMath(MathObject::floor, 7.0, 7.0);

        // Normal case: NaN
        assertMath(MathObject::floor, Double.NaN, Double.NaN);

        // Edge case: no arguments
        assertMath(MathObject::floor, Double.NaN);
    }

    @Test
    public void testHyperbolicFunctions() {
        // Test sinh, cosh, tanh
        assertMathClose(MathObject::sinh, 0.0, 0);

        assertMathClose(MathObject::cosh, 1.0, 0);

        assertMathClose(MathObject::tanh, 0.0, 0);

        // Edge case: no arguments
        assertMath(MathObject::sinh, Double.NaN);
    }

    @Test
    public void testInverseHyperbolicFunctions() {
        // Test asinh, acosh, atanh
        assertMathClose(MathObject::asinh, 0.0, 0);

        assertMathClose(MathObject::acosh, 0.0, 1);

        assertMathClose(MathObject::atanh, 0.0, 0);

        // Edge case: no arguments
        assertMath(MathObject::asinh, Double.NaN);
    }

    @Test
    public void testInverseTrigonometricFunctions() {
        // Test asin, acos, atan
        assertMathClose(MathObject::asin, 0.0, 0);

        assertMathClose(MathObject::acos, 0.0, 1);

        assertMathClose(MathObject::atan, 0.0, 0);

        // Test atan2
        assertMathClose(MathObject::atan2, 0.0, 0, 1);

        // Edge case: no arguments
        assertMath(MathObject::asin, Double.NaN);
    }

    @Test
    public void testMathObjectRegistration() {
        assertBooleanWithJavet("""
                (() => {
                  const piDesc = Object.getOwnPropertyDescriptor(Math, 'PI');
                  const absDesc = Object.getOwnPropertyDescriptor(Math, 'abs');
                  const tagDesc = Object.getOwnPropertyDescriptor(Math, Symbol.toStringTag);
                  return Object.keys(Math).length === 0
                    && piDesc.writable === false
                    && piDesc.enumerable === false
                    && piDesc.configurable === false
                    && typeof piDesc.value === 'number'
                    && absDesc.writable === true
                    && absDesc.enumerable === false
                    && absDesc.configurable === true
                    && typeof absDesc.value === 'function'
                    && tagDesc.value === 'Math'
                    && tagDesc.writable === false
                    && tagDesc.enumerable === false
                    && tagDesc.configurable === true;
                })()
                """);
    }

    @Test
    public void testMax() {
        // Normal case: multiple numbers
        assertMath(MathObject::max, 5.0, 1, 5, 3);

        // Normal case: single number
        assertMath(MathObject::max, 42.0, 42);

        // Normal case: with NaN
        assertMath(MathObject::max, Double.NaN, 1, Double.NaN, 3);

        // Normal case: negative numbers
        assertMath(MathObject::max, -1.0, -5, -1, -10);

        // Edge case: no arguments
        assertMath(MathObject::max, Double.NEGATIVE_INFINITY);
    }

    @Test
    public void testMin() {
        // Normal case: multiple numbers
        assertMath(MathObject::min, 1.0, 1, 5, 3);

        // Normal case: single number
        assertMath(MathObject::min, 42.0, 42);

        // Normal case: with NaN
        assertMath(MathObject::min, Double.NaN, 1, Double.NaN, 3);

        // Normal case: negative numbers
        assertMath(MathObject::min, -10.0, -5, -1, -10);

        // Edge case: no arguments
        assertMath(MathObject::min, Double.POSITIVE_INFINITY);
    }

    @Test
    public void testMultiply() {
        assertIntegerWithJavet("1 * 1", "var a = 1; var b = 2; a * b", "-2 * -3");
    }

    @Test
    public void testPow() {
        // Normal case: positive base, positive exponent
        assertMath(MathObject::pow, 8.0, 2, 3);

        // Normal case: base 0, positive exponent
        assertMath(MathObject::pow, 0.0, 0, 5);

        // Normal case: negative base, integer exponent
        assertMath(MathObject::pow, -8.0, -2, 3);

        // Normal case: fractional exponent
        assertMath(MathObject::pow, 2.0, 4, 0.5);

        // Edge case: no base
        assertMath(MathObject::pow, Double.NaN, 2);

        // Edge case: no arguments
        assertMath(MathObject::pow, Double.NaN);
    }

    @Test
    public void testRandom() {
        // Normal case: random number
        var randomMethod = builtin(MathObject::random);
        JSValue result = randomMethod.call();
        double randomValue = result.asNumber().map(JSNumber::value).orElseThrow();
        assertThat(randomValue >= 0.0 && randomValue < 1.0).isTrue();

        // Edge case: with arguments (should ignore them)
        randomValue = randomMethod.call(42).asNumber().map(JSNumber::value).orElseThrow();
        assertThat(randomValue >= 0.0 && randomValue < 1.0).isTrue();
    }

    @Test
    public void testRound() {
        // Normal case: round up
        assertMath(MathObject::round, 5.0, 4.5);

        // Normal case: round down
        assertMath(MathObject::round, 4.0, 4.4);

        // Normal case: negative number
        assertMath(MathObject::round, -4.0, -4.5);

        // Normal case: NaN
        assertMath(MathObject::round, Double.NaN, Double.NaN);

        // Edge case: no arguments
        assertMath(MathObject::round, Double.NaN);
    }

    @Test
    public void testRoundAndFroundEdgeCases() {
        assertBooleanWithJavet("Object.is(Math.round(-0.5), -0)", "Object.is(Math.round(-0.1), -0)",
                "Math.round(-1.5) === -1", "Math.round(0.5) === 1", "Object.is(Math.fround(-0), -0)",
                "Math.fround(1.337) === 1.3370000123977661", "Math.hypot(NaN, Infinity) === Infinity");
    }

    @Test
    public void testSign() {
        // Normal case: positive number
        assertMath(MathObject::sign, 1.0, 5);

        // Normal case: negative number
        assertMath(MathObject::sign, -1.0, -3);

        // Normal case: zero
        assertMath(MathObject::sign, 0.0, 0);

        // Normal case: negative zero
        assertMath(MathObject::sign, -0.0, -0.0);

        // Normal case: NaN
        assertMath(MathObject::sign, Double.NaN, Double.NaN);

        // Edge case: no arguments
        assertMath(MathObject::sign, Double.NaN);
    }

    @Test
    public void testSpecializedFunctions() {
        // Test clz32
        assertMath(MathObject::clz32, 31.0, 1);

        // Test fround
        assertThat(callFunction(MathObject::fround, 1.5).asNumber().map(JSNumber::value).orElseThrow()).isCloseTo(1.5,
                offset(1e-6));

        // Test hypot
        assertMathClose(MathObject::hypot, 5.0, 3, 4);

        // Test imul
        assertMath(MathObject::imul, 6.0, 2, 3);

        // Edge case: no arguments
        assertMath(MathObject::clz32, 32.0);
    }

    @Test
    public void testSqrt() {
        // Normal case: perfect square
        assertMath(MathObject::sqrt, 3.0, 9);

        // Normal case: non-perfect square
        assertMath(MathObject::sqrt, Math.sqrt(2), 2);

        // Normal case: zero
        assertMath(MathObject::sqrt, 0.0, 0);

        // Normal case: negative number
        assertMath(MathObject::sqrt, Double.NaN, -1);

        // Edge case: no arguments
        assertMath(MathObject::sqrt, Double.NaN);
    }

    @Test
    public void testSubtract() {
        assertIntegerWithJavet("1 - 1", "var a = 1; var b = 2; a - b", "2**32 - 2**32");
    }

    @Test
    public void testSumPrecise() {
        assertEvalJavaValue("typeof Math.sumPrecise", "function");
        assertEvalJavaValue("Math.sumPrecise.length", 1.0);
        assertEvalJavaValue("Math.sumPrecise([1e100, 1, -1e100])", 1.0);
        assertEvalJavaValue("Object.is(Math.sumPrecise([]), -0)", true);
        assertEvalJavaValue("Object.is(Math.sumPrecise([0]), +0)", true);
        assertEvalJavaValue("Object.is(Math.sumPrecise([-0]), -0)", true);
        assertEvalJavaValue("Number.isNaN(Math.sumPrecise([Infinity, -Infinity]))", true);
        assertEvalJavaValue("""
                (() => {
                  const iterable = {
                    [Symbol.iterator]() {
                      const iterator = {
                        i: 0,
                        closed: 0,
                        next: function () {
                          if (this.i === 0) {
                            this.i++;
                            return { value: 1, done: false };
                          }
                          if (this.i === 1) {
                            this.i++;
                            return { value: 'x', done: false };
                          }
                          return { value: undefined, done: true };
                        },
                        \u0072eturn: function () {
                          this.closed++;
                          return { done: true };
                        }
                      };
                      this.iteratorRef = iterator;
                      return iterator;
                    }
                  };
                  try {
                    Math.sumPrecise(iterable);
                    return false;
                  } catch (e) {
                    const it = iterable.iteratorRef;
                    return e instanceof TypeError
                      && it
                      && typeof it.return === 'function'
                      && it.closed === 1;
                  }
                })()
                """, true);
    }

    @Test
    public void testSumPreciseIteratesThroughTheProtocol() {
        // Javet's V8 has no Math.sumPrecise; the expected values are V8's with --js-sum-precise. The scripts share a
        // context, so each restores what it replaces.
        assertEvalJavaValue("""
                (() => {
                  const original = String.prototype[Symbol.iterator];
                  String.prototype[Symbol.iterator] = function* () { yield 1; yield 2; };
                  try {
                    return Math.sumPrecise('ab');
                  } finally {
                    String.prototype[Symbol.iterator] = original;
                  }
                })()""", 3.0);
        assertEvalJavaValue("""
                (() => {
                  const iterator = [1, 2].values();
                  let steps = 0;
                  iterator.next = () => (steps++ ? { done: true } : { value: 5, done: false });
                  return Math.sumPrecise(iterator);
                })()""", 5.0);
        assertEvalJavaValue("""
                (() => {
                  const iterator = (function* () { yield 1; yield 2; })();
                  let steps = 0;
                  iterator.next = () => (steps++ ? { done: true } : { value: 5, done: false });
                  return Math.sumPrecise(iterator);
                })()""", 5.0);
        assertEvalJavaValue("""
                (() => {
                  const prototype = Object.getPrototypeOf([].values());
                  const next = prototype.next;
                  prototype.next = function () {
                    const result = next.call(this);
                    if (!result.done) result.value *= 10;
                    return result;
                  };
                  try {
                    return Math.sumPrecise([1, 2]);
                  } finally {
                    prototype.next = next;
                  }
                })()""", 30.0);
        assertEvalJavaValue(
                """
                        (() => {
                          let reads = 0;
                          const sum = Math.sumPrecise({ [Symbol.iterator]() {
                            let i = 0;
                            return { get next() { reads++; return () => (i < 3 ? { value: i++, done: false } : { done: true }); } };
                          } });
                          return sum + ' ' + reads;
                        })()""",
                "3 1");
        assertEvalJavaValue("""
                (() => {
                  try {
                    Math.sumPrecise({ [Symbol.iterator]() { return { next: 1 }; } });
                  } catch (e) {
                    return e.constructor.name + ': ' + e.message;
                  }
                })()""", "TypeError: number 1 is not a function");
        assertEvalJavaValue(
                """
                        (() => {
                          try {
                            Math.sumPrecise({ [Symbol.iterator]() { return { next() { return { get done() { throw new Error('done'); } }; } }; } });
                          } catch (e) {
                            return e.constructor.name + ': ' + e.message;
                          }
                        })()""",
                "Error: done");
        // A step that fails leaves the iterator open; a value that is not a number closes it, and its TypeError wins.
        assertEvalJavaValue("""
                (() => {
                  let closed = 0;
                  try {
                    Math.sumPrecise({ [Symbol.iterator]() {
                      return { next() { return { done: false, get value() { throw new Error('value'); } }; },
                        return() { closed++; return {}; } };
                    } });
                  } catch (e) {
                    return e.message + ' ' + closed;
                  }
                })()""", "value 0");
        assertEvalJavaValue("""
                (() => {
                  let closed = 0;
                  try {
                    Math.sumPrecise({ [Symbol.iterator]() {
                      return { next() { return { value: 'x', done: false }; },
                        return() { closed++; throw new Error('return'); } };
                    } });
                  } catch (e) {
                    return e.constructor.name + ' ' + closed;
                  }
                })()""", "TypeError 1");
    }

    @Test
    public void testTrigonometricFunctions() {
        // Test sin, cos, tan with common values
        assertMathClose(MathObject::sin, 0.0, 0);

        assertMathClose(MathObject::cos, 1.0, 0);

        assertMathClose(MathObject::tan, 0.0, 0);

        // Test with PI/2
        assertThat(callFunction(MathObject::sin, Math.PI / 2).asNumber().map(JSNumber::value).orElseThrow())
                .isCloseTo(1.0, offset(1e-10));

        // Edge case: no arguments
        assertMath(MathObject::sin, Double.NaN);
    }

    @Test
    public void testTrunc() {
        // Normal case: positive number
        assertMath(MathObject::trunc, 4.0, 4.9);

        // Normal case: negative number
        assertMath(MathObject::trunc, -4.0, -4.9);

        // Normal case: integer
        assertMath(MathObject::trunc, 7.0, 7.0);

        // Normal case: NaN
        assertMath(MathObject::trunc, Double.NaN, Double.NaN);

        // Normal case: Infinity
        assertMath(MathObject::trunc, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);

        // Edge case: no arguments
        assertMath(MathObject::trunc, Double.NaN);
    }

    @Test
    public void testUnaryCalleeIdentity() {
        assertStringWithJavet("""
                (() => {
                  const original = Object.getOwnPropertyDescriptor(Math, 'sqrt');
                  const sqrt = Math.sqrt;
                  const log = [];
                  function read(x) { return Math.sqrt(x); }
                  try {
                    log.push(read(9));
                    Math.sqrt = function sqrt(n) { return this === Math ? n + 1 : -1; };
                    log.push(read(9), sqrt(9));
                    Math.sqrt = new Proxy(sqrt, { apply(fn, receiver, args) { return args[0] * 2; } });
                    log.push(read(9));
                    Object.defineProperty(Math, 'sqrt', {
                      get() { log.push('get'); return Math.floor; }
                    });
                    return log.concat(read(4.5), ({ f: sqrt }).f(25)).join();
                  } finally {
                    Object.defineProperty(Math, 'sqrt', original);
                  }
                })()
                """);
    }

    @Test
    public void testUnaryCoercionAndArity() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const x = { valueOf() { log.push('convert'); return Math.sqrt(81); } };
                  const bad = { valueOf() { throw this; } };
                  log.push(Math.sqrt(), Math.sqrt(x), Math.sqrt('25'), Math.floor(2.5, log.push('extra')));
                  try { Math.sqrt(bad); } catch (e) { log.push(e === bad); }
                  for (const value of [1n, Symbol()]) {
                    try { Math.floor(value); } catch (e) { log.push(e.name); }
                  }
                  return log.concat(1 + Math.floor(Math.sqrt(36))).join();
                })()
                """);
    }

    @Test
    public void testUnaryComposition() {
        assertStringWithJavet("""
                (() => {
                  const {sqrt, floor} = Math;
                  const o = {f: Math.sign, g: Math.ceil};
                  const results = [-0, 0, 2, 9, Infinity, NaN, -1].map(x => {
                    const value = o.f(o.g(sqrt(x)));
                    return [floor(sqrt(x)), 1 / value, 2 - 3 * floor(sqrt(x)), 5 | floor(sqrt(x))];
                  });
                  return results.join();
                })()
                """, """
                (() => {
                  const log = [];
                  const o = { f: Math.ceil };
                  function run(x) { return o.f(Math.sqrt(x)); }
                  log.push(run(2));
                  const input = {valueOf() { o.f = x => x + 1; return 16; }};
                  log.push(run(input), run(16));
                  o.f = new Proxy(Math.floor, {
                    apply(f, self, args) { log.push(self === o, args.length); return args[0]; }
                  });
                  log.push(run(6.25));
                  o.f = null;
                  try { run(9); } catch (e) { log.push(e.name); }
                  const left = {valueOf() { log.push('left'); return 'x'; }};
                  log.push(left + Math.ceil(Math.sqrt(6)), Math.max(12, Math.sqrt(81)));
                  return log.join();
                })()
                """);
    }

    @Test
    public void testUnaryNativeDispatch() {
        JSNumber argument = JSNumber.of(9);
        JSNativeFunction sqrt = (JSNativeFunction) context.eval("Math.sqrt");
        assertNumberValue(sqrt.tryCallUnary(context, JSUndefined.INSTANCE, argument), 3);
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(sqrt.tryCallUnary(foreign, JSUndefined.INSTANCE, argument)).isNull();
            foreign.getGlobalObject().set("sqrt", sqrt);
            assertNumberValue(foreign.eval("sqrt(9)"), 3);
            assertNumberValue(foreign.eval("sqrt(Math.abs(-16))"), 4);
        }
        var calls = new ArrayList<JSValue[]>();
        JSNativeFunction replacement = new JSNativeFunction(context, "sqrt", 1, (cx, receiver, args) -> {
            calls.add(args);
            return args[0];
        });
        assertThat(replacement.tryCallUnary(context, JSUndefined.INSTANCE, argument)).isNull();
        context.getGlobalObject().set("sqrt", replacement);
        assertNumberValue(context.eval("sqrt(9) + sqrt(16)"), 25);
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0)).containsExactly(JSNumber.of(9));
        assertThat(calls.get(1)).containsExactly(JSNumber.of(16));
        JSNativeFunction constructor = new JSNativeFunction(context, "sqrt", 1, MathObject.Unary.SQRT, true, true);
        assertThat(constructor.tryCallUnary(context, JSUndefined.INSTANCE, argument)).isNull();
        JSNativeFunction tagged = new JSNativeFunction(context, "sqrt", 1, MathObject.Unary.SQRT);
        // The type decides what new creates. A call runs the callback, as it does for String and Number.
        tagged.setConstructorType(JSConstructorType.BIG_INT_OBJECT);
        assertNumberValue(tagged.tryCallUnary(context, JSUndefined.INSTANCE, argument), 3);
    }

    @Test
    public void testUnaryNumberArguments() {
        // Check each registration independently of the generic native call path. The last bits of
        // transcendental results can differ between Java and V8.
        assertStringWithJavet("""
                (() => {
                  const names = ['abs', 'acos', 'asin', 'atan', 'cbrt', 'ceil', 'cos', 'cosh', 'expm1',
                                 'floor', 'log', 'log1p', 'log10', 'sign', 'sin', 'sinh', 'sqrt', 'tan', 'tanh'];
                  return names.map(name => [Math[name](0.75).toFixed(8), Math[name](2.25).toFixed(8)]).join();
                })()
                """);
        assertBooleanWithJavet("""
                (() => {
                  const names = ['abs', 'acos', 'asin', 'atan', 'cbrt', 'ceil', 'cos', 'cosh', 'expm1',
                                 'floor', 'log', 'log1p', 'log10', 'sign', 'sin', 'sinh', 'sqrt', 'tan', 'tanh'];
                  for (const name of names) {
                    const fn = Math[name];
                    for (const x of [-Infinity, -2147483649, -1.5, -0, 0, Number.MIN_VALUE, 0.75,
                                     2147483648, Number.MAX_VALUE, Infinity, NaN]) {
                      if (!Object.is(fn(x), Reflect.apply(fn, null, [x]))) return false;
                    }
                  }
                  return Object.is(Math.sqrt(-0), -0) && Object.is(Math.floor(-0), -0)
                    && Number.isNaN(Math.sqrt(-1)) && Math.floor(Math.sqrt(99)) === 9;
                })()
                """);
    }
}
