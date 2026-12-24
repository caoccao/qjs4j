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

package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class InstanceLayoutTest extends BaseJavetTest {
    private static final JSPropertyKey X = JSPropertyKey.fromString("x");
    private static final JSPropertyKey Y = JSPropertyKey.fromString("y");

    private InstanceLayout.Builder builder(String prototype) {
        return new InstanceLayout.Builder(context, (JSObject) context.eval(prototype));
    }

    @Test
    public void testAssignmentNeedsAPlainChainWithoutTheName() {
        assertThat(builder("({ y: 1 })").assign(X)).isZero();
        assertThat(builder("({ x: 1 })").assign(X)).isEqualTo(-1);
        assertThat(builder("({ __proto__: { set x(v) {} } })").assign(X)).isEqualTo(-1);
        assertThat(builder("[]").assign(X)).isEqualTo(-1);
        assertThat(builder("({ __proto__: new Proxy({}, {}) })").assign(X)).isEqualTo(-1);
        assertThat(builder("({})").assign(JSPropertyKey.fromString("__proto__"))).isEqualTo(-1);
        assertThat(builder("Array.from({ length: 8 }).reduce((o) => ({ __proto__: o }), null)").assign(X)).isZero();
        assertThat(builder("Array.from({ length: 9 }).reduce((o) => ({ __proto__: o }), null)").assign(X))
                .isEqualTo(-1);
        // A definition does not look at the chain.
        assertThat(builder("({ x: 1 })").define(X)).isZero();
        assertThat(builder("[]").define(X)).isZero();
    }

    @Test
    public void testChainChangesEndTheMatch() {
        context.eval("var parent = {}, prototype = { __proto__: parent, method() {} };");
        InstanceLayout.Builder builder = builder("prototype");
        assertThat(builder.assign(X)).isZero();
        InstanceLayout layout = builder.build();
        assertThat(layout.matches((JSObject) context.eval("prototype"))).isTrue();
        assertThat(layout.matches((JSObject) context.eval("prototype.method = 1; prototype"))).isTrue();
        // Another prototype with the same properties and the same parent shapes gives the same instances.
        assertThat(layout.matches((JSObject) context.eval("parent"))).isFalse();
        assertThat(layout.matches((JSObject) context.eval("parent.added = 1; prototype"))).isFalse();
        // Without the property the parent has the shape that it had before.
        assertThat(layout.matches((JSObject) context.eval("delete parent.added; prototype"))).isTrue();
        assertThat(layout.matches((JSObject) context.eval("Object.setPrototypeOf(parent, null); prototype"))).isFalse();
    }

    @Test
    public void testSlotsAndAttributes() {
        InstanceLayout.Builder builder = builder("({})");
        JSPropertyKey secret = JSPropertyKey.fromSymbol(JSSymbol.privateName("#secret"));
        assertThat(builder.assign(X)).isZero();
        assertThat(builder.definePrivate(secret)).isEqualTo(1);
        assertThat(builder.definePrivate(secret)).isEqualTo(-1);
        assertThat(builder.define(Y)).isEqualTo(2);
        assertThat(builder.assign(X)).isZero();
        assertThat(builder.define(X)).isZero();
        assertThat(builder.find(secret)).isEqualTo(1);
        assertThat(builder.find(JSPropertyKey.fromString("z"))).isEqualTo(-1);
        JSObject prototype = (JSObject) context.eval("({})");
        JSValue[] values = {JSNumber.of(1), JSNumber.of(2), JSNumber.of(3)};
        JSObject instance = builder.build().create(context, prototype, values);
        assertThat(instance.getPrototype()).isSameAs(prototype);
        context.getGlobalObject().set(JSPropertyKey.fromString("instance"), instance);
        assertThat(context.eval("""
                instance.z = 4;
                delete instance.x;
                instance.w = 5;
                JSON.stringify(instance) + JSON.stringify(Object.getOwnPropertyDescriptor(instance, 'y'))
                """).toString()).isEqualTo(
                "{\"y\":3,\"z\":4,\"w\":5}{\"value\":3,\"writable\":true,\"enumerable\":true,\"configurable\":true}");
    }
}
