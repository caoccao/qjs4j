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
import com.caoccao.qjs4j.core.property.InstanceOfCache;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.VirtualMachine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class InstanceOfOpcodeTest extends BaseJavetTest {
    @Test
    public void testBoundedPrototypeWalk() {
        JSFunction constructor = (JSFunction) context.eval("Object");
        JSObject value = context.createJSObject();
        InstanceOfCache cache = new InstanceOfCache(context);
        assertThat(cache.test(context, constructor, value)).isSameAs(JSBoolean.TRUE);
        value.setPrototype(value);
        assertThat(cache.test(context, constructor, value)).isNull();
        assertStringWithJavet("""
                (() => {
                  function C() {}
                  let object = new C();
                  for (let i = 0; i < 32; ++i) object = Object.create(object);
                  return [object instanceof C, object instanceof Array].join();
                })()
                """);
    }

    @Test
    public void testConstructorAndInstancePrototypeChanges() {
        assertStringWithJavet("""
                (() => {
                  function A() {}
                  function B() {}
                  function check(value, ctor) { return value instanceof ctor; }
                  const parent = new A(), child = Object.create(parent);
                  const log = [check(child, A), check(child, B), check(new B(), B)];
                  const arrow = () => {};
                  arrow.extra = {};
                  arrow.prototype = A.prototype;
                  log.push(check(child, arrow), check(child, B), check(child, A));
                  B.prototype = A.prototype;
                  log.push(check(child, B));
                  A.prototype = {};
                  log.push(check(child, A), check(new A(), A));
                  Object.setPrototypeOf(parent, A.prototype);
                  log.push(check(child, A), check(child, B));
                  Object.setPrototypeOf(child, null);
                  log.push(check(child, A));
                  A.prototype = 42;
                  log.push(check(null, A), check(1, A));
                  try { check(child, A); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testCustomHasInstanceAndShapeChanges() {
        assertStringWithJavet("""
                (() => {
                  function C() {}
                  const obj = new C(), log = [];
                  function check() { log.push(obj instanceof C); }
                  check();
                  delete C.name;
                  check();
                  Object.defineProperty(C, Symbol.hasInstance, {
                    configurable: true,
                    get() {
                      log.push('get');
                      return function(v) { log.push(this === C, v === obj); return 0; };
                    }
                  });
                  check();
                  delete C[Symbol.hasInstance];
                  check();
                  Object.setPrototypeOf(C, { [Symbol.hasInstance]() { throw 'inherited'; } });
                  try { check(); } catch (e) { log.push(e); }
                  Object.setPrototypeOf(C, Function.prototype);
                  check();
                  return log.join();
                })()
                """);
    }

    @Test
    public void testExoticPrototypesAndConstructors() {
        assertStringWithJavet("""
                (() => {
                  function C() {}
                  const obj = new C(), log = [obj instanceof C];
                  const proxy = new Proxy({}, {
                    getPrototypeOf() { log.push('proto'); return C.prototype; }
                  });
                  log.push(proxy instanceof C, Object.create(proxy) instanceof C);
                  const ctor = new Proxy(C, {
                    get(t, k) { log.push(String(k)); return t[k]; }
                  });
                  log.push(obj instanceof ctor, obj instanceof C.bind(null));
                  const arrow = () => {};
                  Object.defineProperty(arrow, 'prototype', {
                    get() { log.push('getter'); return C.prototype; }
                  });
                  log.push(1 instanceof arrow, obj instanceof arrow);
                  class Derived extends C {}
                  log.push(new Derived() instanceof C, obj instanceof Derived);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testIntrinsicInterrupt() {
        JSBytecodeFunction check = (JSBytecodeFunction) context.eval("(function (v, C) { return v instanceof C; })");
        JSValue[] args = {context.eval("({})"), context.eval("Object")};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            assertThat(virtualMachine.execute(check, JSUndefined.INSTANCE, args)).isSameAs(JSBoolean.TRUE);
            virtualMachine.interruptCounter = 1000;
            context.getRuntime().requestInterrupt();
            try {
                assertThatThrownBy(() -> virtualMachine.execute(check, JSUndefined.INSTANCE, args))
                        .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertThat(virtualMachine.execute(check, JSUndefined.INSTANCE, args)).isSameAs(JSBoolean.TRUE);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testSharedCacheDoesNotCrossRealms() {
        InstanceOfCache cache = new InstanceOfCache(context);
        JSFunction local = (JSFunction) context.eval("Object");
        JSObject value = context.createJSObject();
        assertThat(cache.test(context, local, value)).isSameAs(JSBoolean.TRUE);
        try (JSContext foreign = context.getRuntime().createContext()) {
            JSFunction other = (JSFunction) foreign.eval("Object");
            assertThat(cache.test(foreign, local, value)).isNull();
            assertThat(cache.test(context, other, value)).isNull();
            assertThat(cache.test(foreign, other, value)).isNull();
        }
        assertThat(cache.test(context, local, value)).isSameAs(JSBoolean.TRUE);
    }
}
