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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.VirtualMachine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class FunctionPrototypeCallTest extends BaseJavetTest {
    @Test
    public void testArgumentsAndReceivers() {
        assertStringWithJavet(
                """
                        (() => {
                          function strict() { 'use strict'; return this; }
                          function sloppy() { return this; }
                          function collect(a = 7, ...tail) {
                            return [this.x, arguments.length, a, ...tail].join('/');
                          }
                          function capture() { return () => this.x; }
                          const obj = {x: 4};
                          const arrow = capture.call(obj);
                          return [strict.call() === undefined, strict.call(null) === null, strict.call(3) === 3,
                                  sloppy.call() === globalThis, sloppy.call(null) === globalThis, sloppy.call(3) instanceof Number,
                                  collect.call(obj), collect.call(obj, undefined, 2, 3), collect.call(obj, 1, 2, 3, 4, 5, 6, 7, 8, 9),
                                  arrow.call({x: 9})].join();
                        })()
                        """);
    }

    @Test
    public void testArithmeticAndExceptions() {
        assertStringWithJavet("""
                (() => {
                  function add(a, b) { return a + b; }
                  function div(a, b) { return a / b; }
                  const log = [add.call(), add.call(null, 3), add.call(null, 2147483647, 1),
                               add.call(null, 'a', 2), add.call(null, 2n, 3n), Object.is(div.call(null, 0, -1), -0)];
                  const left = { valueOf() { log.push('left'); return 3; } };
                  const right = { valueOf() { log.push('right'); throw left; } };
                  try { add.call(null, left, right); } catch (e) { log.push(e === left); }
                  try { add.call(null, 1, 2n); } catch (e) { log.push(e.name); }
                  return log.concat(1 + add.call(null, 2, add.call(null, 3, 4))).join();
                })()
                """);
    }

    @Test
    public void testCallDepth() {
        context.setMaxCallDepth(2);
        assertEvalString("""
                function sum(a, b) { 'use strict'; return a + b; }
                function nested() { return sum.call(null, 1, 2); }
                const log = [sum.call(null, 2, 3)];
                try { nested(); } catch (e) { log.push(e.name); }
                const frozen = Object.freeze({});
                frozen.x = 1;
                log.concat(sum.call(null, 3, 4)).join()
                """, "5,RangeError,7");
    }

    @Test
    public void testCrossRealm() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            JSValue foreignCall = foreign.eval("Function.prototype.call");
            assertThat(context.isFunctionCallIntrinsic(foreignCall)).isFalse();
            JSFunction caller = (JSFunction) context.eval("(function (f) { return f.call(null); })");
            JSFunction target = (JSFunction) foreign.eval("(function () { return this; })");
            target.set("call", context.eval("Function.prototype.call"));
            assertThat(caller.call(context, JSUndefined.INSTANCE, target)).isSameAs(foreign.getGlobalObject());
        }
    }

    @Test
    public void testFieldMethod() {
        assertStringWithJavet("""
                (() => {
                  function read(a) { return this.x + a; }
                  const obj = {x: 4};
                  const log = [read.call(obj, 3), read.call(obj, 7), read.call(obj)];
                  obj.x = 8;
                  log.push(read.call(obj, 1));
                  Object.defineProperty(obj, 'x', {get() { log.push('getter'); return 10; }});
                  log.push(read.call(obj, 2));
                  return log.join();
                })()
                """);
    }

    @Test
    public void testIndirectTargets() {
        assertStringWithJavet("""
                (() => {
                  function f(a) { return this.x + a; }
                  const bound = f.bind({x: 10});
                  const proxy = new Proxy(f, {apply(fn, obj, args) { return obj.x - args[0]; }});
                  function* gen(a) { yield this.x + a; }
                  class C {}
                  const obj = {x: 5};
                  const log = [proxy.call(obj, 2), bound.call(obj, 3), gen.call(obj, 4).next().value,
                               Math.max.call(null, 4, 5), f.apply(obj, [9])];
                  try { C.call(obj); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testInterruptBeforeForwarding() {
        JSBytecodeFunction caller = (JSBytecodeFunction) context.eval("(function (f) { return f.call(null, 8, 2); })");
        JSValue[] args = {context.eval("(function (a, b) { return a + b; })")};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            assertNumberValue(virtualMachine.execute(caller, JSUndefined.INSTANCE, args), 10);
            virtualMachine.interruptCounter = 1000;
            context.getRuntime().requestInterrupt();
            try {
                assertThatThrownBy(() -> virtualMachine.execute(caller, JSUndefined.INSTANCE, args))
                        .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue(virtualMachine.execute(caller, JSUndefined.INSTANCE, args), 10);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testOperandStackLimit() {
        // Both the caller and the callee need all four slots. The explicit thisArg must also be popped.
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(4));
                JSContext limited = runtime.createContext()) {
            JSFunction caller = (JSFunction) limited.eval("(function (f, a) { return f.call(null, a); })");
            JSFunction callee = (JSFunction) limited.eval("(function (a) { return a + (a + (a + a)); })");
            assertNumberValue(caller.call(limited, JSUndefined.INSTANCE, callee, JSNumber.of(3)), 12);
        }
    }

    @Test
    public void testOverriddenCallAndAlias() {
        assertStringWithJavet("""
                (() => {
                  function add(a, b) { return a + b; }
                  function invoke() { return add.call(null, 3, 4); }
                  const original = Function.prototype.call;
                  const log = [invoke()];
                  add.other = original;
                  add.call = function () { return this === add; };
                  log.push(invoke());
                  delete add.call;
                  try {
                    Function.prototype.call = () => 'replacement';
                    log.push(invoke(), add.other(null, 5, 6));
                  } finally {
                    Function.prototype.call = original;
                  }
                  log.push(invoke());
                  return log.join();
                })()
                """);
    }
}
