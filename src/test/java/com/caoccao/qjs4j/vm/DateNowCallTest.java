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
import com.caoccao.qjs4j.builtins.date.DateConstructor;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class DateNowCallTest extends BaseJavetTest {
    @Test
    public void testAliasesOverridesAndArguments() {
        assertStringWithJavet("""
                const log = [], now = Date.now, source = { read: now };
                function run(o) { const result = o.read(); return result; }
                log.push(typeof run(source), typeof run(source), typeof now());
                source.read = function () { return this === source; };
                log.push(run(source));
                source.read = new Proxy(now, { apply(f, self, args) {
                  log.push(self === source, args.length);
                  return 42;
                } });
                log.push(run(source));
                Object.defineProperty(source, 'read', {get() { log.push('get'); return now; }});
                log.push(typeof run(source));
                log.push(typeof Date.now(log.push('arg')));
                const array = [];
                array.read = now;
                log.push(typeof array.read(log.push('one')));
                log.push(typeof array.read(log.push('two'), log.push('three')));
                log.join()
                """, """
                const log = [], now = Date.now;
                function read() { const n = Date.now(); log.push(typeof n); }
                try {
                  read();
                  Date.now = () => 'replacement';
                  read();
                  Date.now = null;
                  try { read(); } catch (e) { log.push(e.name); }
                  Date.now = now;
                  read();
                } finally { Date.now = now; }
                log.join()
                """);
    }

    @Test
    public void testClockReadAndInterrupt() {
        JSBytecodeFunction read = (JSBytecodeFunction) context.eval("(function (o) { const n = o.now(); return n; })");
        JSValue[] args = {context.eval("Date")};
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            JSNumber first = (JSNumber) vm.execute(read, JSUndefined.INSTANCE, args);
            int entry = 1 + read.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            vm.interruptCounter = entry + 100;
            context.getRuntime().requestInterrupt();
            try {
                assertThatThrownBy(() -> vm.execute(read, JSUndefined.INSTANCE, args))
                        .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(vm.interruptCounter).isEqualTo(99);
            assertThat(vm.valueStack.getStackTop()).isZero();
            assertThat(vm.valueStack.stack[0]).isNull();
            assertThat(vm.getCurrentFrame()).isNull();
            long start = System.currentTimeMillis();
            JSNumber next = (JSNumber) vm.execute(read, JSUndefined.INSTANCE, args);
            long end = System.currentTimeMillis();
            assertThat(next.value()).isBetween((double) Math.min(start, end), (double) Math.max(start, end));
            assertThat(first.value()).isPositive();
        } finally {
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testHostCallbackOwnsArguments() {
        JSObject source = context.createJSObject();
        List<JSValue[]> arguments = new ArrayList<>();
        JSNativeFunction host = new JSNativeFunction(context, "now", 0, (cx, receiver, args) -> {
            assertThat(cx.getVirtualMachine().nativeCallFrame).isNotNull();
            assertThat(receiver).isSameAs(source);
            arguments.add(args);
            return receiver;
        });
        assertThat(host.getCallingConvention()).isEqualTo(JSNativeFunction.CallingConvention.CALLBACK);
        source.set("now", host);
        context.getGlobalObject().set("clock", source);
        assertThat(context.eval("clock.now().now(1).now(2, 3).now(4, 5, 6, 7).now(8)")).isSameAs(source);
        assertThat(arguments).hasSize(5);
        assertThat(arguments.get(0)).isEmpty();
        assertThat(arguments.get(1)).containsExactly(JSNumber.of(1));
        assertThat(arguments.get(2)).containsExactly(JSNumber.of(2), JSNumber.of(3));
        assertThat(arguments.get(3)).containsExactly(JSNumber.of(4), JSNumber.of(5), JSNumber.of(6), JSNumber.of(7));
        assertThat(arguments.get(4)).containsExactly(JSNumber.of(8));
        assertThat(arguments.get(4)).isNotSameAs(arguments.get(1));
    }

    @Test
    public void testLocalBindingsAndOtherUses() {
        assertStringWithJavet("""
                function sample() {
                  let seen, t;
                  const read = () => t;
                  t = Date.now();
                  seen = read() === t;
                  return [seen, typeof t, Number.isInteger(Date.now()), Date.now() > 0].join();
                }
                sample()
                """, """
                function read() {
                  try { time = Date.now(); } catch (e) { return e.name; }
                  let time;
                  return typeof time;
                }
                read()
                """);
    }

    @Test
    public void testNativeIdentityAndRealm() {
        JSNativeFunction now = (JSNativeFunction) context.eval("Date.now");
        assertThat(now.getCallingConvention()).isEqualTo(JSNativeFunction.CallingConvention.NULLARY);
        assertThat(now.tryCallDirect(context, JSUndefined.INSTANCE, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                .isInstanceOf(JSNumber.class);
        assertThat(now.tryCallUnary(context, context.eval("[]"), JSNumber.of(7))).isInstanceOf(JSNumber.class);
        JSValue pending = JSNumber.of(42);
        context.setPendingException(pending);
        try {
            assertThat(now.tryCallDirect(context, JSUndefined.INSTANCE, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                    .isNull();
            assertThat(context.getPendingException()).isSameAs(pending);
        } finally {
            context.clearPendingException();
        }
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(now.tryCallDirect(foreign, JSUndefined.INSTANCE, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                    .isNull();
        }
        JSNativeFunction constructor = new JSNativeFunction(context, "now", 0, DateConstructor.NOW, true, true);
        assertThat(constructor.tryCallDirect(context, JSUndefined.INSTANCE, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                .isNull();
        JSNativeFunction tagged = new JSNativeFunction(context, "now", 0, DateConstructor.NOW);
        tagged.setConstructorType(JSConstructorType.BIG_INT_OBJECT);
        assertThat(tagged.tryCallDirect(context, JSUndefined.INSTANCE, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                .isNull();
    }
}
