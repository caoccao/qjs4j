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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class FieldMethodTest extends BaseJavetTest {
    @Test
    public void testCachedMethodCountsAgainstDepthBeforeWriting() {
        context.setMaxCallDepth(2);
        assertEvalString("""
                const counter = { x: 0, add(n) { this.x = this.x + n; } };
                function nested() { counter.add(10); }
                counter.add(1);
                counter.add(2);
                try { nested(); } catch (e) { e.name + ':' + counter.x; }
                """, "RangeError:3");
        assertEvalNumber("counter.add(4); counter.x", 7);
    }

    @Test
    public void testCachedReadAndWriteRespectChanges() {
        assertStringWithJavet("""
                'use strict';
                const log = [];
                const obj = {
                  x: 1,
                  getX() { return this.x; },
                  add(n) { this.x = this.x + n; }
                };
                obj.add(1);
                obj.add(2);
                log.push(obj.getX());
                Object.defineProperty(obj, 'x', {
                  get() { log.push('get'); return 10; },
                  set(v) { log.push('set', v); }
                });
                obj.add(3);
                log.push(obj.getX());
                Object.defineProperty(obj, 'x', { value: 5, writable: true });
                obj.add(4);
                Object.freeze(obj);
                try { obj.add(5); } catch (e) { log.push(e.name); }
                log.push(obj.getX());
                log.join()
                """, """
                const base = { x: 2, read() { return this.x; } };
                const a = Object.create(base);
                const log = [a.read(), a.read()];
                Object.setPrototypeOf(a, { x: 3, read: base.read });
                log.push(a.read());
                const proxy = new Proxy(a, {
                  get(target, key) { log.push(key); return target[key]; }
                });
                log.push(proxy.read());
                log.join()
                """);
    }

    @Test
    public void testCoercionAndNonterminalWritesRunOnce() {
        assertStringWithJavet("""
                const log = [];
                const obj = {
                  x: 2,
                  add(n) { this.x = this.x + n; },
                  assign(n) { return this.x = this.x + n; },
                  record(n) { this.x = this.x + n; return this.x; }
                };
                obj.add(1);
                obj.add({ valueOf() { log.push('convert'); return 4; } });
                try { obj.add({ valueOf() { log.push('throw'); throw 5; } }); } catch (e) { log.push(e); }
                log.push(obj.assign(1), obj.assign(2));
                log.push(obj.record(3), obj.record(5));
                obj.add('!');
                log.push(obj.x);
                log.join()
                """);
    }

    @Test
    public void testInterruptBudgetBeforeCachedWrite() {
        JSObject receiver = (JSObject) context.eval("""
                const counter = { x: 0, inc() { this.x = this.x + 1; } };
                counter.inc();
                counter
                """);
        JSBytecodeFunction function = (JSBytecodeFunction) receiver.get("inc");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int cost = 1 + function.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        StackFrame caller = new StackFrame(function, receiver, JSValue.NO_ARGS, 0, null, JSUndefined.INSTANCE, 0);
        virtualMachine.activateFrame(caller, null, 0, 0, false, null, false);
        virtualMachine.interruptCounter = cost;
        assertThat(Interpreter.tryFieldMethod(caller, function, receiver, caller.sp)).isNull();
        assertThat(virtualMachine.interruptCounter).isEqualTo(cost);
        assertNumberValue(receiver.get("x"), 1);
        virtualMachine.interruptCounter = cost + 1;
        assertThat(Interpreter.tryFieldMethod(caller, function, receiver, caller.sp)).isSameAs(JSUndefined.INSTANCE);
        assertThat(virtualMachine.interruptCounter).isEqualTo(1);
        assertNumberValue(receiver.get("x"), 2);
    }

    @Test
    public void testNumericFieldExpressions() {
        assertStringWithJavet(
                """
                        const obj = {
                          x: 0, y: 1,
                          add(n) { this.x = (this.x + n) | 0; },
                          diff() { return this.x - this.y; },
                          mul(n) { return this.x * n; },
                          mask(n) { return ((this.x << n) ^ 3) & 255; },
                          shift(n) { return this.x >> n; },
                          divide(n) { return this.x / n; }
                        };
                        const log = [];
                        for (const x of [2147483647, -2147483648, 4294967295, 1.5, Infinity, NaN, -0]) {
                          obj.x = x;
                          log.push(obj.diff(), obj.mul(3), Object.is(obj.mul(2), -0), obj.mask(33), obj.shift(-1), obj.divide(2));
                          log.push(typeof obj.add(1), obj.x);
                        }
                        log.join()
                        """);
    }

    @Test
    public void testParameterAndReceiverBindings() {
        assertStringWithJavet("""
                const obj = {
                  x: 1,
                  sum(a, b) { return this.x + b; },
                  extra(a) { var b; return this.x + b; },
                  defaults(a = 7) { return this.x + a; },
                  arrow() { return () => this.x; }
                };
                const other = { x: 8, read: obj.arrow() };
                [obj.sum(0, 3), obj.sum(0, 4), obj.sum(0), obj.extra(1, 2), obj.extra(1, 2),
                  obj.defaults(), other.read(), other.read()].join()
                """);
    }

    @Test
    public void testUndefinedReturnReleasesDroppedOperand() {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(function (x) { var y = x; })");
        JSObject argument = context.createJSObject();
        CallStack stack = context.getVirtualMachine().valueStack;
        int base = stack.getStackTop();
        assertThat(function.call(context, JSUndefined.INSTANCE, new JSValue[]{argument}))
                .isSameAs(JSUndefined.INSTANCE);
        assertThat(stack.getStackTop()).isEqualTo(base);
        assertThat(stack.stack[base]).isNull();
    }
}
