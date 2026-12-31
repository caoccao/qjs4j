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

import com.caoccao.qjs4j.builtins.text.StringReplacement;
import com.caoccao.qjs4j.builtins.text.StringResultBuilder;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;

import java.util.ArrayList;
import java.util.List;

/** String matching, searching, splitting and substitution through the RegExp execution protocol. */
final class RegExpStringOperations {
    private RegExpStringOperations() {
    }

    /** Let the next search start behind the last match, which is empty. Return false with an exception pending. */
    private static boolean advanceAfterEmptyMatch(JSContext context, JSObject regexp, String input,
            boolean fullUnicode) {
        long index = readLastIndex(context, regexp);
        if (context.hasPendingException()) {
            return false;
        }
        long next = fullUnicode && index < input.length() ? advanceStringIndexUnicode(input, (int) index) : index + 1;
        setLastIndexOrThrow(context, regexp, JSNumber.of(next));
        return !context.hasPendingException();
    }

    private static int advanceStringIndexUnicode(String text, int index) {
        if (index + 1 >= text.length()) {
            return index + 1;
        }
        char character = text.charAt(index);
        if (Character.isHighSurrogate(character) && Character.isLowSurrogate(text.charAt(index + 1))) {
            return index + 2;
        }
        return index + 1;
    }

    // @@match returns the matched strings, while @@replace retains the matches for later capture reads.
    private static boolean collectGlobalMatches(JSContext context, JSObject regexp, JSString input, boolean unicode,
            JSArray strings, List<Match> matches) {
        Match match;
        while ((match = nextMatch(context, regexp, input)) != null) {
            JSString text = match.text(context);
            if (context.hasPendingException()) {
                return false;
            }
            if (strings != null) {
                strings.push(text);
            } else {
                matches.add(match);
            }
            if (text.length() == 0 && !advanceAfterEmptyMatch(context, regexp, input.value(), unicode)) {
                return false;
            }
        }
        return !context.hasPendingException();
    }

    private static JSObject constructWithSpecies(JSContext context, JSValue constructorValue, JSObject regexpObject,
            String flags) {
        JSArray argsArray = context.createJSArray();
        argsArray.push(regexpObject);
        argsArray.push(new JSString(flags));
        JSValue constructed = JSReflectObject.construct(context, JSUndefined.INSTANCE,
                new JSValue[]{constructorValue, argsArray});
        if (context.hasPendingException()) {
            return null;
        }
        if (!(constructed instanceof JSObject constructedObject)) {
            return context.rejectTypeError("RegExp species constructor did not return an object");
        }
        return constructedObject;
    }

    private static String getFlagsString(JSContext context, JSObject regexpObject) {
        JSValue flagsValue = regexpObject.get(RegExpPrototype.PROPERTY_FLAGS);
        if (context.hasPendingException()) {
            return null;
        }
        JSString flagsString = JSTypeConversions.toString(context, flagsValue);
        if (context.hasPendingException()) {
            return null;
        }
        return flagsString.value();
    }

    private static boolean isSameValuePositiveZero(JSValue value) {
        if (!(value instanceof JSNumber numberValue)) {
            return false;
        }
        double numericValue = numberValue.value();
        return Double.doubleToRawLongBits(numericValue) == Double.doubleToRawLongBits(0.0d);
    }

    private static JSIterator iterateMatches(JSContext context, JSObject matcher, JSString input, boolean global,
            boolean fullUnicode) {
        return new JSIterator(context, new MatchValues(context, matcher, input, global, fullUnicode),
                JSIterator.REG_EXP_STRING_ITERATOR, false);
    }

    /**
     * Create the iterator of {@code matchAll} for a regular expression with the protocol of the realm. It searches with
     * a copy, so the script cannot see where it is.
     */
    static JSIterator iterateMatches(JSContext context, JSRegExp regexp, JSString input) {
        JSRegExp matcher = context.createJSRegExp(regexp);
        setLastIndexOrThrow(context, matcher, JSNumber.of(readLastIndex(context, regexp)));
        return iterateMatches(context, matcher, input, regexp.isGlobal(), regexp.isUnicode() || regexp.isUnicodeSets());
    }

    private static JSString matchedString(JSContext context, JSObject match) {
        JSValue matched = match.get(JSPropertyKey.ZERO);
        return context.hasPendingException() ? null : JSTypeConversions.toString(context, matched);
    }

