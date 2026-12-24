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
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An assignment to a local or captured variable reads and writes the variable's slot.
 * <p>
 * Every such assignment built a reference object — a {@code JSObject} with an accessor backed by two new native
 * functions — so {@code s += i} in a loop allocated three objects an iteration. The direct form must keep every
 * observable rule of the reference form: evaluation order, the temporal dead zone, function names, and the binding a
 * sloppy direct {@code eval} on the right-hand side must not redirect.
 */
public class DirectBindingAssignmentTest extends BaseJavetTest {
    @Test
    public void testDirectEvalKeepsReferenceSemantics() {
        // test262 S11.13.1_A6_T1 and S11.13.2_A6.*: the assignment goes to the binding resolved before the
        // right-hand side declared a nearer one. V8 assigns to the nearer one, against the specification, so these
        // are asserted directly rather than against V8.
        assertEvalText("""
                function testAssignment() {
                  var x = 0;
                  var innerX = (function () {
                    x = (eval('var x;'), 1);
                    return x;
                  })();
                  return innerX + ':' + x;
                }
                testAssignment()""", "undefined:1");
        assertEvalText("""
                function testCompound() {
                  var x = 1;
                  var innerX = (function () {
                    x += (eval('var x = 2;'), 3);
                    return x;
                  })();
                  return innerX + ':' + x;
                }
                testCompound()""", "2:4");
        assertThat(usesReferences("function f() { var x = 0; (function () { x = (eval('var x;'), 1) })() }")).isTrue();
        assertThat(usesReferences("function f() { let s = 0; for (let i = 0; i < 3; i++) { s += i } return s }"))
                .isFalse();
        assertThat(usesReferences("function f() { let s = 0; return () => { s = s * 2 + 1; return s } }")).isFalse();
    }

    @Test
    public void testGlobalAssignmentBytecode() {
        JSBytecodeFunction discarded = (JSBytecodeFunction) context.eval("""
                (function (n) {
                  for (counter = 0; counter < n; counter += 1) {
                    total = total + counter, last = counter;
                  }
                  return total;
                })""");
        Bytecode bytecode = discarded.getBytecode();
        assertThat(containsOpcode(bytecode, Opcode.MAKE_VAR_REF)).isTrue();
        assertThat(containsOpcode(bytecode, Opcode.GET_REF_VALUE)).isTrue();
        assertThat(containsOpcode(bytecode, Opcode.PUT_REF_VALUE)).isTrue();
        assertThat(containsOpcode(bytecode, Opcode.INSERT3)).isFalse();
        assertThat(containsOpcode(bytecode, Opcode.DROP)).isFalse();

        JSBytecodeFunction returned = (JSBytecodeFunction) context.eval("(function (n) { return total += n; })");
        assertThat(containsOpcode(returned.getBytecode(), Opcode.INSERT3)).isTrue();
    }

    @Test
    public void testGlobalAssignmentResults() {
        assertStringWithJavet("""
                (function () {
                  const log = [];
                  Object.defineProperty(globalThis, 'tracked', {
                    configurable: true,
                    get() { log.push('get'); return 3; },
                    set(v) { log.push('set ' + v); }
                  });
                  try {
                    tracked = 1;
                    tracked += (log.push('rhs'), 2);
                    log.push(tracked = 7);
                    log.push(tracked += 8);
                    return log.join();
                  } finally {
                    delete globalThis.tracked;
                  }
                })()""", """
                var counter, total, last;
                (function () {
                  for (counter = total = 0; counter < 4; counter += 1) {
                    total = total + counter, last = counter;
                  }
                  return [counter, total, last, eval('total += 2')].join();
                })()""");
    }

