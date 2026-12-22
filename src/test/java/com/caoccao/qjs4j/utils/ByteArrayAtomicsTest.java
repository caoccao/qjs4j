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

package com.caoccao.qjs4j.utils;

import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code Atomics} used to call {@code byteArrayViewVarHandle} directly. Those view handles offer no atomic access modes
 * at all on JDK 25, so `Atomics.add` failed there with an {@code UnsupportedOperationException} the engine reported as
 * an internal VM error.
 * <p>
 * Both paths are asserted on whichever JDK the suite runs on: the dispatching methods take the path this JDK supports,
 * and {@code ByteArrayAtomics.Fallback} is called directly so the locked path is covered even where the lock-free one
 * is available.
 */
public class ByteArrayAtomicsTest {
    @Test
    public void testByteOperations() {
        byte[] array = block();
        assertThat(ByteArrayAtomics.getAndAddByte(array, 0, (byte) 5)).isZero();
        assertThat(ByteArrayAtomics.getVolatileByte(array, 0)).isEqualTo((byte) 5);
        assertThat(ByteArrayAtomics.getAndSetByte(array, 0, (byte) 9)).isEqualTo((byte) 5);
        assertThat(ByteArrayAtomics.compareAndExchangeByte(array, 0, (byte) 9, (byte) 1)).isEqualTo((byte) 9);
        assertThat(ByteArrayAtomics.compareAndExchangeByte(array, 0, (byte) 9, (byte) 7)).isEqualTo((byte) 1);
        assertThat(ByteArrayAtomics.getVolatileByte(array, 0)).isEqualTo((byte) 1);
        assertThat(ByteArrayAtomics.getAndBitwiseOrByte(array, 0, (byte) 6)).isEqualTo((byte) 1);
        assertThat(ByteArrayAtomics.getAndBitwiseAndByte(array, 0, (byte) 3)).isEqualTo((byte) 7);
        assertThat(ByteArrayAtomics.getAndBitwiseXorByte(array, 0, (byte) 1)).isEqualTo((byte) 3);
        ByteArrayAtomics.setVolatileByte(array, 0, (byte) 42);
        assertThat(ByteArrayAtomics.getVolatileByte(array, 0)).isEqualTo((byte) 42);
    }

    @Test
    public void testFallbackByteOperationsMatchTheLockFreeOnes() {
        byte[] array = block();
        assertThat(ByteArrayAtomics.Fallback.BYTE.update(array, 0, ByteArrayAtomics.Update.ADD, (byte) 5)).isZero();
        assertThat(ByteArrayAtomics.Fallback.BYTE.get(array, 0)).isEqualTo((byte) 5);
        assertThat(ByteArrayAtomics.Fallback.BYTE.update(array, 0, ByteArrayAtomics.Update.SET, (byte) 9))
                .isEqualTo((byte) 5);
        assertThat(ByteArrayAtomics.Fallback.BYTE.compareAndExchange(array, 0, (byte) 9, (byte) 1)).isEqualTo((byte) 9);
        assertThat(ByteArrayAtomics.Fallback.BYTE.compareAndExchange(array, 0, (byte) 9, (byte) 7)).isEqualTo((byte) 1);
        assertThat(ByteArrayAtomics.Fallback.BYTE.update(array, 0, ByteArrayAtomics.Update.OR, (byte) 6))
                .isEqualTo((byte) 1);
        assertThat(ByteArrayAtomics.Fallback.BYTE.update(array, 0, ByteArrayAtomics.Update.AND, (byte) 3))
                .isEqualTo((byte) 7);
        assertThat(ByteArrayAtomics.Fallback.BYTE.update(array, 0, ByteArrayAtomics.Update.XOR, (byte) 1))
                .isEqualTo((byte) 3);
        ByteArrayAtomics.Fallback.BYTE.set(array, 0, (byte) 42);
        assertThat(ByteArrayAtomics.Fallback.BYTE.get(array, 0)).isEqualTo((byte) 42);
    }

