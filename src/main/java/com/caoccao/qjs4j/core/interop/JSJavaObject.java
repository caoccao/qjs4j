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

package com.caoccao.qjs4j.core.interop;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;

import java.lang.reflect.Array;
import java.util.List;

/** A script object retaining an actual Java instance for calls and round trips. */
public final class JSJavaObject extends JSObject {
    private final int arrayLength;
    private final JavaInterop interop;
    private final Object javaObject;
    private boolean materializingIndex;

    JSJavaObject(JSContext context, JavaInterop interop, Object javaObject) {
        super(context);
        this.interop = interop;
        this.javaObject = javaObject;
        arrayLength = javaObject.getClass().isArray() ? Array.getLength(javaObject) : -1;
    }

    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        materializeArrayElements();
        return super.getOwnPropertyKeys();
    }

    @Override
    protected int getOwnPropertyOffset(JSPropertyKey key) {
        int offset = super.getOwnPropertyOffset(key);
        if (offset >= 0 || arrayLength < 0 || materializingIndex) {
            return offset;
        }
        long index = key.toArrayIndex();
        if (index >= 0 && index < arrayLength) {
            // Ordinary accessors keep every property operation consistent without allocating one per array element.
            materializingIndex = true;
            try {
                interop.defineArrayElement(this, key, (int) index);
            } finally {
                materializingIndex = false;
            }
            return super.getOwnPropertyOffset(key);
        }
        return offset;
    }

    private void materializeArrayElements() {
        for (int index = 0; index < arrayLength; index++) {
            getOwnPropertyOffset(JSPropertyKey.fromIndex(index));
        }
    }

    @Override
    public JSPropertyKey[] ownPropertyKeys() {
        return getOwnPropertyKeys().toArray(new JSPropertyKey[0]);
    }

    @Override
    public void preventExtensions() {
        materializeArrayElements();
        super.preventExtensions();
    }

    @Override
    public Object toJavaObject() {
        return javaObject;
    }
}
