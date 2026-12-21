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
import com.caoccao.qjs4j.builtins.collection.MapPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class KeyedCollectionCallTest extends BaseJavetTest {
    @Test
    public void testArgumentsAndReceivers() {
        assertStringWithJavet("""
                const m = new Map(), s = new Set(), log = [];
                const key = { valueOf() { throw 1; }, toString() { throw 2; } };
                log.push(m.set(key, 1, log.push("extra")) === m, m.get(key), m.get({}));
                m.set(-0, 2).set(NaN, 3).set(key, 4).set(5).set();
                log.push(m.size, m.get(0), m.get(NaN), m.get(key), m.has(5), m.has(), m.get());
                log.push(s.add(key) === s, s.add().add(-0).add(NaN).size, s.has(), s.has(key), s.has(0), s.has(NaN));
                m.read = m.get;
                s.read = m.get;
                m.wrong = s.has;
                log.push(m.read(key, 42));
                for (const f of [() => s.read(key), () => m.wrong(key), () => new Proxy(m, {}).get(key)]) {
                  try { f(); } catch (e) { log.push(e.name); }
                }
                log.join()
                """);
    }

    @Test
    public void testCapturedAdderWithChangingPrototype() {
        assertStringWithJavet("""
                const original = Set.prototype.add;
                let replacements = 0;
                function* items() {
                  yield 1;
                  Set.prototype.add = function () { ++replacements; };
                  yield 2;
                  yield 3;
                }
                let set;
                try { set = new Set(items()); } finally { Set.prototype.add = original; }
                [set.size, set.has(3), replacements].join()
                """);
    }

    @Test
    public void testHostBigIntUsesNativeCallBoundary() {
        VirtualMachine vm = context.getVirtualMachine();
        JSBigInt key = new JSBigInt(new BigInteger("42") {
            @Override
            public int hashCode() {
                assertThat(vm.nativeCallFrame).isNotNull().isSameAs(vm.currentFrame);
                return super.hashCode();
            }
        });
        context.getGlobalObject().set("key", key);
        assertNumberValue(context.eval("new Map().set(key, 7).get(key)"), 7);
        // Constructor-internal calls go through JSCall, which does not install an opcode's nativeCallFrame.
        JSBigInt item = new JSBigInt(new BigInteger("43") {
            @Override
            public int hashCode() {
                boolean ordinary = StackWalker.getInstance().walk(
                        frames -> frames.anyMatch(frame -> frame.getClassName().equals(JSNativeFunction.class.getName())
                                && frame.getMethodName().equals("call")));
                assertThat(ordinary).isTrue();
                return super.hashCode();
            }
        });
        context.getGlobalObject().set("item", item);
        assertNumberValue(context.eval("new Set([1, item, item]).size"), 2);
        assertNumberValue(context.eval("new Map([[item, 7]]).size"), 1);
        assertThat(vm.nativeCallFrame).isNull();
    }

    @Test
    public void testLookupBeforeArgumentEvaluation() {
        assertStringWithJavet("""
                class Table extends Map {}
                const m = new Table([[1, 7]]), log = [];
                function read(key) { return m.get(key()); }
                const original = m.get;
                log.push(read(() => 1));
                log.push(read(() => { Table.prototype.get = k => k + 1; return 1; }));
                log.push(read(() => 1));
                Table.prototype.get = original;
                log.push(read(() => 1));
                Object.defineProperty(m, 'get', {get() { log.push('getter'); return original; }});
                log.push(read(() => { log.push('argument'); return 1; }));
                log.join()
                """);
    }

    @Test
    public void testNativeEntryInterruptPrecedesWrite() {
        JSBytecodeFunction caller = (JSBytecodeFunction) context.eval("(function (m) { return m.set(1, 2); })");
        JSMap map = context.createJSMap();
        JSValue[] args = {map};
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
        assertThat(map.size()).isZero();
        assertThat(vm.valueStack.getStackTop()).isZero();
        assertThat(vm.execute(caller, JSUndefined.INSTANCE, args)).isSameAs(map);
        assertNumberValue(map.mapGet(JSNumber.of(1)), 2);
    }

    @Test
    public void testNativeIdentityAndFallback() {
        JSMap map = context.createJSMap();
        JSNativeFunction set = (JSNativeFunction) map.get("set");
        JSNumber key = JSNumber.of(1);
        JSNumber value = JSNumber.of(2);
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(set.tryCallDirect(foreign, map, 2, key, value)).isNull();
        }
        JSNativeFunction constructor = new JSNativeFunction(context, "set", 2, MapPrototype.SET, true, true);
        assertThat(constructor.tryCallDirect(context, map, 2, key, value)).isNull();
        JSNativeFunction tagged = new JSNativeFunction(context, "set", 2, MapPrototype.SET);
        tagged.setConstructorType(JSConstructorType.BIG_INT_OBJECT);
        assertThat(tagged.tryCallDirect(context, map, 2, key, value)).isNull();
        assertThat(map.size()).isZero();
        assertThat(set.tryCallDirect(context, map, 2, key, value)).isSameAs(map);
        assertThat(map.mapGet(key)).isSameAs(value);

        var calls = new ArrayList<JSValue[]>();
        map.set("set", new JSNativeFunction(context, "set", 2, (cx, receiver, args) -> {
            calls.add(args);
            return receiver;
        }));
        context.getGlobalObject().set("m", map);
        assertThat(context.eval("m.set(1, 2).set(2, 1, 2)")).isSameAs(map);
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0)).containsExactly(key, value);
        assertThat(calls.get(1)).containsExactly(value, key, value);
        assertThat(map.size()).isOne();
    }
}
