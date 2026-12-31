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

package com.caoccao.qjs4j.core.collection;

import com.caoccao.qjs4j.core.*;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * The entries of a {@code Map} or {@code Set}: a hash table keyed on {@link JSValue} by SameValueZero, whose entries
 * are also linked in insertion order, as QuickJS's {@code JSMapState} is. A lookup hashes the key itself, so it
 * allocates nothing, and an entry is one node.
 * <p>
 * Cursors take constant space and see live updates: a deleted entry keeps its forward link, so a cursor parked on it
 * still reaches every later entry, and the empty node at the tail is the insertion frontier, so a cursor that has
 * reached the end sees entries added afterwards. A deleted entry keeps neither its key nor its value.
 */
public final class OrderedHashTable<T> {
    /** The bucket count of a table's first allocation; a power of two, as every bucket count is. */
    static final int INITIAL_BUCKET_COUNT = 8;
    /** The table doubles when its size would exceed this many entries per four buckets. */
    private static final int LOAD_FACTOR_PER_FOUR_BUCKETS = 3;

    private Node<T>[] buckets;
    private Node<T> head = new Node<>();
    private int size;
    private Node<T> tail = head;

    private void append(JSValue key, int hash, T value) {
        if (buckets == null) {
            buckets = newBuckets(INITIAL_BUCKET_COUNT);
        } else if ((size + 1) * 4 > buckets.length * LOAD_FACTOR_PER_FOUR_BUCKETS) {
            resize();
        }
        Node<T> node = tail;
        node.key = key;
        node.hash = hash;
        node.value = value;
        int index = hash & (buckets.length - 1);
        node.chain = buckets[index];
        buckets[index] = node;
        tail = new Node<>();
        tail.previous = node;
        node.next = tail;
        size++;
    }

    int bucketCount() {
        return buckets == null ? 0 : buckets.length;
    }

    public void clear() {
        for (Node<T> node = head; node != tail; node = node.next) {
            node.key = null;
            node.value = null;
            node.previous = null;
            node.chain = null;
        }
        buckets = null;
        size = 0;
        head = tail;
        tail.previous = null;
    }

    public boolean containsKey(JSValue key) {
        return find(key, hash(key)) != null;
    }

    public Cursor<T> cursor() {
        return new Cursor<>(head);
    }

    private Node<T> find(JSValue key, int hash) {
        Node<T>[] table = buckets;
        if (table == null) {
            return null;
        }
        for (Node<T> node = table[hash & (table.length - 1)]; node != null; node = node.chain) {
            if (node.hash == hash && (node.key == key || JSTypeConversions.sameValueZero(node.key, key))) {
                return node;
            }
        }
        return null;
    }

    /** The first entry, or the empty node at the tail. */
    Node<T> first() {
        return head;
    }

    T get(JSValue key) {
        return getOrDefault(key, null);
    }

    public T getOrDefault(JSValue key, T defaultValue) {
        Node<T> node = find(key, hash(key));
        return node == null ? defaultValue : node.value;
    }

    public List<JSValue> keys() {
        List<JSValue> keys = new ArrayList<>(size);
        for (Node<T> node = head; node != tail; node = node.next) {
            keys.add(node.key);
        }
        return keys;
    }

    /**
     * Store a value under a key, replacing the value of an existing entry in place. A new entry is stored under
     * {@link #normalizeKey(JSValue) the normalized key}, which is the key {@code Map.prototype.keys} then reports.
     */
    public void put(JSValue key, T value) {
        // The two zeros hash alike, so the hash of the key is the hash of the normalized key.
        int hash = hash(key);
        Node<T> node = find(key, hash);
        if (node != null) {
            node.value = value;
            return;
        }
        append(normalizeKey(key), hash, value);
    }

    /**
     * Add an entry unless one exists for the key. The caller passes the {@link #normalizeKey(JSValue) normalized key}.
     */
    public void putIfAbsent(JSValue normalizedKey, T value) {
        int hash = hash(normalizedKey);
        if (find(normalizedKey, hash) == null) {
            append(normalizedKey, hash, value);
        }
    }

    public boolean remove(JSValue key) {
        Node<T>[] table = buckets;
        if (table == null) {
            return false;
        }
        int hash = hash(key);
        int index = hash & (table.length - 1);
        Node<T> before = null;
        Node<T> node = table[index];
        while (node != null
                && (node.hash != hash || node.key != key && !JSTypeConversions.sameValueZero(node.key, key))) {
            before = node;
            node = node.chain;
        }
        if (node == null) {
            return false;
        }
        if (before == null) {
            table[index] = node.chain;
        } else {
            before.chain = node.chain;
        }
        node.chain = null;
        node.key = null;
        node.value = null;
        if (node.previous == null) {
            head = node.next;
        } else {
            node.previous.next = node.next;
        }
        node.next.previous = node.previous;
        node.previous = null;
        // Keep the forward link: a cursor parked on this deleted node must reach later insertions.
        size--;
        return true;
    }

    private void resize() {
        Node<T>[] table = newBuckets(buckets.length * 2);
        int mask = table.length - 1;
        for (Node<T> node = head; node != tail; node = node.next) {
            int index = node.hash & mask;
            node.chain = table[index];
            table[index] = node;
        }
        buckets = table;
    }

