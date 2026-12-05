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

package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.core.*;

/** Layout operations used by the bytecode caches after validating a property lookup. */
public abstract class ObjectLayout {
    protected abstract void add(JSObject object, JSPropertyKey key, JSValue value);

    protected abstract void add(JSObject object, JSShape shape, JSValue value);

    protected abstract boolean extensible(JSObject object);

    protected abstract boolean frozen(JSObject object);

    protected abstract int offset(JSObject object, JSPropertyKey key);

    protected abstract boolean ordinary(JSObject object);

    protected abstract JSObject prototype(JSObject object);

    protected abstract JSValue read(JSObject object, int offset);

    protected abstract JSShape shape(JSObject object);

    protected abstract void write(JSObject object, int offset, JSValue value);
}
