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
import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ArrayPushCallTest extends BaseJavetTest {
    @Test
    public void testAppendAcrossCapacityAndStorageChanges() {
        assertStringWithJavet("""
                const a = [];
                const log = [];
                for (let i = 0; i < 8; i++) a[i] = i;
                const marker = {};
                log.push(a.push(marker), a[8] === marker, a[7]);
                for (let i = 9; i < 16; i++) a.push(i);
                a[16] = 'end';
                log.push(a.length, a[15], a[16], Object.getOwnPropertyDescriptor(a, 'length').value);
                a.length = 1;
                log.push(a.push('again'), a[1], 8 in a);
                log.join()
                """);
    }

    @Test
    public void testAppendChecksTheWholePrototypeChain() {
        assertStringWithJavet("""
                const a = [], log = [];
                const parent = Object.create(Array.prototype);
                const first = Object.create(parent);
                Object.setPrototypeOf(a, first);
                function append(v) { return a.push(v); }
                log.push(append(1));
                Object.defineProperty(parent, '1', {
                  configurable: true, set(v) { log.push(this === a, v); }
                });
                log.push(append(2), a.length, Object.hasOwn(a, 1));
                delete parent[1];
                log.push(append(3), a[2]);
                Object.setPrototypeOf(a, null);
                log.push(Array.prototype.push.call(a, 4), a[3]);
                log.join()
                """);
    }

    @Test
    public void testDensePushLengthAndFallback() {
        JSArray array = context.createJSArray();
        JSValue[] values = {JSNumber.of(11), JSNumber.of(12)};
        assertThat(array.pushDense(JSValue.NO_ARGS)).isTrue();
        assertThat(array.pushDense(values)).isTrue();
        assertNumberValue(array.pushDenseAndGetLength(values), 4);
        assertNumberValue(array.get("length"), 4);
        assertNumberValue(array.get(3), 12);

        array.preventExtensions();
        assertThat(array.pushDense(values)).isFalse();
        assertThat(array.pushDenseAndGetLength(values)).isNull();
        assertThat(array.getLength()).isEqualTo(4);
    }

    @Test
    public void testDiscardedPushReleasesOperands() {
        JSBytecodeFunction caller = (JSBytecodeFunction) context.eval("(function (a, v) { a.push(v); })");
        JSArray array = context.createJSArray();
        JSObject value = context.createJSObject();
        VirtualMachine vm = context.getVirtualMachine();
        assertThat(vm.execute(caller, JSUndefined.INSTANCE, new JSValue[]{array, value}))
                .isSameAs(JSUndefined.INSTANCE);
        assertThat(array.get(0)).isSameAs(value);
        assertThat(vm.valueStack.getStackTop()).isZero();
        assertThat(vm.valueStack.stack[0]).isNull();
        assertThat(vm.valueStack.stack[1]).isNull();
        assertThat(vm.valueStack.stack[2]).isNull();
    }

    @Test
    public void testGrowthAndStorageChange() {
        assertStringWithJavet("""
                const a = [];
                let total = 0;
                for (let i = 0; i < 4096; i++) total += a.push(i);
                const obj = { valueOf() { throw 1; } };
                a.append = a.push;
                a.append(NaN);
                a.append(-0);
                const n = a.append(obj);
                const d = Object.getOwnPropertyDescriptor(a, 'length');
                [total, a[0], a[4095], Number.isNaN(a[4096]), Object.is(a[4097], -0),
                  a[4098] === obj, n, d.value, d.writable, d.enumerable, d.configurable,
                  a.push(), a.push('x', 'y'), a.pop()].join()
                """);
    }

    @Test
    public void testLookupAndWriteOrder() {
        assertStringWithJavet("""
                const a = [], log = [];
                function append(f) { return a.push(f()); }
                log.push(append(() => 1));
                log.push(append(() => { a.push = x => 'new' + x; return 2; }));
                log.push(append(() => 3));
                delete a.push;
                const proto = Object.create(Array.prototype);
                Object.defineProperty(proto, '2', { set(v) { log.push(this === a, v); } });
                log.push(append(() => { Object.setPrototypeOf(a, proto); return 4; }));
                log.push(a.length, 2 in a, Object.hasOwn(a, 2));
                try { append(() => { Object.preventExtensions(a); return 5; }); }
                catch (e) { log.push(e.name); }
                log.push(a.length);
                log.join()
                """, """
                const a = [1], log = [];
                const proxy = new Proxy(a, {set(t, k, v) {
                  log.push(k, v);
                  return Reflect.set(t, k, v);
                }});
                log.push(proxy.push(2), a.length);
                try { a.push(Object.defineProperty(a, 'length', {writable: false})); }
                catch (e) { log.push(e.name); }
                log.push(a.length);
                log.join()
                """);
    }

    @Test
    public void testNativeEntryInterruptPrecedesWrite() {
        JSBytecodeFunction caller = (JSBytecodeFunction) context.eval("(function (a) { return a.push(7); })");
        JSArray array = context.createJSArray();
        JSValue[] args = {array};
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            vm.interruptCounter = 1000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> vm.execute(caller, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
        assertThat(array.getLength()).isZero();
        assertThat(vm.valueStack.getStackTop()).isZero();
        assertNumberValue(vm.execute(caller, JSUndefined.INSTANCE, args), 1);
        assertNumberValue(array.get(0), 7);
    }

    @Test
    public void testNativeIdentityAndFallback() {
        JSArray array = context.createJSArray();
        JSNativeFunction push = (JSNativeFunction) array.get("push");
        JSNumber value = JSNumber.of(7);
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(push.tryCallArrayPush(foreign, array, value)).isNull();
        }
        JSNativeFunction constructor = new JSNativeFunction(context, "push", 1, ArrayPrototype.PUSH, true, true);
        assertThat(constructor.tryCallArrayPush(context, array, value)).isNull();
        JSNativeFunction tagged = new JSNativeFunction(context, "push", 1, ArrayPrototype.PUSH);
        tagged.setConstructorType(JSConstructorType.BIG_INT_OBJECT);
        assertThat(tagged.tryCallArrayPush(context, array, value)).isNull();
        assertThat(array.getLength()).isZero();
        assertNumberValue(push.tryCallArrayPush(context, array, value), 1);
        assertNumberValue(array.get(0), 7);

        var calls = new ArrayList<JSValue[]>();
        array.set("push", new JSNativeFunction(context, "push", 1, (cx, receiver, args) -> {
            // A callback that re-enters script may replace the backing array before returning.
            CallStack stack = cx.getVirtualMachine().valueStack;
            stack.ensureCapacity(stack.stack.length + 1);
            calls.add(args);
            return args[0];
        }));
        context.getGlobalObject().set("array", array);
        assertNumberValue(context.eval("array.push(2) + array.push(3)"), 5);
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0)).containsExactly(JSNumber.of(2));
        assertThat(calls.get(1)).containsExactly(JSNumber.of(3));
        assertThat(((JSNativeFunction) array.get("push")).isArrayPush()).isFalse();
        assertThat(array.getLength()).isOne();
    }

    @Test
    public void testNativeTailCallsKeepTheirResults() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setProperTailCalls(true));
                JSContext tailContext = runtime.createContext()) {
            assertThat(tailContext.eval("""
                    'use strict';
                    function append(a, v) { return a.push(v); }
                    function read(m, k) { return m.get(k); }
                    function root(x) { const sqrt = Math.sqrt; return sqrt(x); }
                    const a = [], m = new Map();
                    m.set(1, root(9));
                    [append(a, 7), a[0], read(m, 1)].join()
                    """).toString()).isEqualTo("1,7,3");
            assertThat(tailContext.getVirtualMachine().valueStack.getStackTop()).isZero();
        }
    }
}
