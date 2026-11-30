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

package com.caoccao.qjs4j.core.iterator;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Java-facing async iteration helpers follow the protocol a script loop follows: a {@code next()} result is awaited
 * before its fields are read, an engine iterator is stepped through the {@code next} script can see, a callable proxy
 * is a method, and a malformed result rejects with a TypeError.
 */
public class JSAsyncIteratorAdapterTest extends BaseTest {
    private String collect(JSValue iterable) {
        JSPromise promise = JSAsyncIterator.toArray(context, iterable);
        assertThat(awaitPromise(promise)).isTrue();
        if (promise.getState() == JSPromise.PromiseState.REJECTED) {
            JSValue reason = promise.getResult();
            return "rejected " + (reason instanceof JSObject error
                    ? error.get(PropertyKey.NAME) + ": " + error.get(PropertyKey.MESSAGE)
                    : reason.toString());
        }
        return context.eval("(a => JSON.stringify(a))").asFunction().orElseThrow()
                .call(context, JSUndefined.INSTANCE, promise.getResult()).toString();
    }

    @Test
    public void testAMalformedOrFailingSourceRejects() {
        assertThat(collect(context.eval("({ [Symbol.asyncIterator]() { return this; }, next() { return 3; } })")))
                .isEqualTo("rejected TypeError: Iterator result 3 is not an object");
        assertThat(collect(context.eval("({ [Symbol.iterator]() { return { next() { return 4; } }; } })")))
                .isEqualTo("rejected TypeError: Iterator result 4 is not an object");
        assertThat(collect(context.eval("({ [Symbol.asyncIterator]() { return this; }, next() { throw 'thrown'; } })")))
                .isEqualTo("rejected thrown");
        context.getGlobalObject().set("rangeFailure",
                new JSNativeFunction(context, "rangeFailure", 0, (ctx, receiver, args) -> {
                    throw new JSRangeErrorException("from native next");
                }));
        assertThat(collect(context.eval("({ [Symbol.asyncIterator]() { return this; }, next: rangeFailure })")))
                .isEqualTo("rejected RangeError: from native next");
        // A native next that reports its error as a pending exception.
        assertThat(collect(
                context.eval("({ [Symbol.asyncIterator]() { return this; }, next: Symbol.prototype.valueOf })")))
                .startsWith("rejected TypeError: ");
        assertThat(collect(context.eval("""
                const poisoned = Promise.resolve({ done: true });
                Object.defineProperty(poisoned, 'constructor', { get() { throw 'ctor'; } });
                ({ [Symbol.asyncIterator]() { return this; }, next() { return poisoned; } })""")))
                .isEqualTo("rejected ctor");
        assertThat(collect(JSNumber.of(1))).isEqualTo("rejected TypeError: Object is not async iterable");
        assertThat(collect(context.eval("({ get [Symbol.asyncIterator]() { throw 'getter'; } })")))
                .isEqualTo("rejected getter");
        assertThat(JSAsyncIterator.wrapAsAsyncIterator(context.createJSObject(), context)).isNull();
        assertThat(JSAsyncIterator.wrapSyncAsAsyncIterator(context.createJSObject(), context)).isNull();
    }

    @Test
    public void testANextThatIsNotCallableEndsTheStepOfAnEngineHelper() {
        // JSIteratorHelper.iteratorNext reads next on every step and stops when it is not callable.
        JSObject iterator = (JSObject) context.eval("({ next: 1 })");
        assertThat(JSIteratorHelper.iteratorNext(iterator, context)).isNull();
        assertThat(JSAsyncIterator.isAsyncIterable(JSNumber.of(1))).isFalse();
    }

    @Test
    public void testCallableProxiesAndThenablesAreFollowed() {
        assertThat(JSAsyncIterator.isAsyncIterable(
                context.eval("({ [Symbol.asyncIterator]: new Proxy(function () { return this; }, {}) })"))).isTrue();
        assertThat(JSAsyncIterator
                .isAsyncIterable(context.eval("({ [Symbol.iterator]: new Proxy(function () { return this; }, {}) })")))
                .isTrue();
        assertThat(JSAsyncIterator.isAsyncIterable(context.createJSObject())).isFalse();
        assertThat(collect(context.eval("""
                ({ [Symbol.asyncIterator]: new Proxy(function () {
                  let n = 0;
                  return { next: new Proxy(function () {
                    return n++ ? { done: true } : { then(resolve) { resolve({ value: 5, done: false }); } };
                  }, {}) };
                }, {}) })"""))).isEqualTo("[5]");
        // An engine iterator's own next replaces the intrinsic one.
        assertThat(collect(context.eval("""
                const it = [1, 2][Symbol.iterator]();
                it.next = () => ({ done: true });
                ({ [Symbol.iterator]: () => it })"""))).isEqualTo("[]");
        assertThat(collect(context.eval("[Promise.resolve(1), 2]"))).isEqualTo("[1,2]");
    }

    @Test
    public void testCloseCallsAProxiedReturn() {
        context.eval("var closed = false");
        JSObject source = (JSObject) context.eval(
                "({ next() { return { done: false }; }, return: new Proxy(function () { closed = true; }, {}) })");
        JSAsyncIterator iterator = JSAsyncIterator.wrapAsAsyncIterator(source, context);
        assertThat(iterator).isNotNull();
        JSPromise closing = iterator.close();
        assertThat(closing).isNotNull();
        assertThat(context.eval("closed")).isEqualTo(JSBoolean.TRUE);
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testTheCloseOnlyWrapperIsTheFullOne() {
        JSObject wrapper = JSAsyncIterator.createAsyncFromSyncIteratorForClose(context, context.createJSObject());
        assertThat(wrapper.get(PropertyKey.RETURN)).isInstanceOf(JSFunction.class);
        assertThat(wrapper.get(PropertyKey.THROW)).isInstanceOf(JSFunction.class);
    }
}
