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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class FieldGetterTest extends BaseJavetTest {
    @Test
    public void testCachedGetterCountsAgainstDepth() {
        context.setMaxCallDepth(2);
        assertEvalString("""
                const obj = { x: 7, get value() { 'use strict'; return this.x; } };
                function nested() { return obj.value; }
                const log = [obj.value, obj.value];
                try { log.push(nested()); } catch (e) { log.push(e.name); }
                const frozen = Object.freeze({});
                frozen.x = 1;
                log.concat(obj.value).join()
                """, "7,7,RangeError,7");
    }

    @Test
    public void testCachedReadReleasesDiscardedOperand() {
        JSObject obj = (JSObject) context.eval("({ x: 7, get value() { return this.x; } })");
        JSFunction read = (JSFunction) context.eval("""
                (function (o, other) {
                  if (o === other) return 0;
                  return o.value;
                })
                """);
        CallStack stack = context.getVirtualMachine().valueStack;
        int base = stack.getStackTop();
        assertNumberValue(obj.get("value"), 7);
        assertNumberValue(read.call(context, JSUndefined.INSTANCE, obj, context.createJSObject()), 7);
        assertThat(stack.getStackTop()).isEqualTo(base);
        assertThat(stack.stack[base + 1]).isNull();
    }

    @Test
    public void testCachedReadUsesGetterRealm() {
        try (JSContext foreign = context.getRuntime().createContext()) {
            JSObject obj = (JSObject) foreign.eval("({ x: 7, get value() { return this.x; } })");
            JSBytecodeFunction getter = (JSBytecodeFunction) obj.getOwnPropertyDescriptor(JSPropertyKey.VALUE)
                    .getGetter();
            JSFunction read = (JSFunction) context.eval("(o => o.value)");
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, obj), 7);
            VirtualMachine vm = foreign.getVirtualMachine();
            vm.interruptCounter = 100;
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, obj), 7);
            int charge = 1 + getter.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            assertThat(vm.interruptCounter).isEqualTo(100 - charge);
        }
    }

    @Test
    public void testChangingPropertiesAndGetters() {
        assertStringWithJavet("""
                const obj = { x: 1, y: 8, get value() { return this.x; } };
                const log = [obj.value, obj.value];
                obj.x = 3;
                log.push(obj.value);
                delete obj.x;
                log.push(typeof obj.value);
                const proto = { x: 4 };
                Object.setPrototypeOf(obj, proto);
                log.push(obj.value, obj.value);
                proto.x = 5;
                log.push(obj.value);
                Object.defineProperty(proto, 'x', {
                  get() { log.push('read'); throw 42; }
                });
                try { log.push(obj.value); } catch (e) { log.push(e); }
                Object.setPrototypeOf(obj, { x: 6 });
                log.push(obj.value);
                Object.defineProperty(obj, 'value', { get() { return this.y; } });
                log.push(obj.value, obj.value);
                log.join()
                """);
    }

    @Test
    public void testGetterReceiverAndProxy() {
        assertStringWithJavet("""
                const base = { x: 1, get value() { return this.x; } };
                const derived = Object.create(base);
                derived.x = 2;
                const other = { x: 3 };
                const log = [base.value, base.value, derived.value, derived.value];
                log.push(Reflect.get(base, 'value', other), Reflect.get(base, 'value', other));
                const proxy = new Proxy(other, {
                  get(target, key) { log.push(key); return target[key] + 1; }
                });
                log.push(Reflect.get(base, 'value', proxy));
                const primitive = { get value() { 'use strict'; return this.length; } };
                log.push(Reflect.get(primitive, 'value', 'abc'));
                log.join()
                """);
    }

    @Test
    public void testInterruptBeforeCachedRead() {
        JSObject obj = (JSObject) context.eval("({ x: 7, get value() { return this.x; } })");
        JSBytecodeFunction read = (JSBytecodeFunction) context.eval("(function (o) { return o.value; })");
        JSBytecodeFunction getter = (JSBytecodeFunction) obj.getOwnPropertyDescriptor(JSPropertyKey.VALUE).getGetter();
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, obj), 7);
            // The caller pays for entry and its GET_FIELD handler. Only entry is charged inside the cached getter.
            int caller = 2 + read.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            int callee = 1 + getter.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            vm.interruptCounter = caller + callee + 1;
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, obj), 7);
            assertThat(vm.interruptCounter).isEqualTo(1);
            vm.interruptCounter = caller + callee;
            context.getRuntime().requestInterrupt();
            try {
                assertThatThrownBy(() -> read.call(context, JSUndefined.INSTANCE, obj))
                        .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(vm.getCurrentFrame()).isNull();
            assertThat(vm.valueStack.getStackTop()).isZero();
            assertNumberValue(read.call(context, JSUndefined.INSTANCE, obj), 7);
        } finally {
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testOperandStackAtCapacity() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(4));
                JSContext limited = runtime.createContext()) {
            JSObject obj = (JSObject) limited.eval("({ x: 7, get value() { return this.x; } })");
            JSFunction read = (JSFunction) limited.eval("(function (o) { return 1 + (2 + o.value); })");
            JSFunction full = (JSFunction) limited.eval("(function (o) { return 1 + (2 + (3 + o.value)); })");
            assertNumberValue(read.call(limited, JSUndefined.INSTANCE, obj), 10);
            assertNumberValue(read.call(limited, JSUndefined.INSTANCE, obj), 10);
            assertThatThrownBy(() -> full.call(limited, JSUndefined.INSTANCE, obj)).isInstanceOfSatisfying(
                    JSVirtualMachineException.class,
                    e -> assertThat(e.getJsError().getName().value()).isEqualTo("RangeError"));
            assertNumberValue(read.call(limited, JSUndefined.INSTANCE, obj), 10);
        }
    }

    @Test
    public void testSpecialFunctionsAndObservableBodies() {
        assertStringWithJavet("""
                const origin = { x: 1, capture() { return () => this.x; } };
                const obj = { x: 2 };
                const log = [];
                function install(get) { Object.defineProperty(obj, 'value', { get, configurable: true }); }
                install(origin.capture());
                log.push(obj.value, obj.value);
                install(function () { log.push('called'); return this.x; });
                log.push(obj.value, obj.value);
                install(function* () { return this.x; });
                log.push(obj.value.next().value);
                install(class C {});
                try { log.push(obj.value); } catch (e) { log.push(e.name); }
                log.join()
                """);
    }
}
