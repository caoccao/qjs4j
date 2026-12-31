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

import com.caoccao.qjs4j.core.*;

/** Shared GetSubstitution and replacer callback handling for string and RegExp matches. */
public final class StringReplacement {
    private StringReplacement() {
    }

    /**
     * Append what replaces a match of a string.
     *
     * @param template
     *            the replacement text, or null to call the function
     * @return false with an exception pending
     */
    static boolean appendForStringMatch(JSContext context, StringResultBuilder result, String search, String input,
            int index, JSValue function, ReplacementTemplate template) {
        if (template != null) {
            return template.append(context, result, input, index, index + search.length(),
                    new Captures(context, new String[]{search}, JSUndefined.INSTANCE));
        }
        JSValue value = JSCall.call(context, function, JSUndefined.INSTANCE, new JSString(search), JSNumber.of(index),
                new JSString(input));
        if (context.hasPendingException()) {
            return false;
        }
        JSString replacement = JSTypeConversions.toString(context, value);
        if (context.hasPendingException() || result.exceedsMaxLength(replacement.length())) {
            return false;
        }
        result.append(replacement);
        return true;
    }

    private static JSValue[] callbackArguments(JSContext context, String input, int matchStart, String[] captures,
            JSValue namedCapturesValue) {
        boolean hasNamedCaptures = !(namedCapturesValue instanceof JSUndefined);
        int callbackArgCount = captures.length + 2 + (hasNamedCaptures ? 1 : 0);
        JSValue[] callbackArgs = new JSValue[callbackArgCount];
        for (int captureIndex = 0; captureIndex < captures.length; captureIndex++) {
            context.checkExecutionInterrupt();
            String captureValue = captures[captureIndex];
            callbackArgs[captureIndex] = captureValue != null ? new JSString(captureValue) : JSUndefined.INSTANCE;
        }
        callbackArgs[captures.length] = JSNumber.of(matchStart);
        callbackArgs[captures.length + 1] = new JSString(input);
        if (hasNamedCaptures) {
            callbackArgs[captures.length + 2] = namedCapturesValue;
        }
        return callbackArgs;
    }

    public static JSString forRegExpMatch(JSContext context, JSValue replaceValue, String input, int matchStart,
            int matchEnd, String[] captures, JSValue namedCapturesValue) {
        if (JSTypeChecking.isCallable(replaceValue)) {
            JSValue[] callbackArgs = callbackArguments(context, input, matchStart, captures, namedCapturesValue);
            if (context.hasPendingException()) {
                return null;
            }
            JSValue callbackResult = JSCall.call(context, replaceValue, JSUndefined.INSTANCE, callbackArgs);
            if (context.hasPendingException()) {
                return null;
            }
            return JSTypeConversions.toString(context, callbackResult);
        }
        // RegExp.prototype[Symbol.replace] has already refused null groups (ToObject), so only undefined means none.
        ReplacementTemplate template = ReplacementTemplate.parse(((JSString) replaceValue).value(), captures.length,
                !(namedCapturesValue instanceof JSUndefined));
        StringResultBuilder result = new StringResultBuilder(context);
        return template.append(context, result, input, matchStart, matchEnd,
                new Captures(context, captures, namedCapturesValue)) ? result.build() : null;
    }

    /**
     * The captures of a match as strings.
     *
     * @param strings
     *            the match followed by its captures, a missing capture being null
     * @param named
     *            the groups of the match result, whose properties are read in the order of the template, or undefined
     */
    private record Captures(JSContext context, String[] strings, JSValue named) implements ReplacementTemplate.Groups {
        @Override
        public boolean append(StringResultBuilder result, int group) {
            String text = strings[group];
            return text == null || result.tryAppend(text, 0, text.length());
        }

        @Override
        public boolean append(StringResultBuilder result, String name) {
            JSValue value = JSTypeConversions.toObject(context, named).get(JSPropertyKey.fromString(name));
            if (context.hasPendingException()) {
                return false;
            }
            if (value instanceof JSUndefined) {
                return true;
            }
            JSString text = JSTypeConversions.toString(context, value);
            if (context.hasPendingException() || result.exceedsMaxLength(text.length())) {
                return false;
            }
            result.append(text);
            return true;
        }
    }
}