    @Test
    public void testNamingWithAndEscapedEval() {
        assertStringWithJavet("""
                (function () {
                  let a, b, c, d, e = 1, f = 2;
                  a = class {};
                  b = class Named {};
                  (c) = class {};
                  d = function () {};
                  e += 2;
                  f **= 3;
                  (d) = function () {};
                  return [a.name, b.name, c.name, d.name, e, f].join();
                })()""", """
                new Function('let x = 1; const o = { x: 5 }; with (o) { x = 2; } return [x, o.x].join();')()""",
                """
                        new Function('let x = 1; const o = {}; with (o) { (function () { x = 3; })(); } return String(x);')()""",
                """
                        (function () { var x = 1; \\u0065val('x = 5'); return String(x); })()""",
                // A function expression's own name is immutable: a compound assignment to it is ignored, or throws in
                // strict
                // code.
                """
                        (function g() { try { g += 1; } catch (e) { return e.name; } return typeof g; })()""");
        // Without the parser's direct eval calls, a function may contain one as far as the compiler can tell.
        CompilerContext compilerContext = new CompilerContext(false, null, null);
        assertThat(compilerContext.mayContainDirectEvalCall(new SourceLocation(1, 1, 0, 20))).isTrue();
        compilerContext.directEvalCallOffsets = new int[]{10};
        assertThat(compilerContext.mayContainDirectEvalCall(new SourceLocation(1, 1, 0, 20))).isTrue();
        assertThat(compilerContext.mayContainDirectEvalCall(new SourceLocation(1, 1, 10, 11))).isTrue();
        assertThat(compilerContext.mayContainDirectEvalCall(new SourceLocation(1, 1, 11, 20))).isFalse();
        assertThat(compilerContext.mayContainDirectEvalCall(new SourceLocation(1, 1, 0, 10))).isFalse();
        assertThat(compilerContext.mayContainDirectEvalCall(null)).isTrue();
    }

    @Test
    public void testSemanticsMatchV8() {
        assertStringWithJavet("""
                function f() { let s = 0; for (let i = 0; i < 10; i++) { s += i; s -= 1; s *= 2; s /= 2 } return s }
                f() + ''""", """
                function f() { var log = []; var x = 1; x = (log.push(x), x + 1); log.push(x); return log.join() }
                f()""", """
                function f() { let a, b, c; a = b = c = 5; return [a, b, c].join() }
                f()""",
                """
                        function f() { var g = function () {}; var h; h = function () {}; let k; k = class {}; return [g.name, h.name, k.name].join() }
                        f()""",
                """
                        function counter() { let n = 0; return () => { n += 1; n = n * 1; return n } }
                        var c = counter(); c(); c(); c() + ''""",
                """
                        function f() { try { x = 1; let x; } catch (e) { return e.constructor.name + ': ' + e.message } }
                        f()""",
                """
                        function f() { try { x += 1; let x = 0; } catch (e) { return e.constructor.name + ': ' + e.message } }
                        f()""",
                """
                        function f() { var order = []; try { x = (order.push('rhs'), 1); let x; } catch (e) { order.push(e.name) } return order.join() }
                        f()""",
                """
                        function f() {
                          let n = 0;
                          const inc = () => { try { m = n; } catch (e) { return e.name } let m; };
                          return inc();
                        }
                        f()""", """
                        function f() { let s = 'a'; s += 'b'; s **= 1; return typeof s + s }
                        f()""",
                """
                        function f() { let x = 1; x <<= 3; x >>= 1; x >>>= 1; x &= 7; x |= 8; x ^= 3; x %= 5; return x + '' }
                        f()""");
        assertErrorWithJavet("function f() { const c = 1; c = 2 } f()", "function f() { const c = 1; c += 2 } f()");
    }

    private boolean usesReferences(String source) {
        Bytecode bytecode = new Compiler(source, "test.js").setContext(context).compile(false).function().getBytecode();
        return containsOpcode(bytecode, Opcode.MAKE_LOC_REF) || containsOpcode(bytecode, Opcode.MAKE_VAR_REF_REF);
    }

    private static boolean containsOpcode(Bytecode bytecode, Opcode opcode) {
        for (Object constant : bytecode.getConstants()) {
            if (constant instanceof JSBytecodeFunction function && containsOpcode(function.getBytecode(), opcode)) {
                return true;
            }
        }
        byte[] instructions = bytecode.getInstructions();
        for (int pc = 0; pc < instructions.length; pc += Opcode.decode(instructions[pc]).getSize()) {
            if (Opcode.decode(instructions[pc]) == opcode) {
                return true;
            }
        }
        return false;
    }
}
