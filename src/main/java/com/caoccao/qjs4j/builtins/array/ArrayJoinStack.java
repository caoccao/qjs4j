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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.JSObject;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * The arrays that {@code join} and {@code toLocaleString} of a realm are working on. One that contains itself gives an
 * empty string there.
 */
public final class ArrayJoinStack {
    private final Map<JSObject, Entry> nested = new IdentityHashMap<>();
    /** Most joins are not inside another one, and need no entry of their own. */
    private final Entry outermost = new Entry();

    /**
     * Start to join an array. The caller sets {@link Entry#running} to false when it ends, before it calls
     * {@link #leave}.
     *
     * @return null if a join is working on the array already
     */
    Entry enter(JSObject object) {
        if (!outermost.running) {
            outermost.object = object;
            outermost.running = true;
            return outermost;
        }
        if (outermost.object == object) {
            return null;
        }
        Entry entry = new Entry();
        entry.object = object;
        Entry previous = nested.put(object, entry);
        if (previous != null && previous.running) {
            nested.put(object, previous);
            return null;
        }
        entry.running = true;
        return entry;
    }

    /** Forget an array. At the end of the Java stack this can fail, which leaves an entry that is not running. */
    void leave(Entry entry) {
        if (entry != outermost) {
            nested.remove(entry.object);
        }
        entry.object = null;
    }

    static final class Entry {
        private JSObject object;
        /** Whether the elements are being joined. An assignment cannot fail at the end of the stack as a call can. */
        boolean running;
    }
}
