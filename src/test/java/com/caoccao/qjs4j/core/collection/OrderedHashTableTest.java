package com.caoccao.qjs4j.core.collection;

import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderedHashTableTest {
    @Test
    void consecutiveIntegersShareBucketGroupsAndStridesSpread() {
        int mask = 2047;
        for (int block = 0; block < 64; block++) {
            int group = OrderedHashTable.hash(JSNumber.of(block * 16)) & ~15;
            for (int i = block * 16; i < block * 16 + 16; i++) {
                assertThat(OrderedHashTable.hash(JSNumber.of(i)) & ~15).isEqualTo(group);
            }
        }
        // 1,000 keys in 2,048 buckets: random placement fills about 790 of them.
        for (int stride : new int[]{1, 2, 16, 64, 1024, 65536}) {
            Set<Integer> buckets = new HashSet<>();
            for (int i = 0; i < 1000; i++) {
                buckets.add(OrderedHashTable.hash(JSNumber.of((double) i * stride)) & mask);
            }
            assertThat(buckets.size()).as("stride %d", stride).isGreaterThan(700);
        }
        // 2,000 fractional and large keys: random placement fills about 1,280.
        Set<Integer> buckets = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            buckets.add(OrderedHashTable.hash(JSNumber.of(i + 0.5)) & mask);
            buckets.add(OrderedHashTable.hash(JSNumber.of(1e10 + i)) & mask);
        }
        assertThat(buckets.size()).isGreaterThan(1150);
    }

    @Test
    void keysThatSameValueZeroEquatesHashAlike() {
        assertThat(OrderedHashTable.hash(JSNumber.of(Double.NaN)))
                .isEqualTo(OrderedHashTable.hash(new JSNumber(Double.longBitsToDouble(0x7ff8000000000001L))));
        assertThat(OrderedHashTable.hash(JSNumber.of(-0.0))).isEqualTo(OrderedHashTable.hash(JSNumber.of(0.0)));
        assertThat(OrderedHashTable.hash(new JSString("key"))).isEqualTo(OrderedHashTable.hash(new JSString("key")));
        assertThat(OrderedHashTable.hash(new JSBigInt(BigInteger.TEN)))
                .isEqualTo(OrderedHashTable.hash(new JSBigInt(BigInteger.valueOf(10))));
        assertThat(OrderedHashTable.normalizeKey(JSNumber.of(-0.0))).isEqualTo(JSNumber.of(0.0));
        JSString key = new JSString("key");
        assertThat(OrderedHashTable.normalizeKey(key)).isSameAs(key);
    }

    @Test
    void replacingAnEntryKeepsItsPositionAndExhaustedJavaIteratorsThrow() {
        OrderedHashTable<String> table = new OrderedHashTable<>();
        table.put(JSNumber.of(1), "old");
        table.put(JSNumber.of(2), "last");
        table.put(new JSNumber(1), "new");
        assertThat(table.size()).isEqualTo(2);
        assertThat(table.get(JSNumber.of(1))).isEqualTo("new");
        assertThat(table.get(JSNumber.of(3))).isNull();
        var iterator = table.values().iterator();
        assertThat(iterator.next()).isEqualTo("new");
        assertThat(iterator.next()).isEqualTo("last");
        assertThat(iterator.hasNext()).isFalse();
        assertThatThrownBy(iterator::next).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void theTableGrowsAndUnlinksEntriesFromAnyPlaceInABucket() {
        OrderedHashTable<Integer> table = new OrderedHashTable<>();
        assertThat(table.bucketCount()).isZero();
        assertThat(table.remove(JSNumber.of(0))).isFalse();
        assertThat(table.containsKey(JSNumber.of(0))).isFalse();
        int count = 5000;
        for (int i = 0; i < count; i++) {
            table.put(JSNumber.of(i), i);
            assertThat(table.size() * 4).isLessThanOrEqualTo(table.bucketCount() * 3);
        }
        assertThat(Integer.bitCount(table.bucketCount())).isEqualTo(1);
        // Every third key, wherever it sits in its bucket's chain.
        for (int i = 0; i < count; i += 3) {
            assertThat(table.remove(JSNumber.of(i))).isTrue();
            assertThat(table.remove(JSNumber.of(i))).isFalse();
        }
        List<JSValue> keys = table.keys();
        assertThat(table.size()).isEqualTo(keys.size()).isEqualTo(count - (count + 2) / 3);
        List<JSValue> expected = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            assertThat(table.containsKey(JSNumber.of(i))).isEqualTo(i % 3 != 0);
            if (i % 3 != 0) {
                expected.add(JSNumber.of(i));
                assertThat(table.get(JSNumber.of(i))).isEqualTo(i);
            }
        }
        assertThat(keys).isEqualTo(expected);
        table.clear();
        assertThat(table.size()).isZero();
        assertThat(table.bucketCount()).isZero();
        table.putIfAbsent(JSNumber.of(7), 7);
        table.putIfAbsent(JSNumber.of(7), 8);
        assertThat(table.get(JSNumber.of(7))).isEqualTo(7);
        assertThat(table.bucketCount()).isEqualTo(OrderedHashTable.INITIAL_BUCKET_COUNT);
    }
}