    @Test
    public void testFallbackIntOperationsMatchTheLockFreeOnes() {
        byte[] lockFree = block();
        byte[] locked = block();
        for (int step = 1; step <= 4; step++) {
            assertThat(ByteArrayAtomics.Fallback.INT.update(locked, 4, ByteArrayAtomics.Update.ADD, step * 7))
                    .isEqualTo(ByteArrayAtomics.getAndAddInt(lockFree, 4, step * 7));
            assertThat(ByteArrayAtomics.Fallback.INT.update(locked, 4, ByteArrayAtomics.Update.OR, step))
                    .isEqualTo(ByteArrayAtomics.getAndBitwiseOrInt(lockFree, 4, step));
            assertThat(ByteArrayAtomics.Fallback.INT.update(locked, 4, ByteArrayAtomics.Update.XOR, step * 3))
                    .isEqualTo(ByteArrayAtomics.getAndBitwiseXorInt(lockFree, 4, step * 3));
            assertThat(ByteArrayAtomics.Fallback.INT.update(locked, 4, ByteArrayAtomics.Update.AND, ~step))
                    .isEqualTo(ByteArrayAtomics.getAndBitwiseAndInt(lockFree, 4, ~step));
        }
        assertThat(ByteArrayAtomics.Fallback.INT.get(locked, 4))
                .isEqualTo(ByteArrayAtomics.getVolatileInt(lockFree, 4));
        assertThat(ByteArrayAtomics.Fallback.INT.update(locked, 4, ByteArrayAtomics.Update.SET, -1))
                .isEqualTo(ByteArrayAtomics.getAndSetInt(lockFree, 4, -1));
        assertThat(ByteArrayAtomics.Fallback.INT.compareAndExchange(locked, 4, -1, 12345))
                .isEqualTo(ByteArrayAtomics.compareAndExchangeInt(lockFree, 4, -1, 12345));
        ByteArrayAtomics.Fallback.INT.set(locked, 4, 0x0BADF00D);
        ByteArrayAtomics.setVolatileInt(lockFree, 4, 0x0BADF00D);
        assertThat(locked).isEqualTo(lockFree);
    }

    @Test
    public void testFallbackLongOperationsMatchTheLockFreeOnes() {
        byte[] lockFree = block();
        byte[] locked = block();
        long[] operands = {1L, -1L, Long.MIN_VALUE, 0x0123456789ABCDEFL};
        for (long operand : operands) {
            assertThat(ByteArrayAtomics.Fallback.LONG.update(locked, 8, ByteArrayAtomics.Update.ADD, operand))
                    .isEqualTo(ByteArrayAtomics.getAndAddLong(lockFree, 8, operand));
            assertThat(ByteArrayAtomics.Fallback.LONG.update(locked, 8, ByteArrayAtomics.Update.OR, operand))
                    .isEqualTo(ByteArrayAtomics.getAndBitwiseOrLong(lockFree, 8, operand));
            assertThat(ByteArrayAtomics.Fallback.LONG.update(locked, 8, ByteArrayAtomics.Update.XOR, operand))
                    .isEqualTo(ByteArrayAtomics.getAndBitwiseXorLong(lockFree, 8, operand));
            assertThat(ByteArrayAtomics.Fallback.LONG.update(locked, 8, ByteArrayAtomics.Update.AND, operand))
                    .isEqualTo(ByteArrayAtomics.getAndBitwiseAndLong(lockFree, 8, operand));
        }
        assertThat(ByteArrayAtomics.Fallback.LONG.get(locked, 8))
                .isEqualTo(ByteArrayAtomics.getVolatileLong(lockFree, 8));
        assertThat(ByteArrayAtomics.Fallback.LONG.update(locked, 8, ByteArrayAtomics.Update.SET, 77L))
                .isEqualTo(ByteArrayAtomics.getAndSetLong(lockFree, 8, 77L));
        assertThat(ByteArrayAtomics.Fallback.LONG.compareAndExchange(locked, 8, 77L, -5L))
                .isEqualTo(ByteArrayAtomics.compareAndExchangeLong(lockFree, 8, 77L, -5L));
        ByteArrayAtomics.Fallback.LONG.set(locked, 8, Long.MAX_VALUE);
        ByteArrayAtomics.setVolatileLong(lockFree, 8, Long.MAX_VALUE);
        assertThat(locked).isEqualTo(lockFree);
    }

    @Test
    public void testFallbackShortOperationsMatchTheLockFreeOnes() {
        byte[] lockFree = block();
        byte[] locked = block();
        for (short value : new short[]{0, 1, -1, Short.MIN_VALUE, Short.MAX_VALUE, 0x1234}) {
            ByteArrayAtomics.Fallback.SHORT.set(locked, 2, value);
            ByteArrayAtomics.setVolatileShort(lockFree, 2, value);
            assertThat(ByteArrayAtomics.Fallback.SHORT.get(locked, 2))
                    .isEqualTo(ByteArrayAtomics.getVolatileShort(lockFree, 2)).isEqualTo(value);
            assertThat(locked).isEqualTo(lockFree);
        }
    }

    @Test
    public void testIntOperationsUseLittleEndianLayout() {
        byte[] array = block();
        ByteArrayAtomics.setVolatileInt(array, 0, 0x04030201);
        assertThat(array[0]).isEqualTo((byte) 1);
        assertThat(array[1]).isEqualTo((byte) 2);
        assertThat(array[2]).isEqualTo((byte) 3);
        assertThat(array[3]).isEqualTo((byte) 4);

        byte[] locked = block();
        ByteArrayAtomics.Fallback.LONG.set(locked, 0, 0x0807060504030201L);
        for (int index = 0; index < 8; index++) {
            assertThat(locked[index]).as("byte " + index).isEqualTo((byte) (index + 1));
        }
    }

