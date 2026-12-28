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

package com.caoccao.qjs4j.builtins.text;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSValue;

/** Builds the result of a {@code join} from its elements and separators. */
public final class JoinBuilder {
    public static final JSString COMMA = new JSString(",");
    private final StringBuilder chunk = new StringBuilder();
    private final StringResultBuilder rope;

    public JoinBuilder(JSContext context) {
        rope = new StringResultBuilder(context);
    }

    /**
     * Append a text.
     *
     * @return false with a RangeError pending when the result would be too long
     */
    public boolean append(JSString text) {
        if (rope.exceedsMaxLength((long) chunk.length() + text.length())) {
            return false;
        }
        // Keep large rope operands intact. Buffer short fragments to avoid a rope node for each separator.
        if (text.length() >= 1024) {
            flush();
            rope.append(text);
        } else {
            chunk.append(text.value());
            if (chunk.length() >= 4096) {
                flush();
            }
        }
        return true;
    }

    /**
     * Convert an element to a string and append it.
     *
     * @return false with an exception pending when the conversion failed or the result would be too long
     */
    public boolean appendElement(JSContext context, JSValue element) {
        if (element instanceof JSNumber number) {
            // Integral 32-bit values have the same decimal representation in ECMAScript and Java,
            // including -0. Write them directly to the chunk without allocating an intermediate string.
            double value = number.value();
            int integer = (int) value;
            if (value == integer) {
                chunk.append(integer);
                if (rope.exceedsMaxLength(chunk.length())) {
                    return false;
                }
                if (chunk.length() >= 4096) {
                    flush();
                }
                return true;
            }
        }
        JSString text = JSTypeConversions.toString(context, element);
        return !context.hasPendingException() && append(text);
    }

    public JSString finish() {
        if (rope.length() == 0) {
            return new JSString(chunk.toString());
        }
        flush();
        return rope.build();
    }

    private void flush() {
        if (!chunk.isEmpty()) {
            rope.append(chunk.toString());
            chunk.setLength(0);
        }
    }
}
