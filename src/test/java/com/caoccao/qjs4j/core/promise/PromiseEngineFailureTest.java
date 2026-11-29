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

package com.caoccao.qjs4j.core.promise;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.collection.JSFinalizationRegistry;
import com.caoccao.qjs4j.core.error.JSError;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The asynchronous half of the engine converts only the three JavaScript error carriers into rejections, as the
 * interpreter does. A script error rejects the derived promise with the thrown value (compared with V8); an engine
 * defect — here a {@link NullPointerException} thrown by a native function — is not turned into a rejection the script
 * could catch with a reason such as {@code "Error in promise handler: null"}.
 */
public class PromiseEngineFailureTest extends BaseJavetTest {
    private void defineNative(String name, JSNativeCallback callback) {
        context.getGlobalObject().set(name, new JSNativeFunction(context, name, 1, callback));
    }

    private void registerUnreachableTarget(JSFinalizationRegistry registry) {
        registry.register(context.createJSObject(), new JSString("one"), JSUndefined.INSTANCE);
    }

    @Test
    public void testAnEngineDefectIsNotARejection() {
        defineNative("defect", (ctx, thisArg, args) -> {
            throw new NullPointerException("engine defect");
        });
        // In a reaction job the defect escapes the job and is recorded as an engine failure.
        context.eval(
                """
                        var outcome = 'pending';
                        Promise.resolve(1).then(defect).then(() => { outcome = 'fulfilled'; }, e => { outcome = 'rejected: ' + e; });""");
        context.processMicrotasks();
        assertThat(context.eval("outcome").toString()).isEqualTo("pending");
        assertThat(context.getMicrotaskFailures()).anySatisfy(
                failure -> assertThat(failure).isInstanceOf(NullPointerException.class).hasMessage("engine defect"));
        context.clearMicrotaskFailures();
        // A synchronous executor's defect ends the evaluation as an internal engine error.
        assertThatThrownBy(() -> context.eval("new Promise(defect).catch(() => {})"))
                .isInstanceOf(JSTerminationException.class).hasRootCauseInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> context.takeRejectionReason(new IllegalStateException("not a script error")))
                .isInstanceOf(IllegalStateException.class).hasMessage("not a script error");
    }

    @Test
    public void testEachCarrierBecomesItsRejectionReason() {
        assertThat(JSContext.isJavaScriptCompletion(new JSException(new JSString("thrown")))).isTrue();
        assertThat(JSContext.isJavaScriptCompletion(new JSVirtualMachineException("vm"))).isTrue();
        assertThat(JSContext.isJavaScriptCompletion(new JSRangeErrorException("range"))).isTrue();
        assertThat(JSContext.isJavaScriptCompletion(new IllegalStateException("defect"))).isFalse();

        assertThat(context.takeRejectionReason(new JSException(new JSString("thrown"))))
                .isEqualTo(new JSString("thrown"));
        assertThat(context.takeRejectionReason(new JSVirtualMachineException("vm", new JSString("value"))))
                .isEqualTo(new JSString("value"));
        JSValue messageOnly = context.takeRejectionReason(new JSVirtualMachineException("message only"));
        assertThat(messageOnly).isInstanceOf(JSError.class);
        assertThat(((JSError) messageOnly).get("message").toString()).isEqualTo("message only");
        assertThat(context.hasPendingException()).isFalse();
        JSValue rangeError = context.takeRejectionReason(new JSRangeErrorException("range"));
        assertThat(((JSObject) rangeError).get("name").toString()).isEqualTo("RangeError");
        assertThat(context.hasPendingException()).isFalse();
    }

    @Test
    public void testFinalizationCleanupFailuresAreReported() throws InterruptedException {
        JSFinalizationRegistry registry = (JSFinalizationRegistry) context
                .eval("new FinalizationRegistry(held => { throw new TypeError('cleanup ' + held); })");
        registerUnreachableTarget(registry);
        for (int attempt = 0; attempt < 20 && context.getMicrotaskFailures().isEmpty(); attempt++) {
            System.gc();
            Thread.sleep(10);
            registry.pollCleanups();
        }
        assertThat(context.getMicrotaskFailures()).anySatisfy(failure -> {
            assertThat(JSContext.isJavaScriptCompletion(failure)).isTrue();
            assertThat(failure).hasMessageContaining("cleanup one");
        });
        context.clearMicrotaskFailures();
    }

    @Test
    public void testFinalizationCleanupRunsWithTheHeldValue() throws InterruptedException {
        JSFinalizationRegistry registry = (JSFinalizationRegistry) context
                .eval("var cleaned = []; new FinalizationRegistry(held => { cleaned.push(String(held)); })");
        registerUnreachableTarget(registry);
        for (int attempt = 0; attempt < 20 && context.eval("cleaned.length").toString().equals("0"); attempt++) {
            System.gc();
            Thread.sleep(10);
            registry.pollCleanups();
        }
        assertThat(context.eval("cleaned.join()").toString()).isEqualTo("one");
        assertThat(context.getMicrotaskFailures()).isEmpty();
    }

    @Test
    public void testFinalizationCleanupThatLeavesAPendingExceptionIsReported() throws InterruptedException {
        defineNative("pendingCleanup", (ctx, thisArg, args) -> ctx.throwTypeError("pending cleanup"));
        JSFinalizationRegistry registry = (JSFinalizationRegistry) context
                .eval("new FinalizationRegistry(pendingCleanup)");
        registerUnreachableTarget(registry);
        for (int attempt = 0; attempt < 20 && context.getMicrotaskFailures().isEmpty(); attempt++) {
            System.gc();
            Thread.sleep(10);
            registry.pollCleanups();
        }
        assertThat(context.getMicrotaskFailures())
                .anySatisfy(failure -> assertThat(failure).hasMessageContaining("pending cleanup"));
        assertThat(context.hasPendingException()).isFalse();
        context.clearMicrotaskFailures();
    }

    @Test
    public void testNativeCarriersBecomeRejectionsEverywhere() {
        // A native function that throws JSRangeErrorException, in every async and iteration path that calls back
        // into the engine. The expected lines are V8's for a script function that throws the same RangeError.
        defineNative("rangeFailure", (ctx, thisArg, args) -> {
            throw new JSRangeErrorException("from native code");
        });
        context.eval(
                """
                        var done;
                        var seen = [];
                        var note = label => e => seen.push(label + ' ' + e.name);
                        try { Array.from([1], rangeFailure); } catch (e) { note('from')(e); }
                        Array.fromAsync([1], rangeFailure).catch(note('fromAsync mapper'));
                        Array.fromAsync.call(function () { return new Proxy({}, { defineProperty: rangeFailure }); }, [1]).catch(note('fromAsync define'));
                        var lengthGetter = {}; Object.defineProperty(lengthGetter, 'length', { get: rangeFailure });
                        Array.fromAsync(lengthGetter).catch(note('fromAsync length'));
                        Array.fromAsync.call(function () { return new Proxy({}, { set: rangeFailure }); }, []).catch(note('fromAsync set length'));
                        var holey = []; Object.defineProperty(holey, 0, { get: rangeFailure, configurable: true }); holey.length = 1;
                        Array.fromAsync(holey).catch(note('fromAsync engine iterator'));
                        Array.fromAsync({ [Symbol.iterator]() { return { next: rangeFailure }; } }).catch(note('fromAsync sync next'));
                        var asyncIteratorPrototype = Object.getPrototypeOf(Object.getPrototypeOf((async function* () {}).prototype));
                        asyncIteratorPrototype[Symbol.asyncDispose].call({ return: rangeFailure }).catch(note('asyncDispose'));
                        class Resolving extends Promise { static resolve() { throw new TypeError('resolve'); } }
                        Resolving.all({ [Symbol.iterator]() { return { next() { return { done: false, value: 1 }; }, return: rangeFailure }; } })
                          .catch(note('all close'));
                        var valueGetter = {}; Object.defineProperty(valueGetter, 'value', { get: rangeFailure }); valueGetter.done = false;
                        Promise.all({ [Symbol.iterator]() { return { next() { return valueGetter; } }; } }).catch(note('all value'));
                        var thenGetter = Promise.resolve(1); Object.defineProperty(thenGetter, 'then', { get: rangeFailure });
                        Promise.all([thenGetter]).catch(note('all then'));
                        function delegateTo(iterator) { return (async function* () { yield* { [Symbol.asyncIterator]() { return iterator; } }; })(); }
                        delegateTo({ next: rangeFailure }).next().catch(note('yield* next'));
                        delegateTo({ next() { return { then: rangeFailure }; } }).next().catch(note('yield* then'));
                        var started = delegateTo({ next() { return { done: false, value: 1 }; }, return: rangeFailure });
                        started.next().then(() => started.return(5)).catch(note('yield* return'));
                        var syncDelegate = (async function* () { yield* { [Symbol.iterator]() { return { next() { return { done: false, value: 1, then: rangeFailure }; } }; } }; })();
                        syncDelegate.next().then(v => seen.push('yield* sync then ' + JSON.stringify(v)), note('yield* sync then'));
                        Promise.resolve().then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => 0)
                          .then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => { done = seen.sort().join('\\n'); });""");
        context.processMicrotasks();
        assertThat(context.eval("done").toString()).isEqualTo("""
                all close TypeError
                all then RangeError
                all value RangeError
                asyncDispose RangeError
                from RangeError
                fromAsync define RangeError
                fromAsync engine iterator RangeError
                fromAsync length RangeError
                fromAsync mapper RangeError
                fromAsync set length RangeError
                fromAsync sync next RangeError
                yield* next RangeError
                yield* return RangeError
                yield* sync then {"value":1,"done":false}
                yield* then RangeError""");
    }

    @Test
    public void testNativeCarriersInLaterSteps() {
        // The same, where the native function fails on a later step: an array-like's definition, a delegate's second
        // next() or its second result's then(). The expected lines are V8's.
        defineNative("rangeFailure", (ctx, thisArg, args) -> {
            throw new JSRangeErrorException("from native code");
        });
        int[] calls = {0};
        defineNative("secondCallFails", (ctx, thisArg, args) -> {
            if (calls[0]++ > 0) {
                throw new JSRangeErrorException("second");
            }
            JSObject result = ctx.createJSObject();
            result.set("done", JSBoolean.FALSE);
            result.set("value", JSNumber.of(1));
            return result;
        });
        context.eval(
                """
                                var done;
                                var seen = [];
                                var note = label => e => seen.push(label + ' ' + e.name);
                                Array.fromAsync.call(function () { return new Proxy({}, { defineProperty: rangeFailure }); }, { length: 1, 0: 1 }).catch(note('fromAsync array-like define'));
                                Array.fromAsync({ length: 1, 0: Promise.reject(new TypeError('element')) }).catch(note('fromAsync rejected element'));
                        var getterSource = { length: 1 }; Object.defineProperty(getterSource, 0, { get: rangeFailure });
                        Array.fromAsync(getterSource).catch(note('fromAsync array-like getter'));
                                var revocable = Proxy.revocable({}, {}); revocable.revoke();
                                Array.fromAsync.call(function () { return revocable.proxy; }, [1]).catch(note('fromAsync revoked'));
                                Array.fromAsync.call(function () { return {}; }, [1, 2]).then(r => seen.push('fromAsync object ' + JSON.stringify(r)));
                                function delegateTo(iterator) { return (async function* () { yield* { [Symbol.asyncIterator]() { return iterator; } }; })(); }
                                var secondNext = delegateTo({ next: secondCallFails });
                                secondNext.next().then(() => secondNext.next()).catch(note('yield* second next'));
                                var calls = 0;
                                var secondThen = delegateTo({ next() { return calls++ ? { then: rangeFailure } : { done: false, value: 1 }; } });
                                secondThen.next().then(() => secondThen.next()).catch(note('yield* second then'));
                                Promise.resolve().then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => 0)
                                  .then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => { done = seen.sort().join('\\n'); });""");
        context.processMicrotasks();
        assertThat(context.eval("done").toString()).isEqualTo("""
                fromAsync array-like define RangeError
                fromAsync array-like getter RangeError
                fromAsync object {"0":1,"1":2,"length":2}
                fromAsync rejected element TypeError
                fromAsync revoked TypeError
                yield* second next RangeError
                yield* second then RangeError""");
    }

    @Test
    public void testScriptErrorsRejectWithTheThrownValue() {
        assertStringWithJavet(
                """
                        var results = [];
                        Promise.resolve().then(() => { throw new TypeError('handler'); }).catch(e => results.push(e.name + ':' + e.message));
                        new Promise(() => { throw new RangeError('executor'); }).catch(e => results.push(e.name + ':' + e.message));
                        Promise.resolve({ get then() { throw new SyntaxError('thenable'); } }).catch(e => results.push(e.name + ':' + e.message));
                        (async function* () { throw new EvalError('generator'); })().next().catch(e => results.push(e.name + ':' + e.message));
                        Array.fromAsync([1], () => { throw new URIError('mapper'); }).catch(e => results.push(e.name + ':' + e.message));
                        Array.fromAsync({ length: 1, get 0() { throw new Error('array-like'); } }).catch(e => results.push(e.message));
                        var syncIterable = { [Symbol.iterator]() { return { next() { throw new Error('sync next'); } }; } };
                        (async () => { for await (const v of syncIterable) {} })().catch(e => results.push(e.message));
                        Promise.all({ [Symbol.iterator]() { return { next() { throw new Error('combinator next'); } }; } })
                          .catch(e => results.push(e.message));
                        Promise.resolve().then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => 0).then(() => 0)
                          .then(() => 0).then(() => 0).then(() => 0).then(() => results.sort().join('|'));""");
    }

    @Test
    public void testSpecErrorExceptionsFromNativeCodeReject() {
        defineNative("rangeFailure", (ctx, thisArg, args) -> {
            throw new JSRangeErrorException("from native code");
        });
        context.eval(
                """
                        var seen = [];
                        Promise.resolve().then(rangeFailure).catch(e => seen.push('handler ' + e.name + ': ' + e.message));
                        new Promise(rangeFailure).catch(e => seen.push('executor ' + e.name + ': ' + e.message));
                        Promise.resolve({ then: rangeFailure }).catch(e => seen.push('thenable ' + e.name + ': ' + e.message));""");
        context.processMicrotasks();
        assertThat(context.eval("seen.sort().join('|')").toString()).isEqualTo(
                "executor RangeError: from native code|handler RangeError: from native code|thenable RangeError: from native code");
    }
}
