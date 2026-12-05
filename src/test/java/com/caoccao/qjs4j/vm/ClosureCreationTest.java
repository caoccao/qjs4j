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
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code FCLOSURE} does per closure creation: whether the closure's body calls eval directly is decided once per
 * function template, an arrow function captures the enclosing {@code arguments} object only when something can read it,
 * and a class's private-name remap is looked up on the creating frame's own operand stack.
 */
public class ClosureCreationTest extends BaseJavetTest {
    @Test
    public void testArrowsCaptureTheArgumentsBindingOnlyWhenTheyReadIt() {
        assertStringWithJavet("""
                function f(a, b) {
                  var direct = () => arguments[0] + arguments.length;
                  var nested = () => () => arguments[1];
                  var viaEval = () => eval('arguments[0]');
                  var inDefault = (x = arguments[1]) => x;
                  a = 'changed';
                  return [direct(), nested()(), viaEval(), inDefault()].join();
                }
                function g(a) { var plain = () => a * 2; return plain() + typeof plain; }
                var o = { m() { return (() => arguments.length)(); } };
                [f(1, 2), g(21), o.m(1, 2, 3)].join('|')""", """
                'use strict';
                function f(a) { var arrow = () => arguments[0]; a = 'changed'; return arrow(); }
                function g(a) { return [1, 2].map(x => x + a).join(); }
                [f('original'), g(10)].join('|')""");

        // An arrow captures the arguments binding of the function it is in, as any other binding it reads, and only
        // then.
        JSBytecodeFunction plain = (JSBytecodeFunction) context.eval("""
                function plainOuter(a) { return () => a; }
                plainOuter(1)""");
        assertThat(plain.getCapturedVarNames()).containsExactly("a");
        JSBytecodeFunction reading = (JSBytecodeFunction) context.eval("""
                function readingOuter(a) { return () => arguments[0]; }
                readingOuter(1)""");
        assertThat(reading.getCapturedVarNames()).containsExactly("arguments");
        JSBytecodeFunction method = (JSBytecodeFunction) context.eval("""
                class Holder { m() { return () => 1; } }
                new Holder().m()""");
        assertThat(method.getCapturedVarNames()).isNull();
    }

    @Test
    public void testDirectEvalInAClosureBodyIsDetectedOncePerTemplate() {
        assertStringWithJavet("""
                function outer() {
                  var hidden = 'seen by eval';
                  var closures = [];
                  for (var i = 0; i < 3; i++) closures.push(function () { return eval('hidden'); });
                  return closures.map(c => c()).join();
                }
                outer()""");
        JSBytecodeFunction withEval = (JSBytecodeFunction) context.eval("(function () { return eval('1'); })");
        assertThat(withEval.getBytecode().hasDirectEvalCall()).isTrue();
        assertThat(withEval.getBytecode().hasDirectEvalCall()).isTrue();
        JSBytecodeFunction withoutEval = (JSBytecodeFunction) context.eval("(function () { return 'evaluate'; })");
        assertThat(withoutEval.getBytecode().hasDirectEvalCall()).isFalse();
        assertThat(withoutEval.getBytecode().hasDirectEvalCall()).isFalse();
    }

    @Test
    public void testPrivateNamesResolvePerClassEvaluation() {
        assertStringWithJavet("""
                function makeClass() {
                  return class {
                    #secret = 1;
                    static read(o) { return o.#secret; }
                    reader() { return () => this.#secret; }
                  };
                }
                var A = makeClass(), B = makeClass();
                var results = [A.read(new A()), new A().reader()()];
                try { A.read(new B()); } catch (e) { results.push(e.constructor.name); }
                results.join()""", """
                class Outer {
                  #x = 'outer';
                  static [(function () { class Inner { #x = 'inner'; static get(o) { return o.#x; } }
                    return 'key' + Inner.get(new Inner()); })()]() { return 'computed'; }
                  get(o) { return o.#x; }
                }
                [Outer.keyinner(), new Outer().get(new Outer())].join()""", """
                function deep(n) { return n === 0 ? class { #v = 'deep'; get() { return this.#v; } } : deep(n - 1); }
                new (deep(200))().get()""");
    }
}
