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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.intl.IntlServiceObject;
import com.caoccao.qjs4j.utils.unicode.segmentation.TextSegmenter;

import java.util.Locale;

/**
 * Intl.Segmenter instance object.
 */
public final class JSIntlSegmenter extends IntlServiceObject {
    public static final String NAME = "Intl.Segmenter";
    private final String granularity;
    private final JSObject segmentsPrototype;

    public JSIntlSegmenter(JSContext context, Locale locale, String granularity, JSObject segmentsPrototype) {
        super(context, locale);
        this.granularity = granularity;
        this.segmentsPrototype = segmentsPrototype;
    }

    public JSIntlSegments createSegments(String input) {
        JSIntlSegments segments = new JSIntlSegments(context, this, input);
        if (segmentsPrototype != null) {
            segments.setPrototype(segmentsPrototype);
        }
        return segments;
    }

    TextSegmenter createTextSegmenter(String text) {
        TextSegmenter.Kind kind = switch (granularity) {
            case "word" -> TextSegmenter.Kind.WORD;
            case "sentence" -> TextSegmenter.Kind.SENTENCE;
            default -> TextSegmenter.Kind.GRAPHEME;
        };
        return new TextSegmenter(kind, locale.getLanguage(), text, context::checkExecutionInterrupt);
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        options.createDataProperty(JSPropertyKey.GRANULARITY, new JSString(getGranularity()));
    }

    public String getGranularity() {
        return granularity;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    public boolean isWordGranularity() {
        return "word".equals(granularity);
    }
}
