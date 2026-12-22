package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.buffer.JSTypedArrayKind;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The loops behind indexOf, lastIndexOf and includes, each checked against a loop over single elements. */
public class ElementSearchTest extends BaseTest {
    private static final double[] NUMBERS = {0, -0.0, 1, -1, 127, 128, 255, 256, -128, -129, 32767, 32768, 65535, 65536,
            -32768, -32769, 2147483647, 2147483648d, -2147483648, 4294967295d, 4294967296d, 0.5, 0.1, (float) 0.1,
            65504, 65520, 5.960464477539063e-8, 1e-46, 1e40, Double.MIN_VALUE, Double.MAX_VALUE, Double.NaN,
            Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};

    @Test
    public void testBytesAreComparedByElement() {
        Random random = new Random(20261222);
        for (int round = 0; round < 40_000; round++) {
            int size = 1 << random.nextInt(4);
            int from = random.nextInt(3) * size;
            int to = from + random.nextInt(24) * size;
            byte[] bytes = new byte[to + random.nextInt(3) * size];
            // Few distinct bytes, so that an element often differs from the wanted one in a single bit or byte.
            byte[] few = {0, 1, (byte) 0x80, (byte) 0xFF, 0x7F};
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = few[random.nextInt(random.nextInt(5) + 1)];
            }
            long mask = size == 8 ? -1L : (1L << size * 8) - 1;
            if (random.nextInt(4) == 0) {
                mask >>>= 1;
            }
            long bits = random.nextInt(4) == 0 || to == from
                    ? random.nextInt(3) & mask
                    : element(bytes, from + random.nextInt((to - from) / size) * size, size) & mask;
            for (ElementSearch search : ElementSearch.values()) {
                assertThat(search.find(bytes, from, to, size, bits, mask))
                        .as("%s size %d from %d to %d bits %x mask %x", search, size, from, to, bits, mask)
                        .isEqualTo(expected(search, bytes, from, to, size, bits, mask));
            }
        }
    }

    @Test
    public void testElementKindsRepresentExactlyTheNumbersTheyCanStore() {
        for (JSTypedArrayKind kind : JSTypedArrayKind.values()) {
            JSTypedArray array = kind.create(context, new JSValue[]{JSNumber.of(1)});
            if (array.hasBigIntElements()) {
                assertThat(kind.represents(1d)).isFalse();
                continue;
            }
            for (double number : NUMBERS) {
                array.setElement(0, number);
                assertThat(kind.represents(number)).as("%s %s", kind, number).isEqualTo(array.getElement(0) == number);
                if (kind.represents(number)) {
                    byte[] bytes = array.getBuffer().getBuffer().array();
                    assertThat(kind.toBits(number)).as("%s %s", kind, number)
                            .isEqualTo(element(bytes, 0, kind.bytesPerElement));
                }
            }
        }
        BigInteger limit = BigInteger.ONE.shiftLeft(63);
        assertThat(JSTypedArrayKind.BIGINT64.represents(limit)).isFalse();
        assertThat(JSTypedArrayKind.BIGINT64.represents(limit.subtract(BigInteger.ONE))).isTrue();
        assertThat(JSTypedArrayKind.BIGINT64.represents(limit.negate())).isTrue();
        assertThat(JSTypedArrayKind.BIGINT64.represents(limit.negate().subtract(BigInteger.ONE))).isFalse();
        assertThat(JSTypedArrayKind.BIGUINT64.represents(limit.shiftLeft(1))).isFalse();
        assertThat(JSTypedArrayKind.BIGUINT64.represents(limit.shiftLeft(1).subtract(BigInteger.ONE))).isTrue();
        assertThat(JSTypedArrayKind.BIGUINT64.represents(BigInteger.ONE.negate())).isFalse();
        assertThat(JSTypedArrayKind.FLOAT64.represents(BigInteger.ONE)).isFalse();
    }

    @Test
    public void testLongSearchesPollForAnInterrupt() {
        JSArray numbers = (JSArray) context.eval("Array.from({ length: 200000 }, (_, i) => i)");
        JSArray strings = (JSArray) context.eval("Array.from({ length: 200000 }, (_, i) => 's' + i)");
        JSTypedArray bytes = (JSTypedArray) context.eval("new Uint8Array(200000).fill(1)");
        JSTypedArray unwrittenPages = (JSTypedArray) context.eval("new Float64Array(400000)");
        JSNumber missing = JSNumber.of(-1);
        context.getRuntime().requestInterrupt();
        try {
            for (ElementSearch search : ElementSearch.values()) {
                assertThatThrownBy(() -> numbers.searchDense(context, search, missing, 0, 200_000))
                        .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
                assertThatThrownBy(() -> strings.searchDense(context, search, missing, 0, 200_000))
                        .isInstanceOf(JSTerminationException.class);
                assertThatThrownBy(() -> bytes.search(context, search, JSNumber.of(2), 0, 200_000))
                        .isInstanceOf(JSTerminationException.class);
                assertThatThrownBy(() -> unwrittenPages.search(context, search, JSNumber.of(2), 0, 400_000))
                        .isInstanceOf(JSTerminationException.class);
            }
            // Many short searches are charged like one long one.
            assertThatThrownBy(() -> {
                for (int i = 0; i < 700; i++) {
                    numbers.searchDense(context, ElementSearch.INDEX_OF, JSNumber.of(99), 0, 200_000);
                }
            }).isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
    }

    @Test
    public void testSearchesObserveTheDeadlineOfTheRunningContext() {
        try (JSContext other = context.getRuntime().createContext()) {
            JSArray array = (JSArray) other.eval("new Array(200000).fill('a')");
            JSTypedArray typedArray = (JSTypedArray) other.eval("new Int8Array(200000)");
            context.getGlobalObject().set("array", array);
            context.getGlobalObject().set("typedArray", typedArray);
            context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() - 1);
            try {
                for (ElementSearch search : ElementSearch.values()) {
                    assertThatThrownBy(() -> array.searchDense(context, search, JSNumber.of(1), 0, 200_000))
                            .isInstanceOf(JSTerminationException.class).hasMessage("execution timeout");
                    assertThatThrownBy(() -> typedArray.search(context, search, JSNumber.of(1), 0, 200_000))
                            .isInstanceOf(JSTerminationException.class).hasMessage("execution timeout");
                    assertThat(array.searchDense(other, search, JSNumber.of(1), 0, 200_000))
                            .isEqualTo(ElementSearch.NOT_FOUND);
                }
                assertThatThrownBy(() -> context.eval("array.indexOf(1) + typedArray.indexOf(1)"))
                        .isInstanceOf(JSTerminationException.class);
            } finally {
                context.getVirtualMachine().setExecutionDeadline(0);
            }
        }
    }

    @Test
    public void testStorageThatCannotBeReadDirectlyIsLeftToTheGenericAlgorithm() {
        JSNumber wanted = JSNumber.of(1);
        for (String script : new String[]{"Object.defineProperty([1, 2], 0, { get() { return 1; } })",
                "Object.freeze([1])", "const a = [1]; a[100000] = 1; a", "Object.setPrototypeOf([1], [1])",
                "Object.setPrototypeOf([1], new Proxy({}, {}))"}) {
            JSArray array = (JSArray) resetContext().eval(script);
            assertThat(array.searchDense(context, ElementSearch.INDEX_OF, wanted, 0, 1)).as(script)
                    .isEqualTo(ElementSearch.UNSUPPORTED);
        }
        JSTypedArray shared = (JSTypedArray) context.eval("new Int8Array(new SharedArrayBuffer(8))");
        assertThat(shared.search(context, ElementSearch.INDEX_OF, JSNumber.of(0), 0, 8))
                .isEqualTo(ElementSearch.UNSUPPORTED);
        JSTypedArray floats = (JSTypedArray) context.eval("new Float32Array([NaN])");
        assertThat(floats.search(context, ElementSearch.INCLUDES, JSNumber.of(Double.NaN), 0, 1))
                .isEqualTo(ElementSearch.UNSUPPORTED);
        JSTypedArray integers = (JSTypedArray) context.eval("new Int32Array(4)");
        assertThat(integers.search(context, ElementSearch.INCLUDES, JSNumber.of(Double.NaN), 0, 4))
                .isEqualTo(ElementSearch.NOT_FOUND);
        JSArray sealed = (JSArray) context.eval("Object.preventExtensions([5, 1])");
        assertThat(sealed.searchDense(context, ElementSearch.INDEX_OF, wanted, 0, 2)).isEqualTo(1);
    }

    private static long element(byte[] bytes, int offset, int size) {
        long value = 0;
        for (int i = size - 1; i >= 0; i--) {
            value = value << 8 | bytes[offset + i] & 0xFF;
        }
        return value;
    }

    private static int expected(ElementSearch search, byte[] bytes, int from, int to, int size, long bits, long mask) {
        boolean reverse = search == ElementSearch.LAST_INDEX_OF;
        for (int count = 0; count < (to - from) / size; count++) {
            int offset = reverse ? to - size * (count + 1) : from + size * count;
            if ((element(bytes, offset, size) & mask) == bits) {
                return offset;
            }
        }
        return ElementSearch.NOT_FOUND;
    }
}
