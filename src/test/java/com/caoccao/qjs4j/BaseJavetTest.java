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

import com.caoccao.javet.enums.JavetPromiseRejectEvent;
import com.caoccao.javet.exceptions.JavetException;
import com.caoccao.javet.interfaces.IJavetSupplier;
import com.caoccao.javet.interfaces.IJavetUniFunction;
import com.caoccao.javet.interop.V8Host;
import com.caoccao.javet.interop.V8Runtime;
import com.caoccao.javet.interop.callback.IJavetPromiseRejectCallback;
import com.caoccao.javet.interop.callback.JavetPromiseRejectCallback;
import com.caoccao.javet.interop.options.V8RuntimeOptions;
import com.caoccao.javet.utils.JavetOSUtils;
import com.caoccao.javet.utils.JavetResourceUtils;
import com.caoccao.javet.values.V8Value;
import com.caoccao.javet.values.primitive.*;
import com.caoccao.javet.values.reference.V8ValueBooleanObject;
import com.caoccao.javet.values.reference.V8ValueLongObject;
import com.caoccao.javet.values.reference.V8ValuePromise;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.File;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class BaseJavetTest extends BaseTest {
    protected static final String FILE_NAME = "test.js";

    static {
        File icuDataFile = new File(JavetOSUtils.WORKING_DIRECTORY).toPath().resolve("icu/icudtl.dat").normalize()
                .toFile();
        V8RuntimeOptions.V8_FLAGS.setIcuDataFile(icuDataFile.getAbsolutePath());
    }

    protected boolean debugMode;

    protected boolean moduleMode;

    protected V8Runtime v8Runtime;

    protected void assertBigIntegerObjectWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueLongObject.class,
                v8Value -> BigInteger.valueOf(v8Value.valueOf().getValue()),
                v8Value -> v8Value.asBigIntObject().map(JSBigIntObject::getValue).map(JSBigInt::value).orElseThrow());
    }

    protected void assertBigIntegerWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueBigInteger.class, V8ValueBigInteger::getValue, JSValue::toJavaObject);
    }

    protected void assertBooleanObjectWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueBooleanObject.class, v8Value -> v8Value.valueOf().getValue(),
                JSValue::toJavaObject);
    }

    protected void assertBooleanWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueBoolean.class, V8ValueBoolean::getValue, JSValue::toJavaObject);
    }

    protected void assertDoubleWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueDouble.class, V8ValueDouble::getValue, JSValue::toJavaObject);
    }

    protected void assertErrorWithJavet(String... codeArray) {
        for (String source : codeArray) {
            for (String code : List.of(source, "'use strict';\n" + source)) {
                resetV8Context(code);
                String expectedMessage = assertThatThrownBy(
                        () -> v8Runtime.getExecutor(code).setModule(moduleMode).executeVoid())
                        .isInstanceOf(JavetException.class).actual().getMessage();
                assertThatThrownBy(() -> resetContext().eval(code, FILE_NAME, moduleMode), expectedMessage)
                        .isInstanceOf(JSException.class).hasMessage(expectedMessage);
            }
        }
    }

    /**
     * Assert that each script evaluates to the same integer. The numbers are compared as they are: a fraction, a
     * negative zero or a number that {@code int} does not have is not an integer.
     */
    protected void assertIntegerWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueInteger.class, v8Value -> v8Value.getValue().doubleValue(), value -> {
            assertThat(value).isInstanceOf(JSNumber.class);
            return ((JSNumber) value).value();
        });
    }

    protected void assertLongWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueLong.class, v8Value -> BigInteger.valueOf(v8Value.getValue()),
                JSValue::toJavaObject);
    }

    /**
     * Assert that each module leaves the same text in {@code globalThis.result}. A module has no value of its own: the
     * promise of its evaluation is fulfilled with undefined, whatever its last statement is.
     */
    protected void assertModuleResultWithJavet(String... codeArray) {
        for (String code : codeArray) {
            printCode(code);
            assertWithJavet(() -> {
                resetV8Context(code);
                try (V8Value value = v8Runtime.getExecutor(code).setModule(true).execute()) {
                    v8Runtime.await();
                    assertThat(((V8ValuePromise) value).getState()).as(code + " in V8")
                            .isEqualTo(V8ValuePromise.STATE_FULFILLED);
                }
                try (V8Value result = v8Runtime.getGlobalObject().get("result")) {
                    assertThat(result).as(code + " in V8").isInstanceOf(V8ValueString.class);
                    return ((V8ValueString) result).getValue();
                }
            }, () -> {
                if (resetContext().eval(code, FILE_NAME, true) instanceof JSPromise promise) {
                    assertThat(awaitPromise(promise)).as(code + " settles").isTrue();
                    assertThat(promise.getState()).as(code).isEqualTo(JSPromise.PromiseState.FULFILLED);
                }
                JSValue result = context.getGlobalObject().get("result");
                assertThat(result).as(code).isInstanceOf(JSString.class);
                return ((JSString) result).value();
            });
        }
    }

    protected void assertObjectWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8Value.class, v8Runtime::toObject, JSValue::toJavaObject);
    }

    /**
     * Assert that each script evaluates to a promise that neither engine settles: V8 after its microtasks have run, and
     * qjs4j after a bounded drain of its queue. For the cases where pending is the expected outcome.
     *
     * @param codeArray
     *            the scripts, each also run with a {@code 'use strict'} directive
     */
    protected void assertPendingWithJavet(String... codeArray) {
        for (String source : codeArray) {
            for (String code : List.of(source, "'use strict';\n" + source)) {
                printCode(code);
                assertWithJavet(() -> {
                    resetV8Context(code);
                    try (V8Value value = v8Runtime.getExecutor(code).setModule(moduleMode).execute()) {
                        assertThat(value).as(code).isInstanceOf(V8ValuePromise.class);
                        v8Runtime.await();
                        assertThat(((V8ValuePromise) value).getState()).as(code + " in V8")
                                .isEqualTo(V8ValuePromise.STATE_PENDING);
                        return true;
                    }
                }, () -> {
                    JSValue value = resetContext().eval(code, FILE_NAME, moduleMode);
                    assertThat(value).as(code).isInstanceOf(JSPromise.class);
                    assertThat(awaitPromise((JSPromise) value)).as(code + " settles").isFalse();
                    return true;
                });
            }
        }
    }

    private <V extends V8Value> void assertResultsWithJavet(String[] codeArray, Class<V> expectedType,
            IJavetUniFunction<V, Object, JavetException> readValue, Function<JSValue, Object> readJSValue) {
        for (String source : codeArray) {
            for (String code : List.of(source, "'use strict';\n" + source)) {
                printCode(code);
                // A promise's settlement is part of its result: a fulfilment and a rejection with the same payload
                // differ, and so does a promise that one engine leaves pending. A module's result is V8's evaluation
                // promise, which qjs4j does not return, so there only the payload is compared.
                assertWithJavet(() -> {
                    resetV8Context(code);
                    try (V8Value value = v8Runtime.getExecutor(code).setModule(moduleMode).execute()) {
                        if (value instanceof V8ValuePromise promise) {
                            v8Runtime.await();
                            int state = promise.getState();
                            assertThat(state).as(code).isNotEqualTo(V8ValuePromise.STATE_PENDING);
                            Object result;
                            try (V8Value payload = promise.getResult()) {
                                assertThat(payload).as(code).isInstanceOf(expectedType);
                                result = readValue.apply(expectedType.cast(payload));
                            }
                            if (state == V8ValuePromise.STATE_REJECTED) {
                                // The host consumes the rejection as the expected result of this assertion.
                                promise.markAsHandled();
                            }
                            return moduleMode
                                    ? result
                                    : new Settlement(state == V8ValuePromise.STATE_FULFILLED, result);
                        }
                        assertThat(value).as(code).isInstanceOf(expectedType);
                        return readValue.apply(expectedType.cast(value));
                    }
                }, () -> {
                    JSValue value = resetContext().eval(code, FILE_NAME, moduleMode);
                    if (value instanceof JSPromise promise) {
                        assertThat(awaitPromise(promise)).as(code + " settles").isTrue();
                        return moduleMode
                                ? readJSValue.apply(promise.getResult())
                                : new Settlement(promise.getState() == JSPromise.PromiseState.FULFILLED,
                                        readJSValue.apply(promise.getResult()));
                    }
                    return readJSValue.apply(value);
                });
            }
        }
    }

    protected void assertStringWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueString.class, V8ValueString::getValue, JSValue::toJavaObject);
    }

    protected void assertUndefinedWithJavet(String... codeArray) {
        assertResultsWithJavet(codeArray, V8ValueUndefined.class, v8Value -> true, JSValue::isUndefined);
    }

    protected <E extends Exception, T> void assertWithJavet(IJavetSupplier<T, E> javetSupplier,
            Supplier<T> qjs4jSupplier) {
        T expectedResult = null;
        Exception expectedException = null;
        try (PromiseRejections rejections = new PromiseRejections()) {
            rejections.install();
            try {
                expectedResult = javetSupplier.get();
            } catch (Exception e) {
                expectedException = e;
                assertThat(e).isInstanceOf(JavetException.class);
            }
        }
        if (expectedException == null) {
            T result = qjs4jSupplier.get();
            assertThat(result).isEqualTo(expectedResult);
        } else {
            String expectedMessage = expectedException.getMessage();
            assertThatThrownBy(qjs4jSupplier::get, expectedMessage).isInstanceOfSatisfying(JSException.class,
                    jsException -> {
                        assertThat(jsException.getMessage()).isEqualTo(expectedMessage);
                    });
        }
    }

    protected void printCode(String code) {
        if (debugMode) {
            System.out.println(code);
            System.out.println("----------------");
        }
    }

    protected void resetV8Context() throws JavetException {
        v8Runtime.resetContext();
    }

    /**
     * Give the next script a new realm in V8. Without one, what an earlier script left behind could pass for the
     * outcome of this one.
     */
    private void resetV8Context(String code) {
        try {
            resetV8Context();
        } catch (JavetException e) {
            throw new AssertionError("Failed to reset the context of V8 before " + code, e);
        }
    }

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        debugMode = false;
        moduleMode = false;
        V8RuntimeOptions.V8_FLAGS.setUseStrict(false);
        v8Runtime = V8Host.getV8I18nInstance().createV8Runtime();
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        assertThat(v8Runtime.getReferenceCount()).as("V8 runtime reference count").isEqualTo(0);
        v8Runtime.close();
        debugMode = false;
        moduleMode = false;
        super.tearDown();
    }

    /** A synchronous rejection can be handled by the very next await. Check after the script and its jobs finish. */
    private final class PromiseRejections implements IJavetPromiseRejectCallback, AutoCloseable {
        private JavetException failure;
        private final IJavetPromiseRejectCallback previous = v8Runtime.getPromiseRejectCallback();
        private final List<V8ValuePromise> rejected = new ArrayList<>();

        @Override
        public void callback(JavetPromiseRejectEvent event, V8ValuePromise promise, V8Value value) {
            if (event == JavetPromiseRejectEvent.PromiseRejectWithNoHandler) {
                try {
                    // Javet closes callback arguments on return. Retain a handle to the same promise.
                    rejected.add(promise.toClone(true));
                } catch (JavetException e) {
                    failure = e;
                }
            } else if (event != JavetPromiseRejectEvent.PromiseHandlerAddedAfterReject) {
                previous.callback(event, promise, value);
            }
        }

        @Override
        public void close() {
            v8Runtime.setPromiseRejectCallback(previous);
            try {
                if (failure != null) {
                    throw failure;
                }
                for (V8ValuePromise promise : rejected) {
                    if (!promise.hasHandler()) {
                        try (V8Value reason = promise.getResult()) {
                            throw new AssertionError("Unhandled V8 promise rejection: " + reason);
                        }
                    }
                }
            } catch (JavetException e) {
                throw new AssertionError("Failed to check V8 promise rejections", e);
            } finally {
                JavetResourceUtils.safeClose(rejected);
            }
        }

        void install() {
            // Tests with an explicit observer need the original event sequence.
            if (previous instanceof JavetPromiseRejectCallback) {
                v8Runtime.setPromiseRejectCallback(this);
            }
        }
    }

    /** How a promise settled, and with what, compared as one value. */
    private record Settlement(boolean fulfilled, Object result) {
    }

}
