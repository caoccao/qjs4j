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

package com.caoccao.qjs4j.utils;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.EnumSet;
import java.util.Set;

/**
 * Atomic 8-, 16-, 32- and 64-bit access to a {@code byte[]} data block, on every supported JDK.
 * <p>
 * <strong>Why this exists.</strong> {@code Atomics} was built directly on {@link MethodHandles#byteArrayViewVarHandle}.
 * On JDK 17 and 21 those view handles support the full set of atomic access modes; <strong>on JDK 25 they support none
 * of them</strong> — {@code isAccessModeSupported} returns false for everything but plain get and set, and every atomic
 * call throws {@code UnsupportedOperationException}. A heap {@code byte[]} carries no alignment guarantee the JVM is
 * willing to stand behind any more, so the modes were withdrawn. Since the engine reports the resulting Java exception
 * as an internal VM error, {@code Atomics.add} on a current JDK failed in a way guest code could not recover from.
 * <p>
 * <strong>How it is fixed.</strong> The lock-free path is used wherever the JDK still offers it, decided once at class
 * initialisation. Where it does not, operations run under a lock chosen from the identity of the backing array, so
 * every access to one data block — whatever its width, and from whichever agent — serialises on the same monitor.
 * Unrelated arrays may share a lock, which costs contention and not correctness. The 8-bit path uses
 * {@link MethodHandles#arrayElementVarHandle}, which is not a view handle and is unaffected, but it still routes
 * through the lock when the fallback is active so that overlapping accesses of different widths stay consistent with
 * each other.
 */
public final class ByteArrayAtomics {
    /**
     * Locks for the fallback path. A power of two so the stripe is a mask of the identity hash; enough of them that
     * unrelated buffers rarely collide, few enough to be free when unused.
     */
    private static final int LOCK_COUNT = 64;
    private static final boolean LOCK_FREE = !isAndroidRuntime() && supportsLockFree();
    private static final Object[] LOCKS = createLocks();

    private ByteArrayAtomics() {
    }

    public static byte compareAndExchangeByte(byte[] array, int offset, byte expected, byte replacement) {
        if (LOCK_FREE) {
            return LockFree.compareAndExchangeByte(array, offset, expected, replacement);
        }
        return (byte) Fallback.BYTE.compareAndExchange(array, offset, expected, replacement);
    }

    public static int compareAndExchangeInt(byte[] array, int offset, int expected, int replacement) {
        if (LOCK_FREE) {
            return LockFree.compareAndExchangeInt(array, offset, expected, replacement);
        }
        return (int) Fallback.INT.compareAndExchange(array, offset, expected, replacement);
    }

    public static long compareAndExchangeLong(byte[] array, int offset, long expected, long replacement) {
        if (LOCK_FREE) {
            return LockFree.compareAndExchangeLong(array, offset, expected, replacement);
        }
        return Fallback.LONG.compareAndExchange(array, offset, expected, replacement);
    }

    private static Object[] createLocks() {
        Object[] locks = new Object[LOCK_COUNT];
        for (int index = 0; index < LOCK_COUNT; index++) {
            locks[index] = new Object();
        }
        return locks;
    }

    public static byte getAndAddByte(byte[] array, int offset, byte delta) {
        if (LOCK_FREE) {
            return LockFree.updateByte(array, offset, Update.ADD, delta);
        }
        return (byte) Fallback.BYTE.update(array, offset, Update.ADD, delta);
    }

    public static int getAndAddInt(byte[] array, int offset, int delta) {
        if (LOCK_FREE) {
            return LockFree.updateInt(array, offset, Update.ADD, delta);
        }
        return (int) Fallback.INT.update(array, offset, Update.ADD, delta);
    }

    public static long getAndAddLong(byte[] array, int offset, long delta) {
        if (LOCK_FREE) {
            return LockFree.updateLong(array, offset, Update.ADD, delta);
        }
        return Fallback.LONG.update(array, offset, Update.ADD, delta);
    }

    public static byte getAndBitwiseAndByte(byte[] array, int offset, byte operand) {
        if (LOCK_FREE) {
            return LockFree.updateByte(array, offset, Update.AND, operand);
        }
        return (byte) Fallback.BYTE.update(array, offset, Update.AND, operand);
    }

    public static int getAndBitwiseAndInt(byte[] array, int offset, int operand) {
        if (LOCK_FREE) {
            return LockFree.updateInt(array, offset, Update.AND, operand);
        }
        return (int) Fallback.INT.update(array, offset, Update.AND, operand);
    }

