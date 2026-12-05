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
import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A call spelled {@code eval(...)} is a direct eval only when its callee is the realm's {@code %eval%} itself (ECMA-262
 * 13.3.6.1, step 6.a). Any other callee bound to the name {@code eval} — a script function, a proxy or bound function
 * wrapping {@code %eval%}, or an embedder's native function that happens to be named {@code eval} — is an ordinary
 * call.
 */
public class DirectEvalIdentityTest extends BaseJavetTest {
    @Test
    public void testAFunctionWithoutLocalNamesCallsEvalDirectly() {
        // Bytecode assembled by hand names no local: the eval exposes none of the caller's, and declares its vars.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcodeAtom(Opcode.GET_VAR, "eval");
        emitter.emitPushConstant(new JSString("var declared = 'declared'; declared"));
        emitter.emitOpcode(Opcode.EVAL);
        emitter.emitU16(1);
        emitter.emitU16(0);
        emitter.emitOpcode(Opcode.RETURN);
        JSBytecodeFunction function = new JSBytecodeFunction(context, emitter.build(0), "assembled", 0, JSValue.NO_ARGS,
                null, true, false, false, false, false, "function assembled() { [bytecode] }");
        context.getGlobalObject().set("assembled", function);
        assertThat(context.eval("assembled()").toString()).isEqualTo("declared");
        assertThat(context.eval("typeof declared").toString()).isEqualTo("undefined");
    }

    @Test
    public void testAnEmbeddersFunctionNamedEvalIsAnOrdinaryCall() {
        context.getGlobalObject().set("eval", new JSNativeFunction(context, "eval", 1,
                (callerContext, thisArg, args) -> new JSString("host " + JSValue.argumentOrUndefined(args, 0))));
        assertThat(context.eval("""
                (function () {
                  var x = 'local';
                  return eval('x');
                })()""").toString()).isEqualTo("host x");
    }

    @Test
    public void testASpreadCallToEvalIsDirect() {
        assertStringWithJavet("""
                globalThis.x = 'global';
                [(function () { var x = 'local'; return eval(...['x']); })(),
                  (function () { var x = 'local'; return (0, eval)(...['x']); })()].join()""");
    }

    @Test
    public void testOnlyTheIntrinsicEvalIsDirect() {
        assertStringWithJavet("""
                globalThis.x = 'global';
                var realEval = eval;
                var results = [];
                function f() {
                  var x = 'local';
                  results.push(eval('x'));
                  results.push(realEval('x'));
                  results.push((0, eval)('x'));
                  globalThis.eval = function (s) { return 'replaced ' + s; };
                  try { results.push(eval('x')); } finally { globalThis.eval = realEval; }
                  globalThis.eval = new Proxy(realEval, {});
                  try { results.push(eval('x')); } finally { globalThis.eval = realEval; }
                  globalThis.eval = realEval.bind(null);
                  try { results.push(eval('x')); } finally { globalThis.eval = realEval; }
                  results.push(eval('x'));
                }
                f();
                results.join()""");
    }
}
