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
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ObjectDestructuringOpcodeTest extends BaseJavetTest {
    @Test
    public void testCachedBindingsReuseBothOperands() {
        JSObject fixture = (JSObject) context.eval("""
                function read(source) {
                  const { x: first, y: second } = source;
                  return first - second;
                }
                const point = { x: 7, y: 3 };
                read(point);
                ({ read, point })
                """);
        JSBytecodeFunction read = (JSBytecodeFunction) fixture.get("read");
        JSValue point = fixture.get("point");
        VirtualMachine vm = context.getVirtualMachine();
        int base = vm.valueStack.getStackTop();
        StackFrame frame = new StackFrame(read, JSUndefined.INSTANCE, new JSValue[]{point}, 1, null,
                JSUndefined.INSTANCE, base);
        vm.activateFrame(frame, null, base, base, false, null, false);
        Opcode op;
        do {
            op = Opcode.decode(frame.instructions[frame.pc]);
            assertThat(op).isIn(Opcode.SET_LOC_UNINITIALIZED, Opcode.GET_LOC, Opcode.DUP, Opcode.TO_OBJECT);
            op.getHandler().call(op, frame);
        } while (op != Opcode.TO_OBJECT);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.SUB);
        assertThat(frame.sp).isEqualTo(base + 2);
        assertNumberValue(frame.peek(1), 7);
        assertNumberValue(frame.peek(0), 3);
        assertNumberValue(vm.interpreter.run(frame), 4);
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
