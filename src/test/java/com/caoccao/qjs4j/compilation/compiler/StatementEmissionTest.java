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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the compiler emits for returns, loop heads and statements whose value nobody reads, and that what it leaves out
 * was not needed: a {@code return} with nothing to unwind returns its value directly, a loop whose body creates no
 * closure copies no binding per iteration, and an assignment or {@code x++} in statement position keeps no copy of the
 * value. Each behaviour is compared with V8.
 */
public class StatementEmissionTest extends BaseJavetTest {
    private Bytecode compileFirstFunction(String source) {
        JSBytecodeFunction program = new Compiler(source, "emission.js").setContext(resetContext()).compile(false)
                .function();
        for (JSValue constant : program.getBytecode().getConstants()) {
            if (constant instanceof JSBytecodeFunction function) {
                return function.getBytecode();
            }
        }
        throw new AssertionError("no function in " + source);
    }

    private List<Opcode> opcodes(Bytecode bytecode) {
        byte[] code = bytecode.getInstructions();
        List<Opcode> opcodes = new ArrayList<>();
        for (int pc = 0; pc < code.length;) {
            Opcode opcode = Opcode.fromInt(code[pc] & 0xFF);
            opcodes.add(opcode);
            pc += Math.max(1, opcode.getSize());
        }
        return opcodes;
    }

    private List<Opcode> opcodes(String source) {
        return opcodes(compileFirstFunction(source));
    }

    @Test
    public void testALoopCopiesItsBindingsOnlyWhenAClosureCanKeepThem() {
        assertThat(opcodes("function f(n) { var s = 0; for (let i = 0; i < n; i++) { s += i; } return s; }"))
                .doesNotContain(Opcode.CLOSE_LOC);
        assertThat(opcodes("function f(a) { var s = 0; for (const x of a) { s += x; } return s; }"))
                .doesNotContain(Opcode.CLOSE_LOC);
        assertThat(opcodes("function f(n) { var fs = []; for (let i = 0; i < n; i++) fs.push(() => i); return fs; }"))
                .contains(Opcode.CLOSE_LOC);
        assertThat(opcodes("function f(n) { var r; for (let i = 0; i < n; i++) r = eval('i'); return r; }"))
                .contains(Opcode.CLOSE_LOC);
        assertStringWithJavet("""
                var fs = [];
                for (let i = 0; i < 3; i++) fs.push(() => i);
                for (let i = 0, g = () => i; i < 2; i++) fs.push(g);
                for (const x of [5, 6]) fs.push(function () { return x; });
                for (let k in { a: 1, b: 2 }) fs.push(class { static k = k; }.k === k ? () => k : null);
                var fromEval = [];
                for (let i = 0; i < 2; i++) fromEval.push(eval('() => i'));
                fs.concat(fromEval).map(f => f()).join()""", """
                var s = 0;
                for (let i = 0; i < 5; i++) { s += i; }
                for (const x of [1, 2]) { s += x; }
                String(s)""");
    }

    @Test
    public void testAReturnWithNothingToUnwindReturnsItsValueDirectly() {
        Bytecode simple = compileFirstFunction("function f(x) { if (x) return 1; return x + 1; }");
        assertThat(simple.getLocalVarNames()).containsExactly("x");
        assertThat(opcodes("function f(x) { if (x) return 1; return x + 1; }")).doesNotContain(Opcode.PUT_LOC);
        // A finally block, a using declaration and an open iterator still keep the value aside while they run.
        assertThat(compileFirstFunction("function f() { try { return 1; } finally { g(); } }").getLocalVarNames())
                .anyMatch(name -> name.startsWith("#return_value_"));
        assertStringWithJavet("""
                var log = [];
                function f(x) { if (x) return 'early'; return 'late'; }
                function g() { try { return 'try'; } finally { log.push('finally'); } }
                function h() { for (const x of [1, 2]) { if (x) return x; } }
                function k() { using r = { [Symbol.dispose]() { log.push('disposed'); } }; return 'using'; }
                async function a() { return 'async'; }
                function* gen() { return 'generator'; }
                a().then(v => log.push(v));
                [f(1), f(0), g(), h(), k(), gen().next().value].concat(log).join()""", """
                class Base { constructor() { return { from: 'base' }; } }
                class Derived extends Base { constructor() { super(); return; } }
                JSON.stringify(new Derived())""");
        assertErrorWithJavet("""
                class Base {}
                class Derived extends Base { constructor() { return 1; } }
                new Derived()""");
    }

    @Test
    public void testBareReturnUnwindsBeforeCompleting() {
        assertStringWithJavet("""
                const log = [];
                function* items() {
                  try { yield 1; } finally { log.push('closed'); }
                }
                function run() {
                  using outer = { [Symbol.dispose]() { log.push('outer'); } };
                  for (const x of items()) {
                    try {
                      using inner = { [Symbol.dispose]() { log.push('inner'); } };
                      return;
                    } finally { log.push('finally'); }
                  }
                }
                log.push(typeof run());
                log.join()
                """, """
                (async () => {
                  const log = [];
                  async function run(stop) {
                    await using r = { async [Symbol.asyncDispose]() { log.push(stop); } };
                    if (stop) return;
                  }
                  log.push(typeof await run(true), typeof await run(false));
                  return log.join();
                })()
                """);
    }

