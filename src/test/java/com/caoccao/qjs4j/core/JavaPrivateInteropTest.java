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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseTest;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

public class JavaPrivateInteropTest extends BaseTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(
                new JSRuntimeOptions().setJavaInteropEnabled(true).setJavaInteropPrivateAccessEnabled(true));
    }

    @Test
    public void testDefaultModeDoesNotExposePrivateMembers() {
        try (JSRuntime otherRuntime = new JSRuntime(); JSContext other = otherRuntime.createContext()) {
            other.setJavaGlobal("host", new PrivateFixture(3));
            assertThat(other.eval("""
                    [typeof host.value, typeof host.increment, typeof host.parentValue].join('|');
                    """).toJavaObject()).isEqualTo("undefined|undefined|undefined");
        }
    }

    @Test
    public void testInheritedPrivateMembersAndOverloads() {
        context.setJavaGlobal("host", new PrivateFixture(1));
        assertEvalString("""
                host.parentValue = 6;
                [host.parentValue, host.parentMethod(), host.select(2), host.select('x'),
                 host.shadow].join('|');
                """, "6|parent:6|int:2|string:x|child");
    }

    @Test
    public void testInjectedInstancePrivateFieldsAndMethodsRetainIdentity() {
        PrivateFixture fixture = new PrivateFixture(2);
        context.setJavaGlobal("host", fixture);
        assertEvalString("""
                const before = host.value;
                host.value = 7;
                const sum = host.increment(3);
                [before, sum, host.value, host.self() === host].join('|');
                """, "2|10|10|true");
        assertThat(fixture.value).isEqualTo(10);
        assertThat(context.getJavaInterop().unwrap(context.eval("host"))).isSameAs(fixture);
    }

    @Test
    public void testPrivateConstructorsStaticsAndNestedClasses() {
        context.setJavaGlobal("Fixture", PrivateFixture.class);
        assertEvalString("""
                Fixture.counter = 8;
                const object = new Fixture(4);
                const nested = new Fixture.Nested('nested');
                [object.value, Fixture.staticMethod(), nested.name,
                 object instanceof Fixture].join('|');
                """, "4|static:8|nested|true");
        assertThat(PrivateFixture.counter).isEqualTo(8);
    }

    @Test
    public void testPrivateFieldsDoNotHidePublicCollectionMethods() {
        assertEvalString("""
                const list = new java.util.ArrayList();
                list.add('value');
                const map = new java.util.HashMap();
                map.put('key', 'value');
                [list.size(), map.size(), map.entrySet().size()].join('|');
                """, "1|1|1");
    }

    @Test
    public void testPrivateFinalFieldsStayReadOnly() {
        context.setJavaGlobal("host", new PrivateFixture(1));
        assertEvalString("""
                'use strict';
                let blocked = false;
                try { host.fixed = 7; } catch (error) { blocked = error instanceof TypeError; }
                [host.fixed, blocked].join('|');
                """, "5|true");
    }

    @Test
    public void testPrivateLookupByClassName() {
        assertEvalNumber("""
                const Type = Java.type('com.caoccao.qjs4j.core.JavaPrivateInteropTest$PrivateFixture');
                new Type(9).value;
                """, 9);
    }

    @Test
    public void testPublicInterfaceMethodsStillWorkInPrivateMode() {
        context.setJavaGlobal("list", Collections.singletonList("value"));
        assertEvalString("""
                [list.size(), list.get(0)].join('|');
                """, "1|value");
    }

    private static class ParentFixture {
        private int parentValue = 2;
        private String shadow = "parent";

        private String parentMethod() {
            return "parent:" + parentValue;
        }

        private String select(int value) {
            return "int:" + value;
        }
    }

    private static class PrivateFixture extends ParentFixture {
        private static int counter;
        private final int fixed = 5;
        private String shadow = "child";
        private int value;

        private PrivateFixture(int value) {
            this.value = value;
        }

        private int increment(int amount) {
            return value += amount;
        }

        private String select(String value) {
            return "string:" + value;
        }

        private PrivateFixture self() {
            return this;
        }

        private static String staticMethod() {
            return "static:" + counter;
        }

        private static class Nested {
            private String name;

            private Nested(String name) {
                this.name = name;
            }
        }
    }
}
