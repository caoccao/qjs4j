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

package com.caoccao.qjs4j.core;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link JSPropertyKey} identity.
 * <p>
 * A canonical array index has two internal encodings — {@code fromIndex(0)} boxes an {@code Integer} while
 * {@code fromString("0")} keeps a {@code String} — but both name the same JavaScript property. They used to be neither
 * {@code equals} nor hash-equal, so any {@code HashSet<JSPropertyKey>} or {@code HashMap<JSPropertyKey, ?>} in the
 * engine misbehaved.
 */
public class JSPropertyKeyTest {

    @Test
    public void testEqualsAndHashCodeAgreeForIndexAndStringEncodings() {
        int[] indices = {0, 1, 7, 9, 10, 99, 100, 1023, 1024, 65535, 1000000, Integer.MAX_VALUE};
        for (int index : indices) {
            JSPropertyKey indexKey = JSPropertyKey.fromIndex(index);
            JSPropertyKey stringKey = JSPropertyKey.fromString(Integer.toString(index));
            assertThat(indexKey).as("fromIndex(%d) equals fromString", index).isEqualTo(stringKey);
            assertThat(stringKey).as("fromString equals fromIndex(%d)", index).isEqualTo(indexKey);
            assertThat(indexKey.hashCode()).as("hash codes agree for %d", index).isEqualTo(stringKey.hashCode());
        }
    }

    @Test
    public void testHashMapTreatsBothEncodingsAsOneKey() {
        Map<JSPropertyKey, String> map = new HashMap<>();
        map.put(JSPropertyKey.fromIndex(42), "first");
        map.put(JSPropertyKey.fromString("42"), "second");
        assertThat(map).hasSize(1);
        assertThat(map.get(JSPropertyKey.fromIndex(42))).isEqualTo("second");
        assertThat(map.get(JSPropertyKey.fromString("42"))).isEqualTo("second");
    }

    @Test
    public void testHashSetRemovesAcrossEncodings() {
        Set<JSPropertyKey> keys = new HashSet<>();
        keys.add(JSPropertyKey.fromString("0"));
        keys.add(JSPropertyKey.fromString("1"));
        assertThat(keys.remove(JSPropertyKey.fromIndex(0))).isTrue();
        assertThat(keys.remove(JSPropertyKey.fromIndex(1))).isTrue();
        assertThat(keys).isEmpty();
    }

    @Test
    public void testNonCanonicalNumericStringsAreNotIndexKeys() {
        // "00", "01" and "+1" are not canonical array indices, so they stay distinct properties.
        assertThat(JSPropertyKey.fromString("00")).isNotEqualTo(JSPropertyKey.fromIndex(0));
        assertThat(JSPropertyKey.fromString("01")).isNotEqualTo(JSPropertyKey.fromIndex(1));
        assertThat(JSPropertyKey.fromString("+1")).isNotEqualTo(JSPropertyKey.fromIndex(1));
        assertThat(JSPropertyKey.fromString("1.0")).isNotEqualTo(JSPropertyKey.fromIndex(1));
        assertThat(JSPropertyKey.fromString(" 1")).isNotEqualTo(JSPropertyKey.fromIndex(1));
    }

    @Test
    public void testNumericStringKeysRetainStringRepresentationAtCacheBoundaries() {
        long[] indices = {-1, 0, 1, 1023, 1024, Integer.MAX_VALUE, 0xFFFF_FFFEL, 0xFFFF_FFFFL, Long.MAX_VALUE};
        for (long index : indices) {
            String text = Long.toString(index);
            JSPropertyKey key = JSPropertyKey.fromIndexString(index);
            JSPropertyKey expected = JSPropertyKey.fromString(text);
            assertThat(key.isString()).isTrue();
            assertThat(key.asString()).isEqualTo(text);
            assertThat(key.toArrayIndex()).isEqualTo(expected.toArrayIndex());
            assertThat(key.toIndex()).isEqualTo(expected.toIndex());
            assertThat(key).isEqualTo(expected);
        }
    }

    @Test
    public void testStringKeysStayDistinct() {
        assertThat(JSPropertyKey.fromString("length")).isEqualTo(JSPropertyKey.fromString("length"));
        assertThat(JSPropertyKey.fromString("length")).isNotEqualTo(JSPropertyKey.fromString("name"));
        assertThat(JSPropertyKey.fromString("0")).isNotEqualTo(JSPropertyKey.fromString("1"));
    }

    @Test
    public void testSymbolKeyNeverEqualsItsPropertyString() {
        JSSymbol symbol = new JSSymbol("description");
        JSPropertyKey symbolKey = JSPropertyKey.fromSymbol(symbol);
        JSPropertyKey stringKey = JSPropertyKey.fromString(symbolKey.toPropertyString());
        assertThat(symbolKey).isNotEqualTo(stringKey);
        assertThat(stringKey).isNotEqualTo(symbolKey);
    }

    @Test
    public void testSymbolKeysCompareByIdentity() {
        JSSymbol first = new JSSymbol("shared");
        JSSymbol second = new JSSymbol("shared");
        assertThat(JSPropertyKey.fromSymbol(first)).isEqualTo(JSPropertyKey.fromSymbol(first));
        assertThat(JSPropertyKey.fromSymbol(first)).isNotEqualTo(JSPropertyKey.fromSymbol(second));

        Set<JSPropertyKey> keys = new HashSet<>();
        keys.add(JSPropertyKey.fromSymbol(first));
        keys.add(JSPropertyKey.fromSymbol(second));
        assertThat(keys).hasSize(2);
    }

    @Test
    public void testToStringShowsThePropertyName() {
        assertThat(JSPropertyKey.fromString("name")).hasToString("JSPropertyKey{name}");
        assertThat(JSPropertyKey.fromIndex(7)).hasToString("JSPropertyKey{7}");
    }
}
