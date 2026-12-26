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
import com.caoccao.qjs4j.core.interop.JavaInterop;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class JavaInteropTest extends BaseTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setJavaInteropEnabled(true));
    }

    @Test
    public void testArgumentConversionPreservesUnexpectedHostFailures() {
        IllegalArgumentException failure = new IllegalArgumentException("host callback failure");
        context.setJavaGlobal("scope", new InteropFixture());
        context.getGlobalObject().set("failHost", new JSNativeFunction(context, "failHost", 0, (ctx, thisArg, args) -> {
            throw failure;
        }));
        assertThatThrownBy(() -> context.eval("""
                scope.echo({ get value() { return failHost(); } });
                """)).isInstanceOf(JSTerminationException.class).rootCause().isSameAs(failure);
    }

    @Test
    public void testArrayConversionReadsGettersOnceAndPreservesThrownValues() {
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalString("""
                let reads = 0;
                const values = [1, 2];
                Object.defineProperty(values, 0, { get() { reads++; return 3; } });
                const result = scope.sum(values);
                const marker = {};
                const invalid = [1];
                Object.defineProperty(invalid, 0, { get() { throw marker; } });
                let caught = false;
                try { scope.sum(invalid); } catch (error) { caught = error === marker; }
                [result, reads, caught].join('|');
                """, "5|1|true");
    }

    @Test
    public void testBeanPropertiesReadAndWriteJavaState() {
        InteropFixture fixture = new InteropFixture();
        context.setJavaGlobal("scope", fixture);
        fixture.setLabel("from Java");
        assertEvalString("""
                const initial = scope.label;
                scope.label = 'from JavaScript';
                scope.active = true;
                [initial, scope.label, scope.getLabel(), scope.active, scope.isActive()].join('|');
                """, "from Java|from JavaScript|from JavaScript|true|true");
        assertThat(fixture.getLabel()).isEqualTo("from JavaScript");
        assertThat(fixture.isActive()).isTrue();
    }

    @Test
    public void testClosedContextRejectsFurtherJavaWrapping() {
        try (JSRuntime runtime = new JSRuntime()) {
            JSContext other = runtime.createContext();
            JavaInterop interop = other.getJavaInterop();
            other.setJavaGlobal("scope", new InteropFixture());
            other.close();
            assertThatThrownBy(() -> interop.wrap(new InteropFixture())).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(other::getJavaInterop).isInstanceOf(IllegalStateException.class);
            assertThat(other.getGlobalObject().getOwnPropertyKeys()).isEmpty();
        }
    }

    @Test
    public void testConstructorAndMethodExceptionsAreCatchableWithOriginalJavaException() {
        InteropFixture fixture = new InteropFixture();
        IllegalArgumentException constructorFailure = new IllegalArgumentException("constructor failure");
        context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
        context.setJavaGlobal("scope", fixture);
        context.setJavaGlobal("constructorFailure", constructorFailure);
        assertEvalJavaValue("""
                let methodCaught = false;
                try {
                    scope.fail();
                } catch (error) {
                    methodCaught = error instanceof Error && error.name === 'Error'
                        && error.message.includes('method failure')
                        && error.javaException === scope.failure
                        && error.javaException.getMessage() === 'method failure';
                }
                let constructorCaught = false;
                try {
                    new Fixture.FailingConstructor(constructorFailure);
                } catch (error) {
                    constructorCaught = error instanceof Error && error.name === 'Error'
                        && error.message.includes('constructor failure')
                        && error.javaException === constructorFailure;
                }
                methodCaught && constructorCaught;
                """, true);
    }

    @Test
    public void testConstructorsAndMethodsSelectIntBeforeDoubleForIntegralArguments() {
        JSNativeFunction constructor = context.getJavaInterop().importClass(InteropFixture.class);
        context.getGlobalObject().set("Fixture", constructor);
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalString("""
                [new Fixture().constructed,
                 new Fixture(7).constructed,
                 new Fixture(1.25).constructed,
                 new Fixture('text').constructed,
                 scope.selectNumber(7),
                 scope.selectNumber(1.25)].join('|');
                """, "default|int:7|double:1.25|string:text|int:7|double:1.25");
    }

    @Test
    public void testDefaultRuntimeDoesNotExposeJavaGlobals() {
        assertThat(new JSRuntimeOptions().isJavaInteropEnabled()).isFalse();
        try (JSRuntime runtime = new JSRuntime(); JSContext defaultContext = runtime.createContext()) {
            assertThat(defaultContext.eval("""
                    [typeof Java, typeof Packages, typeof java, typeof javax, typeof importClass]
                        .every(type => type === 'undefined')
                        && ['Java', 'Packages', 'java', 'javax', 'importClass']
                            .every(name => !(name in globalThis));
                    """)).isEqualTo(JSBoolean.TRUE);
        }
    }

    @Test
    public void testExistingJSValuesPassThroughWithoutLosingIdentity() {
        JavaInterop interop = context.getJavaInterop();
        JSValue original = context.eval("""
                ({ message: 'original' });
                """);
        assertThat(interop.wrap(original)).isSameAs(original);
        assertThat(context.setJavaGlobal("original", original)).isSameAs(original);
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalJavaValue("""
                scope.echoValue(original) === original && original.message === 'original';
                """, true);
    }

    @Test
    public void testFatalJavaErrorsPropagateThroughMethodsAndConstructors() {
        InteropFixture fixture = new InteropFixture();
        context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
        context.setJavaGlobal("scope", fixture);
        context.setJavaGlobal("fatalFailure", fixture.fatalError);
        assertThatThrownBy(() -> context.eval("""
                try {
                    scope.fatal();
                } catch (error) {
                    'caught in JavaScript';
                }
                """)).isSameAs(fixture.fatalError);
        assertThatThrownBy(() -> context.eval("""
                try {
                    new Fixture.FailingConstructor(fatalFailure);
                } catch (error) {
                    'caught in JavaScript';
                }
                """)).isSameAs(fixture.fatalError);
    }

    @Test
    public void testInjectedObjectsWorkWithoutEnablingGlobalClassLookup() {
        List<String> values = new ArrayList<>();
        values.add("from Java");
        try (JSRuntime runtime = new JSRuntime(); JSContext defaultContext = runtime.createContext()) {
            JSValue wrapper = defaultContext.setJavaGlobal("values", values);
            assertThat(defaultContext.getJavaInterop().unwrap(wrapper)).isSameAs(values);
            assertThat(defaultContext.eval("""
                    values.add('from JavaScript');
                    values.get(0) === 'from Java' && values.size() === 2
                        && typeof Java === 'undefined' && typeof Packages === 'undefined'
                        && typeof java === 'undefined' && typeof javax === 'undefined'
                        && typeof importClass === 'undefined';
                    """)).isEqualTo(JSBoolean.TRUE);
            assertThat(values).containsExactly("from Java", "from JavaScript");
        }
    }

    @Test
    public void testInstanceofUsesJavaTypeRelationships() {
        assertEvalJavaValue("""
                const list = new java.util.ArrayList();
                list instanceof java.util.ArrayList && list instanceof java.util.List
                    && list instanceof java.lang.Object && !(list instanceof java.lang.String)
                    && !({} instanceof java.lang.Object);
                """, true);
    }

    @Test
    public void testInvalidConstructorAndMethodArgumentsProduceTypeErrors() {
        context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalJavaValue("""
                const invalidCalls = [
                    () => new Fixture(1, 2, 3),
                    () => scope.requireInt({}),
                    () => scope.requireInt(),
                    () => scope.sum([1, {}]),
                    () => scope.requireLongArray([2 ** 63]),
                    () => Object.getOwnPropertyDescriptor(scope, 'number').set.call(scope)
                ];
                invalidCalls.every(call => {
                    try {
                        call();
                        return false;
                    } catch (error) {
                        return error instanceof TypeError;
                    }
                });
                """, true);
    }

    @Test
    public void testJavaArrayReflectionEnumerationAndNonExtensibility() {
        int[] numbers = {1, 2, 3};
        context.setJavaGlobal("numbers", numbers);
        assertEvalString("""
                const present = 1 in numbers;
                const descriptor = Object.getOwnPropertyDescriptor(numbers, '2');
                const keys = Object.keys(numbers).join(',');
                Object.preventExtensions(numbers);
                Reflect.set(numbers, '1', 9);
                const removed = Reflect.deleteProperty(numbers, '0');
                [present, descriptor.get.call(numbers), keys, numbers[1], removed,
                 Reflect.ownKeys(numbers).join(',')].join('|');
                """, "true|3|0,1,2|9|false|0,1,2,length");
        assertThat(numbers).containsExactly(1, 9, 3);
    }

    @Test
    public void testJavaArraysExposeLiveLengthAndIndexedElements() {
        int[] numbers = {1, 2, 3};
        String[] names = {"before", "second"};
        context.setJavaGlobal("numbers", numbers);
        context.setJavaGlobal("names", names);
        numbers[1] = 8;
        names[1] = "from Java";
        assertEvalString("""
                numbers[0] = numbers[1] + 2;
                names[0] = 'from JavaScript';
                [numbers.length, numbers[0], numbers[1], numbers[2],
                 names.length, names[0], names[1]].join('|');
                """, "3|10|8|3|2|from JavaScript|from Java");
        assertThat(numbers).containsExactly(10, 8, 3);
        assertThat(names).containsExactly("from JavaScript", "from Java");
    }

    @Test
    public void testJavaObjectIdentitySurvivesWrappingAndReturningThis() {
        InteropFixture fixture = new InteropFixture();
        JavaInterop interop = context.getJavaInterop();
        JSValue wrapper = interop.wrap(fixture);
        assertThat(context.setJavaGlobal("scope", fixture)).isSameAs(wrapper);
        assertThat(interop.unwrap(wrapper)).isSameAs(fixture);
        assertEvalJavaValue("""
                scope.self() === scope && scope.echo(scope) === scope;
                """, true);
        assertThat(interop.unwrap(context.eval("""
                scope.self();
                """))).isSameAs(fixture);
    }

    @Test
    public void testJavaScriptArraysConvertToTypedJavaParametersAndResults() {
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalString("""
                const scaled = scope.scale([2, 3], 4);
                [scope.sum([2, 3, 4]), scope.join(['a', 'b']),
                 scaled.length, scaled[0], scaled[1]].join('|');
                """, "9|a,b|2|8|12");
    }

    @Test
    public void testLargeJavaArraysCanBeInjectedWithoutPerElementAllocation() {
        byte[] bytes = new byte[1_000_000];
        context.setJavaGlobal("bytes", bytes);
        assertEvalNumber("""
                bytes[999999] = 42;
                bytes[999999] + bytes.length;
                """, 1_000_042);
        assertThat(bytes[999_999]).isEqualTo((byte) 42);
    }

    @Test
    public void testNullSelectsMostSpecificOverloadAndRejectsUnrelatedOverloads() {
        context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalString("""
                let ambiguousMethod = false;
                try {
                    scope.ambiguous(null);
                } catch (error) {
                    ambiguousMethod = error instanceof TypeError;
                }
                let ambiguousConstructor = false;
                try {
                    new Fixture.Ambiguous(null);
                } catch (error) {
                    ambiguousConstructor = error instanceof TypeError;
                }
                [scope.nullable(null), new Fixture(null).constructed,
                 ambiguousMethod, ambiguousConstructor].join('|');
                """, "string|string:null|true|true");
    }

    @Test
    public void testOptInClassLookupSupportsJavaTypePackagesAndPackageGlobals() {
        assertEvalString("""
                const TypedList = Java.type('java.util.ArrayList');
                const typed = new TypedList();
                const packaged = new Packages.java.util.ArrayList();
                const direct = new java.util.ArrayList();
                typed.add('typed');
                packaged.add('packaged');
                direct.add('direct');
                importClass(java.util.ArrayList);
                const imported = new ArrayList();
                imported.add('imported');
                const name = new javax.xml.namespace.QName('urn:test', 'name');
                [typed.get(0), packaged.get(0), direct.get(0), imported.get(0), name.toString()].join('|');
                """, "typed|packaged|direct|imported|{urn:test}name");
    }

    @Test
    public void testPrivateJdkImplementationsExposePublicInterfaceMethods() {
        List<String> singleton = Collections.singletonList("only");
        List<String> readOnly = Collections.unmodifiableList(Arrays.asList("a", "b"));
        context.setJavaGlobal("singleton", singleton);
        context.setJavaGlobal("readOnly", readOnly);
        assertEvalString("""
                [singleton.get(0), singleton.size(), readOnly.get(1),
                 readOnly.contains('b'), readOnly.size()].join('|');
                """, "only|1|b|true|2");
    }

    @Test
    public void testPublicFieldsAreLiveAndFinalFieldsCannotBeChanged() {
        InteropFixture fixture = new InteropFixture();
        context.setJavaGlobal("scope", fixture);
        fixture.number = 7;
        assertEvalString("""
                'use strict';
                scope.number += 5;
                let finalWriteRejected = false;
                try {
                    scope.fixed = 0;
                } catch (error) {
                    finalWriteRejected = error instanceof TypeError;
                }
                [scope.number, scope.fixed, finalWriteRejected].join('|');
                """, "12|17|true");
        assertThat(fixture.number).isEqualTo(12);
        assertThat(fixture.fixed).isEqualTo(17);
    }

    @Test
    public void testPublicNestedClassesAndClassArguments() {
        context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalString("""
                const nested = new Fixture.Nested('nested');
                [nested.label, scope.typeName(java.lang.String),
                 scope.sameClass(Fixture, scope.getClass()),
                 scope.sameClass(java.lang.String, java.lang.String.class),
                 scope.getClass().getName() === Fixture.class.getName(),
                 scope.typeNames([java.lang.String, java.lang.Integer.class])].join('|');
                """, "nested|java.lang.String|true|true|true|java.lang.String,java.lang.Integer");
    }

    @Test
    public void testStaticMethodsAndFields() {
        int originalCount = InteropFixture.staticCount;
        try {
            context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
            InteropFixture.staticCount = 4;
            assertEvalString("""
                    'use strict';
                    Fixture.staticCount += 3;
                    let finalWriteRejected = false;
                    try {
                        Fixture.CONSTANT = 'changed';
                    } catch (error) {
                        finalWriteRejected = error instanceof TypeError;
                    }
                    [Fixture.staticJoin('a', 'b'), Fixture.staticCount, Fixture.CONSTANT,
                     finalWriteRejected, java.lang.Integer.MAX_VALUE, java.lang.Math.max(2, 5)].join('|');
                    """, "a:b|7|constant|true|2147483647|5");
            assertThat(InteropFixture.staticCount).isEqualTo(7);
        } finally {
            InteropFixture.staticCount = originalCount;
        }
    }

    @Test
    public void testVarargsSupportMethodsConstructorsAndExplicitArrays() {
        context.getGlobalObject().set("Fixture", context.getJavaInterop().importClass(InteropFixture.class));
        context.setJavaGlobal("scope", new InteropFixture());
        assertEvalString("""
                [scope.joinValues('p'), scope.joinValues('p', 'a', 'b'),
                 scope.joinValues('p', ['a', 'b']), scope.select('a'), scope.select('a', 'b'),
                 new Fixture.Varargs('p', 'a', 'b').value,
                 new Fixture.Varargs('p', ['a', 'b']).value].join('|');
                """, "p:|p:a,b|p:a,b|fixed:a|varargs:a,b|p:a,b|p:a,b");
    }

    public static class InteropFixture {
        public static final String CONSTANT = "constant";
        public static int staticCount = 3;
        private boolean active;
        public final String constructed;
        public final IOException failure = new IOException("method failure");
        public final AssertionError fatalError = new AssertionError("fatal interop error");
        public final int fixed = 17;
        private String label = "initial";
        public int number;

        public InteropFixture() {
            constructed = "default";
        }

        public InteropFixture(double value) {
            constructed = "double:" + value;
        }

        public InteropFixture(int value) {
            constructed = "int:" + value;
        }

        public InteropFixture(Object value) {
            constructed = "object";
        }

        public InteropFixture(String value) {
            constructed = "string:" + value;
        }

        public String ambiguous(Integer value) {
            return "integer";
        }

        public String ambiguous(String value) {
            return "string";
        }

        public Object echo(Object value) {
            return value;
        }

        public JSValue echoValue(JSValue value) {
            return value;
        }

        public void fail() throws IOException {
            throw failure;
        }

        public void fatal() {
            throw fatalError;
        }

        public String getLabel() {
            return label;
        }

        public boolean isActive() {
            return active;
        }

        public String join(String[] values) {
            return String.join(",", values);
        }

        public String joinValues(String prefix, String... values) {
            return prefix + ":" + String.join(",", values);
        }

        public String nullable(CharSequence value) {
            return "sequence";
        }

        public String nullable(Object value) {
            return "object";
        }

        public String nullable(String value) {
            return "string";
        }

        public int requireInt(int value) {
            return value;
        }

        public int requireLongArray(long[] values) {
            return values.length;
        }

        public boolean sameClass(Class<?> left, Class<?> right) {
            return left == right;
        }

        public int[] scale(int[] values, int factor) {
            int[] scaled = new int[values.length];
            for (int i = 0; i < values.length; i++) {
                scaled[i] = values[i] * factor;
            }
            return scaled;
        }

        public String select(String value) {
            return "fixed:" + value;
        }

        public String select(String... values) {
            return "varargs:" + String.join(",", values);
        }

        public String selectNumber(double value) {
            return "double:" + value;
        }

        public String selectNumber(int value) {
            return "int:" + value;
        }

        public InteropFixture self() {
            return this;
        }

        public void setActive(boolean active) {
            this.active = active;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public int sum(int[] values) {
            int sum = 0;
            for (int value : values) {
                sum += value;
            }
            return sum;
        }

        public String typeName(Class<?> type) {
            return type.getName();
        }

        public String typeNames(Class<?>[] types) {
            List<String> names = new ArrayList<>();
            for (Class<?> type : types) {
                names.add(type.getName());
            }
            return String.join(",", names);
        }

        public static String staticJoin(String first, String second) {
            return first + ":" + second;
        }

        public static class Ambiguous {
            public Ambiguous(Integer value) {
            }

            public Ambiguous(String value) {
            }
        }

        public static class FailingConstructor {
            public FailingConstructor(Throwable failure) throws Throwable {
                throw failure;
            }
        }

        public static class Nested {
            public final String label;

            public Nested(String label) {
                this.label = label;
            }
        }

        public static class Varargs {
            public final String value;

            public Varargs(String prefix, String... values) {
                value = prefix + ":" + String.join(",", values);
            }
        }
    }
}