    /** A null match signals exhaustion or a pending exception, which the caller checks before using the result. */
    private static Match nextMatch(JSContext context, JSObject regexp, JSString input) {
        if (regexp instanceof JSRegExp matcher && context.hasIntrinsicRegExpExec(matcher)) {
            // The call this replaces would have polled.
            context.getVirtualMachine().checkExecutionInterrupt();
            int[] offsets = RegExpPrototype.match(context, matcher, input.value());
            return offsets == null ? null : new OffsetMatch(input, offsets, matcher.getBytecode().groupNames());
        }
        JSValue result = regExpExec(context, regexp, input);
        return !context.hasPendingException() && result instanceof JSObject object ? new ObjectMatch(object) : null;
    }

    static long readLastIndex(JSContext context, JSObject regexp) {
        JSValue value = regexp instanceof JSRegExp matcher
                ? matcher.getLastIndexValue()
                : regexp.get(JSPropertyKey.LAST_INDEX);
        if (value instanceof JSNumber number && number.value() >= 0 && (int) number.value() == number.value()) {
            return (int) number.value();
        }
        return context.hasPendingException() ? 0 : JSTypeConversions.toLength(context, value);
    }

    private static JSValue regExpExec(JSContext context, JSObject regexpObject, JSString inputString) {
        // ES2024 22.2.5.2 RegExpExec
        // Step 3: Let exec be ? Get(R, "exec").
        JSValue execValue = regexpObject.get(JSPropertyKey.EXEC);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        // Step 4: If IsCallable(exec) is true, call it
        if (JSTypeChecking.isCallable(execValue)) {
            JSValue result = JSCall.call(context, execValue, regexpObject, inputString);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!(result instanceof JSObject) && !(result instanceof JSNull)) {
                return context.throwTypeError("RegExp exec method returned something other than an Object or null");
            }
            return result;
        }
        // Steps 5-6: If exec is not callable, fall back to RegExpBuiltinExec, which wants a regular expression
        return RegExpPrototype.exec(context, regexpObject, new JSValue[]{inputString});
    }

    static JSValue setLastIndexOrThrow(JSContext context, JSObject regexpObject, JSValue value) {
        PropertyOperations.setOrThrow(context, regexpObject, JSPropertyKey.LAST_INDEX, value);
        return JSUndefined.INSTANCE;
    }

    /**
     * Split a string as the specification describes it: another regular expression tries to match at one index after
     * the other. Each attempt has the whole backtracking budget.
     */
    static JSValue splitAtEachIndex(JSContext context, JSObject regexpObject, JSString input, JSValue limitValue) {
        String text = input.value();
        SpeciesMatcher species = SpeciesMatcher.create(context, regexpObject, true);
        if (species == null) {
            return JSUndefined.INSTANCE;
        }
        JSObject splitter = species.matcher();
        boolean unicodeMatching = usesUnicode(species.flags());

        long limit = !(limitValue instanceof JSUndefined)
                ? JSTypeConversions.toUint32(context,
                        JSTypeConversions.toPrimitiveNatively(context, limitValue,
                                JSTypeConversions.PreferredType.NUMBER))
                : RegExpMatching.MAX_PARTS;
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        JSArray result = context.createJSArray();
        int resultLength = 0;

        if (limit == 0) {
            return result;
        }

        int size = text.length();
        if (size == 0) {
            // ES2024 22.2.6.14 step 12: no setLastIndex for empty string case.
            Match match = nextMatch(context, splitter, input);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (match == null) {
                result.push(input);
            }
            return result;
        }

        int lastEnd = 0;
        int searchIndex = lastEnd;

        while (searchIndex < size) {
            setLastIndexOrThrow(context, splitter, JSNumber.of(searchIndex));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            Match match = nextMatch(context, splitter, input);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            if (match == null) {
                searchIndex = unicodeMatching ? advanceStringIndexUnicode(text, searchIndex) : searchIndex + 1;
                continue;
            }

            long matchEnd = readLastIndex(context, splitter);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            int end = (int) Math.min(matchEnd, size);

            if (end == lastEnd) {
                searchIndex = unicodeMatching ? advanceStringIndexUnicode(text, searchIndex) : searchIndex + 1;
                continue;
            }

            // ES2024 22.2.6.14 step 13.c.iii.4.a: T = substring(S, p, q).
            result.push(new JSString(text.substring(lastEnd, searchIndex)));
            resultLength++;
            if (resultLength == limit) {
                return result;
            }

            long captureLength = match.length(context);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            for (int i = 1; i < captureLength; i++) {
                JSValue captureValue = match.capture(context, i);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                result.push(captureValue);
                resultLength++;
                if (resultLength == limit) {
                    return result;
                }
            }

            lastEnd = end;
            searchIndex = lastEnd;
        }

        result.push(new JSString(text.substring(lastEnd)));
        return result;
    }

    static JSValue symbolMatch(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.@@match", thisArg);
        }

        JSString string = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (regexpObject instanceof JSRegExp regexp && context.hasIntrinsicRegExpProtocol(regexp)) {
            return RegExpMatching.match(context, regexp, string);
        }
        String flags = getFlagsString(context, regexpObject);
        if (flags == null) {
            return JSUndefined.INSTANCE;
        }
        if (flags.indexOf('g') < 0) {
            return regExpExec(context, regexpObject, string);
        }
        setLastIndexOrThrow(context, regexpObject, JSNumber.of(0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSArray matches = context.createJSArray();
        if (!collectGlobalMatches(context, regexpObject, string, usesUnicode(flags), matches, null)) {
            return JSUndefined.INSTANCE;
        }
        return matches.getLength() == 0 ? JSNull.INSTANCE : matches;
    }

    static JSValue symbolMatchAll(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.@@matchAll", thisArg);
        }

        JSString inputString = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (regexpObject instanceof JSRegExp regexp && context.hasIntrinsicRegExpProtocol(regexp)) {
            return iterateMatches(context, regexp, inputString);
        }
        SpeciesMatcher species = SpeciesMatcher.create(context, regexpObject, false);
        if (species == null) {
            return JSUndefined.INSTANCE;
        }
        JSObject matcher = species.matcher();
        String flags = species.flags();

        long lastIndex = readLastIndex(context, regexpObject);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        setLastIndexOrThrow(context, matcher, JSNumber.of(lastIndex));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        boolean global = flags.indexOf('g') >= 0;
        boolean fullUnicode = usesUnicode(flags);
        return iterateMatches(context, matcher, inputString, global, fullUnicode);
    }

    static JSValue symbolReplace(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.@@replace", thisArg);
        }

        JSString inputStringValue = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String inputString = inputStringValue.value();
        JSValue replaceValue = JSValue.argumentOrUndefined(args, 1);

        boolean functionalReplace = JSTypeChecking.isCallable(replaceValue);
        if (!functionalReplace) {
            replaceValue = JSTypeConversions.toString(context, replaceValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        if (regexpObject instanceof JSRegExp regexp && RegExpMatching.replacesFromStart(regexp)
                && context.hasIntrinsicRegExpProtocol(regexp)) {
            return RegExpMatching.replace(context, regexp, inputStringValue, replaceValue);
        }

        // ES2024 22.2.5.11 step 6-8: Read flags string, parse global and unicode from it
        String flags = getFlagsString(context, regexpObject);
        if (flags == null) {
            return JSUndefined.INSTANCE;
        }
        boolean global = flags.indexOf('g') >= 0;
        boolean fullUnicode = usesUnicode(flags);

        if (global) {
            setLastIndexOrThrow(context, regexpObject, JSNumber.of(0));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        List<Match> results = new ArrayList<>();
        if (global) {
            if (!collectGlobalMatches(context, regexpObject, inputStringValue, fullUnicode, null, results)) {
                return JSUndefined.INSTANCE;
            }
        } else {
            Match match = nextMatch(context, regexpObject, inputStringValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (match != null) {
                results.add(match);
            }
        }

        if (results.isEmpty()) {
            return inputStringValue;
        }

        StringResultBuilder accumulated = new StringResultBuilder(context);
        int nextSourcePosition = 0;
        for (Match match : results) {
            // ES2024 22.2.5.11 step 14a: nCaptures = ToLength(Get(result, "length"))
            int resultLength = (int) Math.min(match.length(context), Integer.MAX_VALUE);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            // ES2024 22.2.5.11 step 14c: matched = ToString(Get(result, "0"))
            JSString matchedValue = match.text(context);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            String matched = matchedValue.value();

            // ES2024 22.2.5.11 step 14d: position = ToIntegerOrInfinity(Get(result, "index"))
            int position = (int) match.index(context);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            position = Math.max(0, Math.min(position, inputString.length()));
            int tailPosition = Math.max(0, Math.min(position + matched.length(), inputString.length()));

            // ES2024 22.2.5.11 step 14f-g: captures
            String[] captures = new String[Math.max(1, resultLength)];
            captures[0] = matched;
            for (int i = 1; i < resultLength; i++) {
                JSValue captureValue = match.capture(context, i);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                if (captureValue instanceof JSUndefined) {
                    captures[i] = null;
                } else {
                    captures[i] = JSTypeConversions.toJavaString(context, captureValue);
                    if (context.hasPendingException()) {
                        return JSUndefined.INSTANCE;
                    }
                }
            }

            // ES2024 22.2.5.11 step 14h: namedCaptures = Get(result, "groups")
            JSValue groupsValue = match.groups(context);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!functionalReplace && groupsValue instanceof JSNull) {
                // ToObject(namedCaptures) fails only for null; undefined is skipped.
                return context.throwTypeError("Cannot convert undefined or null to object");
            }

            JSString replacement = StringReplacement.forRegExpMatch(context, replaceValue, inputString, position,
                    tailPosition, captures, groupsValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            if (position >= nextSourcePosition) {
                // The result is bounded like every other string, so an oversized replacement is a RangeError rather
                // than an OutOfMemoryError, which would have to be caught and reported as a catchable InternalError.
                if (accumulated.exceedsMaxLength((long) position - nextSourcePosition + replacement.length())) {
                    return context.getPendingException();
                }
                accumulated.append(inputString, nextSourcePosition, position);
                accumulated.append(replacement);
                nextSourcePosition = tailPosition;
            }
        }
        if (accumulated.exceedsMaxLength(inputString.length() - nextSourcePosition)) {
            return context.getPendingException();
        }
        if (nextSourcePosition < inputString.length()) {
            accumulated.append(inputString.substring(nextSourcePosition));
        }
        return accumulated.build();
    }

    static JSValue symbolSearch(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.@@search", thisArg);
        }

        JSString inputString = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (regexpObject instanceof JSRegExp regexp && context.hasIntrinsicRegExpProtocol(regexp)) {
            return RegExpMatching.search(context, regexp, inputString);
        }

        JSValue previousLastIndex = regexpObject.get(JSPropertyKey.LAST_INDEX);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!isSameValuePositiveZero(previousLastIndex)) {
            setLastIndexOrThrow(context, regexpObject, JSNumber.of(0));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        Match match = nextMatch(context, regexpObject, inputString);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        // ES2024 22.2.5.10 steps 8-9: Restore lastIndex BEFORE reading result properties
        JSValue currentLastIndex = regexpObject.get(JSPropertyKey.LAST_INDEX);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!JSObject.sameValue(currentLastIndex, previousLastIndex)) {
            setLastIndexOrThrow(context, regexpObject, previousLastIndex);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        // ES2024 22.2.5.10 step 10-11: Read result index
        if (match == null) {
            return JSNumber.of(-1);
        }
        double index = match.index(context);
        return context.hasPendingException() ? JSUndefined.INSTANCE : JSNumber.of(index);
    }

    static JSValue symbolSplit(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.@@split", thisArg);
        }

        JSString input = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        // Converting the limit can run script, but only after the species has been found.
        JSValue limitValue = JSValue.argumentOrUndefined(args, 1);
        if ((limitValue instanceof JSUndefined || limitValue instanceof JSNumber)
                && regexpObject instanceof JSRegExp regexp && !regexp.isSticky()
                && context.hasIntrinsicRegExpProtocol(regexp)) {
            return RegExpMatching.split(context, regexp, input,
                    limitValue instanceof JSUndefined
                            ? RegExpMatching.MAX_PARTS
                            : JSTypeConversions.toUint32(context, limitValue));
        }
        return splitAtEachIndex(context, regexpObject, input, limitValue);
    }

    static JSValue test(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject regexpObject)) {
            return BuiltinErrors.incompatibleReceiver(context, "RegExp.prototype.test", thisArg);
        }
        JSString inputString = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        Match match = nextMatch(context, regexpObject, inputString);
        return context.hasPendingException() ? JSUndefined.INSTANCE : JSBoolean.valueOf(match != null);
    }

    private static boolean usesUnicode(String flags) {
        return flags.indexOf('u') >= 0 || flags.indexOf('v') >= 0;
    }

    /**
     * A successful RegExpExec for a caller that keeps the result to itself. Reading an {@link ObjectMatch} can run
     * script, so callers check for an exception after each read.
     */
    private sealed interface Match {
        JSValue capture(JSContext context, int group);

        JSValue groups(JSContext context);

        double index(JSContext context);

        long length(JSContext context);

        JSString text(JSContext context);
    }

    /** The matches that an iterator of {@code matchAll} gives. */
    private static final class MatchValues implements JSIterator.IteratorFunction {
        private final JSContext context;
        /** Whether there has been a match of a regular expression that only gives one. */
        private boolean finished;
        private final boolean fullUnicode;
        private final boolean global;
        private final JSString input;
        private final JSObject matcher;

        private MatchValues(JSContext context, JSObject matcher, JSString input, boolean global, boolean fullUnicode) {
            this.context = context;
            this.matcher = matcher;
            this.input = input;
            this.global = global;
            this.fullUnicode = fullUnicode;
        }

        /** As in V8, a step that fails does not end the iterator. Its exception is pending then. */
        private JSIterator.IteratorResult fail() {
            return JSIterator.IteratorResult.of(context, JSUndefined.INSTANCE);
        }

        @Override
        public JSIterator.IteratorResult next() {
            if (finished) {
                return JSIterator.IteratorResult.done(context);
            }
            JSValue match;
            boolean empty;
            if (matcher instanceof JSRegExp regexp && context.hasIntrinsicRegExpExec(regexp)) {
                // The call this replaces would have polled.
                context.getVirtualMachine().checkExecutionInterrupt();
                int[] offsets = RegExpPrototype.match(context, regexp, input.value());
                match = offsets == null
                        ? JSNull.INSTANCE
                        : RegExpPrototype.createResult(context, regexp, input, offsets);
                empty = offsets != null && offsets[0] == offsets[1];
            } else {
                match = regExpExec(context, matcher, input);
                JSString text = !context.hasPendingException() && global && match instanceof JSObject object
                        ? matchedString(context, object)
                        : null;
                empty = text != null && text.length() == 0;
            }
            if (context.hasPendingException()) {
                return fail();
            }
            if (match instanceof JSNull) {
                return JSIterator.IteratorResult.done(context);
            }
            if (!global) {
                finished = true;
            } else if (empty && !advanceAfterEmptyMatch(context, matcher, input.value(), fullUnicode)) {
                return fail();
            }
            return JSIterator.IteratorResult.of(context, match);
        }
    }

    /** What an exec function other than the intrinsic one returned. */
    private record ObjectMatch(JSObject result) implements Match {
        @Override
        public JSValue capture(JSContext context, int group) {
            return result.get(JSPropertyKey.fromIndex(group));
        }

        @Override
        public JSValue groups(JSContext context) {
            return result.get(JSPropertyKey.GROUPS);
        }

        @Override
        public double index(JSContext context) {
            JSValue index = result.get(JSPropertyKey.INDEX);
            return context.hasPendingException() ? 0 : JSTypeConversions.toInteger(context, index);
        }

        @Override
        public long length(JSContext context) {
            JSValue length = result.get(JSPropertyKey.LENGTH);
            return context.hasPendingException() ? 0 : JSTypeConversions.toLength(context, length);
        }

        @Override
        public JSString text(JSContext context) {
            return matchedString(context, result);
        }
    }

    /**
     * A match by the intrinsic exec. No script could tell that the array it would have returned was never made, because
     * all its properties would be its own data properties.
     */
    private record OffsetMatch(JSString input, int[] offsets, String[] groupNames) implements Match {
        @Override
        public JSValue capture(JSContext context, int group) {
            return RegExpPrototype.captureValue(input, offsets, group);
        }

        @Override
        public JSValue groups(JSContext context) {
            return RegExpPrototype.createNamedGroupsValue(context, input, offsets, groupNames);
        }

        @Override
        public double index(JSContext context) {
            return offsets[0];
        }

        @Override
        public long length(JSContext context) {
            return offsets.length / 2;
        }

        @Override
        public JSString text(JSContext context) {
            return input.substring(offsets[0], offsets[1]);
        }
    }

    private record SpeciesMatcher(JSObject matcher, String flags) {
        static SpeciesMatcher create(JSContext context, JSObject regexp, boolean sticky) {
            // Both algorithms resolve the species before reading the flags.
            JSValue constructor = JSCall.speciesConstructor(context, regexp, context.getCachedRegExpConstructor());
            if (context.hasPendingException()) {
                return null;
            }
            String flags = getFlagsString(context, regexp);
            if (flags == null) {
                return null;
            }
            String matcherFlags = sticky && flags.indexOf('y') < 0 ? flags + "y" : flags;
            JSObject matcher = constructWithSpecies(context, constructor, regexp, matcherFlags);
            return matcher == null ? null : new SpeciesMatcher(matcher, flags);
        }
    }
}
