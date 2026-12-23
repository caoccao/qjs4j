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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Direct tests for {@link EvalOverlayManager}, the stack of temporary global-object overlays a module's imports are
 * installed as.
 * <p>
 * Everything here used to be reachable only by evaluating a module that imports another module, which is why the half
 * of this class that matters most — suspend, resume, and the deferred restore a top-level-await module needs — was the
 * least covered code in the realm package. A frame that is put back wrongly does not fail here; it fails much later, in
 * some unrelated script that finds a global it never declared, or has lost one it did.
 * <p>
 * These cases drive a manager directly and read the answers off the realm's global object.
 */
public class EvalOverlayManagerTest extends BaseTest {
    private static final JSPropertyKey X = JSPropertyKey.fromString("x");
    private static final JSPropertyKey Y = JSPropertyKey.fromString("y");

    private EvalOverlayManager manager;

    private String globalText(JSPropertyKey key) {
        JSObject globalObject = context.getGlobalObject();
        return globalObject.has(key) ? globalObject.get(key).toString() : null;
    }

    private void setGlobal(JSPropertyKey key, String value) {
        context.getGlobalObject().set(key, new JSString(value));
    }

    @BeforeEach
    void setUpOverlayManager() {
        manager = new EvalOverlayManager(context);
    }

    @Test
    public void testAScriptRunDuringAnEvalDeclaresTheGlobalBeneathItsOverlay() {
        // A host function runs a script while a direct eval overlays the caller's bindings: the script's var is the
        // global property beneath the overlay, not the caller's local, and is on the global object once the eval ends.
        JSNativeFunction run = new JSNativeFunction(context, "run", 1,
                (ctx, thisArg, args) -> ctx.eval(args[0].toString()));
        run.initializePrototypeChain(context);
        context.getGlobalObject().set(JSPropertyKey.fromString("run"), run);
        JSValue result = context.eval("""
                function outer() { let q = 1; return eval('run("var q = 5"); q'); }
                [outer(), q].join()""");
        assertThat(result.toString()).isEqualTo("1,5");
    }

    @Test
    public void testClearDropsEveryFrameWithoutTouchingTheRealm() {
        // Closing a context clears the stack; it must not also try to put the realm back, because
        // by then there may be no realm left to put anything back into.
        setGlobal(X, "overlay");
        manager.push(savedGlobals("x", new JSString("outer")), Set.of());
        manager.push(savedGlobals("x", new JSString("outer")), Set.of());
        manager.clear();
        assertThat(manager.hasFrames()).isFalse();
        assertThat(globalText(X)).as("clear() drops bookkeeping, it does not restore").isEqualTo("overlay");
    }

    @Test
    public void testDeferredRestoreRunsWhenTheModulePromiseRejects() {
        // A module body that throws still has to give the realm back, or a failed import leaves its
        // bindings installed for whatever runs next.
        setGlobal(X, "overlay");
        EvalOverlayManager.Frame frame = new EvalOverlayManager.Frame(savedGlobals("x", new JSString("outer")),
                Set.of());
        JSPromise asyncModulePromise = context.createJSPromise();
        manager.registerDeferredRestore(asyncModulePromise, frame);

        asyncModulePromise.reject(new JSString("boom"));
        context.processMicrotasks();
        assertThat(globalText(X)).isEqualTo("outer");
    }

    @Test
    public void testDeferredRestoreWaitsForTheModulePromiseToSettle() {
        // A top-level-await module's body is still running when eval returns its promise, so the
        // overlay has to outlive the call: taking it away at return would remove the module's own
        // imports from underneath it.
        setGlobal(X, "outer");
        EvalOverlayManager.Frame frame = new EvalOverlayManager.Frame(savedGlobals("x", new JSString("outer")),
                new LinkedHashSet<>(Set.of("y")));
        setGlobal(X, "overlay");
        setGlobal(Y, "overlay");
        JSPromise asyncModulePromise = context.createJSPromise();
        manager.registerDeferredRestore(asyncModulePromise, frame);

        context.processMicrotasks();
        assertThat(globalText(X)).as("a pending module still owns its overlay").isEqualTo("overlay");

        asyncModulePromise.resolve(context, JSUndefined.INSTANCE);
        context.processMicrotasks();
        assertThat(globalText(X)).isEqualTo("outer");
        assertThat(context.getGlobalObject().has(Y)).isFalse();
    }

