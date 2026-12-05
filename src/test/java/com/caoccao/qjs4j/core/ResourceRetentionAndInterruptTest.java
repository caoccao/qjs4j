package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.core.collection.JSMap;
import com.caoccao.qjs4j.core.collection.JSSet;
import com.caoccao.qjs4j.core.intl.JSIntlSegments;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceRetentionAndInterruptTest extends BaseJavetTest {
    private WeakReference<JSObject> captureCycle() {
        JSObject object = context.createJSObject();
        context.captureStackTrace(object);
        object.set(PropertyKey.STACK, object);
        assertThat(object.get(PropertyKey.STACK)).isSameAs(object);
        return new WeakReference<>(object);
    }

    @Test
    void capturedStackCyclesAreNotRootedByContext() throws InterruptedException {
        assertStringWithJavet("(()=>{const o={};Error.captureStackTrace(o);o.stack=o;return String(o.stack===o)})()");
        WeakReference<JSObject> reference = captureCycle();
        assertThat(ReclamationCheck.isReclaimed(reference)).as("the context retained a captured stack cycle").isTrue();
    }

    @Test
    void collectionCursorsDoNotSnapshotAndTraverseGrowingFrontier() {
        JSMap map = context.createJSMap();
        JSMap.IterationCursor cursor = map.createIterationCursor();
        for (int i = 0; i < 20_000; i++) {
            map.mapSet(JSNumber.of(i), JSNumber.of(i));
            assertThat(map.nextIterationEntry(cursor).value()).isEqualTo(JSNumber.of(i));
        }
        assertThat(map.nextIterationEntry(cursor)).isNull();
        JSSet set = context.createJSSet();
        JSSet.IterationCursor setCursor = set.createIterationCursor();
        for (int i = 0; i < 20_000; i++) {
            set.setAdd(JSNumber.of(i));
            assertThat(set.nextIterationValue(setCursor)).isEqualTo(JSNumber.of(i));
        }
        assertThat(set.nextIterationValue(setCursor)).isNull();
    }

    @Test
    void denseArrayLoopsPollForAHostInterrupt() {
        // The dense fast paths behind reverse, slice and sort poll as the generic loops they replace do.
        JSArray reversed = (JSArray) context.eval("Array.from({ length: 200000 }, (_, i) => i)");
        JSArray strings = (JSArray) context.eval("Array.from({ length: 200000 }, (_, i) => 's' + i)");
        JSArray copy = context.createJSArray();
        JSValue[] sorted = new JSValue[200_000];
        Arrays.fill(sorted, JSNumber.of(1));
        context.getRuntime().requestInterrupt();
        try {
            assertThatThrownBy(reversed::reverseDense).isInstanceOf(JSTerminationException.class)
                    .hasMessage("execution interrupted");
            assertThatThrownBy(strings::reverseDense).isInstanceOf(JSTerminationException.class);
            assertThatThrownBy(() -> copy.defineDenseElementsFrom(strings, 0, 200_000))
                    .isInstanceOf(JSTerminationException.class);
            assertThatThrownBy(() -> reversed.writeSortedDense(200_000, sorted, 0))
                    .isInstanceOf(JSTerminationException.class);
            // All undefined: the suffix is the whole write-back, and it polls too.
            assertThatThrownBy(() -> reversed.writeSortedDense(200_000, new JSValue[0], 200_000))
                    .isInstanceOf(JSTerminationException.class);
            assertThatThrownBy(() -> callBuiltin(ArrayPrototype::reverse, reversed))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
        context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() - 1);
        try {
            assertThatThrownBy(reversed::reverseDense).isInstanceOf(JSTerminationException.class)
                    .hasMessage("execution timeout");
        } finally {
            context.getVirtualMachine().setExecutionDeadline(0);
        }
        // Uncancelled, the results are V8's.
        assertStringWithJavet("""
                var a = Array.from({ length: 200001 }, (_, i) => i);
                var s = Array.from({ length: 131072 }, (_, i) => 's' + i);
                a.reverse();
                s.reverse();
                var sliced = s.slice(1);
                var sorted = a.slice().sort((x, y) => x - y);
                JSON.stringify([a[0], a[100000], a[200000], s[0], s[65535], s[65536], s[131071], sliced.length,
                  sliced[0], sliced[131070], sorted[0], sorted[200000]])""");
    }

    @Test
    void interruptArrivingAfterNativeLoopStartsTerminatesIt() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        JSObject receiver = new JSObject(context) {
            @Override
            public JSValue get(PropertyKey key) {
                if (key.equals(PropertyKey.LENGTH))
                    return JSNumber.of(100_000_000);
                entered.countDown();
                return JSUndefined.INSTANCE;
            }
        };
        Thread worker = new Thread(() -> {
            try {
                callBuiltin(ArrayPrototype::includes, receiver, JSNumber.of(1));
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        worker.start();
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            context.getRuntime().requestInterrupt();
            worker.join(5000);
            assertThat(worker.isAlive()).isFalse();
            assertThat(failure.get()).isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().requestInterrupt();
            worker.join(5000);
            context.getRuntime().clearInterrupt();
        }
    }

    @Test
    void mapAndSetIteratorsFollowMutation() {
        assertStringWithJavet("""
                (()=>{const out=[];for(const c of [new Map([[1,1],[2,2],[3,3]]),new Set([1,2,3])]) {
                  const it=c.values();out.push(it.next());c.delete(1);c.delete(2);
                  if(c instanceof Map)c.set(4,4);else c.add(4);
                  out.push(it.next());c.clear();if(c instanceof Map)c.set(5,5);else c.add(5);
                  out.push(it.next(),it.next());if(c instanceof Map)c.set(6,6);else c.add(6);
                  out.push(it.next());
                }return JSON.stringify(out)})()
                """, """
                (()=>{const out=[];for(const c of [new Map(),new Set()]) {
                  const i=c.values();if(c instanceof Map)c.set(1,1);else c.add(1);out.push(i.next());
                  c.delete(1);if(c instanceof Map)c.set(2,2);else c.add(2);out.push(i.next());
                }return JSON.stringify(out)})()
                """);
    }

    @Test
    void nativeLoopsObserveExpiredDeadline() {
        JSObject receiver = context.createJSObject();
        receiver.set("length", JSNumber.of(100_000_000));
        context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() - 1);
        assertThatThrownBy(() -> callBuiltin(ArrayPrototype::includes, receiver, JSNumber.of(1)))
                .isInstanceOf(JSTerminationException.class);
    }

    @Test
    void nativeLoopsPollHostInterrupt() {
        context.getRuntime().requestInterrupt();
        JSObject receiver = context.createJSObject();
        receiver.set("length", JSNumber.of(100_000_000));
        assertThatThrownBy(() -> callBuiltin(ArrayPrototype::indexOf, receiver, JSNumber.of(1)))
                .isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
    }

    @Test
    void segmentsOnlyCacheRequestedPrefixAndShareBoundaries() throws Exception {
        JSIntlSegments segments = (JSIntlSegments) context.eval("new Intl.Segmenter('en').segment('x'.repeat(20000))");
        var rangesField = JSIntlSegments.class.getDeclaredField("segmentRanges");
        rangesField.setAccessible(true);
        var ranges = (List<?>) rangesField.get(segments);
        assertThat(ranges).isEmpty();
        segments.containing(context, JSNumber.of(0));
        assertThat(ranges).hasSize(1);
        segments.containing(context, JSNumber.of(999));
        assertThat(ranges).hasSize(1000);
        for (int i = 999; i >= 0; i--)
            segments.containing(context, JSNumber.of(i));
        assertThat(ranges).hasSize(1000);
        // Cached records hold offsets and word classification, never copied segment strings.
        assertThat(ranges.get(0).getClass().getRecordComponents())
                .allSatisfy(component -> assertThat(component.getType()).isNotEqualTo(String.class));
    }

    @Test
    public void testDenseChunkBoundsDoNotOverflowNearTheMaximumCapacity() {
        // 32,767 chunks of 65,536 reach 2,147,418,112; adding one more interval would wrap an int negative.
        int start = 2_147_418_112;
        assertThat(JSArray.pollChunkEnd(start, Integer.MAX_VALUE - 8)).isEqualTo(Integer.MAX_VALUE - 8);
        assertThat(JSArray.pollChunkEnd(start - 65_536, Integer.MAX_VALUE - 8)).isEqualTo(start);
        assertThat(JSArray.pollChunkEnd(0, 10)).isEqualTo(10);
        assertThat(JSArray.pollChunkEnd(0, 200_000)).isEqualTo(65_536);
    }
}
