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
    /** V8 never settles this; qjs4j rejects it with the mapper's error, as the specification says. */
    private static final String SETTLED_ONLY_BY_QJS4J = """
            const it = { [Symbol.asyncIterator]() { return this; },
              next() { return { value: 1 }; }, return() { throw new Error('close'); } };
            Array.fromAsync(it, () => { throw new Error('map'); }).then(() => undefined, () => undefined)""";

    @Test
    public void testAPromiseBothEnginesLeavePendingIsPending() {
        assertPendingWithJavet("new Promise(() => {})", "Promise.resolve().then(() => new Promise(() => {}))");
        assertUndefinedWithJavet("Promise.resolve()", "Promise.reject().catch(() => undefined)");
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