    @Test
    public void testDeferredRestoreWithNothingToRestoreIsANoOp() {
        // Both arguments are optional at the call site: a module without imports has no frame, and
        // a body that finished synchronously has no promise.
        EvalOverlayManager.Frame frame = new EvalOverlayManager.Frame(savedGlobals("x", new JSString("outer")),
                Set.of());
        manager.registerDeferredRestore(null, frame);
        JSPromise asyncModulePromise = context.createJSPromise();
        manager.registerDeferredRestore(asyncModulePromise, null);
        setGlobal(X, "overlay");
        asyncModulePromise.resolve(context, JSUndefined.INSTANCE);
        context.processMicrotasks();
        assertThat(globalText(X)).isEqualTo("overlay");
    }

    @Test
    public void testPushAndPopTrackWhichNamesAnOverlayOwns() {
        assertThat(manager.hasFrames()).isFalse();
        assertThat(manager.hasBinding("x")).isFalse();

        manager.push(savedGlobals("x", new JSString("outer")), new LinkedHashSet<>(Set.of("y")));
        assertThat(manager.hasFrames()).isTrue();
        // A name the overlay displaced and a name it invented are both the overlay's.
        assertThat(manager.hasBinding("x")).isTrue();
        assertThat(manager.hasBinding("y")).isTrue();
        assertThat(manager.hasBinding("z")).isFalse();

        manager.pop();
        assertThat(manager.hasFrames()).isFalse();
        assertThat(manager.hasBinding("x")).isFalse();
        // Popping an empty stack is a no-op rather than an error: the eval pipeline pops in a
        // finally block that also runs on paths that never pushed.
        manager.pop();
        assertThat(manager.hasFrames()).isFalse();
    }

    @Test
    public void testRestoreFrameDefinesOverAnAccessorInstalledForALiveBinding() {
        // An import binding is installed as an accessor so it can follow the exporting module's
        // value. Restoring has to define over it; assigning would call the setter instead, and the
        // realm would keep the accessor.
        JSNativeFunction getter = new JSNativeFunction(context, "x", 0,
                (ctx, thisArg, args) -> new JSString("overlay"));
        getter.initializePrototypeChain(context);
        context.getGlobalObject().defineProperty(X, getter, null, JSPropertyDescriptor.AccessorState.All);
        assertThat(globalText(X)).isEqualTo("overlay");

        manager.restoreFrame(new EvalOverlayManager.Frame(savedGlobals("x", new JSString("outer")), Set.of()));
        assertThat(globalText(X)).isEqualTo("outer");
        assertThat(context.getGlobalObject().getOwnPropertyDescriptor(X).isDataDescriptor()).isTrue();
    }

    @Test
    public void testRestoreFramePutsTheRealmBackExactlyAsItWas() {
        setGlobal(X, "outer");
        EvalOverlayManager.Frame frame = new EvalOverlayManager.Frame(savedGlobals("x", new JSString("outer")),
                new LinkedHashSet<>(Set.of("y")));
        setGlobal(X, "overlay");
        setGlobal(Y, "overlay");

        manager.restoreFrame(frame);
        assertThat(globalText(X)).as("a displaced value comes back").isEqualTo("outer");
        assertThat(context.getGlobalObject().has(Y)).as("a name that was not there is deleted, not set to undefined")
                .isFalse();
    }

    @Test
    public void testRestoreFrameWithNoFrameIsANoOp() {
        setGlobal(X, "overlay");
        manager.restoreFrame(null);
        assertThat(globalText(X)).isEqualTo("overlay");
    }

    @Test
    public void testResumeWithNoSnapshotIsANoOp() {
        // suspend() answers null when there was nothing to suspend, and that null comes straight
        // back here on the way out of the nested evaluation.
        setGlobal(X, "outer");
        manager.resume(null);
        assertThat(globalText(X)).isEqualTo("outer");
    }

    @Test
    public void testSuspendAndResumeSpanEveryFrameOnTheStack() {
        // Suspension is per stack, not per frame: a nested evaluation has to see through all of
        // them, and resuming has to put every name back that any of them owns.
        setGlobal(X, "outer");
        manager.push(savedGlobals("x", new JSString("outer")), new LinkedHashSet<>());
        setGlobal(X, "first");
        manager.push(new LinkedHashMap<>(), new LinkedHashSet<>(Set.of("y")));
        setGlobal(Y, "second");

        EvalOverlayManager.Suspension suspension = manager.suspend();
        assertThat(globalText(X)).as("the first frame's name is restored").isEqualTo("outer");
        assertThat(context.getGlobalObject().has(Y)).as("the second frame's name is deleted").isFalse();
        assertThat(suspension.overlays()).containsOnlyKeys("x", "y").doesNotContainValue(null);

        manager.resume(suspension);
        assertThat(globalText(X)).isEqualTo("first");
        assertThat(globalText(Y)).isEqualTo("second");
    }

