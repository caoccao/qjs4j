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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSAsyncGenerator;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for AsyncGeneratorPrototype methods.
 */
public class AsyncGeneratorPrototypeTest extends BaseJavetTest {

    private void assertInvalidReceiverRejection(JSValue result) {
        JSPromise promise = result.asPromise().orElseThrow();
        assertThat(awaitPromise(promise)).isTrue();
        assertThat(promise.getState()).isEqualTo(JSPromise.PromiseState.REJECTED);
        assertTypeError(promise.getResult());
        assertThat(context.hasPendingException()).isFalse();
    }

    private void assertSuspendedStart(JSAsyncGenerator generator) {
        assertThat(generator).isNotNull();
        assertThat(generator.toString()).isEqualTo("[object AsyncGenerator]");
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.SUSPENDED_START);
    }

    @Test
    public void testAStepResultDecidesWhetherTheGeneratorCompleted() {
        // A Java-implemented generator completes when a step's result object has a truthy done; any other result
        // leaves it suspended.
        JSObject truthyDone = context.createJSObject();
        truthyDone.set(PropertyKey.VALUE, new JSNumber(1));
        truthyDone.set(PropertyKey.DONE, new JSNumber(1));
        JSValue[] steps = {new JSNumber(5), truthyDone};
        int[] index = {0};
        JSAsyncGenerator generator = JSAsyncGenerator.create(inputValue -> {
            JSPromise step = context.createJSPromise();
            step.fulfill(steps[index[0]++]);
            return step;
        }, context);
        JSPromise first = generator.next(JSUndefined.INSTANCE);
        assertThat(first.getResult()).isEqualTo(new JSNumber(5));
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.SUSPENDED_YIELD);
        JSPromise second = generator.next(JSUndefined.INSTANCE);
        assertThat(second.getResult()).isSameAs(truthyDone);
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.COMPLETED);
    }

    @Test
    public void testAStepThatThrowsRejectsTheRequest() {
        JSAsyncGenerator generator = JSAsyncGenerator.create(inputValue -> {
            throw new JSException(new JSString("boom"));
        }, context);
        JSPromise promise = generator.next(JSUndefined.INSTANCE);
        assertThat(promise.getState()).isEqualTo(JSPromise.PromiseState.REJECTED);
        assertThat(promise.getResult()).isEqualTo(new JSString("boom"));
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.COMPLETED);
        assertIteratorResult(generator.next(JSUndefined.INSTANCE).getResult(), JSUndefined.INSTANCE, true);
    }

    @Test
    public void testCompletingWithNoRequestRunningChangesNothing() {
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, new JSValue[]{new JSNumber(1)});
        generator.completeCurrentRequest(new JSNumber(2));
        generator.rejectCurrentRequest(new JSString("ignored"));
        assertSuspendedStart(generator);
        JSPromise promise = generator.next(JSUndefined.INSTANCE);
        assertIteratorResult(promise.getResult(), new JSNumber(1), false);
    }

    @Test
    public void testCreateDelayedGenerator() {
        // Test creating a delayed generator with some values
        JSValue[] values = {new JSNumber(1), new JSNumber(2), new JSNumber(3)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createDelayedGenerator(context, values);

        assertSuspendedStart(generator);
    }

    @Test
    public void testCreateFromPromises() {
        // Create some promises
        JSPromise promise1 = context.createJSPromise();
        promise1.fulfill(new JSNumber(10));

        JSPromise promise2 = context.createJSPromise();
        promise2.fulfill(new JSNumber(20));

        JSPromise[] promises = {promise1, promise2};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromPromises(context, promises);

        assertSuspendedStart(generator);
    }

    @Test
    public void testCreateFromPromisesRejectsWhenAPendingPromiseRejects() {
        JSPromise later = context.createJSPromise();
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromPromises(context, new JSPromise[]{later});
        JSPromise first = generator.next(JSUndefined.INSTANCE);
        JSPromise queued = generator.next(JSUndefined.INSTANCE);
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.EXECUTING);
        later.reject(new JSString("late"));
        assertThat(awaitPromise(queued)).isTrue();
        assertThat(first.getState()).isEqualTo(JSPromise.PromiseState.REJECTED);
        assertThat(first.getResult()).isEqualTo(new JSString("late"));
        // The rejection completed the generator, so the request queued behind it finishes as done.
        assertIteratorResult(queued.getResult(), JSUndefined.INSTANCE, true);
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.COMPLETED);
    }

    @Test
    public void testCreateFromValues() {
        // Test creating a generator from values
        JSValue[] values = {new JSString("hello"), new JSString("world")};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, values);

        assertSuspendedStart(generator);
    }

    @Test
    public void testDelayedGeneratorYieldsEachValueAfterItsStep() {
        JSValue[] values = {new JSNumber(1), new JSNumber(2)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createDelayedGenerator(context, values);
        JSPromise first = generator.next(JSUndefined.INSTANCE);
        JSPromise second = generator.next(JSUndefined.INSTANCE);
        JSPromise third = generator.next(JSUndefined.INSTANCE);
        // The first step settles in a later job; the requests behind it wait in the queue.
        assertThat(first.getState()).isEqualTo(JSPromise.PromiseState.PENDING);
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.EXECUTING);
        assertThat(awaitPromise(third)).isTrue();
        assertIteratorResult(first.getResult(), new JSNumber(1), false);
        assertIteratorResult(second.getResult(), new JSNumber(2), false);
        assertIteratorResult(third.getResult(), JSUndefined.INSTANCE, true);
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.COMPLETED);
    }

    @Test
    public void testGeneratorCompletion() {
        // Create a generator with one value
        JSValue[] values = {new JSNumber(42)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, values);

        // Get first value
        var next = builtin(AsyncGeneratorPrototype::next, generator);
        JSValue result1 = next.call();
        JSPromise promise1 = (JSPromise) result1;
        assertThat(awaitPromise(promise1)).isTrue();

        JSObject resultObj1 = (JSObject) promise1.getResult();
        assertIteratorResult(resultObj1, new JSNumber(42), false);

        // Get second value (should be done)
        JSValue result2 = next.call();
        JSPromise promise2 = (JSPromise) result2;
        assertThat(awaitPromise(promise2)).isTrue();

        JSObject resultObj2 = (JSObject) promise2.getResult();
        assertIteratorResult(resultObj2, JSUndefined.INSTANCE, true);
    }

    @Test
    public void testNext() {
        // Create a simple generator
        JSValue[] values = {new JSNumber(42)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, values);

        // Test next() method
        JSPromise promise = callBuiltin(AsyncGeneratorPrototype::next, generator).asPromise().orElseThrow();
        assertThat(awaitPromise(promise)).isTrue();

        // Check the result
        assertIteratorResult(promise.getResult(), new JSNumber(42), false);
    }

    @Test
    public void testNextOnNonAsyncGenerator() {
        // Test next() called on non-async generator
        assertInvalidReceiverRejection(callBuiltin(AsyncGeneratorPrototype::next, "not a generator"));
    }

    @Test
    public void testNextRejectsOnInvalidReceiverWithExactV8Message() {
        assertStringWithJavet("""
                (async () => {
                    async function* g() {}
                    const AsyncGeneratorPrototype = Object.getPrototypeOf(g).prototype;
                    const result = (await Promise.allSettled([
                        AsyncGeneratorPrototype.next.call({})
                    ]))[0];
                    return result.status + "|" + result.reason.name + "|" + result.reason.message;
                })();
                """);
    }

    @Test
    public void testNextWithValue() {
        // Create a generator and test next with a value
        JSValue[] values = {new JSNumber(100)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, values);

        // Test next() with a value parameter
        JSPromise promise = callBuiltin(AsyncGeneratorPrototype::next, generator, "ignored").asPromise().orElseThrow();
        assertThat(awaitPromise(promise)).isTrue();

        // Check the result
        assertIteratorResult(promise.getResult(), new JSNumber(100), false);
    }

    @Test
    public void testReturn() {
        // Create a generator
        JSValue[] values = {new JSNumber(1), new JSNumber(2)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, values);

        // Test return() method
        JSValue returnValue = new JSString("early return");
        JSPromise promise = callBuiltin(AsyncGeneratorPrototype::return_, generator, returnValue).asPromise()
                .orElseThrow();
        assertThat(awaitPromise(promise)).isTrue();

        // Check the result
        assertIteratorResult(promise.getResult(), returnValue, true);
    }

    @Test
    public void testReturnAtAYieldAwaitsItsValue() {
        // A Java generator suspended at a yield awaits a return's value, as a bytecode generator does: the request
        // finishes with what a promise fulfils with, rejects with what it rejects with, and fails at once when reading
        // the promise's constructor throws.
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context,
                new JSValue[]{JSNumber.of(1), JSNumber.of(2)});
        context.getGlobalObject().set("gen", generator);
        JSPromise outcome = (JSPromise) context.eval("""
                gen.next().then(() => gen.return(Promise.resolve(7)))
                  .then(r => [typeof r.value, r.value, r.done].join())""");
        assertThat(awaitPromise(outcome)).isTrue();
        assertThat(outcome.getResult().toString()).isEqualTo("number,7,true");
        assertThat(generator.getState()).isEqualTo(JSAsyncGenerator.AsyncGeneratorState.COMPLETED);

        JSAsyncGenerator rejecting = AsyncGeneratorPrototype.createFromValues(context,
                new JSValue[]{JSNumber.of(1), JSNumber.of(2)});
        context.getGlobalObject().set("rejecting", rejecting);
        outcome = (JSPromise) context.eval("""
                rejecting.next().then(() => rejecting.return(Promise.reject('R')))
                  .then(r => 'fulfilled ' + r.value, e => 'rejected ' + e)""");
        assertThat(awaitPromise(outcome)).isTrue();
        assertThat(outcome.getResult().toString()).isEqualTo("rejected R");

        JSAsyncGenerator throwing = AsyncGeneratorPrototype.createFromValues(context,
                new JSValue[]{JSNumber.of(1), JSNumber.of(2)});
        context.getGlobalObject().set("throwing", throwing);
        outcome = (JSPromise) context.eval("""
                const poisoned = Promise.resolve(3);
                Object.defineProperty(poisoned, 'constructor', { get() { throw new Error('ctor'); } });
                throwing.next().then(() => throwing.return(poisoned))
                  .then(r => 'fulfilled ' + r.value, e => 'rejected ' + e.message)""");
        assertThat(awaitPromise(outcome)).isTrue();
        assertThat(outcome.getResult().toString()).isEqualTo("rejected ctor");
    }

    @Test
    public void testReturnOnNonAsyncGenerator() {
        // Test return() called on non-async generator
        assertInvalidReceiverRejection(callBuiltin(AsyncGeneratorPrototype::return_, 123, "value"));
    }

    @Test
    public void testReturnRejectsOnInvalidReceiverWithExactV8Message() {
        assertStringWithJavet("""
                (async () => {
                    async function* g() {}
                    const AsyncGeneratorPrototype = Object.getPrototypeOf(g).prototype;
                    const result = (await Promise.allSettled([
                        AsyncGeneratorPrototype.return.call({}, 1)
                    ]))[0];
                    return result.status + "|" + result.reason.name + "|" + result.reason.message;
                })();
                """);
    }

    @Test
    public void testThrow() {
        // Create a generator
        JSValue[] values = {new JSNumber(1)};
        JSAsyncGenerator generator = AsyncGeneratorPrototype.createFromValues(context, values);

        // Test throw() method
        JSValue exception = new JSString("test exception");
        JSPromise promise = callBuiltin(AsyncGeneratorPrototype::throw_, generator, exception).asPromise()
                .orElseThrow();
        assertThat(awaitPromise(promise)).isTrue();

        // The promise should be rejected with the exception
        assertThat(promise.getState()).isEqualTo(JSPromise.PromiseState.REJECTED);
        assertThat(promise.getResult()).isEqualTo(exception);
    }

    @Test
    public void testThrowOnNonAsyncGenerator() {
        // Test throw() called on non-async generator
        assertInvalidReceiverRejection(callBuiltin(AsyncGeneratorPrototype::throw_, new JSObject(context), "error"));
    }

    @Test
    public void testThrowRejectsOnInvalidReceiverWithExactV8Message() {
        assertStringWithJavet("""
                (async () => {
                    async function* g() {}
                    const AsyncGeneratorPrototype = Object.getPrototypeOf(g).prototype;
                    const result = (await Promise.allSettled([
                        AsyncGeneratorPrototype.throw.call({}, new Error('x'))
                    ]))[0];
                    return result.status + "|" + result.reason.name + "|" + result.reason.message;
                })();
                """);
    }
}
