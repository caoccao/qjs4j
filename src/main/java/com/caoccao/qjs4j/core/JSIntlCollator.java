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

import com.caoccao.qjs4j.core.intl.IntlBoundFunctionObject;
import com.caoccao.qjs4j.core.intl.collation.Collation;
import com.caoccao.qjs4j.core.intl.collation.CollationComparator;
import com.caoccao.qjs4j.core.intl.collation.CollationComparator.CaseFirst;
import com.caoccao.qjs4j.core.intl.collation.CollationComparator.Strength;

import java.util.Locale;

/**
 * Intl.Collator instance object.
 */
public final class JSIntlCollator extends IntlBoundFunctionObject {
    private static final String DEFAULT = "default";
    public static final String NAME = "Intl.Collator";
    private final String caseFirst;
    private final String collation;
    private final CollationComparator comparator;
    private final boolean ignorePunctuation;
    private final boolean numeric;
    private final String resolvedLocaleTag;
    private final String sensitivity;
    private final String usage;

    public JSIntlCollator(JSContext context, Locale locale, String sensitivity, String usage, String collation,
            boolean numeric, String caseFirst, boolean ignorePunctuation, String resolvedLocaleTag) {
        super(context, locale);
        this.sensitivity = sensitivity;
        this.usage = usage;
        this.collation = collation;
        this.numeric = numeric;
        this.caseFirst = caseFirst;
        this.ignorePunctuation = ignorePunctuation;
        this.resolvedLocaleTag = resolvedLocaleTag;
        Strength strength = switch (sensitivity) {
            case "base", "case" -> Strength.PRIMARY;
            case "accent" -> Strength.SECONDARY;
            default -> Strength.TERTIARY;
        };
        CaseFirst first = switch (caseFirst) {
            case "upper" -> CaseFirst.UPPER;
            case "lower" -> CaseFirst.LOWER;
            default -> CaseFirst.NONE;
        };
        comparator = new CollationComparator(collation(locale, usage, collation), strength, "case".equals(sensitivity),
                first, numeric, ignorePunctuation, context::checkExecutionInterrupt);
    }

    public int compare(String left, String right) {
        return comparator.compare(left, right);
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        options.createDataProperty(JSPropertyKey.USAGE, new JSString(getUsage()));
        options.createDataProperty(JSPropertyKey.SENSITIVITY, new JSString(getSensitivity()));
        options.createDataProperty(JSPropertyKey.IGNORE_PUNCTUATION, JSBoolean.valueOf(getIgnorePunctuation()));
        options.createDataProperty(JSPropertyKey.COLLATION, new JSString(getCollation()));
        options.createDataProperty(JSPropertyKey.NUMERIC, JSBoolean.valueOf(getNumeric()));
        options.createDataProperty(JSPropertyKey.CASE_FIRST, new JSString(getCaseFirst()));
    }

    public String getCaseFirst() {
        return caseFirst;
    }

    public String getCollation() {
        return collation;
    }

    public boolean getIgnorePunctuation() {
        return ignorePunctuation;
    }

    public boolean getNumeric() {
        return numeric;
    }

    public String getResolvedLocaleTag() {
        return resolvedLocaleTag;
    }

    public String getSensitivity() {
        return sensitivity;
    }

    public String getUsage() {
        return usage;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    @Override
    protected String resolvedLocaleTag() {
        return getResolvedLocaleTag();
    }

    /**
     * The collation of a collator.
     *
     * @param locale
     *            the locale
     * @param usage
     *            the usage, {@code sort} or {@code search}
     * @param collation
     *            the type, {@code default} for the usual one of the locale; a search has only one
     * @return the collation
     */
    public static Collation collation(Locale locale, String usage, String collation) {
        return "search".equals(usage)
                ? Collation.ofSearch(locale)
                : Collation.of(locale, DEFAULT.equals(collation) ? null : collation);
    }
}
