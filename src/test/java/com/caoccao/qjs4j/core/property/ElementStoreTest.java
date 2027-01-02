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
package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The elements of an object in both forms, by their indices and in a hash table, compared with a sorted map. */
public class ElementStoreTest extends BaseTest {
    @Test
    public void testChangesAtRandom() {
        // Close indices, indices far apart, and a queue whose first element moves on.
        for (int range : new int[]{20, 90, 5_000, Integer.MAX_VALUE}) {
            for (boolean numeric : new boolean[]{true, false}) {
                Random random = new Random(range);
                ElementStore store = new ElementStore();
                TreeMap<Integer, String> expected = new TreeMap<>();
                for (int i = 0; i < 3_000; i++) {
                    int index = random.nextInt(4) == 0 && !expected.isEmpty()
                            ? expected.firstKey()
                            : random.nextInt(range);
                    if (random.nextInt(5) < 2) {
                        String removed = expected.remove(index);
                        JSValue value = store.remove(index);
                        assertThat(value == null ? null : value.toString()).isEqualTo(removed);
                        assertThat(store.contains(index)).isFalse();
                        assertThat(store.get(index)).isNull();
                    } else if (random.nextInt(400) == 0) {
                        // Cut off the end, of which hardly anything can be left.
                        long length = expected.isEmpty() ? 0 : (long) expected.firstKey() + random.nextInt(range);
                        store.removeFrom(length);
                        expected.keySet().removeIf(key -> key >= length);
                    } else if (numeric || random.nextInt(50) != 0) {
                        store.putNumber(index, i);
                        expected.put(index, String.valueOf(i));
                    } else {
                        store.put(index, new JSString("text" + i));
                        expected.put(index, "text" + i);
                    }
                    if (i % 100 == 0) {
                        assertSame(store, expected);
                        assertSame(store.copy(), expected);
                    }
                }
                assertThat(store.isNumeric()).isEqualTo(numeric);
            }
        }
    }

    /** Nobody can choose indices that all start at the same place of the hash table. */
    @Test
    @Timeout(20)
    public void testChosenIndices() {
        ElementStore store = new ElementStore();
        int count = 0;
        // The multiples of the inverse of the multiplier, which the multiplication turns into 0, 1, 2 and so on.
        for (int i = 1, index = 0x144CBC89; count < 200_000; i++, index += 0x144CBC89) {
            if (index >= 0) {
                store.putNumber(index, i);
                count++;
            }
        }
        assertThat(store.getSize()).isEqualTo(count);
    }

    @Test
    public void testCopyIsIndependent() {
        ElementStore store = new ElementStore(new JSValue[]{new JSString("a"), JSNumber.of(1)});
        ElementStore copy = store.copy();
        copy.put(0, new JSString("b"));
        copy.remove(1);
        copy.put(70_000, JSNumber.of(2));
        assertSame(store, new TreeMap<>(Map.of(0, "a", 1, "1")));
        assertSame(copy, new TreeMap<>(Map.of(0, "b", 70_000, "2")));
    }

    /** What a shape adds to the names of the elements can change without them. */
    @Test
    public void testNameList() {
        ElementStore store = new ElementStore();
        store.putNumber(7, 1);
        store.putNumber(3, 1);
        JSShape root = context.getRootShape();
        JSArray names = store.getNameList(context, root);
        assertThat(names.toString()).isEqualTo(context.eval("['3', '7']").toString());
        assertThat(store.getNameList(context, root)).isSameAs(names);
        JSShape named = ((JSObject) context.eval("({ x: 1 })")).getNamedShape();
        assertThat(store.getNameList(context, named).getLength()).isEqualTo(3);
        store.remove(3);
        assertThat(store.getNameList(context, named).getLength()).isEqualTo(2);
    }

    @Test
    public void testNumbers() {
        ElementStore store = new ElementStore();
        store.putNumber(2, -0.0);
        store.putNumber(1, Double.longBitsToDouble(JSArray.HOLE_BITS));
        assertThat(store.toNumbers()).containsExactly(Double.NaN, -0.0);
        assertThat(store.contains(1)).isTrue();
        assertThat(JSArray.isDenseNumber(store.getNumber(0))).isFalse();
        assertThat(store.getReference(1)).isNull();
        assertThat(store.replaceNumber(2, 5)).isTrue();
        assertThat(store.replaceNumber(0, 5)).isFalse();
        assertThat(store.replaceReference(2, JSUndefined.INSTANCE)).isFalse();
        // The first other value turns all of them into references.
        store.put(2, JSUndefined.INSTANCE);
        assertThat(store.toNumbers()).isNull();
        assertThat(JSArray.isDenseNumber(store.getNumber(1))).isFalse();
        assertThat(store.getReference(1)).hasToString("NaN");
        assertThat(store.replaceNumber(1, 5)).isFalse();
        assertThat(store.replaceReference(1, JSNumber.of(6))).isTrue();
        assertThat(store.replaceReference(0, JSNumber.of(6))).isFalse();
        assertSame(store, new TreeMap<>(Map.of(1, "6", 2, "undefined")));
    }

    /** An object that has lost nearly all of its elements can list the others as fast as a small one. */
    @Test
    @Timeout(20)
    public void testRemovals() {
        for (int step : new int[]{1, 5}) {
            ElementStore store = new ElementStore();
            for (int i = 0; i < 300_000; i++) {
                store.putNumber(i * step, i);
            }
            for (int i = 0; i < 299_999; i++) {
                store.remove(i * step);
            }
            for (int i = 0; i < 100_000; i++) {
                store.putNumber(7, i);
                assertThat(store.getIndices()).hasSize(2);
                store.remove(7);
            }
            assertSame(store, new TreeMap<>(Map.of(299_999 * step, "299999")));
        }
    }

    private static void assertSame(ElementStore store, Map<Integer, String> expected) {
        assertThat(store.getSize()).isEqualTo(expected.size());
        assertThat(store.isEmpty()).isEqualTo(expected.isEmpty());
        assertThat(store.getIndices())
                .containsExactly(expected.keySet().stream().mapToInt(Integer::intValue).toArray());
        assertThat(store.getNames()).extracting(Object::toString)
                .containsExactly(expected.keySet().stream().map(String::valueOf).toArray(String[]::new));
        expected.forEach((index, value) -> {
            assertThat(store.contains(index)).isTrue();
            assertThat(store.get(index)).hasToString(value);
        });
        JSValue[] values = new JSValue[expected.size()];
        store.copyValues(values);
        assertThat(values).extracting(Object::toString).containsExactly(expected.values().toArray(String[]::new));
        JSValue[] entries = new JSValue[2 * expected.size()];
        store.copyEntries(entries);
        assertThat(entries).extracting(Object::toString).containsExactly(expected.entrySet().stream()
                .flatMap(entry -> Stream.of(String.valueOf(entry.getKey()), entry.getValue())).toArray(String[]::new));
    }
}
