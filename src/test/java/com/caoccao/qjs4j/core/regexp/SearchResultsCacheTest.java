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
package com.caoccao.qjs4j.core.regexp;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;

import static org.assertj.core.api.Assertions.assertThat;

/** What {@code split} and {@code match} remember for a string that they search again. */
public class SearchResultsCacheTest extends BaseJavetTest {
    /** A garbage collection can drop the cache between two calls, so a result may need another attempt. */
    @Test
    public void testKeys() {
        SearchResultsCache cache = new SearchResultsCache();
        JSString subject = new JSString("a,b");
        JSString comma = new JSString(",");
        // The first search only leaves a trace.
        assertThat(cache.find(subject, comma, true)).isNull();
        SearchResultsCache.Slot found = null;
        for (int i = 0; i < 100 && (found == null || found.parts() == null); i++) {
            found = cache.find(subject, comma, true);
            if (found != null) {
                found.put(new JSValue[]{subject}, new int[]{1, 2});
                found = cache.find(subject, comma, true);
            }
        }
        assertThat(found).isNotNull();
        assertThat(found.parts()).containsExactly(subject);
        assertThat(found.match()).containsExactly(1, 2);
        assertThat(cache.find(subject, comma, false)).isNull();
        assertThat(cache.find(subject, new JSString(","), true)).isNull();
        assertThat(cache.find(new JSString("a,b"), comma, true)).isNull();
        cache.release();
        assertThat(cache.find(subject, comma, true)).isNull();
    }

    @Test
    public void testReclamation() throws InterruptedException {
        SearchResultsCache cache = new SearchResultsCache();
        assertThat(ReclamationCheck.isReclaimed(search(cache))).isTrue();
    }

    /** Each call returns another array, and records its last match. */
    @Test
    public void testResults() {
        assertStringWithJavet("""
                const text = 'a1b2c', log = [];
                for (let i = 0; i < 5; i++) {
                  const parts = text.split(/\\d/);
                  log.push(parts.join('-'), parts.length, RegExp.lastMatch, RegExp.leftContext);
                  parts[0] = 'changed';
                  parts.push(i);
                  'x'.match(/x/);
                }
                log.join()""", """
                const text = 'a1b2c', digits = /\\d/g, log = [];
                for (let i = 0; i < 5; i++) {
                  digits.lastIndex = i;
                  const matches = text.match(digits);
                  log.push(matches.join('-'), digits.lastIndex, RegExp.lastMatch, RegExp.rightContext);
                  matches.length = 0;
                  'x'.match(/x/);
                }
                log.join()""",
                """
                        const text = 'a,b', log = [];
                        for (let i = 0; i < 5; i++) {
                          const parts = text.split(',');
                          log.push(parts.join('-'), text.split(',', 1).join('-'), text.split('').length, text.split(/,/g, 1).length, text.split(/,/g).length,
                              text.match(/,/g).length, String(text.match(/;/g)));
                          parts.reverse();
                        }
                        log.join()""");
    }

    private static WeakReference<Object> search(SearchResultsCache cache) {
        JSString subject = new JSString(new String("a,b"));
        SearchResultsCache.Slot slot = null;
        while (slot == null) {
            slot = cache.find(subject, "pattern", true);
        }
        slot.put(new JSValue[]{subject}, null);
        return new WeakReference<>(subject);
    }
}
