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

import com.caoccao.qjs4j.core.intl.DisplayNames;
import com.caoccao.qjs4j.core.intl.IntlServiceObject;

import java.util.Locale;

/**
 * Intl.DisplayNames instance object. Stores all resolved options per ECMA-402 §12.
 */
public final class JSIntlDisplayNames extends IntlServiceObject {
    public static final String NAME = "Intl.DisplayNames";
    private final String fallback;
    private final String languageDisplay;
    private final DisplayNames names;
    private final String style;
    private final String type;

    public JSIntlDisplayNames(JSContext context, Locale locale, String style, String type, String fallback,
            String languageDisplay) {
        super(context, locale);
        this.style = style;
        this.type = type;
        this.fallback = fallback;
        this.languageDisplay = languageDisplay;
        names = new DisplayNames(locale, type, style, fallback, languageDisplay);
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        options.createDataProperty(JSPropertyKey.STYLE, new JSString(getStyle()));
        options.createDataProperty(JSPropertyKey.TYPE, new JSString(getType()));
        options.createDataProperty(JSPropertyKey.FALLBACK, new JSString(getFallback()));
        if ("language".equals(getType())) {
            options.createDataProperty(JSPropertyKey.LANGUAGE_DISPLAY, new JSString(getLanguageDisplay()));
        }
    }

    public String getFallback() {
        return fallback;
    }

    public String getLanguageDisplay() {
        return languageDisplay;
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

    /**
     * Intl.DisplayNames.prototype.of(code) Returns a display name string for the given code, or undefined if fallback
     * is "none" and no name found.
     */
    public JSValue of(JSContext context, String code) {
        if (code == null) {
            return context.rejectRangeError("invalid_argument");
        }
        String name;
        try {
            name = names.of(code);
        } catch (IllegalArgumentException e) {
            return context.rejectRangeError("invalid_argument");
        }
        return name == null ? JSUndefined.INSTANCE : new JSString(name);
    }
}
