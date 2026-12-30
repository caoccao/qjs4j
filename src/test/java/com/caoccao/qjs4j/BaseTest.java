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

package com.caoccao.qjs4j;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public abstract class BaseTest {
    protected JSContext context;

    protected void assertError(JSValue value) {
        assertError(value, "Error", null);
    }

    protected void assertError(JSValue value, String expectedType, String expectedMessage) {
        assertThat(value).as("Value must be an error object").isInstanceOfSatisfying(JSObject.class, jsObject -> {
            assertThat(jsObject.get("name")).as("An error object must have a name")
                    .isInstanceOfSatisfying(JSString.class, name -> {
                        assertThat(name.value()).isEqualTo(expectedType);
                    });
            assertThat(jsObject.get("message")).as("An error object must have a message")
                    .isInstanceOfSatisfying(JSString.class, message -> {
                        if (expectedMessage == null) {
                            assertThat(message.value()).isNotNull();
                        } else {
                            assertThat(message.value()).isEqualTo(expectedMessage);
                        }
                    });
        });
    }

    protected void assertEvalJavaValue(String source, Object expected) {
        assertThat(context.eval(source).toJavaObject()).isEqualTo(expected);
    }

    protected void assertEvalNumber(String source, double expected) {
        assertNumberValue(context.eval(source), expected);
    }

    protected void assertEvalString(String source, String expected) {
        assertStringValue(context.eval(source), expected);
    }

    protected void assertEvalText(String source, String expected) {
        assertThat(context.eval(source).toString()).isEqualTo(expected);
    }

    protected void assertEvalThrows(String source, String expectedMessage) {
        assertThatThrownBy(() -> context.eval(source)).as(source).isInstanceOf(JSException.class)
                .hasMessageContaining(expectedMessage);
    }

    protected void assertEvalType(String source, Class<?> expected) {
        assertThat(context.eval(source)).isInstanceOf(expected);
    }

    protected void assertEvalValue(String source, JSValue expected) {
        assertThat(context.eval(source)).isEqualTo(expected);
    }

    protected void assertHostInterrupt(JSContext interruptedContext, String script) throws InterruptedException {
        // The request stays set until cleared, so it stops the evaluation whether it lands just before the script
        // starts or while it runs: the interrupter only has to know that evaluation is about to begin.
        CountDownLatch evaluationStarting = new CountDownLatch(1);
        Thread interrupter = new Thread(() -> {
            try {
                evaluationStarting.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            interruptedContext.getRuntime().requestInterrupt();
        });
        interrupter.start();
        evaluationStarting.countDown();
        try {
            assertThatThrownBy(() -> interruptedContext.eval(script)).isInstanceOf(JSTerminationException.class)
                    .hasMessage("execution interrupted");
        } finally {
            interrupter.join();
        }
    }

    protected void assertIteratorResult(JSValue result, JSValue expectedValue, boolean done) {
        JSObject entry = result.asObject().orElseThrow();
        assertThat(entry.get("value")).isEqualTo(expectedValue);
        assertThat(entry.get("done")).isEqualTo(JSBoolean.valueOf(done));
    }

    protected void assertNumberElements(JSArray array, int start, double... expected) {
        for (int i = 0; i < expected.length; i++) {
            assertNumberValue(array.get(start + i), expected[i]);
        }
    }

    protected void assertNumberValue(JSValue value, double expected) {
        assertThat(value).isInstanceOfSatisfying(JSNumber.class,
                number -> assertThat(number.value()).isEqualTo(expected));
    }

    protected void assertPendingException() {
        assertThat(context.hasPendingException()).isTrue();
        context.clearPendingException();
    }

    protected void assertPendingRangeError(JSValue value) {
        assertRangeError(value);
        assertPendingException();
    }

    protected void assertPendingSyntaxError(JSValue value) {
        assertSyntaxError(value);
        assertPendingException();
    }

    protected void assertPendingTypeError(JSValue value) {
        assertTypeError(value);
        assertPendingException();
    }

    protected void assertPendingTypeError(JSValue value, String expectedMessage) {
        assertTypeError(value, expectedMessage);
        assertPendingException();
    }

    protected void assertRangeError(JSValue value) {
        assertError(value, "RangeError", null);
    }

    protected void assertStringElements(JSArray array, int start, String... expected) {
        for (int i = 0; i < expected.length; i++) {
            assertStringValue(array.get(start + i), expected[i]);
        }
    }

    protected void assertStringValue(JSValue value, String expected) {
        assertThat(value).isInstanceOfSatisfying(JSString.class,
                string -> assertThat(string.value()).isEqualTo(expected));
    }

    protected void assertSyntaxError(JSValue value) {
        assertError(value, "SyntaxError", null);
    }

    protected void assertTypeError(JSValue value) {
        assertError(value, "TypeError", null);
    }

    protected void assertTypeError(JSValue value, String expectedMessage) {
        assertError(value, "TypeError", expectedMessage);
    }

    protected boolean awaitPromise(JSPromise promise) {
        for (int i = 0; i < 1000 && promise.getState() == JSPromise.PromiseState.PENDING; i++) {
            context.processMicrotasks();
        }
        return promise.getState() != JSPromise.PromiseState.PENDING;
    }

    protected BuiltinAssertions builtin(JSNativeCallback callback) {
        return builtin(callback, JSUndefined.INSTANCE);
    }

    /** Bind the receiver once for a table of native builtin input/output cases. */
    protected BuiltinAssertions builtin(JSNativeCallback callback, Object receiver) {
        return new BuiltinAssertions(callback, nativeValue(receiver));
    }

    protected JSValue callBuiltin(JSNativeCallback callback, Object receiver, JSValue[] arguments) {
        return callback.call(context, nativeValue(receiver), arguments);
    }

    protected JSValue callBuiltin(JSNativeCallback callback, Object receiver, Object... arguments) {
        return callBuiltin(callback, receiver, nativeArguments(arguments));
    }

    protected JSValue callFunction(JSNativeCallback callback, JSValue[] arguments) {
        return callBuiltin(callback, JSUndefined.INSTANCE, arguments);
    }

    protected JSValue callFunction(JSNativeCallback callback, Object... arguments) {
        return callBuiltin(callback, JSUndefined.INSTANCE, arguments);
    }

    protected JSRuntime createRuntime() {
        return new JSRuntime(
                new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader()).setTemporalEnabled(true));
    }

    /** Keep functions in the interpreter, for tests that count what it does or look at the plans of its loops. */
    protected void disableCompiledFunctions() {
        context.getVirtualMachine().codeRealm = null;
    }

    /** Start over in a runtime whose loops never get generated code, to test the plans that come before it. */
    protected void disableGeneratedCode() {
        context.getRuntime().close();
        context = new JSRuntime(new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader())
                .setTemporalEnabled(true).setLoopCompilationThreshold(-1)).createContext();
    }

    protected boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    protected String loadCode(String path) throws IOException {
        return IOUtils.resourceToString(path, StandardCharsets.UTF_8, getClass().getClassLoader());
    }

    protected JSArray nativeArray(Object... elements) {
        return new JSArray(context, nativeArguments(elements));
    }

    /** Exercise one prototype method with different receivers. */
    protected NativeMethod nativeMethod(JSNativeCallback callback) {
        return (receiver, arguments) -> callBuiltin(callback, receiver, arguments);
    }

    /** Set the supplied keys in order to their one-based positions. */
    protected JSObject numberedProperties(String... keys) {
        JSObject object = new JSObject(context);
        for (int i = 0; i < keys.length; i++) {
            object.set(keys[i], new JSNumber(i + 1));
        }
        return object;
    }

    protected JSContext resetContext() {
        IJSPromiseRejectCallback jsPromiseRejectCallback = context.getPromiseRejectCallback();
        context.getRuntime().close();
        context = createRuntime().createContext();
        context.setPromiseRejectCallback(jsPromiseRejectCallback);
        return context;
    }

    @BeforeEach
    public void setUp() throws Exception {
        context = createRuntime().createContext();
    }

    @AfterEach
    public void tearDown() throws Exception {
        context.getRuntime().close();
    }

    /** Box Java literals used by native builtin cases, preserving explicit JavaScript values and arrays. */
    protected static JSValue[] nativeArguments(Object... inputs) {
        if (inputs instanceof JSValue[] values) {
            return values;
        }
        if (inputs.length == 0) {
            return JSValue.NO_ARGS;
        }
        JSValue[] values = new JSValue[inputs.length];
        for (int i = 0; i < inputs.length; i++) {
            values[i] = nativeValue(inputs[i]);
        }
        return values;
    }

    private static JSValue nativeValue(Object input) {
        if (input instanceof String string) {
            return new JSString(string);
        }
        if (input instanceof Number number) {
            return new JSNumber(number.doubleValue());
        }
        return (JSValue) input;
    }

    protected static JSValue[] numberArgs(double... values) {
        JSValue[] arguments = new JSValue[values.length];
        for (int i = 0; i < values.length; i++) {
            arguments[i] = new JSNumber(values[i]);
        }
        return arguments;
    }

    /** Have the activations of a function poll after a whole interval, as if plans had not helped its loops. */
    protected static void pollLate(JSBytecodeFunction function) {
        FunctionCaches caches = function.getTemplate().caches;
        for (int i = 0; i < 16; i++) {
            caches.observeLoop(-1, false);
        }
        assertThat(caches.getFirstPoll()).isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
    }

    protected static Object runOnSmallStack(Callable<Object> callable) throws Exception {
        Object[] result = new Object[1];
        Throwable[] failure = new Throwable[1];
        Thread thread = new Thread(null, () -> {
            try {
                result[0] = callable.call();
            } catch (Throwable e) {
                failure[0] = e;
            }
        }, "small-stack", 256 * 1024);
        thread.start();
        thread.join();
        if (failure[0] instanceof Error error) {
            // A StackOverflowError, or a failed assertion.
            throw error;
        }
        if (failure[0] != null) {
            throw (Exception) failure[0];
        }
        return result[0];
    }

    protected static JSValue[] stringArgs(String... strings) {
        JSValue[] arguments = new JSValue[strings.length];
        for (int i = 0; i < strings.length; i++) {
            arguments[i] = new JSString(strings[i]);
        }
        return arguments;
    }

    protected final class BuiltinAssertions {
        private final JSNativeCallback callback;
        private final JSValue receiver;

        private BuiltinAssertions(JSNativeCallback callback, JSValue receiver) {
            this.callback = callback;
            this.receiver = receiver;
        }

        public JSValue call(JSValue[] arguments) {
            return callback.call(context, receiver, arguments);
        }

        public JSValue call(Object... arguments) {
            return callBuiltin(callback, receiver, arguments);
        }

        public void expectNaN(Object... arguments) {
            assertThat(call(arguments)).isInstanceOfSatisfying(JSNumber.class,
                    number -> assertThat(number.value()).isNaN());
        }

        public void expectNumber(double expected, Object... arguments) {
            assertNumberValue(call(arguments), expected);
        }

        public void expectString(String expected, Object... arguments) {
            assertStringValue(call(arguments), expected);
        }

        public void expectValue(JSValue expected, Object... arguments) {
            assertThat(call(arguments)).isEqualTo(expected);
        }
    }

    @FunctionalInterface
    protected interface NativeMethod {
        JSValue call(Object receiver, Object... arguments);
    }
}