    public static long getAndBitwiseAndLong(byte[] array, int offset, long operand) {
        if (LOCK_FREE) {
            return LockFree.updateLong(array, offset, Update.AND, operand);
        }
        return Fallback.LONG.update(array, offset, Update.AND, operand);
    }

    public static byte getAndBitwiseOrByte(byte[] array, int offset, byte operand) {
        if (LOCK_FREE) {
            return LockFree.updateByte(array, offset, Update.OR, operand);
        }
        return (byte) Fallback.BYTE.update(array, offset, Update.OR, operand);
    }

    public static int getAndBitwiseOrInt(byte[] array, int offset, int operand) {
        if (LOCK_FREE) {
            return LockFree.updateInt(array, offset, Update.OR, operand);
        }
        return (int) Fallback.INT.update(array, offset, Update.OR, operand);
    }

    public static long getAndBitwiseOrLong(byte[] array, int offset, long operand) {
        if (LOCK_FREE) {
            return LockFree.updateLong(array, offset, Update.OR, operand);
        }
        return Fallback.LONG.update(array, offset, Update.OR, operand);
    }

    public static byte getAndBitwiseXorByte(byte[] array, int offset, byte operand) {
        if (LOCK_FREE) {
            return LockFree.updateByte(array, offset, Update.XOR, operand);
        }
        return (byte) Fallback.BYTE.update(array, offset, Update.XOR, operand);
    }

    public static int getAndBitwiseXorInt(byte[] array, int offset, int operand) {
        if (LOCK_FREE) {
            return LockFree.updateInt(array, offset, Update.XOR, operand);
        }
        return (int) Fallback.INT.update(array, offset, Update.XOR, operand);
    }

    public static long getAndBitwiseXorLong(byte[] array, int offset, long operand) {
        if (LOCK_FREE) {
            return LockFree.updateLong(array, offset, Update.XOR, operand);
        }
        return Fallback.LONG.update(array, offset, Update.XOR, operand);
    }

    public static byte getAndSetByte(byte[] array, int offset, byte value) {
        if (LOCK_FREE) {
            return LockFree.updateByte(array, offset, Update.SET, value);
        }
        return (byte) Fallback.BYTE.update(array, offset, Update.SET, value);
    }

    public static int getAndSetInt(byte[] array, int offset, int value) {
        if (LOCK_FREE) {
            return LockFree.updateInt(array, offset, Update.SET, value);
        }
        return (int) Fallback.INT.update(array, offset, Update.SET, value);
    }

    public static long getAndSetLong(byte[] array, int offset, long value) {
        if (LOCK_FREE) {
            return LockFree.updateLong(array, offset, Update.SET, value);
        }
        return Fallback.LONG.update(array, offset, Update.SET, value);
    }

    public static byte getVolatileByte(byte[] array, int offset) {
        if (LOCK_FREE) {
            return LockFree.getVolatileByte(array, offset);
        }
        return (byte) Fallback.BYTE.get(array, offset);
    }

    public static int getVolatileInt(byte[] array, int offset) {
        if (LOCK_FREE) {
            return LockFree.getVolatileInt(array, offset);
        }
        return (int) Fallback.INT.get(array, offset);
    }

    public static long getVolatileLong(byte[] array, int offset) {
        if (LOCK_FREE) {
            return LockFree.getVolatileLong(array, offset);
        }
        return Fallback.LONG.get(array, offset);
    }

    public static short getVolatileShort(byte[] array, int offset) {
        if (LOCK_FREE) {
            return LockFree.getVolatileShort(array, offset);
        }
        return (short) Fallback.SHORT.get(array, offset);
    }

    private static boolean isAndroidRuntime() {
        String vmName = System.getProperty("java.vm.name", "");
        return vmName.contains("Dalvik") || vmName.contains("ART");
    }

    /**
     * Whether the lock-free path is in use on this JDK.
     *
     * @return true when byte-array view handles provide atomic access modes
     */
    public static boolean isLockFree() {
        return LOCK_FREE;
    }

    /**
     * The monitor guarding a data block on the fallback path.
     *
     * @param array
     *            the backing array
     * @return the lock for that array
     */
    private static Object lockFor(byte[] array) {
        return LOCKS[System.identityHashCode(array) & (LOCK_COUNT - 1)];
    }

    private static int readInt(byte[] array, int offset) {
        return ByteArrayAccess.read32(array, offset);
    }

