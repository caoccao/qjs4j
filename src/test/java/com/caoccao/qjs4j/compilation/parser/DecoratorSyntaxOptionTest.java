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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The decorators proposal's syntax — {@code @decorator} and {@code accessor} fields — is a runtime option. By default
 * it is a syntax error, as in V8, and {@code accessor} is an ordinary element name.
 */
public class DecoratorSyntaxOptionTest extends BaseJavetTest {
    @Test
    public void testAccessorIsAnOrdinaryNameByDefault() {
        assertStringWithJavet("""
                class A { accessor; accessor2 = 1; static accessor = 3; }
                class B { accessor() { return 2; } get accessor2() { return 4; } }
                class C { accessor
                  x = 5 }
                [Object.keys(new A()).join(), new B().accessor(), new B().accessor2, A.accessor, new C().x,
                  'accessor' in new C()].join()""");
    }

    @Test
    public void testDecoratorSyntaxIsAnErrorByDefault() {
        assertThat(new JSRuntimeOptions().isDecoratorsEnabled()).isFalse();
        assertErrorWithJavet("class A { accessor x }", "class A { static accessor x = 1 }", "class A { accessor #x }",
                "class A { accessor [k] }", "class A { accessor 'x' }", "function dec() {} @dec class A {}",
                "function dec() {} class A { @dec m() {} }", "function dec() {} (@dec class {})");
    }

    @Test
    public void testTheOptionAcceptsDecoratorSyntax() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setDecoratorsEnabled(true));
                JSContext enabled = runtime.createContext()) {
            assertThat(runtime.getOptions().isDecoratorsEnabled()).isTrue();
            assertThat(enabled.eval("""
                    function dec() {}
                    class A { accessor x = 1; static accessor y = 2; @dec m() { return 3; } }
                    const a = new A();
                    a.x += 10;
                    const descriptor = Object.getOwnPropertyDescriptor(A.prototype, 'x');
                    const B = @dec class {};
                    [a.x, A.y, a.m(), typeof descriptor.get, typeof descriptor.set, typeof B].join()""").toString())
                    .isEqualTo("11,2,3,function,function,function");
        }
    }
}
