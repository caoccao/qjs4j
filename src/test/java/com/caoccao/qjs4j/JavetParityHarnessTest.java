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
import com.caoccao.javet.exceptions.JavetError;
import com.caoccao.javet.exceptions.JavetException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The parity assertions compare how a promise settles, not only what it settles with: a promise one engine leaves
 * pending does not pass for an undefined result, and {@code assertPendingWithJavet} accepts only a promise that both
 * leave pending.
 */
public class JavetParityHarnessTest extends BaseJavetTest {
    /** The beginning of a conditional expression that is true in qjs4j and false in V8. */
    private static final String QJS4J_ONLY = "Object.prototype.toString.call(globalThis) === '[object global]' ";
    /** V8 never settles this; qjs4j rejects it with the mapper's error, as the specification says. */
    private static final String SETTLED_ONLY_BY_QJS4J = """
            const it = { [Symbol.asyncIterator]() { return this; },
              next() { return { value: 1 }; }, return() { throw new Error('close'); } };
            Array.fromAsync(it, () => { throw new Error('map'); }).then(() => undefined, () => undefined)""";

    @Test
    public void testAnIntegerIsComparedAsItIs() {
        assertIntegerWithJavet("1", "-(2 ** 31)", "2 ** 31 - 1", "Promise.resolve(3)");
        // In V8, all of these are 1 or 0.
        for (String source : List.of(QJS4J_ONLY + "? 1.5 : 1", QJS4J_ONLY + "? 1 + 2 ** -52 : 1",
                QJS4J_ONLY + "? -0 : 0", QJS4J_ONLY + "? NaN : 0", QJS4J_ONLY + "? 2 ** 32 : 0",
                QJS4J_ONLY + "? '1' : 1", "Promise.resolve(" + QJS4J_ONLY + "? 1.5 : 1)")) {
            assertThatThrownBy(() -> assertIntegerWithJavet(source)).as(source).isInstanceOf(AssertionError.class);
        }
        // The same fraction in both engines is no integer either.
        assertThatThrownBy(() -> assertIntegerWithJavet("1.5")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertIntegerWithJavet("Promise.resolve(1.5)")).isInstanceOf(AssertionError.class);
    }

    @Test
    public void testAnUndefinedResultIsUndefinedInBothEngines() {
        assertUndefinedWithJavet("undefined", "Promise.resolve()", "Promise.reject()");
        for (String source : List.of("null", "1", "({})", "Promise.resolve(1)", "Promise.resolve(null)",
                "Promise.resolve({})", "Promise.reject(1)", "Promise.reject({})",
                "Promise.resolve(" + QJS4J_ONLY + "? 1 : undefined)")) {
            assertThatThrownBy(() -> assertUndefinedWithJavet(source)).as(source).isInstanceOf(AssertionError.class);
        }
        assertThat(v8Runtime.getReferenceCount()).isZero();
    }

    @Test
    public void testAPromiseBothEnginesLeavePendingIsPending() {
        assertPendingWithJavet("new Promise(() => {})", "Promise.resolve().then(() => new Promise(() => {}))");
        assertUndefinedWithJavet("Promise.resolve()", "Promise.reject().catch(() => undefined)");
    }

    @Test
    public void testAPromiseBothEnginesSettleIsNotPending() {
        for (String source : List.of("Promise.resolve(1)", "Promise.resolve().then(() => 1)", """
                const p = Promise.reject('observed');
                p.catch(() => {});
                p""")) {
            assertThatThrownBy(() -> assertPendingWithJavet(source)).as(source).isInstanceOf(AssertionError.class);
        }
        assertThat(v8Runtime.getReferenceCount()).isZero();
    }

    @Test
    public void testASettlementOnlyOneEngineReachesIsAMismatch() {
        assertThatThrownBy(() -> assertUndefinedWithJavet(SETTLED_ONLY_BY_QJS4J)).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertPendingWithJavet(SETTLED_ONLY_BY_QJS4J)).isInstanceOf(AssertionError.class);
    }

    @Test
    public void testExplicitRejectionObserverReceivesBothEvents() {
        List<JavetPromiseRejectEvent> events = new ArrayList<>();
        v8Runtime.setPromiseRejectCallback((event, promise, value) -> events.add(event));
        assertStringWithJavet("Promise.reject('caught').catch(reason => reason)");
        // The helper runs the script once in each strictness mode.
        assertThat(events).containsExactly(JavetPromiseRejectEvent.PromiseRejectWithNoHandler,
                JavetPromiseRejectEvent.PromiseHandlerAddedAfterReject,
                JavetPromiseRejectEvent.PromiseRejectWithNoHandler,
                JavetPromiseRejectEvent.PromiseHandlerAddedAfterReject);
    }

    @Test
    public void testTheRealmOfV8HasToBeNew() {
        JavetException failure = new JavetException(JavetError.RuntimeNotRegistered);
        BaseJavetTest harness = new BaseJavetTest() {
            @Override
            protected void resetV8Context() throws JavetException {
                throw failure;
            }
        };
        harness.v8Runtime = v8Runtime;
        for (ThrowingCallable assertion : List.<ThrowingCallable>of(
                () -> harness.assertErrorWithJavet("throw new Error('script')"),
                () -> harness.assertIntegerWithJavet("1"),
                () -> harness.assertPendingWithJavet("new Promise(() => {})"))) {
            assertThatThrownBy(assertion).isInstanceOf(AssertionError.class).hasCause(failure)
                    .hasMessageContaining("Failed to reset the context of V8");
        }
    }

    @Test
    public void testUnhandledRejectionFailsEvenWhenAnotherPromiseIsHandled() {
        var previous = v8Runtime.getPromiseRejectCallback();
        assertThatThrownBy(() -> assertStringWithJavet("""
                Promise.reject('forgotten');
                Promise.reject('caught').catch(() => 'ok');""")).isInstanceOf(AssertionError.class)
                .hasMessageContaining("Unhandled V8 promise rejection").hasMessageContaining("forgotten");
        assertThat(v8Runtime.getPromiseRejectCallback()).isSameAs(previous);
        assertThat(v8Runtime.getReferenceCount()).isZero();
        assertStringWithJavet("Promise.reject('observed')", """
                const p = Promise.reject('caught');
                Promise.resolve().then(() => p.catch(reason => reason));""");
    }
}