    @Test
    public void testLockedIncrementsFromManyThreadsDoNotLoseUpdates() throws InterruptedException {
        // The whole point of the fallback: concurrent read-modify-write on one block must not lose
        // an update, whichever path is in force.
        byte[] array = block();
        int threadCount = 8;
        int incrementsPerThread = 5000;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);
        try {
            for (int thread = 0; thread < threadCount; thread++) {
                executor.execute(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < incrementsPerThread; i++) {
                            ByteArrayAtomics.Fallback.INT.update(array, 0, ByteArrayAtomics.Update.ADD, 1);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }
        assertThat(ByteArrayAtomics.Fallback.INT.get(array, 0)).isEqualTo(threadCount * incrementsPerThread);
    }

    @Test
    public void testMissingVarHandleUsesLockedDispatch() throws Exception {
        URL classes = ByteArrayAtomics.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes}, ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals("java.lang.invoke.VarHandle")) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        }) {
            Class<?> atomics = loader.loadClass(ByteArrayAtomics.class.getName());
            assertThat(atomics.getMethod("isLockFree").invoke(null)).isEqualTo(false);
            byte[] array = block();
            assertThat(atomics.getMethod("getAndAddInt", byte[].class, int.class, int.class).invoke(null, array, 0, 42))
                    .isEqualTo(0);
            assertThat(ByteArrayAccess.read32(array, 0)).isEqualTo(42);
        }
    }

    @Test
    public void testOneBlockAlwaysGetsOneLock() {
        // Correctness of the fallback depends on the stripe being a function of the array's
        // identity alone, so every width and every offset within a block agree.
        byte[] array = block();
        ByteArrayAtomics.Fallback.INT.set(array, 0, 1);
        ByteArrayAtomics.Fallback.INT.set(array, 4, 2);
        assertThat(ByteArrayAtomics.Fallback.INT.get(array, 0)).isEqualTo(1);
        assertThat(ByteArrayAtomics.Fallback.INT.get(array, 4)).isEqualTo(2);
        assertThat(ByteArrayAtomics.Fallback.LONG.get(array, 0)).isEqualTo(0x0000000200000001L);
    }

    @Test
    public void testPathSelectionMatchesTheRunningJdk() {
        boolean expected = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN)
                .isAccessModeSupported(VarHandle.AccessMode.GET_AND_ADD);
        assertThat(ByteArrayAtomics.isLockFree()).isEqualTo(expected);
    }

    @Test
    public void testProbeCoversEveryAccessModeTheDirectPathInvokes() {
        // The probe checked every mode on the int view but only two on long and one on short, while
        // the selected path goes on to invoke long SET_VOLATILE, COMPARE_AND_EXCHANGE, GET_AND_SET
        // and all three bitwise modes, plus short SET_VOLATILE. A JVM with partial support would
        // have taken the direct path and then thrown UnsupportedOperationException from a mode
        // nothing checked — the very failure this abstraction exists to prevent.
        for (Class<?> viewType : List.of(short[].class, int[].class, long[].class)) {
            VarHandle handle = MethodHandles.byteArrayViewVarHandle(viewType, ByteOrder.LITTLE_ENDIAN);
            for (VarHandle.AccessMode accessMode : ByteArrayAtomics.LockFree.requiredAccessModes(viewType)) {
                assertThat(handle.isAccessModeSupported(accessMode)).as(viewType.getSimpleName() + " " + accessMode)
                        .isEqualTo(ByteArrayAtomics.isLockFree());
            }
        }
    }

    @Test
    public void testRequiredAccessModesNameEveryModeUsedForEachWidth() {
        assertThat(ByteArrayAtomics.LockFree.requiredAccessModes(short[].class))
                .contains(VarHandle.AccessMode.GET_VOLATILE, VarHandle.AccessMode.SET_VOLATILE);
        assertThat(ByteArrayAtomics.LockFree.requiredAccessModes(int[].class)).contains(
                VarHandle.AccessMode.GET_VOLATILE, VarHandle.AccessMode.SET_VOLATILE,
                VarHandle.AccessMode.COMPARE_AND_EXCHANGE, VarHandle.AccessMode.GET_AND_SET,
                VarHandle.AccessMode.GET_AND_ADD, VarHandle.AccessMode.GET_AND_BITWISE_AND,
                VarHandle.AccessMode.GET_AND_BITWISE_OR, VarHandle.AccessMode.GET_AND_BITWISE_XOR);
        assertThat(ByteArrayAtomics.LockFree.requiredAccessModes(long[].class))
                .isEqualTo(ByteArrayAtomics.LockFree.requiredAccessModes(int[].class));
    }

    private static byte[] block() {
        return new byte[32];
    }
}