    public int size() {
        return size;
    }

    public Iterable<T> values() {
        return () -> new Iterator<>() {
            private final Cursor<T> cursor = cursor();
            private Node<T> next = cursor.nextEntry();

            @Override
            public boolean hasNext() {
                return next != null;
            }

            @Override
            public T next() {
                if (next == null) {
                    throw new NoSuchElementException();
                }
                T value = next.value;
                next = cursor.nextEntry();
                return value;
            }
        };
    }

    /**
     * The hash of a key under SameValueZero: keys that SameValueZero equates hash alike. Numbers hash by value, with
     * every NaN alike and the two zeros alike; strings by their code units; BigInts by value; other values by identity.
     * <p>
     * Every bit of the value reaches the low bits, which pick the bucket, through {@link #mix(int)}; without it the
     * hash of an integer-valued double is zero in its low twenty bits. An integer that fits in an {@code int} keeps its
     * own low four bits, XORed with the mixed rest of it: sixteen consecutive integers then fill one aligned group of
     * sixteen buckets, a cache line of references, while integers sixteen or more apart land in unrelated groups. A map
     * filled with consecutive integer keys is then walked in memory order, and a stride of any power of two still
     * spreads.
     *
     * @param key
     *            the key
     * @return its hash
     */
    static int hash(JSValue key) {
        if (key instanceof JSNumber number) {
            double value = number.value();
            int intValue = (int) value;
            if (intValue == value) {
                // Both zeros take this path; NaN does not.
                return intValue ^ mix(intValue >>> 4);
            }
            // Double.hashCode collapses every NaN to the canonical one.
            return mix(Double.hashCode(value));
        }
        if (key instanceof JSString string) {
            return mix(string.value().hashCode());
        }
        if (key instanceof JSBigInt bigInt) {
            return mix(bigInt.value().hashCode());
        }
        // undefined, null, booleans, symbols and objects are each equal only to themselves.
        return mix(System.identityHashCode(key));
    }

    /**
     * MurmurHash3's 32-bit finalizer: each input bit flips about half the output bits.
     *
     * @param hash
     *            the bits to mix
     * @return the mixed bits
     */
    static int mix(int hash) {
        hash ^= hash >>> 16;
        hash *= 0x85EBCA6B;
        hash ^= hash >>> 13;
        hash *= 0xC2B2AE35;
        hash ^= hash >>> 16;
        return hash;
    }

    @SuppressWarnings("unchecked")
    private static <T> Node<T>[] newBuckets(int count) {
        return (Node<T>[]) new Node<?>[count];
    }

    /**
     * The key an entry is stored under: SameValueZero equates the two zeros, and {@code Map.prototype.set} and
     * {@code Set.prototype.add} store {@code +0} for {@code -0}.
     *
     * @param key
     *            the key passed in
     * @return {@code +0} for {@code -0}, else the key
     */
    public static JSValue normalizeKey(JSValue key) {
        return key instanceof JSNumber number && number.value() == 0.0 ? JSNumber.of(0.0) : key;
    }

    public static final class Cursor<T> {
        private Node<T> next;

        /** Start at an entry, also one that has been deleted. */
        public Cursor(Node<T> next) {
            this.next = next;
        }

        public T next() {
            Node<T> node = nextEntry();
            return node == null ? null : node.value;
        }

        public Node<T> nextEntry() {
            while (next != null) {
                Node<T> node = next;
                next = node.next;
                if (node.key != null) {
                    return node;
                }
            }
            return null;
        }

        /**
         * Read the next entries without moving the cursor.
         *
         * @param keys
         *            receives the keys, from its start, or null
         * @param values
         *            receives the values, from its start, or null; as long as {@code keys} when there are both
         * @return the number of entries read, less than the arrays hold only at the end of the table
         */
        public int peek(JSValue[] keys, T[] values) {
            int limit = keys != null ? keys.length : values.length;
            int count = 0;
            for (Node<T> node = next; node != null && count < limit; node = node.next) {
                if (node.key != null) {
                    if (keys != null) {
                        keys[count] = node.key;
                    }
                    if (values != null) {
                        values[count] = node.value;
                    }
                    count++;
                }
            }
            return count;
        }

        /** Move past entries that {@link #peek} has read. */
        public void skip(int count) {
            for (int i = 0; i < count; i++) {
                nextEntry();
            }
        }
    }

    public static final class Node<T> {
        /** The next entry in the same bucket. */
        private Node<T> chain;
        private int hash;
        /** The key; null once the entry is deleted, and in the empty node at the tail. */
        private JSValue key;
        /** The next entry in insertion order. */
        private Node<T> next;
        /** The previous entry in insertion order; null at the head and once the entry is deleted. */
        private Node<T> previous;
        private T value;

        public JSValue key() {
            return key;
        }

        /** The node behind this one, which can be a deleted one, or null at the tail. */
        public Node<T> next() {
            return next;
        }

        /** This node if it is an entry or the tail, and otherwise the next one of that kind. */
        public Node<T> skipDeleted() {
            Node<T> node = this;
            while (node.key == null && node.next != null) {
                node = node.next;
            }
            return node;
        }

        public T value() {
            return value;
        }
    }
}