    private static long readLong(byte[] array, int offset) {
        return (readInt(array, offset) & 0xFFFFFFFFL) | ((long) readInt(array, offset + 4) << 32);
    }

    private static short readShort(byte[] array, int offset) {
        return (short) ByteArrayAccess.read16(array, offset);
    }

    public static void setVolatileByte(byte[] array, int offset, byte value) {
        if (LOCK_FREE) {
            LockFree.setVolatileByte(array, offset, value);
            return;
        }
        Fallback.BYTE.set(array, offset, value);
    }

    public static void setVolatileInt(byte[] array, int offset, int value) {
        if (LOCK_FREE) {
            LockFree.setVolatileInt(array, offset, value);
            return;
        }
        Fallback.INT.set(array, offset, value);
    }

    public static void setVolatileLong(byte[] array, int offset, long value) {
        if (LOCK_FREE) {
            LockFree.setVolatileLong(array, offset, value);
            return;
        }
        Fallback.LONG.set(array, offset, value);
    }

    public static void setVolatileShort(byte[] array, int offset, short value) {
        if (LOCK_FREE) {
            LockFree.setVolatileShort(array, offset, value);
            return;
        }
        Fallback.SHORT.set(array, offset, value);
    }

    private static boolean supportsLockFree() {
        try {
            return LockFree.isSupported();
        } catch (LinkageError | RuntimeException e) {
            return false;
        }
    }

    private static void writeInt(byte[] array, int offset, int value) {
        ByteArrayAccess.write32(array, offset, value);
    }

    private static void writeLong(byte[] array, int offset, long value) {
        writeInt(array, offset, (int) value);
        writeInt(array, offset + 4, (int) (value >>> 32));
    }

    private static void writeShort(byte[] array, int offset, short value) {
        ByteArrayAccess.write16(array, offset, value);
    }

    /**
     * The lock-based implementations, used when the JDK withdraws the atomic access modes.
     * <p>
     * Package-private and named separately from the dispatching methods so both paths can be exercised on whichever JDK
     * the suite happens to run on. Every method here must be called with the array's monitor free; each takes it
     * itself.
     */
    enum Fallback {
        BYTE,
        INT,
        LONG,
        SHORT;

        long compareAndExchange(byte[] array, int offset, long expected, long replacement) {
            synchronized (lockFor(array)) {
                long current = read(array, offset);
                if (current == expected) {
                    write(array, offset, replacement);
                }
                return current;
            }
        }

        long get(byte[] array, int offset) {
            synchronized (lockFor(array)) {
                return read(array, offset);
            }
        }

        private long read(byte[] array, int offset) {
            return switch (this) {
                case BYTE -> array[offset];
                case SHORT -> readShort(array, offset);
                case INT -> readInt(array, offset);
                case LONG -> readLong(array, offset);
            };
        }

        void set(byte[] array, int offset, long value) {
            synchronized (lockFor(array)) {
                write(array, offset, value);
            }
        }

        long update(byte[] array, int offset, Update operation, long operand) {
            synchronized (lockFor(array)) {
                long current = read(array, offset);
                write(array, offset, operation.apply(current, operand));
                return current;
            }
        }

        private void write(byte[] array, int offset, long value) {
            switch (this) {
                case BYTE -> array[offset] = (byte) value;
                case SHORT -> writeShort(array, offset, (short) value);
                case INT -> writeInt(array, offset, (int) value);
                case LONG -> writeLong(array, offset, value);
            }
        }
    }

    // Keep signature-polymorphic instructions and VarHandle types out of the class loaded on older ART.
    static final class LockFree {
        private static final VarHandle BYTE = MethodHandles.arrayElementVarHandle(byte[].class);
        private static final VarHandle INT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
        private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class,
                ByteOrder.LITTLE_ENDIAN);
        private static final VarHandle SHORT = MethodHandles.byteArrayViewVarHandle(short[].class,
                ByteOrder.LITTLE_ENDIAN);

        private LockFree() {
        }

        static byte compareAndExchangeByte(byte[] array, int offset, byte expected, byte replacement) {
            return (byte) BYTE.compareAndExchange(array, offset, expected, replacement);
        }

        static int compareAndExchangeInt(byte[] array, int offset, int expected, int replacement) {
            return (int) INT.compareAndExchange(array, offset, expected, replacement);
        }

