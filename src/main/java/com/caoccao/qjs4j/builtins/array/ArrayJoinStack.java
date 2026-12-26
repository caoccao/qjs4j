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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The arrays whose {@code join} or {@code toLocaleString} is running in a realm: a set, by identity.
 * <p>
 * The stack can overflow anywhere in a join, so its end is marked by an assignment, which needs no stack.
 */
public final class ArrayJoinStack extends AbstractSet<JSObject> {
    private final Map<JSObject, Entry> nested = new IdentityHashMap<>();
    /** Most joins are not inside another one, and need no entry of their own. */
    private final Entry outermost = new Entry();

    @Override
    public boolean add(JSObject object) {
        return enter(Objects.requireNonNull(object)) != null;
    }

    @Override
    public boolean contains(Object object) {
        return find(object) != null;
    }

    /**
     * Start to join an array. The caller sets {@link Entry#running} to false when it ends, before it calls
     * {@link #leave}.
     *
     * @return null if a join is working on the array already
     */
    Entry enter(JSObject object) {
        if (!outermost.running) {
            if (!nested.isEmpty() && contains(object)) {
                return null;
            }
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

    private Entry find(Object object) {
        Entry entry = outermost.running && outermost.object == object ? outermost : nested.get(object);
        return entry != null && entry.running ? entry : null;
    }

    @Override
    public Iterator<JSObject> iterator() {
        Iterator<JSObject> objects = running().iterator();
        return new Iterator<>() {
            private JSObject last;

            @Override
            public boolean hasNext() {
                return objects.hasNext();
            }

            @Override
            public JSObject next() {
                last = objects.next();
                return last;
            }

            @Override
            public void remove() {
                if (last == null) {
                    throw new IllegalStateException();
                }
                ArrayJoinStack.this.remove(last);
                last = null;
            }
        };
    }

    /** Forget an array. At the end of the Java stack this can fail, which leaves an entry that is not running. */
    void leave(Entry entry) {
        if (entry != outermost) {
            nested.remove(entry.object);
        }
        entry.object = null;
    }

    @Override
    public boolean remove(Object object) {
        Entry entry = find(object);
        if (entry == null) {
            return false;
        }
        entry.running = false;
        leave(entry);
        return true;
    }

    private List<JSObject> running() {
        List<JSObject> objects = new ArrayList<>(nested.size() + 1);
        if (outermost.running) {
            objects.add(outermost.object);
        }
        for (Entry entry : nested.values()) {
            if (entry.running) {
                objects.add(entry.object);
            }
        }
        return objects;
    }

    @Override
    public int size() {
        return running().size();
    }

    static ArrayJoinStack of(JSContext context) {
        return (ArrayJoinStack) context.getArrayJoinStack();
    }

    static final class Entry {
        private JSObject object;
        /** Whether the elements are being joined. An assignment cannot fail at the end of the stack as a call can. */
        boolean running;
    }
}
