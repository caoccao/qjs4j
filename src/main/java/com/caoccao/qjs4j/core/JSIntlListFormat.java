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
import com.caoccao.qjs4j.core.intl.ListPatterns;

import java.util.List;
import java.util.Locale;

/**
 * Intl.ListFormat instance object.
 */
public final class JSIntlListFormat extends IntlServiceObject {
    public static final String NAME = "Intl.ListFormat";
    private final String style;
    private final String type;

    public JSIntlListFormat(JSContext context, Locale locale, String style, String type) {
        super(context, locale);
        this.style = style;
        this.type = type;
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        // Use CreateDataProperty (defineProperty) instead of [[Set]] to avoid
        // triggering getter-only accessors on Object.prototype (per spec §9.1.6.3)
        options.createDataProperty(JSPropertyKey.TYPE, new JSString(getType()));
        options.createDataProperty(JSPropertyKey.STYLE, new JSString(getStyle()));
    }

    public String format(List<String> values) {
        StringBuilder result = new StringBuilder();
        for (ListPatterns.Part part : formatToParts(values)) {
            result.append(part.text());
        }
        return result.toString();
    }

    /**
     * Join the elements of a list.
     *
     * @param values
     *            the elements
     * @return the elements, also empty ones, and the text between and around them
     */
    public List<ListPatterns.Part> formatToParts(List<String> values) {
        return ListPatterns.get(locale, type, style).join(locale.getLanguage(), values);
    }

    public String getStyle() {
        return style;
    }

    public String getType() {
        return type;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }
}
