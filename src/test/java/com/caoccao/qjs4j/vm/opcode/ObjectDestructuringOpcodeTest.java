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
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ObjectDestructuringOpcodeTest extends BaseJavetTest {
    @Test
    public void testBindingSitesWithDifferentTargetsAndPartialReads() {
        assertStringWithJavet("""
                function read(source) {
                  const { x: a, y: b } = source;
                  const { y: c, x: d, z = a + c } = source;
                  return [a, b, c, d, z].join();
                }
                [read({ x: 1, y: 2 }), read({ x: 3, y: 4 }), read({ x: 5, y: 6, z: 7 })].join('/')
                """, """
                const saved = [];
                function read(source) {
                  try {
                    saved.push(() => x, () => y);
                    const { x, y } = source;
                  } catch (e) { saved.push(() => e); }
                }
                read({ x: 1, y: 2 });
                read({ x: 3, get y() { throw 'stop'; } });
                saved.map(f => { try { return f(); } catch (e) { return e.name; } }).join()
                """);
    }

    @Test
    public void testCachedPrefixBeforeGetterAndDefault() {
        assertStringWithJavet("""
                const log = [];
                const o = { x: 1, get y() { log.push('read'); this.x++; return this.x; }, z: 3 };
                function read(source) {
                  const { x: first, y: second, x: again, z } = source;
                  log.push(first, second, again, z);
                }
                read(o);
                read(o);
                Object.defineProperty(o, 'y', { get() { log.push('throw'); throw 42; } });
                try { read(o); } catch (e) { log.push(e); }
                log.join()
                """, """
                function read(source) {
                  const { x, y = ++source.x, [y]: value, z: { n } } = source;
                  return [x, y, value, n].join();
                }
                const o = { x: 1, y: undefined, 2: 'a', 3: 'b', z: { n: 9 } };
                [read(o), read(o)].join()
                """);
    }

    @Test
    public void testCacheInvalidationAndProxy() {
        assertStringWithJavet("""
                const log = [];
                function read(source) {
                  const { x, y } = source;
                  log.push(x, y);
                }
                const proto = { y: 2 };
                const o = Object.create(proto);
                o.x = 1;
                read(o);
                o.x = 3;
                proto.y = 4;
                read(o);
                Object.defineProperty(proto, 'y', { get() { log.push('get'); return this.x; } });
                read(o);
                read(new Proxy(o, { get(t, k, r) { log.push(k); return Reflect.get(t, k, r); } }));
                delete o.x;
                read(o);
                log.join()
                """);
    }

    @Test
    public void testCapturedLocalsAndAbruptCompletion() {
        assertStringWithJavet("""
                const saved = [];
                function capture(o) {
                  try {
                    saved.push(() => x, () => y);
                    const { x, y } = o;
                  } catch (e) { saved.push(() => e); }
                }
                const o = { x: 1, get y() { if (this.x === 2) throw 42; return 3; } };
                capture(o);
                o.x = 2;
                capture(o);
                saved.map(f => { try { return f(); } catch (e) { return e.name; } }).join()
                """);
    }

    @Test
    public void testCheckedLoadsStopAtUninitializedBinding() {
        assertStringWithJavet("""
                function read(source) {
                  const { x } = source;
                  return x + y;
                  let y;
                }
                const source = { x: 7 };
                const log = [];
                for (let i = 0; i < 3; i++) {
                  try { log.push(read(source)); } catch (e) { log.push(e.name); }
                }
                log.join()
                """);
    }

    @Test
    public void testColdBindingsReuseBothOperands() {
        JSObject fixture = (JSObject) context.eval("""
                function read(source) {
                  const { x: first, y: second } = source;
                  return first - second;
                }
                const point = { x: 7, y: 3 };
                ({ read, point })
                """);
        JSBytecodeFunction read = (JSBytecodeFunction) fixture.get("read");
        JSValue point = fixture.get("point");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int base = virtualMachine.valueStack.getStackTop();
        StackFrame frame = new StackFrame(read, JSUndefined.INSTANCE, new JSValue[]{point}, 1, null,
                JSUndefined.INSTANCE, base);
        frame.activate(virtualMachine, null, base, base, false);
        frame.sp = base;
        Opcode opcode;
        do {
            opcode = Opcode.decode(frame.instructions[frame.pc]);
            assertThat(opcode).isIn(Opcode.SET_LOC_UNINITIALIZED, Opcode.GET_LOC, Opcode.DUP, Opcode.TO_OBJECT);
            opcode.getHandler().call(opcode, frame);
        } while (opcode != Opcode.TO_OBJECT);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.SUB);
        assertThat(frame.sp).isEqualTo(base + 2);
        assertNumberValue(frame.peek(1), 7);
        assertNumberValue(frame.peek(0), 3);
        assertNumberValue(virtualMachine.interpreter.run(frame), 4);
    }

    @Test
    public void testNoSimpleBindingBeforeDefault() {
        JSBytecodeFunction read = (JSBytecodeFunction) context.eval("(o => { const { x = 1 } = o; return x; })");
        JSObject source = context.createJSObject();
        Bytecode code = read.getBytecode();
        int pc = 0;
        while (Opcode.decode(code.getInstructions()[pc]) != Opcode.TO_OBJECT) {
            pc += Opcode.decode(code.getInstructions()[pc]).getSize();
        }
        FunctionCaches caches = new FunctionTemplate(code).getCaches();
        assertThat(caches.getObjectBindings(pc, source)).isNull();
        assertThat(caches.findFieldReadCache(0)).isNull();
        assertNumberValue(read.call(context, JSUndefined.INSTANCE, source), 1);
    }

    @Test
    public void testOperandStackAtCapacity() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(2));
                JSContext limited = runtime.createContext()) {
            JSFunction read = (JSFunction) limited.eval("""
                    (function (source) {
                      const { a, b, c } = source;
                      return a + b + c;
                    })
                    """);
            JSObject source = limited.createJSObject();
            source.set("a", JSNumber.of(1));
            source.set("b", JSNumber.of(2));
            source.set("c", JSNumber.of(3));
            assertNumberValue(read.call(limited, JSUndefined.INSTANCE, source), 6);
            source.set("b", JSNumber.of(7));
            assertNumberValue(read.call(limited, JSUndefined.INSTANCE, source), 11);
        }
    }

    @Test
    public void testOwnBindingsFollowTheSourceLayout() {
        assertStringWithJavet("""
                const log = [];
                function read(source) {
                  const { x: first, y, x: last } = source;
                  log.push(first, y, last);
                }
                const a = { x: 1, y: 2 };
                read(a);
                read({ x: 3, y: 4 });
                a.y = 5;
                read(a);
                read({ y: 7, x: 6 });
                Object.defineProperty(a, 'y', { get() { log.push('get'); return ++this.x; } });
                read(a);
                read(new Proxy({ x: 8, y: 9 }, {
                  get(target, key) { log.push(key); return target[key]; }
                }));
                const inherited = { x: 10, y: 11 };
                delete inherited.y;
                Object.setPrototypeOf(inherited, { y: 12 });
                read(inherited);
                read({ x: 13, y: 14 });
                log.join()
                """);
    }

    @Test
    public void testPrimitiveAndNullishSources() {
        assertStringWithJavet("""
                const log = [];
                function read(source) {
                  const { length, [log.push('key')]: value } = source;
                  return length;
                }
                log.push(read({ length: 1 }), read({ length: 2 }), read('abc'));
                for (const v of [null, undefined]) {
                  try { read(v); } catch (e) { log.push(e.name); }
                }
                log.join()
                """);
    }
}
