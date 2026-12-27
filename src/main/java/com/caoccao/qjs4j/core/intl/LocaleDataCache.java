/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Keeps what a search in the locale data has found. Scripts create the same formats again and again, for example with
 * {@code toLocaleString}, but use only a few locales.
 *
 * @param <K>
 *            what the search depends on
 * @param <V>
 *            the result
 */
public final class LocaleDataCache<K, V> {
    private static final int CAPACITY = 256;
    private final Map<K, V> values = new ConcurrentHashMap<>();

    /**
     * Get a result, from the last search if there was one.
     *
     * @param key
     *            what the search depends on
     * @param search
     *            the search, whose result is not null
     * @return the result
     */
    public V get(K key, Function<K, V> search) {
        V value = values.get(key);
        if (value == null) {
            value = search.apply(key);
            if (values.size() >= CAPACITY) {
                values.clear();
            }
            values.put(key, value);
        }
        return value;
    }
}
