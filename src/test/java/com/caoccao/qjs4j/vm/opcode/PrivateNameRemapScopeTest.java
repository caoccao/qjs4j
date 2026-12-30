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
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.vm.StackFrame;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Only a frame that defines a class with private names looks for that class's private-name remap on its operand stack
 * when it creates a closure. Creating callbacks anywhere else, however many are already on the stack, does not search
 * it. The remap still reaches the class body, across an {@code await} or a {@code yield} inside it. Compared with V8.
 */
public class PrivateNameRemapScopeTest extends BaseJavetTest {
    @Test
    public void testOnlyAFrameDefiningAPrivateNameClassSearchesItsStack() {
        List<Boolean> searched = new ArrayList<>();
        context.getGlobalObject().set("probe", new JSNativeFunction(context, "probe", 0, (context, thisArg, args) -> {
            searched.add(((StackFrame) context.getVirtualMachine().currentFrame).isDefiningPrivateNameClass());
            return JSBoolean.TRUE;
        }));
        context.eval("""
                function receive() { return probe(); }
                function callbacks() { return receive(() => 1, () => 2, () => 3, probe()); }
                function publicClass() { class P { x = 1; m() {} } return probe(); }
                function privateClass() { class K { #p = 1; m() { return this.#p; } } return probe(); }
                callbacks(); publicClass(); privateClass();""");
        assertThat(searched).containsExactly(false, false, false, true);
    }

    @Test
    public void testPrivateNamesAcrossCallbacksAndSuspensions() {
        assertStringWithJavet(
                """
                        function receive(...callbacks) { return callbacks.map(f => f()).join(''); }
                        class C { #x = 'c'; static read(o) { return o.#x; } }
                        class D {
                          #y = 'd';
                          m() { return receive(() => C.read(new C()), () => this.#y, () => #y in this ? 'in' : 'out'); }
                        }
                        function makeE() { return class E { #z = 'e'; get() { return receive(() => this.#z, () => this.#z); } }; }
                        var E1 = makeE(), E2 = makeE();
                        [new D().m(), new E1().get(), new E2().get(), (() => { try { E1.prototype.get.call(new E2()); return 'shared'; } catch (e) { return e.name; } })()].join()""",
                """
                        async function f() {
                          class K {
                            #a = 1;
                            [await Promise.resolve('m')]() { return this.#a; }
                            static [await Promise.resolve('g')] = () => [new K().m(), #a in new K(), (() => new K().#a)()];
                            static #s = 5;
                            static s() { return K.#s; }
                          }
                          return [...K.g(), K.s()].join();
                        }
                        function* gen() {
                          class G { #v = 3; [yield 'k']() { return this.#v; } static read = (o) => o.#v; }
                          return [new G().k(), G.read(new G())].join();
                        }
                        var it = gen();
                        it.next();
                        var fromGenerator = it.next('k').value;
                        f().then(r => r + ' ' + fromGenerator)""",
                """
                        var plain = function () { return 'plain'; };
                        function pick(a, b) { return b(); }
                        class K { #p = 'p'; [pick(plain, () => 'm')]() { return this.#p; } }
                        new K().m()""");
    }
}
