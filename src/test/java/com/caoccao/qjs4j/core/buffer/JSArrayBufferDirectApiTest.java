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

package com.caoccao.qjs4j.core.buffer;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSTypeErrorException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

/**
 * The direct {@code JSArrayBuffer} Java API must raise the same error kinds the specification assigns, not whichever
 * one happened to be reachable.
 * <p>
 * The public API reported a detached or non-resizable {@code resize()} as {@code RangeError} — ES2024 25.1.6.7 makes
 * both receiver-state conditions, so both are {@code TypeError}s — while {@code transfer()} reported an invalid
 * negative length as {@code TypeError}, which is a range condition. The JavaScript built-ins precheck every case, so
 * the wrong types were invisible from script and only embedders calling the Java methods saw them. The Javadoc
 * separately declared {@code IllegalStateException} and {@code IllegalArgumentException}, neither of which is thrown.
 * <p>
 * The {@code testScriptVisible*} tests are the counterweight: because the built-ins precheck every case, correcting the
 * direct API's types must not move what JavaScript observes, so those go through V8.
 */
public class JSArrayBufferDirectApiTest extends BaseJavetTest {

    private JSArrayBuffer fixedBuffer(int byteLength) {
        return context.createJSArrayBuffer(byteLength);
    }

    private JSArrayBuffer resizableBuffer(int byteLength, int maxByteLength) {
        return context.createJSArrayBuffer(byteLength, maxByteLength);
    }

