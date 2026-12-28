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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A FinalizationRegistry's cleanup runs with the held value, and a cleanup that throws or leaves a pending exception is
 * reported as a microtask failure while the remaining cleanups still run. Each registration is enqueued as though its
 * target had been collected, so the production drain runs without depending on when the collector acts.
 */
public class JSFinalizationRegistryCleanupTest extends BaseTest {
    private JSFinalizationRegistry registryWithOneTarget(String script) {
        JSFinalizationRegistry registry = (JSFinalizationRegistry) context.eval(script);
        registry.register(context.createJSObject(), new JSString("one"), JSUndefined.INSTANCE);
        registry.enqueueAllRegistrations();
        return registry;
    }

    @Test
    public void testACleanupThatIsAProxyRuns() {
        JSFinalizationRegistry registry = registryWithOneTarget("""
                var cleaned = [];
                new FinalizationRegistry(new Proxy(held => { cleaned.push(String(held)); }, {
                  apply(target, self, args) { cleaned.push(args.length); return Reflect.apply(target, self, args); }
                }))""");
        registry.pollCleanups();
        assertThat(context.getMicrotaskFailures()).isEmpty();
        assertEvalText("cleaned.join()", "1,one");
    }

    @Test
    public void testACleanupThatLeavesAPendingExceptionIsReported() {
        context.getGlobalObject().set("pendingCleanup", new JSNativeFunction(context, "pendingCleanup", 1,
                (context, thisArg, args) -> context.throwTypeError("pending cleanup")));
        JSFinalizationRegistry registry = registryWithOneTarget("new FinalizationRegistry(pendingCleanup)");
        registry.pollCleanups();
        assertThat(context.getMicrotaskFailures()).singleElement()
                .satisfies(failure -> assertThat(failure).hasMessageContaining("pending cleanup"));
        assertThat(context.hasPendingException()).isFalse();
        assertThat(registry.getRegistrationCount()).isZero();
    }

    @Test
    public void testACleanupThatThrowsIsReportedAndTheRestStillRun() {
        JSFinalizationRegistry registry = registryWithOneTarget(
                """
                        var cleaned = [];
                        new FinalizationRegistry(held => { cleaned.push(String(held)); if (held === 'one') throw new TypeError('cleanup ' + held); })""");
        registry.register(context.createJSObject(), new JSString("two"), JSUndefined.INSTANCE);
        registry.enqueueAllRegistrations();
        registry.pollCleanups();
        assertThat(context.getMicrotaskFailures()).singleElement().satisfies(failure -> {
            assertThat(JSContext.isJavaScriptCompletion(failure)).isTrue();
            assertThat(failure).hasMessageContaining("cleanup one");
        });
        assertThat(context.eval("cleaned.sort().join()").toString()).isEqualTo("one,two");
        context.clearMicrotaskFailures();
    }

    @Test
    public void testCleanupRunsWithTheHeldValue() {
        JSFinalizationRegistry registry = registryWithOneTarget(
                "var cleaned = []; new FinalizationRegistry(held => { cleaned.push(String(held)); })");
        assertThat(context.eval("cleaned.join()").toString()).isEmpty();
        registry.pollCleanups();
        assertThat(context.eval("cleaned.join()").toString()).isEqualTo("one");
        assertThat(context.getMicrotaskFailures()).isEmpty();
        // An unregistered target is not cleaned up, and a drained registration does not run twice.
        JSObject token = context.createJSObject();
        registry.register(context.createJSObject(), new JSString("unregistered"), token);
        assertThat(registry.unregister(token)).isTrue();
        registry.enqueueAllRegistrations();
        registry.pollCleanups();
        assertThat(context.eval("cleaned.join()").toString()).isEqualTo("one");
    }
}
