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
    private final StringResultBuilder result;

    public JoinBuilder(JSContext context) {
        result = new StringResultBuilder(context, 64);
    }

    /**
     * Append a text.
     *
     * @return false with a RangeError pending when the result would be too long
     */
    public boolean append(JSString text) {
        if (result.exceedsMaxLength(text.length())) {
            return false;
        }
        result.append(text);
        return true;
    }

    /**
     * Convert an element to a string and append it.
     *
     * @return false with an exception pending when the conversion failed or the result would be too long
     */
    public boolean appendElement(JSContext context, JSValue element) {
        if (element instanceof JSNumber number) {
            // Java and ECMAScript write an integer in the same way, and negative zero as zero.
            int integer = (int) number.value();
            if (integer == number.value()) {
                return result.tryAppend(integer);
            }
        }
        JSString text = JSTypeConversions.toString(context, element);
        return !context.hasPendingException() && append(text);
    }

    public JSString finish() {
        return result.build();
    }
}