    @Test
    public void testBitwiseConditionsComparedToZero() {
        assertThat(opcodes("function f(x) { if ((x & 7) === 0) return 1; return 2; }"))
                .containsSequence(Opcode.AND, Opcode.IF_TRUE).doesNotContain(Opcode.STRICT_EQ);
        assertThat(opcodes("function f(x) { return (x >>> 1) !== 0 ? 1 : 2; }"))
                .containsSequence(Opcode.SHR, Opcode.IF_FALSE).doesNotContain(Opcode.STRICT_NEQ);
        assertThat(opcodes("function f(x, y) { return (x & y) === 0 ? 1 : 2; }")).contains(Opcode.STRICT_EQ);
        assertThat(opcodes("function f(x) { return (x | 1) !== 0n ? 1 : 2; }")).contains(Opcode.STRICT_NEQ);
        assertStringWithJavet("""
                (() => {
                  let calls = 0;
                  const value = { valueOf() { calls++; return 4; } };
                  const out = [];
                  if ((value & 3) === 0) out.push(calls);
                  else out.push('wrong');
                  for (let i = 3; (i | 0) !== 0; i--) out.push(i);
                  let i = 0;
                  while ((i & 2) === 0) i++;
                  do { i--; } while ((i ^ 0) !== 0);
                  out.push(i, (0n & 3n) === 0 ? 'wrong' : 'bigint', (0 | 0) !== 0n ? 'number' : 'wrong');
                  try { if ((1n & 3) === 0) out.push('wrong'); } catch (e) { out.push(e.name); }
                  return out.join();
                })()""");
    }

    @Test
    public void testFixedSuperArgumentsStayOnTheStack() {
        JSBytecodeFunction fixed = (JSBytecodeFunction) resetContext()
                .eval("(class extends Object { constructor(a, b, c) { super(a, b, c); } })");
        assertThat(opcodes(fixed.getBytecode())).containsSequence(Opcode.PUSH_I32, Opcode.INIT_CTOR)
                .doesNotContain(Opcode.ARRAY_FROM, Opcode.APPLY);
        JSBytecodeFunction spread = (JSBytecodeFunction) resetContext()
                .eval("(class extends Object { constructor(args) { super(...args); } })");
        assertThat(opcodes(spread.getBytecode())).containsSequence(Opcode.APPLY, Opcode.INIT_CTOR);
        JSBytecodeFunction wide = (JSBytecodeFunction) resetContext()
                .eval("(class extends Object { constructor(a, b, c, d) { super(a, b, c, d); } })");
        assertThat(opcodes(wide.getBytecode())).containsSequence(Opcode.APPLY, Opcode.INIT_CTOR);
        JSBytecodeFunction async = (JSBytecodeFunction) resetContext()
                .eval("(class extends Object { constructor() { return async x => super(await x); } })");
        JSBytecodeFunction arrow = (JSBytecodeFunction) async.getBytecode().getConstants()[0];
        assertThat(opcodes(arrow.getBytecode())).containsSequence(Opcode.APPLY, Opcode.INIT_CTOR);
    }

    @Test
    public void testImplicitReturnsNeedNoTemporaryBinding() {
        assertThat(opcodes("function f() {}")).containsExactly(Opcode.RETURN_UNDEF);
        assertThat(opcodes("function f() { return; }")).containsExactly(Opcode.RETURN_UNDEF);
        assertThat(opcodes("async function f() {}")).containsExactly(Opcode.UNDEFINED, Opcode.RETURN_ASYNC);
        assertThat(opcodes("x => x")).containsExactly(Opcode.GET_LOC, Opcode.RETURN);
        assertThat(opcodes("async x => x")).containsExactly(Opcode.GET_LOC, Opcode.RETURN_ASYNC);
        assertThat(compileFirstFunction("({ setX(x) { this.x = x; } })").getLocalVarNames()).containsExactly("x");
        assertStringWithJavet("""
                class Base { constructor(x) { this.x = x; } }
                class Child extends Base { constructor(x) { super(x); } }
                function* g() { yield 1; }
                const it = g();
                it.next();
                const end = it.next();
                [new Child(7).x, end.done, typeof end.value, typeof (() => {})()].join()
                """);
    }

    @Test
    public void testStatementsKeepNoCopyOfAValueNobodyReads() {
        assertThat(opcodes("function f(n) { var s = 0; s = s + n; s += 2; return s; }")).doesNotContain(Opcode.SET_LOC,
                Opcode.SET_LOC_CHECK, Opcode.DROP);
        assertThat(opcodes("function f() { var i = 0; i++; ++i; i--; --i; return i; }"))
                .doesNotContain(Opcode.POST_INC, Opcode.POST_DEC, Opcode.DROP).contains(Opcode.INC_LOC, Opcode.DEC_LOC);
        // A binding that may be in its temporal dead zone keeps its checks.
        assertThat(opcodes("function f() { x = 1; x++; let x = 0; return x; }")).contains(Opcode.PUT_LOC_CHECK)
                .doesNotContain(Opcode.INC_LOC);
        assertStringWithJavet("""
                var i = 0, s = 'a', b = 1n, o = { valueOf() { return 41; } }, u;
                i++; ++i; i--; --i; i += 5;
                s++; b++; b--; b--; o++; u++;
                var j = 10;
                for (var k = 0; k < 3; k++, j--) {}
                [i, s, String(b), o, u, j, k].join()""", """
                function f() { var c = 0; function g() { c++; c += 2; } g(); g(); return c; }
                String(f())""", """
                var r = [];
                (function () { let a = 1; a++; a = a * 3; r.push(a); })();
                r.join()""");
        assertErrorWithJavet("x = 1; let x = 0;", "x++; let x = 0;", "(function () { x++; let x = 0; })()",
                "(function () { x += 1; let x = 0; })()", "const c = 1; c++;", "const c = 1; c = 2;");
    }
}
