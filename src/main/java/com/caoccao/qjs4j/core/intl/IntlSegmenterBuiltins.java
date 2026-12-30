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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

/** Intl.Segmenter construction, segmentation and resolved options. */
public final class IntlSegmenterBuiltins {
    private IntlSegmenterBuiltins() {
    }

    static JSValue createSegmenter(JSContext context, JSObject prototype, JSObject segmentsPrototype, JSValue[] args) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "Segmenter");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.require(context, JSValue.argumentOrUndefined(args, 1), "Intl.Segmenter");
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        String granularity = options.choice(JSPropertyKey.GRANULARITY, "grapheme", "grapheme", "word", "sentence");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return constructor.finish(new JSIntlSegmenter(context, constructor.locale(), granularity, segmentsPrototype));
    }

    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlSegmenter.class, "Segmenter");
    }

    public static JSValue segment(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlSegmenter segmenter)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Segmenter.prototype.segment", thisArg);
        }
        JSValue stringValue = JSValue.argumentOrUndefined(args, 0);
        JSString text = JSTypeConversions.toString(context, stringValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return segmenter.createSegments(text.value());
    }
}