    @Test
    public void testAnAllocationThatFailsGivesItsReservationBackWhateverTheHeapIs() {
        // The same rollback as testFailedAllocationGivesItsReservationBack, driven by an allocator
        // that fails on demand rather than by asking for more memory than the JVM has. Whether a
        // request is bigger than the heap is a property of the build's -Xmx; whether the charge is
        // handed back when an allocation fails is a property of this code, and that is what is
        // being tested.
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxDataBlockBytes(64 * 1024))) {
            JSContext context = runtime.createContext();
            JSArrayBuffer buffer = new JSArrayBuffer(context, 1024);
            long chargedBefore = runtime.getMemoryAccounting().getReservedBytes();
            assertThat(chargedBefore).isEqualTo(1024);

            assertThatThrownBy(() -> buffer.accountBlock(context, 4096, () -> {
                throw new OutOfMemoryError("injected");
            })).isInstanceOf(OutOfMemoryError.class);

            assertThat(runtime.getMemoryAccounting().getReservedBytes())
                    .as("a block that never allocated must not stay charged").isEqualTo(chargedBefore);
            // The successful path still binds its reservation, so the two are not confusable.
            assertThat(buffer.accountBlock(context, 2048, () -> JSByteBuffer.allocate(2048)).capacity())
                    .isEqualTo(2048);
            assertThat(runtime.getMemoryAccounting().getReservedBytes()).isEqualTo(1024 + 2048);
        }
    }

    @Test
    public void testAResizeThatFailsToAllocateGivesTheGrowthBackWhateverTheHeapIs() {
        // The growth is charged before the copy, so a copy that fails has to hand it back. Driven
        // by an allocator that fails on demand, so the test does not depend on the build's -Xmx.
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxDataBlockBytes(64 * 1024))) {
            JSContext context = runtime.createContext();
            JSArrayBuffer buffer = new JSArrayBuffer(context, 1024, 32768);
            long chargedBefore = runtime.getMemoryAccounting().getReservedBytes();

            assertThatThrownBy(() -> buffer.growAccountedBlock(4096, () -> {
                throw new OutOfMemoryError("injected");
            })).isInstanceOf(OutOfMemoryError.class);

            assertThat(runtime.getMemoryAccounting().getReservedBytes())
                    .as("growth that failed to allocate must not stay charged").isEqualTo(chargedBefore);
            // The buffer is untouched and still resizes normally afterwards.
            buffer.resize(2048);
            assertThat(buffer.getByteLength()).isEqualTo(2048);
            buffer.detach();
            assertThat(runtime.getMemoryAccounting().getReservedBytes()).isZero();
        }
    }

    @Test
    public void testAViewAtAMisalignedOffsetIsARangeError() {
        // The embedding API reports the misalignment as V8 words it for the constructor.
        JSArrayBuffer buffer = context.createJSArrayBuffer(8);
        assertThatThrownBy(() -> context.createJSUint16Array(buffer, 1, 2)).isInstanceOf(JSRangeErrorException.class)
                .hasMessageContaining("start offset of Uint16Array should be a multiple of 2");
    }

    @Test
    public void testResizeOnDetachedBufferRaisesTypeError() {
        JSArrayBuffer buffer = resizableBuffer(8, 16);
        buffer.detach();
        assertThatThrownBy(() -> buffer.resize(4)).isInstanceOf(JSTypeErrorException.class)
                .hasMessageContaining("detached");
    }

    @Test
    public void testResizeOnNonResizableBufferRaisesTypeError() {
        JSArrayBuffer buffer = fixedBuffer(8);
        assertThatThrownBy(() -> buffer.resize(4)).isInstanceOf(JSTypeErrorException.class)
                .hasMessageContaining("non-resizable");
    }

    @Test
    public void testResizeWithinRangeStillWorks() {
        JSArrayBuffer buffer = resizableBuffer(8, 16);
        assertThatCode(() -> buffer.resize(12)).doesNotThrowAnyException();
        assertThat(buffer.getByteLength()).isEqualTo(12);
    }

    @Test
    public void testResizeWithOutOfRangeLengthRaisesRangeError() {
        JSArrayBuffer buffer = resizableBuffer(8, 16);
        assertThatThrownBy(() -> buffer.resize(-1)).isInstanceOf(JSRangeErrorException.class);
        assertThatThrownBy(() -> buffer.resize(17)).isInstanceOf(JSRangeErrorException.class);
    }

    @Test
    public void testScriptVisibleResizeErrorsAreUnchanged() {
        assertStringWithJavet("""
                (function () {
                  const b = new ArrayBuffer(8);
                  try { b.resize(4); return 'NO ERROR' } catch (e) { return e.name }
                })()""", """
                (function () {
                  const r = new ArrayBuffer(8, { maxByteLength: 16 });
                  try { r.resize(32); return 'NO ERROR' } catch (e) { return e.name }
                })()""");
    }

    @Test
    public void testScriptVisibleTransferErrorsAreUnchanged() {
        assertStringWithJavet("""
                (function () {
                  const b = new ArrayBuffer(8);
                  b.transfer();
                  try { b.transfer(); return 'NO ERROR' } catch (e) { return e.name }
                })()""");
    }

    @Test
    public void testSliceCopiesTheRequestedRange() {
        JSArrayBuffer buffer = fixedBuffer(8);
        for (int index = 0; index < 8; index++) {
            buffer.getBuffer().put(index, (byte) (index + 1));
        }
        JSArrayBuffer sliced = buffer.slice(context, 2, 6);
        assertThat(sliced.getByteLength()).isEqualTo(4);
        assertThat(sliced.getBuffer().get(0)).isEqualTo((byte) 3);
        assertThat(sliced.getBuffer().get(3)).isEqualTo((byte) 6);
        assertThat(buffer.isDetached()).isFalse();
    }

    @Test
    public void testSliceNormalizesNegativeOffsets() {
        JSArrayBuffer buffer = fixedBuffer(8);
        for (int index = 0; index < 8; index++) {
            buffer.getBuffer().put(index, (byte) (index + 1));
        }
        assertThat(buffer.slice(context, -3, -1).getByteLength()).isEqualTo(2);
        assertThat(buffer.slice(context, -3, -1).getBuffer().get(0)).isEqualTo((byte) 6);
        assertThat(buffer.slice(context, -100, 100).getByteLength()).isEqualTo(8);
        assertThat(buffer.slice(context, 100, 100).getByteLength()).isZero();
    }

    @Test
    public void testSliceOnDetachedBufferRaisesTypeError() {
        JSArrayBuffer buffer = fixedBuffer(8);
        buffer.detach();
        assertThatThrownBy(() -> buffer.slice(context, 0, 4)).isInstanceOf(JSTypeErrorException.class)
                .hasMessageContaining("detached");
    }

    @Test
    public void testSliceWithAnEmptyRangeProducesAnEmptyBuffer() {
        JSArrayBuffer buffer = fixedBuffer(8);
        assertThat(buffer.slice(context, 4, 4).getByteLength()).isZero();
        assertThat(buffer.slice(context, 6, 2).getByteLength()).isZero();
    }

    @Test
    public void testTransferOnDetachedBufferRaisesTypeError() {
        JSArrayBuffer buffer = fixedBuffer(8);
        buffer.detach();
        assertThatThrownBy(() -> buffer.transfer(context, 4)).isInstanceOf(JSTypeErrorException.class)
                .hasMessageContaining("detached");
    }

    @Test
    public void testTransferStillWorksForAValidLength() {
        JSArrayBuffer buffer = fixedBuffer(8);
        assertThat(buffer.transfer(context, 4).getByteLength()).isEqualTo(4);
        assertThat(buffer.isDetached()).isTrue();
    }

    @Test
    public void testTransferToFixedLengthOnDetachedBufferRaisesTypeError() {
        JSArrayBuffer buffer = fixedBuffer(8);
        buffer.detach();
        assertThatThrownBy(() -> buffer.transferToFixedLength(context, 4)).isInstanceOf(JSTypeErrorException.class)
                .hasMessageContaining("detached");
    }

    @Test
    public void testTransferToFixedLengthWithNegativeLengthRaisesRangeError() {
        JSArrayBuffer buffer = fixedBuffer(8);
        assertThatThrownBy(() -> buffer.transferToFixedLength(context, -2)).isInstanceOf(JSRangeErrorException.class)
                .hasMessageContaining("non-negative");
    }

    @Test
    public void testTransferToZeroLengthCopiesNothing() {
        assertThat(fixedBuffer(8).transfer(context, 0).getByteLength()).isZero();

        assertThat(fixedBuffer(8).transferToFixedLength(context, 0).getByteLength()).isZero();
    }

    @Test
    public void testTransferWithNegativeLengthRaisesRangeError() {
        JSArrayBuffer buffer = fixedBuffer(8);
        assertThatThrownBy(() -> buffer.transfer(context, -2)).isInstanceOf(JSRangeErrorException.class)
                .hasMessageContaining("non-negative");
    }

    @Test
    public void testTransferWithTheDefaultLengthKeepsTheCurrentSize() {
        assertThat(fixedBuffer(8).transfer(context, -1).getByteLength()).isEqualTo(8);

        assertThat(fixedBuffer(8).transferToFixedLength(context, -1).getByteLength()).isEqualTo(8);
    }
}