        static long compareAndExchangeLong(byte[] array, int offset, long expected, long replacement) {
            return (long) LONG.compareAndExchange(array, offset, expected, replacement);
        }

        static byte getVolatileByte(byte[] array, int offset) {
            return (byte) BYTE.getVolatile(array, offset);
        }

        static int getVolatileInt(byte[] array, int offset) {
            return (int) INT.getVolatile(array, offset);
        }

        static long getVolatileLong(byte[] array, int offset) {
            return (long) LONG.getVolatile(array, offset);
        }

        static short getVolatileShort(byte[] array, int offset) {
            return (short) SHORT.getVolatile(array, offset);
        }

        private static boolean isSupported() {
            return supportsRequiredAccessModes(BYTE, byte[].class) && supportsRequiredAccessModes(SHORT, short[].class)
                    && supportsRequiredAccessModes(INT, int[].class) && supportsRequiredAccessModes(LONG, long[].class);
        }

        static Set<VarHandle.AccessMode> requiredAccessModes(Class<?> viewType) {
            if (viewType == short[].class) {
                // 16-bit read-modify-write uses the enclosing 32-bit word.
                return EnumSet.of(VarHandle.AccessMode.GET_VOLATILE, VarHandle.AccessMode.SET_VOLATILE);
            }
            return EnumSet.of(VarHandle.AccessMode.GET_VOLATILE, VarHandle.AccessMode.SET_VOLATILE,
                    VarHandle.AccessMode.COMPARE_AND_EXCHANGE, VarHandle.AccessMode.GET_AND_SET,
                    VarHandle.AccessMode.GET_AND_ADD, VarHandle.AccessMode.GET_AND_BITWISE_AND,
                    VarHandle.AccessMode.GET_AND_BITWISE_OR, VarHandle.AccessMode.GET_AND_BITWISE_XOR);
        }

        static void setVolatileByte(byte[] array, int offset, byte value) {
            BYTE.setVolatile(array, offset, value);
        }

        static void setVolatileInt(byte[] array, int offset, int value) {
            INT.setVolatile(array, offset, value);
        }

        static void setVolatileLong(byte[] array, int offset, long value) {
            LONG.setVolatile(array, offset, value);
        }

        static void setVolatileShort(byte[] array, int offset, short value) {
            SHORT.setVolatile(array, offset, value);
        }

        private static boolean supportsRequiredAccessModes(VarHandle handle, Class<?> viewType) {
            for (VarHandle.AccessMode accessMode : requiredAccessModes(viewType)) {
                if (!handle.isAccessModeSupported(accessMode)) {
                    return false;
                }
            }
            return true;
        }

        static byte updateByte(byte[] array, int offset, Update operation, byte operand) {
            return switch (operation) {
                case ADD -> (byte) BYTE.getAndAdd(array, offset, operand);
                case AND -> (byte) BYTE.getAndBitwiseAnd(array, offset, operand);
                case OR -> (byte) BYTE.getAndBitwiseOr(array, offset, operand);
                case SET -> (byte) BYTE.getAndSet(array, offset, operand);
                case XOR -> (byte) BYTE.getAndBitwiseXor(array, offset, operand);
            };
        }

        static int updateInt(byte[] array, int offset, Update operation, int operand) {
            return switch (operation) {
                case ADD -> (int) INT.getAndAdd(array, offset, operand);
                case AND -> (int) INT.getAndBitwiseAnd(array, offset, operand);
                case OR -> (int) INT.getAndBitwiseOr(array, offset, operand);
                case SET -> (int) INT.getAndSet(array, offset, operand);
                case XOR -> (int) INT.getAndBitwiseXor(array, offset, operand);
            };
        }

        static long updateLong(byte[] array, int offset, Update operation, long operand) {
            return switch (operation) {
                case ADD -> (long) LONG.getAndAdd(array, offset, operand);
                case AND -> (long) LONG.getAndBitwiseAnd(array, offset, operand);
                case OR -> (long) LONG.getAndBitwiseOr(array, offset, operand);
                case SET -> (long) LONG.getAndSet(array, offset, operand);
                case XOR -> (long) LONG.getAndBitwiseXor(array, offset, operand);
            };
        }
    }

    enum Update {
        ADD,
        AND,
        OR,
        SET,
        XOR;

        long apply(long current, long operand) {
            return switch (this) {
                case ADD -> current + operand;
                case AND -> current & operand;
                case OR -> current | operand;
                case XOR -> current ^ operand;
                case SET -> operand;
            };
        }
    }
}
