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
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A property descriptor records which fields are present separately from their values, so an absent getter and a getter
 * that is present and {@code undefined} stay different without a sentinel value. The script cases are compared with V8.
 */
public class PropertyDescriptorTest extends BaseJavetTest {
    @Test
    public void testDescriptorsSeenByScripts() {
        assertStringWithJavet(
                """
                        var o = {};
                        Object.defineProperty(o, 'v', { value: 1 });
                        Object.defineProperty(o, 'g', { get: undefined, enumerable: true });
                        Object.defineProperty(o, 'w', {});
                        var describe = name => JSON.stringify(Object.getOwnPropertyDescriptor(o, name),
                          (key, value) => value === undefined ? 'undefined' : value);
                        [describe('v'), describe('g'), describe('w'), 'get' in Object.getOwnPropertyDescriptor(o, 'g')].join(' | ')""");
    }

    @Test
    public void testPresenceIsTrackedApartFromValues() {
        PropertyDescriptor empty = new PropertyDescriptor();
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.isGenericDescriptor()).isTrue();
        assertThat(empty).hasToString("PropertyDescriptor{}");

        PropertyDescriptor withValue = new PropertyDescriptor();
        withValue.setValue(new JSNumber(7));
        assertThat(withValue.isEmpty()).isFalse();
        withValue.completeAsData();
        assertThat(withValue.getValue()).isEqualTo(new JSNumber(7));
        assertThat(withValue)
                .hasToString("PropertyDescriptor{value=7, writable=false, enumerable=false, " + "configurable=false}");
        withValue.setValue(null);
        assertThat(withValue.hasValue()).isFalse();

        PropertyDescriptor noValue = new PropertyDescriptor();
        noValue.setWritable(true);
        noValue.completeAsData();
        assertThat(noValue.getValue()).isSameAs(JSUndefined.INSTANCE);

        PropertyDescriptor accessor = new PropertyDescriptor();
        accessor.setGetter(null);
        accessor.setSetter(new JSNativeFunction(context, "set", 1, (callerContext, thisArg, args) -> thisArg));
        assertThat(accessor.isEmpty()).isFalse();
        assertThat(accessor.hasGetter()).isTrue();
        assertThat(accessor.getGetter()).isNull();
        assertThat(accessor).hasToString("PropertyDescriptor{get=undefined, set=function}");
        accessor.setGetter(new JSNativeFunction(context, "get", 0, (callerContext, thisArg, args) -> thisArg));
        accessor.setSetter(null);
        assertThat(accessor).hasToString("PropertyDescriptor{get=function, set=undefined}");
    }
}
