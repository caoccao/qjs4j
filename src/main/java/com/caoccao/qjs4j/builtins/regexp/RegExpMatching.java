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

package com.caoccao.qjs4j.builtins.regexp;

import com.caoccao.qjs4j.builtins.text.ReplacementTemplate;
import com.caoccao.qjs4j.builtins.text.StringResultBuilder;
import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNull;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.regexp.SearchResultsCache;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.utils.regexp.RegExpEngine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What the methods of a string do with a regular expression that has the
 * {@linkplain JSContext#hasIntrinsicRegExpProtocol protocol of the realm}. The specification has them read its flags,
 * create another regular expression to split with, and set {@code lastIndex} before and after each match. No script can
 * tell whether that happens, so each method here only searches from one match to the next one. V8 does the same with
 * what it calls an unmodified regular expression.
 */
public final class RegExpMatching implements ReplacementTemplate.Groups {
    /** The parts of a string for which there is room at first. */
    private static final int INITIAL_PARTS = 8;
    /** The most parts that split a string if the script sets no limit. */
    public static final long MAX_PARTS = 0xFFFFFFFFL;
    private final JSContext context;
    private final RegExpEngine engine;
    /** The last match, or null as long as there is none. */
    private int[] match;
    private final JSRegExp regexp;
    private final String text;

    private RegExpMatching(JSContext context, JSRegExp regexp, String text) {
        this.context = context;
        this.regexp = regexp;
        this.text = text;
        engine = regexp.getEngine();
    }

    /** Where to search after an empty match at an index, so that the next one is another one. */
    private int advance(int index) {
        return index + 1 < text.length() && (regexp.isUnicode() || regexp.isUnicodeSets())
                ? index + Character.charCount(text.codePointAt(index))
                : index + 1;
    }

    /** Where to search after the last match. */
    private int advanceBehindMatch() {
        return match[0] == match[1] ? advance(match[1]) : match[1];
    }

    @Override
    public boolean append(StringResultBuilder result, int group) {
        int start = match[2 * group];
        return start < 0 || result.tryAppend(text, start, match[2 * group + 1]);
    }

    @Override
    public boolean append(StringResultBuilder result, String name) {
        String[] names = regexp.getBytecode().groupNames();
        // Of several groups with the same name, only one can take part in a match.
        for (int i = 1; i < names.length; i++) {
            if (name.equals(names[i]) && match[2 * i] >= 0) {
                return append(result, i);
            }
        }
        return true;
    }

    /** The arguments of the function that replaces a match. */
    private JSValue[] callbackArguments(JSString subject, int[] match, String[] names) {
        int count = match.length / 2;
        JSValue[] arguments = new JSValue[count + (names == null ? 2 : 3)];
        for (int i = 0; i < count; i++) {
            arguments[i] = RegExpPrototype.captureValue(subject, match, i);
        }
        arguments[count] = JSNumber.of(match[0]);
        arguments[count + 1] = subject;
        if (names != null) {
            arguments[count + 2] = RegExpPrototype.createNamedGroupsValue(context, subject, match, names);
        }
        return arguments;
    }

    /** Search for the next match, which starts at an index or behind it. */
    private int[] find(int index) {
        context.getVirtualMachine().checkExecutionInterrupt();
        return index > text.length() ? null : engine.match(text, index, context.getVirtualMachine().interruptProbe);
    }

    /** Find the next match and make it the last one. */
    private boolean findNext(int index) {
        int[] found = find(index);
        if (found == null) {
            return false;
        }
        match = found;
        return true;
    }

    private JSValue[] matchedStrings(JSString subject) {
        JSValue[] strings = new JSValue[INITIAL_PARTS];
        int count = 0;
        int index = 0;
        try {
            while (findNext(index)) {
                if (count == strings.length) {
                    strings = Arrays.copyOf(strings, 2 * count);
                }
                strings[count++] = subject.substring(match[0], match[1]);
                index = advanceBehindMatch();
            }
            index = 0;
        } finally {
            recordMatch();
            regexp.updateLastIndex(index);
        }
        return Arrays.copyOf(strings, count);
    }

    /** Let the static properties of {@code RegExp} have the last match. */
    private void recordMatch() {
        if (match != null) {
            context.updateRegExpLegacyStatics(text, match);
        }
    }

    /** Replace the matches with what a function returns, which runs only after the last one has been found. */
    private JSValue replaceByFunction(JSString subject, JSValue function) {
        List<int[]> matches = new ArrayList<>();
        int index = 0;
        try {
            while (findNext(index)) {
                matches.add(match);
                if (!regexp.isGlobal()) {
                    break;
                }
                index = advanceBehindMatch();
            }
            index = 0;
        } finally {
            recordMatch();
            if (regexp.isGlobal()) {
                regexp.updateLastIndex(index);
            }
        }
        if (matches.isEmpty()) {
            return subject;
        }
        String[] names = regexp.getBytecode().groupNames();
        StringResultBuilder result = new StringResultBuilder(context, text.length());
        int end = 0;
        for (int[] match : matches) {
            JSValue value = JSCall.call(context, function, JSUndefined.INSTANCE,
                    callbackArguments(subject, match, names));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            JSString replacement = JSTypeConversions.toString(context, value);
            if (context.hasPendingException() || !result.tryAppend(text, end, match[0])
                    || result.exceedsMaxLength(replacement.length())) {
                return JSUndefined.INSTANCE;
            }
            result.append(replacement);
            end = match[1];
        }
        return result.tryAppend(text, end, text.length()) ? result.build() : JSUndefined.INSTANCE;
    }

    private JSValue replaceByTemplate(JSString subject, String replacement) {
        ReplacementTemplate template = null;
        StringResultBuilder result = null;
        int end = 0;
        int index = 0;
        boolean fits = true;
        try {
            while (findNext(index)) {
                if (result == null) {
                    template = ReplacementTemplate.parse(replacement, match.length / 2,
                            regexp.getBytecode().groupNames() != null);
                    result = new StringResultBuilder(context, text.length() + replacement.length());
                }
                // A result that is too long does not end the search, because the last match is recorded.
                fits = fits && result.tryAppend(text, end, match[0])
                        && template.append(context, result, text, match[0], match[1], this);
                end = match[1];
                if (!regexp.isGlobal()) {
                    break;
                }
                index = advanceBehindMatch();
            }
            index = 0;
        } finally {
            recordMatch();
            if (regexp.isGlobal()) {
                regexp.updateLastIndex(index);
            }
        }
        if (result == null) {
            return subject;
        }
        return fits && result.tryAppend(text, end, text.length()) ? result.build() : JSUndefined.INSTANCE;
    }

    private JSValue[] splitParts(JSString subject, long limit) {
        int size = text.length();
        if (size == 0) {
            boolean found = findNext(0);
            recordMatch();
            return found ? JSValue.NO_ARGS : new JSValue[]{subject};
        }
        JSValue[] parts = new JSValue[INITIAL_PARTS];
        int count = 0;
        int end = 0;
        int index = 0;
        try {
            while (true) {
                int[] found = find(index);
                // Nothing splits the string at its end.
                if (found == null || found[0] >= size) {
                    break;
                }
                match = found;
                index = advanceBehindMatch();
                if (found[1] == end) {
                    // An empty match where the last part has ended.
                    continue;
                }
                int groups = found.length / 2;
                if (count + groups >= parts.length) {
                    parts = Arrays.copyOf(parts, 2 * parts.length + groups);
                }
                parts[count++] = subject.substring(end, found[0]);
                for (int i = 1; i < groups; i++) {
                    parts[count++] = RegExpPrototype.captureValue(subject, found, i);
                }
                if (count >= limit) {
                    return Arrays.copyOf(parts, (int) limit);
                }
                end = found[1];
            }
        } finally {
            recordMatch();
        }
        parts[count++] = subject.substring(end, size);
        return Arrays.copyOf(parts, count);
    }

    private static boolean hasResult(SearchResultsCache.Slot slot) {
        return slot != null && slot.parts() != null;
    }

    /**
     * {@code String.prototype.match}, which returns all matches of a regular expression with the flag {@code g}.
     *
     * @param regexp
     *            a regular expression with the protocol of the realm
     */
    public static JSValue match(JSContext context, JSRegExp regexp, JSString subject) {
        if (!regexp.isGlobal()) {
            return RegExpPrototype.execute(context, regexp, subject);
        }
        SearchResultsCache.Slot slot = context.getSearchResultsCache().find(subject, regexp.getCompiled(), false);
        if (hasResult(slot)) {
            repeat(context, subject, slot);
            regexp.updateLastIndex(0);
            return slot.parts().length == 0 ? JSNull.INSTANCE : context.createJSArray(slot.parts().clone(), true);
        }
        RegExpMatching matching = new RegExpMatching(context, regexp, subject.value());
        JSValue[] strings = matching.matchedStrings(subject);
        if (slot != null) {
            slot.put(strings, matching.match);
            strings = strings.clone();
        }
        return strings.length == 0 ? JSNull.INSTANCE : context.createJSArray(strings, true);
    }

    /**
     * {@code String.prototype.matchAll}.
     *
     * @param regexp
     *            a regular expression with the protocol of the realm
     */
    public static JSValue matchAll(JSContext context, JSRegExp regexp, JSString subject) {
        return RegExpStringOperations.iterateMatches(context, regexp, subject);
    }

    /** Do what a search does besides its result. */
    private static void repeat(JSContext context, JSString subject, SearchResultsCache.Slot slot) {
        context.getVirtualMachine().checkExecutionInterrupt();
        if (slot.match() != null) {
            context.updateRegExpLegacyStatics(subject.value(), slot.match());
        }
    }

    /**
     * {@code String.prototype.replace}.
     *
     * @param regexp
     *            a regular expression with the protocol of the realm
     * @param replacement
     *            a function or the replacement text
     * @return the result, or undefined with an exception pending
     */
    public static JSValue replace(JSContext context, JSRegExp regexp, JSString subject, JSValue replacement) {
        RegExpMatching matching = new RegExpMatching(context, regexp, subject.value());
        return replacement instanceof JSString template
                ? matching.replaceByTemplate(subject, template.value())
                : matching.replaceByFunction(subject, replacement);
    }

    /** Whether {@link #replace} can do without {@code lastIndex}, which only a match with the flag {@code y} reads. */
    static boolean replacesFromStart(JSRegExp regexp) {
        return regexp.isGlobal() || !regexp.isSticky();
    }

    /**
     * {@code String.prototype.search}, which does not depend on {@code lastIndex} and leaves it as it is.
     *
     * @param regexp
     *            a regular expression with the protocol of the realm
     */
    public static JSValue search(JSContext context, JSRegExp regexp, JSString subject) {
        RegExpMatching matching = new RegExpMatching(context, regexp, subject.value());
        boolean found = matching.findNext(0);
        matching.recordMatch();
        return JSNumber.of(found ? matching.match[0] : -1);
    }

    /**
     * {@code String.prototype.split}.
     *
     * @param regexp
     *            a regular expression with the protocol of the realm and without the flag {@code y}, which would only
     *            match at the start of a search
     * @param limit
     *            the most parts to return
     */
    public static JSValue split(JSContext context, JSRegExp regexp, JSString subject, long limit) {
        if (limit == 0) {
            return context.createJSArray();
        }
        SearchResultsCache.Slot slot = limit < MAX_PARTS
                ? null
                : context.getSearchResultsCache().find(subject, regexp.getCompiled(), true);
        if (hasResult(slot)) {
            repeat(context, subject, slot);
            return context.createJSArray(slot.parts().clone(), true);
        }
        RegExpMatching matching = new RegExpMatching(context, regexp, subject.value());
        JSValue[] parts;
        try {
            parts = matching.splitParts(subject, limit);
        } catch (JSRangeErrorException e) {
            // The search for one match can go through the whole string, which is too much for one backtracking budget.
            return RegExpStringOperations.splitAtEachIndex(context, regexp, subject, JSNumber.of(limit));
        }
        if (slot != null) {
            slot.put(parts, matching.match);
            parts = parts.clone();
        }
        return context.createJSArray(parts, true);
    }
}
