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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.utils.regexp.RegExpEngine;

/**
 * Implementation of JavaScript RegExp.prototype methods. Based on ES2020 RegExp specification.
 */
public final class RegExpPrototype {
    static final JSPropertyKey PROPERTY_FLAGS = JSPropertyKey.fromString("flags");

    /** The text of a capture group, or undefined when the group took no part in the match. */
    static JSValue captureValue(JSString input, int[] offsets, int group) {
        int start = offsets[group * 2];
        return start < 0 ? JSUndefined.INSTANCE : input.substring(start, offsets[group * 2 + 1]);
    }

    /**
     * RegExp.prototype.compile(pattern, flags) AnnexB B.2.5.1 Reinitializes the RegExp object in-place.
     */
    public static JSValue compile(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSRegExp regexp)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.compile", thisArg);
        }
        if (!regexp.hasLegacyFeatures() || regexp.getContext() != context) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.compile", thisArg);
        }

        String pattern = "";
        String flags = "";
        if (args.length > 0) {
            JSValue patternArg = args[0];
            if (patternArg instanceof JSRegExp existingRegExp) {
                if (args.length > 1 && !(args[1] instanceof JSUndefined)) {
                    return context.throwTypeError("Cannot supply flags when constructing one RegExp from another");
                }
                pattern = existingRegExp.getPattern();
                flags = existingRegExp.getFlags();
            } else if (!(patternArg instanceof JSUndefined)) {
                pattern = JSTypeConversions.toJavaString(context, patternArg);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
            }
            if (args.length > 1 && !(args[1] instanceof JSUndefined) && !(args[0] instanceof JSRegExp)) {
                flags = JSTypeConversions.toJavaString(context, args[1]);
            }
        }

        try {
            regexp.reinitialize(pattern, flags);
        } catch (Exception e) {
            return context.throwSyntaxError(JSRegExp.describeSyntaxError(pattern, flags, e));
        }

        // Spec step 12: Perform ? Set(obj, "lastIndex", 0, true).
        // The 'true' means throw TypeError if the property is non-writable.
        return PropertyOperations.setOrThrow(context, regexp, JSPropertyKey.LAST_INDEX, JSNumber.of(0))
                ? regexp
                : context.getPendingException();
    }

    private static JSValue createIndexPairValue(JSContext context, int[] offsets, int group) {
        if (offsets[group * 2] < 0) {
            return JSUndefined.INSTANCE;
        }
        JSArray range = context.createJSArray();
        range.push(JSNumber.of(offsets[group * 2]));
        range.push(JSNumber.of(offsets[group * 2 + 1]));
        return range;
    }

    private static JSValue createIndicesValue(JSContext context, int[] offsets, String[] groupNames) {
        JSArray indicesArray = context.createJSArray();
        JSObject groupIndices = new JSObject(context);
        groupIndices.setPrototype(null);
        for (int i = 0; i < offsets.length / 2; i++) {
            JSValue pairValue = createIndexPairValue(context, offsets, i);
            indicesArray.push(pairValue);
            if (i > 0 && groupNames != null && i < groupNames.length) {
                String groupName = groupNames[i];
                if (groupName != null) {
                    if (!(pairValue instanceof JSUndefined) || !groupIndices.hasOwnProperty(groupName)) {
                        groupIndices.createDataProperty(JSPropertyKey.fromString(groupName), pairValue);
                    }
                }
            }
        }
        JSValue groupsValue = groupNames != null ? groupIndices : JSUndefined.INSTANCE;
        indicesArray.createDataProperty(JSPropertyKey.GROUPS, groupsValue);
        return indicesArray;
    }

    static JSValue createNamedGroupsValue(JSContext context, JSString input, int[] offsets, String[] groupNames) {
        if (groupNames == null) {
            return JSUndefined.INSTANCE;
        }

        JSObject groups = new JSObject(context);
        groups.setPrototype(null);

        int maxLength = Math.min(offsets.length / 2, groupNames.length);
        for (int i = 1; i < maxLength; i++) {
            String groupName = groupNames[i];
            if (groupName != null && (offsets[i * 2] >= 0 || !groups.hasOwnProperty(groupName))) {
                groups.createDataProperty(JSPropertyKey.fromString(groupName), captureValue(input, offsets, i));
            }
        }
        return groups;
    }

    /** The array that exec returns for a match. */
    private static JSValue createResult(JSContext context, JSRegExp regexp, JSString inputString, int[] offsets) {
        JSValue[] captures = new JSValue[offsets.length / 2];
        for (int i = 0; i < captures.length; i++) {
            captures[i] = captureValue(inputString, offsets, i);
        }
        String[] groupNames = regexp.getBytecode().groupNames();
        JSArray array = context.createRegExpResult(captures, offsets[0], inputString,
                createNamedGroupsValue(context, inputString, offsets, groupNames));
        if (regexp.hasIndices()) {
            array.createDataProperty(JSPropertyKey.INDICES, createIndicesValue(context, offsets, groupNames));
        }
        return array;
    }

    private static String escapeRegExpSourcePattern(String source) {
        if (source.isEmpty()) {
            return "(?:)";
        }
        StringBuilder escaped = new StringBuilder(source.length() + 8);
        boolean afterBackslash = false;
        boolean inCharClass = false;
        for (int index = 0; index < source.length(); index++) {
            char currentChar = source.charAt(index);
            if (afterBackslash) {
                // Previous character was an unescaped backslash.
                // Pass through most characters, but escape line terminators.
                afterBackslash = false;
                switch (currentChar) {
                    case '\n' -> escaped.append("n");
                    case '\r' -> escaped.append("r");
                    case '\u2028' -> escaped.append("u2028");
                    case '\u2029' -> escaped.append("u2029");
                    default -> escaped.append(currentChar);
                }
            } else {
                switch (currentChar) {
                    case '\\' -> {
                        afterBackslash = true;
                        escaped.append('\\');
                    }
                    case '/' -> {
                        if (inCharClass) {
                            escaped.append('/');
                        } else {
                            escaped.append("\\/");
                        }
                    }
                    case '[' -> {
                        inCharClass = true;
                        escaped.append('[');
                    }
                    case ']' -> {
                        inCharClass = false;
                        escaped.append(']');
                    }
                    case '\n' -> escaped.append("\\n");
                    case '\r' -> escaped.append("\\r");
                    case '\u2028' -> escaped.append("\\u2028");
                    case '\u2029' -> escaped.append("\\u2029");
                    default -> escaped.append(currentChar);
                }
            }
        }
        return escaped.toString();
    }

    /**
     * RegExp.prototype.exec(str) ES2020 21.2.5.2.1 Executes a search for a match in a string.
     */
    public static JSValue exec(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSRegExp regexp)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.exec", thisArg);
        }

        JSString inputString = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        int[] offsets = match(context, regexp, inputString.value());
        if (offsets == null) {
            return context.hasPendingException() ? JSUndefined.INSTANCE : JSNull.INSTANCE;
        }
        return createResult(context, regexp, inputString, offsets);
    }

    public static JSValue getDotAllAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.DOT_ALL.read(context, thisArg, true);
    }

    /**
     * get RegExp.prototype.flags ES2020 21.2.5.3
     */
    public static JSValue getFlags(JSContext context, JSValue thisArg, JSValue[] args) {
        if (isRegExpPrototypeObject(context, thisArg)) {
            return JSString.EMPTY;
        }
        if (!(thisArg instanceof JSRegExp regexpObject)) {
            return throwNotRegExp(context, "flags");
        }
        if (regexpObject.getPrototype() == null) {
            return new JSString(regexpObject.getFlags());
        }
        return RegExpFlag.readFlags(context, regexpObject);
    }

    public static JSValue getFlagsAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return context.throwTypeError(
                    "RegExp.prototype.flags getter called on non-object " + JSCall.describeValue(thisArg));
        }
        if (isRegExpPrototypeObject(context, thisArg)) {
            return JSString.EMPTY;
        }
        return RegExpFlag.readFlags(context, regexpObject);
    }

    /**
     * get RegExp.prototype.global ES2020 21.2.5.4
     */
    public static JSValue getGlobal(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.GLOBAL.read(context, thisArg, false);
    }

    public static JSValue getGlobalAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.GLOBAL.read(context, thisArg, true);
    }

    public static JSValue getHasIndicesAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.HAS_INDICES.read(context, thisArg, true);
    }

    /**
     * get RegExp.prototype.ignoreCase ES2020 21.2.5.5
     */
    public static JSValue getIgnoreCase(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.IGNORE_CASE.read(context, thisArg, false);
    }

    public static JSValue getIgnoreCaseAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.IGNORE_CASE.read(context, thisArg, true);
    }

    /**
     * get RegExp.prototype.multiline ES2020 21.2.5.7
     */
    public static JSValue getMultiline(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.MULTILINE.read(context, thisArg, false);
    }

    public static JSValue getMultilineAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.MULTILINE.read(context, thisArg, true);
    }

    /**
     * get RegExp.prototype.source ES2020 21.2.5.10
     */
    public static JSValue getSource(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSRegExp regexp)) {
            return throwNotRegExp(context, "source");
        }

        return new JSString(escapeRegExpSourcePattern(regexp.getPattern()));
    }

    public static JSValue getSourceAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        if (isRegExpPrototypeObject(context, thisArg)) {
            return new JSString("(?:)");
        }
        if (!(thisArg instanceof JSRegExp regexp)) {
            return throwNotRegExp(context, "source");
        }
        return new JSString(escapeRegExpSourcePattern(regexp.getPattern()));
    }

    public static JSValue getStickyAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.STICKY.read(context, thisArg, true);
    }

    public static JSValue getUnicodeAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.UNICODE.read(context, thisArg, true);
    }

    public static JSValue getUnicodeSetsAccessor(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpFlag.UNICODE_SETS.read(context, thisArg, true);
    }

    static boolean isRegExpPrototypeObject(JSContext context, JSValue value) {
        return value instanceof JSObject && value == context.getCachedRegExpPrototype();
    }

    /**
     * RegExpBuiltinExec (ES2024 22.2.7.2) without the array it returns: find the next match, record it for the legacy
     * static properties of RegExp and advance lastIndex. Most callers never look at the array.
     *
     * @return the offsets of {@link RegExpEngine#match}, or null when there is no match or an exception is pending
     */
    static int[] match(JSContext context, JSRegExp regexp, String input) {
        long lastIndex = RegExpStringOperations.readLastIndex(context, regexp);
        if (context.hasPendingException()) {
            return null;
        }
        // Read the flags after converting lastIndex, which can run script that recompiles the pattern.
        boolean advances = regexp.isGlobal() || regexp.isSticky();
        int[] offsets = null;
        if (!advances || lastIndex <= input.length()) {
            offsets = regexp.getEngine().match(input, advances ? (int) lastIndex : 0,
                    context.getVirtualMachine()::checkExecutionInterrupt);
        }
        if (offsets != null) {
            context.updateRegExpLegacyStatics(input, offsets);
        }
        if (advances) {
            RegExpStringOperations.setLastIndexOrThrow(context, regexp, JSNumber.of(offsets == null ? 0 : offsets[1]));
            if (context.hasPendingException()) {
                return null;
            }
        }
        return offsets;
    }

    /**
     * %RegExpStringIteratorPrototype%.next()
     */
    public static JSValue regExpStringIteratorNext(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.regExpStringIteratorNext(context, thisArg, args);
    }

    /**
     * RegExp.prototype[@@match](string) ES2024 22.2.5.6
     */
    public static JSValue symbolMatch(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.symbolMatch(context, thisArg, args);
    }

    /**
     * RegExp.prototype[@@matchAll](string) ES2024 22.2.6.9 (subset aligned with test262 semantics in current slice).
     */
    public static JSValue symbolMatchAll(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.symbolMatchAll(context, thisArg, args);
    }

    /**
     * RegExp.prototype[@@replace](string, replaceValue) ES2024 22.2.6.11 (subset sufficient for current test262 slice).
     */
    public static JSValue symbolReplace(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.symbolReplace(context, thisArg, args);
    }

    /**
     * RegExp.prototype[@@search](string) ES2024 22.2.6.13
     */
    public static JSValue symbolSearch(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.symbolSearch(context, thisArg, args);
    }

    /**
     * RegExp.prototype[@@split](string, limit) ES2024 22.2.6.14
     */
    public static JSValue symbolSplit(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.symbolSplit(context, thisArg, args);
    }

    /**
     * RegExp.prototype.test(str) ES2020 21.2.5.17 Tests for a match in a string.
     */
    public static JSValue test(JSContext context, JSValue thisArg, JSValue[] args) {
        return RegExpStringOperations.test(context, thisArg, args);
    }

    static JSValue throwNotRegExp(JSContext context, String accessor) {
        return context.throwTypeError("RegExp.prototype." + accessor + " getter called on non-RegExp object");
    }

    /**
     * RegExp.prototype.toString() ES2024 22.2.5.14 Reads "source" and "flags" properties from the this value (any
     * object).
     */
    public static JSValue toStringMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.toString", thisArg);
        }
        JSValue sourceValue = regexpObject.get(JSPropertyKey.fromString("source"));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSString sourceString = JSTypeConversions.toString(context, sourceValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue flagsValue = regexpObject.get(PROPERTY_FLAGS);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSString flagsString = JSTypeConversions.toString(context, flagsValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return new JSString("/" + sourceString.value() + "/" + flagsString.value());
    }

    /**
     * The functions that match a regular expression against a string. Without the flags {@code g} and {@code y}, their
     * only effect is the record of the last match.
     */
    public enum Search implements JSNativeCallback.Recording {
        EXEC {
            @Override
            public JSValue call(JSContext context, JSValue receiver, JSValue... arguments) {
                return exec(context, receiver, arguments);
            }

            @Override
            JSValue finish(JSContext context, JSRegExp regexp, JSString input, int[] offsets) {
                return offsets == null ? JSNull.INSTANCE : createResult(context, regexp, input, offsets);
            }
        },
        TEST {
            @Override
            public JSValue call(JSContext context, JSValue receiver, JSValue... arguments) {
                return test(context, receiver, arguments);
            }

            @Override
            JSValue finish(JSContext context, JSRegExp regexp, JSString input, int[] offsets) {
                return JSBoolean.valueOf(offsets != null);
            }

            @Override
            boolean runs(JSContext context, JSRegExp regexp) {
                return context.hasIntrinsicRegExpExec(regexp);
            }
        };

        /** Whether the call runs no script. An object in place of the string or of {@code lastIndex} can. */
        private boolean accepts(JSContext context, JSValue receiver, JSValue first) {
            return receiver instanceof JSRegExp regexp && first instanceof JSString
                    && regexp.getLastIndexValue() instanceof JSNumber && runs(context, regexp);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!accepts(context, receiver, first)) {
                return null;
            }
            JSRegExp regexp = (JSRegExp) receiver;
            if (regexp.isGlobal() || regexp.isSticky()) {
                // The match changes lastIndex, too.
                return null;
            }
            try {
                return search(context, regexp, (JSString) first);
            } catch (JSErrorException | StackOverflowError e) {
                // The ordinary call meets the same error, and reports it to the script.
                return null;
            }
        }

        abstract JSValue finish(JSContext context, JSRegExp regexp, JSString input, int[] offsets);

        /** Whether the function matches without running the script's own code. */
        boolean runs(JSContext context, JSRegExp regexp) {
            return true;
        }

        private JSValue search(JSContext context, JSRegExp regexp, JSString input) {
            int[] offsets = match(context, regexp, input.value());
            return context.hasPendingException() ? JSUndefined.INSTANCE : finish(context, regexp, input, offsets);
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!accepts(context, receiver, first)) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            return search(context, (JSRegExp) receiver, (JSString) first);
        }
    }
}
