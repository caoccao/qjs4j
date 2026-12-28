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

package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;

/**
 * The {@code import.meta} of one module, which its functions share. It belongs to the module and not to its name: two
 * modules can come from the same file, when the host evaluates changed source or loads one again that has failed.
 */
public final class ImportMeta {
    private final JSContext context;
    private final String filename;
    private JSObject object;
    /** Whether a module has this, so that the next one of the same name gets another. */
    private boolean owned;

    ImportMeta(JSContext context, String filename) {
        this.context = context;
        this.filename = filename;
    }

    /**
     * Let a module have this.
     *
     * @return false when another module has it
     */
    boolean acquire() {
        boolean available = !owned;
        owned = true;
        return available;
    }

    /**
     * The object, created when it is first asked for.
     *
     * @return the {@code import.meta} object
     */
    public JSObject getObject() {
        if (object == null) {
            object = context.createJSObject();
            object.setPrototype(null);
            if (filename != null && !filename.isEmpty() && !filename.startsWith("<")) {
                object.createDataProperty(JSPropertyKey.fromString("url"), new JSString(filename));
            }
        }
        return object;
    }
}