    @Test
    public void testSuspendDefinesOverANonWritableOverlaidGlobal() {
        // Assignment cannot put a value back over a non-writable property, so suspend defines over
        // it — otherwise a module that overlaid a read-only global would silently keep its own
        // value installed for the nested evaluation. Configurable, because a property that is
        // neither writable nor configurable cannot be redefined either, and no overlay can put that
        // one back by any means.
        context.getGlobalObject().defineProperty(X, new JSString("overlay"),
                JSPropertyDescriptor.DataState.Configurable);
        manager.push(savedGlobals("x", new JSString("outer")), new LinkedHashSet<>());

        EvalOverlayManager.Suspension suspension = manager.suspend();
        assertThat(globalText(X)).isEqualTo("outer");
        manager.resume(suspension);
        assertThat(globalText(X)).isEqualTo("overlay");
        assertThat(context.getGlobalObject().getOwnPropertyDescriptor(X).isWritable())
                .as("the overlay comes back with the attributes it had").isFalse();
    }

    @Test
    public void testSuspendedNamesThatAreAbsentComeBackAbsent() {
        // A name the overlay deleted rather than set has to be recorded as absent, or resuming
        // would reinstate it as undefined and a `typeof` check would answer differently.
        manager.push(new LinkedHashMap<>(), new LinkedHashSet<>(Set.of("y")));
        assertThat(context.getGlobalObject().has(Y)).isFalse();

        EvalOverlayManager.Suspension suspension = manager.suspend();
        assertThat(suspension.overlays()).containsOnlyKeys("y").containsValue(null);

        setGlobal(Y, "leaked");
        manager.resume(suspension);
        assertThat(context.getGlobalObject().has(Y)).isFalse();
        assertThat(manager.getHiddenGlobal("y")).as("the global the code made is under the overlay")
                .hasToString("leaked");
    }

    @Test
    public void testSuspendTakesTheOverlayAwayAndResumePutsItBack() {
        setGlobal(X, "outer");
        manager.push(savedGlobals("x", new JSString("outer")), new LinkedHashSet<>(Set.of("y")));
        setGlobal(X, "overlay");
        setGlobal(Y, "overlay");

        EvalOverlayManager.Suspension suspension = manager.suspend();
        assertThat(globalText(X)).as("the nested evaluation sees the realm").isEqualTo("outer");
        assertThat(context.getGlobalObject().has(Y)).isFalse();
        assertThat(manager.hasFrames()).as("code in the global scope sees no overlay").isFalse();
        assertThat(manager.hasBinding("x")).isFalse();

        // An eval of that code has an overlay of its own, which is gone when the others come back.
        manager.push(savedGlobals("x", new JSString("outer")), new LinkedHashSet<>());
        assertThat(manager.hasBinding("x")).isTrue();
        assertThat(manager.hasBinding("y")).isFalse();
        manager.pop();
        context.getGlobalObject().delete(X);
        setGlobal(Y, "made");

        manager.resume(suspension);
        assertThat(globalText(X)).isEqualTo("overlay");
        assertThat(globalText(Y)).isEqualTo("overlay");
        assertThat(manager.hasBinding("x")).isTrue();
        assertThat(manager.getHiddenGlobal("x")).as("a global the code deleted stays deleted").isNull();
        assertThat(manager.getHiddenGlobal("y")).hasToString("made");
    }

    @Test
    public void testSuspendUnderTwoOverlaysOfANameRestoresTheGlobal() {
        setGlobal(X, "outer");
        manager.push(savedGlobals("x", new JSString("outer")), new LinkedHashSet<>());
        setGlobal(X, "first");
        manager.push(savedGlobals("x", new JSString("first")), new LinkedHashSet<>());
        setGlobal(X, "second");

        EvalOverlayManager.Suspension suspension = manager.suspend();
        assertThat(globalText(X)).isEqualTo("outer");
        setGlobal(X, "changed");
        manager.resume(suspension);
        assertThat(globalText(X)).isEqualTo("second");
        assertThat(manager.getHiddenGlobal("x")).hasToString("changed");

        // Eval code can delete what it sees under a name.
        context.getGlobalObject().delete(X);
        suspension = manager.suspend();
        assertThat(globalText(X)).isEqualTo("changed");
        manager.resume(suspension);
        assertThat(context.getGlobalObject().has(X)).isFalse();
    }

    @Test
    public void testSuspendWithNoFramesAnswersNothing() {
        assertThat(manager.suspend()).isNull();
    }

    private static Map<String, JSValue> savedGlobals(String name, JSValue value) {
        Map<String, JSValue> savedGlobals = new LinkedHashMap<>();
        savedGlobals.put(name, value);
        return savedGlobals;
    }
}
