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
import com.caoccao.qjs4j.builtins.iterator.IteratorPrototype;
import com.caoccao.qjs4j.builtins.regexp.RegExpMatching;
import com.caoccao.qjs4j.core.intl.JSIntlObject;
import com.caoccao.qjs4j.core.regexp.RegExpLegacyStatics;
import com.caoccao.qjs4j.core.regexp.SearchResultsCache;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.utils.unicode.UnicodeCaseMapping;
import com.caoccao.qjs4j.utils.unicode.UnicodeNormalization;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.DoubleUnaryOperator;

/**
 * Implementation of JavaScript String.prototype methods. Based on ES2020 String.prototype specification.
 */
public final class StringPrototype {

    /**
     * String.prototype.anchor(name) Creates an HTML anchor element with a name attribute.
     */
    public static JSValue anchor(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "anchor", "a", "name");
    }

    /**
     * String.prototype.at(index) ES2022 22.1.3.1 Returns the character at the specified index, supporting negative
     * indices.
     */
    public static JSValue at(JSContext context, JSValue thisArg, JSValue[] args) {
        return CharacterAt.AT.call(context, thisArg, args);
    }

    /**
     * String.prototype.big() Wraps string in <big> element.
     */
    public static JSValue big(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "big", "big", null);
    }

    /**
     * String.prototype.blink() Wraps string in <blink> element.
     */
    public static JSValue blink(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "blink", "blink", null);
    }

    /**
     * String.prototype.bold() Wraps string in <b> element.
     */
    public static JSValue bold(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "bold", "b", null);
    }

    private static JSValue callRegExpMethod(JSContext context, JSValue method, JSObject object, JSValue input) {
        if (!JSTypeChecking.isCallable(method)) {
            return JSCall.throwNotFunction(context, method);
        }
        return JSCall.call(context, method, object, input);
    }

    /**
     * String.prototype.charAt(index) ES2020 21.1.3.1
     */
    public static JSValue charAt(JSContext context, JSValue thisArg, JSValue[] args) {
        return CharacterAt.CHARACTER.call(context, thisArg, args);
    }

    /**
     * String.prototype.charCodeAt(index) ES2020 21.1.3.2
     */
    public static JSValue charCodeAt(JSContext context, JSValue thisArg, JSValue[] args) {
        return CharacterAt.CODE_UNIT.call(context, thisArg, args);
    }

    /**
     * String.prototype.codePointAt(index) ES2020 21.1.3.3
     */
    public static JSValue codePointAt(JSContext context, JSValue thisArg, JSValue[] args) {
        return CharacterAt.CODE_POINT.call(context, thisArg, args);
    }

    /**
     * String.prototype.concat(...strings) ES2020 21.1.3.4
     */
    public static JSValue concat(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString result = toStringCheckObject(context, thisArg, "concat");
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        for (JSValue arg : args) {
            context.checkExecutionInterrupt();
            JSString appended = JSTypeConversions.toString(context, arg);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if ((long) result.length() + appended.length() > JSString.MAX_LENGTH) {
                return context.throwRangeError("Invalid string length");
            }
            result = JSString.concat(result, appended);
        }
        return result;
    }

    /**
     * Helper method to create HTML wrapper strings. Used by anchor(), big(), blink(), bold(), etc.
     */
    private static JSValue createHTML(JSContext context, JSValue thisArg, JSValue[] args, String method, String tag,
            String attribute) {
        JSString string = toStringCheckObject(context, thisArg, method);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        StringBuilder result = new StringBuilder();

        result.append('<').append(tag);

        if (attribute != null) {
            // Attribute requires a value from args[0]
            JSValue attributeValue = JSValue.argumentOrUndefined(args, 0);
            JSString attributeString = JSTypeConversions.toString(context, attributeValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            String attributeText = attributeString.value();

            result.append(' ').append(attribute).append("=\"");
            // Escape quotes in attribute value
            for (int i = 0; i < attributeText.length(); i++) {
                context.checkExecutionInterrupt();
                char character = attributeText.charAt(i);
                if (character == '"') {
                    result.append("&quot;");
                } else {
                    result.append(character);
                }
            }
            result.append('"');
        }

        result.append('>').append(string.value()).append("</").append(tag).append('>');

        return new JSString(result.toString());
    }

    /**
     * String.prototype.endsWith(searchString[, endPosition]) ES2020 21.1.3.6
     */
    public static JSValue endsWith(JSContext context, JSValue thisArg, JSValue[] args) {
        return searchString(context, thisArg, args, SearchMode.SUFFIX);
    }

    /**
     * Helper method to find the first invalid code point in a string. Returns the index of the first unpaired
     * surrogate, or -1 if the string is well-formed.
     */
    private static int findInvalidCodePoint(String string) {
        for (int i = 0; i < string.length(); i++) {
            char character = string.charAt(i);

            // Check if it's a surrogate character
            if (Character.isSurrogate(character)) {
                // High surrogate must be followed by low surrogate
                if (Character.isHighSurrogate(character)) {
                    if (i + 1 < string.length() && Character.isLowSurrogate(string.charAt(i + 1))) {
                        i++; // Valid surrogate pair, skip the low surrogate
                    } else {
                        return i; // Unpaired high surrogate
                    }
                } else {
                    // Unpaired low surrogate
                    return i;
                }
            }
        }
        return -1; // String is well-formed
    }

    /**
     * String.prototype.fixed() Wraps string in <tt> element.
     */
    public static JSValue fixed(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "fixed", "tt", null);
    }

    /**
     * String.prototype.fontcolor(color) Wraps string in <font> element with color attribute.
     */
    public static JSValue fontcolor(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "fontcolor", "font", "color");
    }

    /**
     * String.prototype.fontsize(size) Wraps string in <font> element with size attribute.
     */
    public static JSValue fontsize(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "fontsize", "font", "size");
    }

    /**
     * get String.prototype.length ES2020 21.1.3.10
     */
    public static JSValue getLength(JSContext context, JSValue thisArg, JSValue[] args) {
        long length = 0;
        if (thisArg instanceof JSString jsString) {
            length = jsString.value().length();
        } else if (thisArg instanceof JSStringObject jsStringObject) {
            length = jsStringObject.getValue().value().length();
        } else if (thisArg instanceof JSObject jsObject) {
            // Check if it's a wrapper object with a string primitive value
            JSValue primitiveValue = jsObject.getPrimitiveValue();
            if (primitiveValue instanceof JSString jsString) {
                length = jsString.value().length();
            }
        }
        return JSNumber.of(length);
    }

    /**
     * String.prototype.includes(searchString[, position]) ES2020 21.1.3.7
     */
    public static JSValue includes(JSContext context, JSValue thisArg, JSValue[] args) {
        return searchString(context, thisArg, args, SearchMode.INCLUDES);
    }

    /**
     * String.prototype.indexOf(searchString[, position]) ES2020 21.1.3.8
     */
    public static JSValue indexOf(JSContext context, JSValue thisArg, JSValue[] args) {
        String text = toStringCheckObject(context, thisArg, "indexOf").value();
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        // A missing search string is undefined, which converts to "undefined": "undefined".indexOf() is 0, not -1.
        String searchString = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        long position = args.length > 1 ? (long) JSTypeConversions.toInteger(context, args[1]) : 0;
        position = Math.max(0, Math.min(position, text.length()));

        int index = text.indexOf(searchString, (int) position);
        return JSNumber.of(index);
    }

    private static long integerArgument(JSContext context, JSValue[] args, int index, long fallback) {
        return index >= args.length || args[index] instanceof JSUndefined
                ? fallback
                : (long) JSTypeConversions.toInteger(context, args[index]);
    }

    private static JSValue invokeRegExpMethod(JSContext context, JSValue thisArg, JSValue[] args,
            JSPropertyKey methodKey) {
        String methodName = methodKey == JSPropertyKey.SYMBOL_MATCH
                ? "match"
                : methodKey == JSPropertyKey.SYMBOL_MATCH_ALL ? "matchAll" : "search";
        if (thisArg.isNullOrUndefined()) {
            return throwNullReceiver(context, methodName);
        }
        boolean all = methodKey == JSPropertyKey.SYMBOL_MATCH_ALL;
        JSValue argument = JSValue.argumentOrUndefined(args, 0);
        if (argument instanceof JSObject object) {
            if (all && !requireGlobalRegExp(context, object, "matchAll")) {
                return JSUndefined.INSTANCE;
            }
            JSValue method = object.get(methodKey);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!method.isNullOrUndefined()) {
                if (!all && !JSTypeChecking.isCallable(method)) {
                    return context.throwTypeError(IteratorPrototype.notCallableProperty(method, methodKey, object));
                }
                return callRegExpMethod(context, method, object, thisArg);
            }
        }
        JSString input = toStringCheckObject(context, thisArg, methodName);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue pattern = all && argument instanceof JSRegExp source ? new JSString(source.getPattern()) : argument;
        JSValue flags = all ? new JSString("g") : JSUndefined.INSTANCE;
        if (!(JSRegExp.createFromRawArgs(context, pattern, flags) instanceof JSRegExp regexp)) {
            return JSUndefined.INSTANCE;
        }
        JSValue method = regexp.get(methodKey);
        return context.hasPendingException() ? JSUndefined.INSTANCE : callRegExpMethod(context, method, regexp, input);
    }

    /**
     * String.prototype.isWellFormed() Returns true if the string contains no unpaired surrogates.
     */
    public static JSValue isWellFormed(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString string = toStringCheckObject(context, thisArg, "isWellFormed");
        boolean wellFormed = findInvalidCodePoint(string.value()) < 0;
        return JSBoolean.valueOf(wellFormed);
    }

    /**
     * String.prototype.italics() Wraps string in <i> element.
     */
    public static JSValue italics(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "italics", "i", null);
    }

    /**
     * String.prototype.lastIndexOf(searchString[, position]) ES2020 21.1.3.9
     */
    public static JSValue lastIndexOf(JSContext context, JSValue thisArg, JSValue[] args) {
        String text = toStringCheckObject(context, thisArg, "lastIndexOf").value();
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        // A missing search string is undefined, which converts to "undefined": "undefined".lastIndexOf() is 0, not -1.
        String searchString = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        // ES2024 22.1.3.9: If numPos is NaN, let pos be +∞; otherwise let pos be ToIntegerOrInfinity(numPos)
        long position;
        if (args.length > 1 && !args[1].isUndefined()) {
            double requestedPosition = JSTypeConversions.toDouble(context, args[1]);
            if (Double.isNaN(requestedPosition)) {
                position = text.length();
            } else {
                // The cast truncates as ToIntegerOrInfinity does. Converting the argument again would run its valueOf
                // twice.
                position = (long) requestedPosition;
            }
        } else {
            position = text.length();
        }
        position = Math.max(0, Math.min(position, text.length()));

        int index = text.lastIndexOf(searchString, (int) position);
        return JSNumber.of(index);
    }

    /**
     * String.prototype.link(url) Creates an HTML anchor element with an href attribute.
     */
    public static JSValue link(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "link", "a", "href");
    }

    private static JSValue localeCase(JSContext context, JSValue receiver, JSValue[] args, boolean upper) {
        JSString value = toStringCheckObject(context, receiver, upper ? "toLocaleUpperCase" : "toLocaleLowerCase");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        Locale locale = JSIntlObject.requestedLocale(context, args, 0);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return new JSString(upper
                ? UnicodeCaseMapping.upper(context.getUnicodePropertyResolver(), value.value(), locale)
                : UnicodeCaseMapping.lower(context.getUnicodePropertyResolver(), value.value(), locale));
    }

    /**
     * String.prototype.localeCompare(that [, locales [, options]]) ES2020 21.1.3.11 Compares two strings in the current
     * locale.
     */
    public static JSValue localeCompare(JSContext context, JSValue thisArg, JSValue[] args) {
        String thisString = toStringCheckObject(context, thisArg, "localeCompare").value();
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String that = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0)).value();
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        JSValue localeValue = JSValue.argumentOrUndefined(args, 1);
        JSValue optionsValue = JSValue.argumentOrUndefined(args, 2);
        // Without locales and options every call resolves the same collator, so it is made once per default locale.
        boolean defaults = localeValue instanceof JSUndefined && optionsValue instanceof JSUndefined;
        Locale defaultLocale = defaults ? Locale.getDefault() : null;
        JSValue collatorValue = defaults ? context.getDefaultLocaleCompareCollator(defaultLocale) : null;
        if (collatorValue == null) {
            collatorValue = JSIntlObject.createCollator(context, null, new JSValue[]{localeValue, optionsValue},
                    "String.prototype.localeCompare");
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (defaults) {
                context.setDefaultLocaleCompareCollator(defaultLocale, collatorValue);
            }
        }
        return JSNumber.of(((JSIntlCollator) collatorValue).compare(thisString, that));
    }

    /**
     * String.prototype.match(regexp) ES2020 21.1.3.10 Returns an array of matches when matching a string against a
     * regular expression.
     */
    public static JSValue match(JSContext context, JSValue thisArg, JSValue[] args) {
        return invokeRegExpMethod(context, thisArg, args, JSPropertyKey.SYMBOL_MATCH);
    }

    /**
     * String.prototype.matchAll(regexp) ES2020 21.1.3.11 Returns an iterator of all results matching a string against a
     * regular expression, including capturing groups.
     */
    public static JSValue matchAll(JSContext context, JSValue thisArg, JSValue[] args) {
        return invokeRegExpMethod(context, thisArg, args, JSPropertyKey.SYMBOL_MATCH_ALL);
    }

    /**
     * String.prototype.normalize([form]) Returns the Unicode Normalization Form of the string. Valid forms: "NFC"
     * (default), "NFD", "NFKC", "NFKD"
     */
    public static JSValue normalize(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString string = toStringCheckObject(context, thisArg, "normalize");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        // Default to NFC
        UnicodeNormalization.Form form = UnicodeNormalization.Form.NFC;

        if (args.length > 0 && !JSUndefined.INSTANCE.equals(args[0])) {
            JSString formString = JSTypeConversions.toString(context, args[0]);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            String formName = formString.value();

            // Parse normalization form
            switch (formName) {
                case "NFC" :
                    form = UnicodeNormalization.Form.NFC;
                    break;
                case "NFD" :
                    form = UnicodeNormalization.Form.NFD;
                    break;
                case "NFKC" :
                    form = UnicodeNormalization.Form.NFKC;
                    break;
                case "NFKD" :
                    form = UnicodeNormalization.Form.NFKD;
                    break;
                default :
                    return context.throwRangeError("The normalization form should be one of NFC, NFD, NFKC, NFKD.");
            }
        }

        String normalized = UnicodeNormalization.normalize(string.value(), form);
        return new JSString(normalized);
    }

    private static JSValue pad(JSContext context, JSValue thisArg, JSValue[] args, boolean atStart) {
        JSString string = toStringCheckObject(context, thisArg, atStart ? "padStart" : "padEnd");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String text = string.value();

        long maxLength = args.length > 0 ? (long) JSTypeConversions.toInteger(context, args[0]) : 0;
        if (maxLength <= text.length()) {
            return string;
        }

        String fillString = args.length > 1 && !args[1].isUndefined()
                ? JSTypeConversions.toJavaString(context, args[1])
                : " ";
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (fillString.isEmpty()) {
            return string;
        }

        if (maxLength > JSString.MAX_LENGTH) {
            return context.throwRangeError("Invalid string length");
        }

        int fillLength = (int) maxLength - text.length();
        StringBuilder result = new StringBuilder();
        if (!atStart) {
            result.append(text);
        }
        // Limit uninterrupted copying even when the fill string is very large.
        for (int copied = 0; copied < fillLength;) {
            context.checkExecutionInterrupt();
            int offset = copied % fillString.length();
            int count = Math.min(1024, Math.min(fillString.length() - offset, fillLength - copied));
            result.append(fillString, offset, offset + count);
            copied += count;
        }
        if (atStart) {
            result.append(text);
        }
        return new JSString(result.toString());
    }

    /**
     * String.prototype.padEnd(targetLength[, padString]) ES2020 21.1.3.11
     */
    public static JSValue padEnd(JSContext context, JSValue thisArg, JSValue[] args) {
        return pad(context, thisArg, args, false);
    }

    /**
     * String.prototype.padStart(targetLength[, padString]) ES2020 21.1.3.12
     */
    public static JSValue padStart(JSContext context, JSValue thisArg, JSValue[] args) {
        return pad(context, thisArg, args, true);
    }

    /**
     * String.prototype.repeat(count) ES2020 21.1.3.13
     */
    public static JSValue repeat(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString string = toStringCheckObject(context, thisArg, "repeat");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String text = string.value();

        double countDouble = args.length > 0 ? JSTypeConversions.toInteger(context, args[0]) : 0;
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (countDouble < 0 || Double.isInfinite(countDouble)) {
            return context.throwRangeError(
                    "Invalid count value: " + JSTypeConversions.toJavaString(context, JSNumber.of(countDouble)));
        }

        long count = (long) countDouble;

        if (count == 0 || text.isEmpty()) {
            return JSString.EMPTY;
        }

        // Check the resulting length before allocating. Pre-sizing the builder to
        // min(text.length() * count, Integer.MAX_VALUE) attempted a 2 GiB char[] up front and failed
        // with OutOfMemoryError instead of the RangeError the specification calls for.
        //
        // Divide rather than multiply. `text.length() * count` is a long multiplication, and for a
        // count above Long.MAX_VALUE the (long) cast of the double saturates, so 'xx'.repeat(1e20)
        // wrapped to -2: the length guard passed and `new StringBuilder(-2)` raised
        // NegativeArraySizeException, escaping the script's own catch as an internal engine error.
        if (count > JSString.MAX_LENGTH / text.length()) {
            return context.throwRangeError("Invalid string length");
        }
        JSString result = JSString.EMPTY;
        JSString block = new JSString(text);
        while (count != 0) {
            context.checkExecutionInterrupt();
            if ((count & 1) != 0) {
                result = JSString.concat(result, block);
            }
            count >>>= 1;
            if (count != 0) {
                block = JSString.concat(block, block);
            }
        }
        return result;
    }

    /**
     * String.prototype.replace(searchValue, replaceValue) ES2020 21.1.3.14 Accepts a string or regular expression as
     * the first argument.
     */
    public static JSValue replace(JSContext context, JSValue thisArg, JSValue[] args) {
        return replace(context, thisArg, args, false);
    }

    private static JSValue replace(JSContext context, JSValue thisArg, JSValue[] args, boolean all) {
        String methodName = all ? "replaceAll" : "replace";
        if (thisArg.isNullOrUndefined()) {
            return throwNullReceiver(context, methodName);
        }

        JSValue searchValue = JSValue.argumentOrUndefined(args, 0);
        JSValue replaceValue = JSValue.argumentOrUndefined(args, 1);
        if (searchValue instanceof JSObject searchValueObject) {
            if (all && !requireGlobalRegExp(context, searchValueObject, "replaceAll")) {
                return JSUndefined.INSTANCE;
            }
            JSValue replacer = searchValueObject.get(JSPropertyKey.SYMBOL_REPLACE);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!(replacer instanceof JSUndefined) && !(replacer instanceof JSNull)) {
                if (!JSTypeChecking.isCallable(replacer)) {
                    return JSCall.throwNotFunction(context, replacer);
                }
                return JSCall.call(context, replacer, searchValueObject, thisArg, replaceValue);
            }
        }

        JSString string = toStringCheckObject(context, thisArg, methodName);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String searchString = JSTypeConversions.toJavaString(context, searchValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        boolean functionalReplace = JSTypeChecking.isCallable(replaceValue);
        String replaceString = functionalReplace ? null : JSTypeConversions.toJavaString(context, replaceValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        return replaceMatches(context, string, searchString, replaceValue, replaceString, all);
    }

    /**
     * String.prototype.replaceAll(searchValue, replaceValue) ES2020 21.1.3.15 Accepts a string or regular expression as
     * the first argument. If a RegExp is provided, it must have the global (g) flag.
     */
    public static JSValue replaceAll(JSContext context, JSValue thisArg, JSValue[] args) {
        return replace(context, thisArg, args, true);
    }

    /**
     * Replace the first match of a string or all of them.
     *
     * @param template
     *            the replacement text, or null to call the function
     */
    private static JSValue replaceMatches(JSContext context, JSString string, String search, JSValue function,
            String template, boolean all) {
        String input = string.value();
        int position = input.indexOf(search);
        if (position < 0) {
            return string;
        }
        boolean plain = template != null && template.indexOf('$') < 0;
        if (plain && !all) {
            if ((long) input.length() - search.length() + template.length() > JSString.MAX_LENGTH) {
                return context.throwRangeError("Invalid string length");
            }
            JSString head = JSString.concat(string.substring(0, position), new JSString(template));
            return JSString.concat(head, string.substring(position + search.length(), input.length()));
        }
        ReplacementTemplate replacement = plain || template == null
                ? null
                : ReplacementTemplate.parse(template, 1, false);
        StringResultBuilder result = new StringResultBuilder(context, input.length());
        int end = 0;
        while (position >= 0) {
            context.checkExecutionInterrupt();
            if (!result.tryAppend(input, end, position) || !(plain
                    ? result.tryAppend(template, 0, template.length())
                    : StringReplacement.appendForStringMatch(context, result, search, input, position, function,
                            replacement))) {
                return JSUndefined.INSTANCE;
            }
            end = position + search.length();
            if (!all || position == input.length()) {
                break;
            }
            position = input.indexOf(search, search.isEmpty() ? position + 1 : end);
        }
        return result.tryAppend(input, end, input.length()) ? result.build() : JSUndefined.INSTANCE;
    }

    private static boolean requireGlobalRegExp(JSContext context, JSObject object, String operation) {
        int isRegExp = JSTypeChecking.isRegExp(context, object);
        if (context.hasPendingException() || isRegExp != 1) {
            return !context.hasPendingException();
        }
        JSValue flags = object.get(JSPropertyKey.fromString("flags"));
        if (context.hasPendingException()) {
            return false;
        }
        if (flags.isNullOrUndefined()) {
            context.throwTypeError("replaceAll".equals(operation)
                    ? "String.prototype.replaceAll called on null or undefined"
                    : "The .flags property of the argument to String.prototype.matchAll cannot be null or undefined");
            return false;
        }
        JSString text = JSTypeConversions.toString(context, flags);
        if (context.hasPendingException()) {
            return false;
        }
        if (text.value().indexOf('g') < 0) {
            context.throwTypeError("String.prototype." + operation + " called with a non-global RegExp argument");
            return false;
        }
        return true;
    }

    /**
     * String.prototype.search(regexp) ES2020 21.1.3.15 Accepts a regular expression or string. Returns the index of the
     * first match, or -1.
     */
    public static JSValue search(JSContext context, JSValue thisArg, JSValue[] args) {
        return invokeRegExpMethod(context, thisArg, args, JSPropertyKey.SYMBOL_SEARCH);
    }

    private static JSValue searchString(JSContext context, JSValue thisArg, JSValue[] args, SearchMode mode) {
        String value = toStringCheckObject(context, thisArg, mode.methodName).value();
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue needle = JSValue.argumentOrUndefined(args, 0);
        int regexp = JSTypeChecking.isRegExp(context, needle);
        if (regexp < 0) {
            return JSUndefined.INSTANCE;
        }
        if (regexp > 0) {
            return context.throwTypeError(
                    "First argument to String.prototype." + mode.methodName + " must not be a regular expression");
        }

        String search = JSTypeConversions.toJavaString(context, needle);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        long position = args.length > 1 && !args[1].isUndefined()
                ? (long) JSTypeConversions.toInteger(context, args[1])
                : (mode == SearchMode.SUFFIX ? value.length() : 0);
        int offset = (int) Math.max(0, Math.min(position, value.length()));
        return JSBoolean.valueOf(switch (mode) {
            case INCLUDES -> value.indexOf(search, offset) >= 0;
            case PREFIX -> value.startsWith(search, offset);
            case SUFFIX -> value.startsWith(search, offset - search.length());
        });
    }

    /**
     * String.prototype.slice(beginIndex[, endIndex]) ES2020 21.1.3.16
     */
    public static JSValue slice(JSContext context, JSValue thisArg, JSValue[] args) {
        return Range.SLICE.call(context, thisArg, args);
    }

    /**
     * String.prototype.small() Wraps string in <small> element.
     */
    public static JSValue small(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "small", "small", null);
    }

    /**
     * String.prototype.split(separator[, limit]) ES2020 21.1.3.17
     */
    public static JSValue split(JSContext context, JSValue thisArg, JSValue[] args) {
        if (thisArg.isNullOrUndefined()) {
            return throwNullReceiver(context, "split");
        }

        JSValue separatorArg = JSValue.argumentOrUndefined(args, 0);
        JSValue limitArg = JSValue.argumentOrUndefined(args, 1);
        if (separatorArg instanceof JSObject separatorObject) {
            JSValue splitter = separatorObject.get(JSPropertyKey.SYMBOL_SPLIT);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!(splitter instanceof JSUndefined) && !(splitter instanceof JSNull)) {
                return JSTypeChecking.isCallable(splitter)
                        ? JSCall.call(context, splitter, separatorObject, thisArg, limitArg)
                        : JSCall.throwNotFunction(context, splitter);
            }
        }

        JSString string = toStringCheckObject(context, thisArg, "split");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        // ES2024 22.1.3.23 converts the limit first. A regular expression only gets here if its Symbol.split is
        // undefined or null, and is a string like any other object then: /,/ looks for "/,/".
        long limit = limitArg instanceof JSUndefined
                ? RegExpMatching.MAX_PARTS
                : JSTypeConversions.toUint32(context, limitArg);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSString separator = JSTypeConversions.toString(context, separatorArg);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (limit == 0) {
            return context.createJSArray();
        }
        return separatorArg instanceof JSUndefined
                ? context.createJSArray(new JSValue[]{string}, true)
                : splitText(context, string, separator, limit);
    }

    /** Split a string at each place where it has a separator. An empty separator gives its code units. */
    private static JSValue splitText(JSContext context, JSString string, JSString separator, long limit) {
        SearchResultsCache.Slot slot = limit < RegExpMatching.MAX_PARTS
                ? null
                : context.getSearchResultsCache().find(string, separator, true);
        if (slot != null && slot.parts() != null) {
            return context.createJSArray(slot.parts().clone(), true);
        }
        String text = string.value();
        String search = separator.value();
        JSValue[] parts;
        int count = 0;
        if (search.isEmpty()) {
            parts = new JSValue[(int) Math.min(text.length(), limit)];
            while (count < parts.length) {
                context.checkExecutionInterrupt();
                parts[count] = JSString.of(text.charAt(count));
                count++;
            }
        } else {
            parts = new JSValue[8];
            int start = 0;
            while (start >= 0 && count < limit) {
                context.checkExecutionInterrupt();
                int end = text.indexOf(search, start);
                if (count == parts.length) {
                    parts = Arrays.copyOf(parts, 2 * count);
                }
                parts[count++] = string.substring(start, end < 0 ? text.length() : end);
                start = end < 0 ? -1 : end + search.length();
            }
            parts = Arrays.copyOf(parts, count);
        }
        if (slot != null) {
            slot.put(parts, null);
            parts = parts.clone();
        }
        return context.createJSArray(parts, true);
    }

    /**
     * String.prototype.startsWith(searchString[, position]) ES2020 21.1.3.21
     */
    public static JSValue startsWith(JSContext context, JSValue thisArg, JSValue[] args) {
        return searchString(context, thisArg, args, SearchMode.PREFIX);
    }

    /**
     * String.prototype.strike() Wraps string in <strike> element.
     */
    public static JSValue strike(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "strike", "strike", null);
    }

    private static int stringIndex(long value, int length, boolean relative) {
        if (relative && value < 0) {
            value += length;
        }
        return (int) Math.max(0, Math.min(value, length));
    }

    /**
     * String.prototype.sub() Wraps string in <sub> element.
     */
    public static JSValue sub(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "sub", "sub", null);
    }

    /**
     * String.prototype.substr(start[, length]) ES2020 B.2.3.1 (Deprecated, but still widely used)
     */
    public static JSValue substr(JSContext context, JSValue thisArg, JSValue[] args) {
        return Range.SUBSTR.call(context, thisArg, args);
    }

    /**
     * String.prototype.substring(indexStart[, indexEnd]) ES2020 21.1.3.19
     */
    public static JSValue substring(JSContext context, JSValue thisArg, JSValue[] args) {
        return Range.SUBSTRING.call(context, thisArg, args);
    }

    /**
     * String.prototype.sup() Wraps string in <sup> element.
     */
    public static JSValue sup(JSContext context, JSValue thisArg, JSValue[] args) {
        return createHTML(context, thisArg, args, "sup", "sup", null);
    }

    /**
     * String.prototype[Symbol.iterator]() Returns an iterator of string characters.
     */
    public static JSValue symbolIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        // ES2024 22.1.5.1: String.prototype[@@iterator]()
        // Step 1: Let O be ? RequireObjectCoercible(this value).
        if (JSTypeChecking.isNullish(thisArg)) {
            return context.throwTypeError("String.prototype[Symbol.iterator] called on null or undefined");
        }
        // Step 2: Let S be ? ToString(O).
        if (thisArg instanceof JSString primitive) {
            return JSIterator.stringIterator(context, primitive);
        }
        if (thisArg instanceof JSObject object) {
            // Fast path for boxed strings
            JSValue primitiveValue = object.getPrimitiveValue();
            if (primitiveValue instanceof JSString boxedString) {
                return JSIterator.stringIterator(context, boxedString);
            }
            // General object: use ToString coercion (handles custom toString)
            JSString string = JSTypeConversions.toString(context, object);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            return JSIterator.stringIterator(context, string);
        }
        JSString string = JSTypeConversions.toString(context, thisArg);
        return context.hasPendingException()
                ? context.getPendingException()
                : JSIterator.stringIterator(context, string);
    }

    private static JSValue throwNullReceiver(JSContext context, String method) {
        return context.throwTypeError("String.prototype." + method + " called on null or undefined");
    }

    /**
     * String.prototype.toLocaleLowerCase([locale]) Converts string to lowercase according to locale-specific rules. For
     * now, this is the same as toLowerCase() (locale parameter is ignored).
     */
    public static JSValue toLocaleLowerCase(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeCase(context, thisArg, args, false);
    }

    /**
     * String.prototype.toLocaleUpperCase([locale]) Converts string to uppercase according to locale-specific rules. For
     * now, this is the same as toUpperCase() (locale parameter is ignored).
     */
    public static JSValue toLocaleUpperCase(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeCase(context, thisArg, args, true);
    }

    /**
     * String.prototype.toLowerCase() ES2020 21.1.3.22 Handles Greek final sigma per Unicode SpecialCasing.
     */
    public static JSValue toLowerCase(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString string = toStringCheckObject(context, thisArg, "toLowerCase");
        return new JSString(
                UnicodeCaseMapping.lower(context.getUnicodePropertyResolver(), string.value(), Locale.ROOT));
    }

    /**
     * String.prototype.toString() ES2020 21.1.3.23
     */
    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg.asStringWithDownCast().map(jsString -> (JSValue) jsString)
                .orElseGet(() -> context.throwTypeError("String.prototype.toString requires that 'this' be a String"));
    }

    private static JSString toStringCheckObject(JSContext context, JSValue value, String method) {
        if (value.isNullOrUndefined()) {
            throwNullReceiver(context, method);
            return JSString.EMPTY;
        }
        return JSTypeConversions.toString(context, value);
    }

    /**
     * String.prototype.toUpperCase() ES2020 21.1.3.24
     */
    public static JSValue toUpperCase(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString string = toStringCheckObject(context, thisArg, "toUpperCase");
        return new JSString(
                UnicodeCaseMapping.upper(context.getUnicodePropertyResolver(), string.value(), Locale.ROOT));
    }

    /**
     * String.prototype.toWellFormed() Returns a string where all unpaired surrogates are replaced with U+FFFD
     * (replacement character).
     */
    public static JSValue toWellFormed(JSContext context, JSValue thisArg, JSValue[] args) {
        JSString string = toStringCheckObject(context, thisArg, "toWellFormed");
        String text = string.value();

        // Check if string is already well-formed
        int firstInvalid = findInvalidCodePoint(text);
        if (firstInvalid < 0) {
            // Already well-formed, return original string
            return string;
        }

        // Replace unpaired surrogates with U+FFFD
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            context.checkExecutionInterrupt();
            char character = text.charAt(i);

            if (Character.isSurrogate(character)) {
                if (Character.isHighSurrogate(character) && i + 1 < text.length()
                        && Character.isLowSurrogate(text.charAt(i + 1))) {
                    // Valid surrogate pair
                    result.append(character);
                    result.append(text.charAt(i + 1));
                    i++;
                } else {
                    // Unpaired surrogate, replace with replacement character
                    result.append('\uFFFD');
                }
            } else {
                result.append(character);
            }
        }

        return new JSString(result.toString());
    }

    /**
     * String.prototype.trim() ES2020 21.1.3.26
     */
    public static JSValue trim(JSContext context, JSValue thisArg, JSValue[] args) {
        return trimString(context, thisArg, true, true);
    }

    /**
     * String.prototype.trimEnd() / trimRight() ES2020 21.1.3.28
     */
    public static JSValue trimEnd(JSContext context, JSValue thisArg, JSValue[] args) {
        return trimString(context, thisArg, false, true);
    }

    /**
     * String.prototype.trimStart() / trimLeft() ES2020 21.1.3.27
     */
    public static JSValue trimStart(JSContext context, JSValue thisArg, JSValue[] args) {
        return trimString(context, thisArg, true, false);
    }

    private static JSValue trimString(JSContext context, JSValue thisArg, boolean leading, boolean trailing) {
        JSString string = toStringCheckObject(context, thisArg, leading ? trailing ? "trim" : "trimLeft" : "trimRight");
        String text = string.value();
        int start = 0;
        int end = text.length();
        while (leading && start < end && JSTypeConversions.isEcmaWhitespace(text.charAt(start))) {
            context.checkExecutionInterrupt();
            start++;
        }
        while (trailing && end > start && JSTypeConversions.isEcmaWhitespace(text.charAt(end - 1))) {
            context.checkExecutionInterrupt();
            end--;
        }
        return new JSString(text.substring(start, end));
    }

    /**
     * String.prototype.valueOf() ES2020 21.1.3.29
     */
    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg.asStringWithDownCast().map(jsString -> (JSValue) jsString)
                .orElseGet(() -> context.throwTypeError("String.prototype.valueOf requires that 'this' be a String"));
    }

    /** The string indexing methods share receiver and index conversion, but differ in their result. */
    public enum CharacterAt implements JSNativeCallback.Pure {
        AT("at"),
        CHARACTER("charAt"),
        CODE_POINT("codePointAt"),
        CODE_UNIT("charCodeAt");

        private final String methodName;

        CharacterAt(String methodName) {
            this.methodName = methodName;
        }

        public JSValue apply(String value, long position) {
            if (this == AT && position < 0) {
                position += value.length();
            }
            if (position < 0 || position >= value.length()) {
                return switch (this) {
                    case CHARACTER -> JSString.EMPTY;
                    case CODE_UNIT -> JSNumber.of(Double.NaN);
                    case AT, CODE_POINT -> JSUndefined.INSTANCE;
                };
            }
            int index = (int) position;
            return switch (this) {
                case AT, CHARACTER -> JSString.of(value.charAt(index));
                case CODE_UNIT -> JSNumber.of(value.charAt(index));
                case CODE_POINT -> JSNumber.of(value.codePointAt(index));
            };
        }

        @Override
        public DoubleUnaryOperator bindNumber(JSValue receiver, int arity) {
            if (this != CODE_UNIT || arity != 1 || !(receiver instanceof JSString string)) {
                return null;
            }
            return new DoubleUnaryOperator() {
                private String text;

                @Override
                public double applyAsDouble(double argument) {
                    // Flatten only after the native interrupt check. ToIntegerOrInfinity maps NaN to zero.
                    if (text == null) {
                        text = string.value();
                    }
                    int index = (int) argument;
                    return index >= 0 && index < text.length() ? text.charAt(index) : Double.NaN;
                }
            };
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            JSString value = toStringCheckObject(context, thisArg, methodName);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            long position = integerArgument(context, args, 0, 0);
            return context.hasPendingException() ? context.getPendingException() : apply(value.value(), position);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            return receiver instanceof JSString string ? apply(string.value(), arity > 0 ? (long) first : 0) : null;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return receiver instanceof JSString string && first instanceof JSNumber index
                    ? apply(string.value(), (long) index.value())
                    : null;
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!(receiver instanceof JSString string) || !(first instanceof JSNumber index)) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            return apply(string.value(), (long) index.value());
        }
    }

    /**
     * The methods that take a regular expression or a string to search for. With a regular expression that has the
     * protocol of the realm, they run no script unless there is a function to call. Their only effect is the record of
     * the last match then, as long as {@code lastIndex} is zero already.
     */
    public enum Matching implements JSNativeCallback.Recording {
        MATCH(StringPrototype::match) {
            @Override
            JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option) {
                return RegExpMatching.match(context, regexp, subject);
            }

            @Override
            boolean isFree(JSRegExp regexp) {
                return regexp.isGlobal() ? startsAtZero(regexp) : !regexp.isSticky();
            }
        },
        MATCH_ALL(StringPrototype::matchAll) {
            @Override
            boolean accepts(JSRegExp regexp, JSValue option) {
                return regexp.isGlobal();
            }

            @Override
            JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option) {
                return RegExpMatching.matchAll(context, regexp, subject);
            }
        },
        REPLACE(StringPrototype::replace) {
            @Override
            boolean accepts(JSRegExp regexp, JSValue option) {
                return option instanceof JSString && (regexp.isGlobal() || !regexp.isSticky());
            }

            @Override
            JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option) {
                return RegExpMatching.replace(context, regexp, subject, option);
            }

            @Override
            JSValue applyText(JSContext context, JSString subject, JSString search, JSValue option) {
                return option instanceof JSString template
                        ? replaceMatches(context, subject, search.value(), null, template.value(), false)
                        : null;
            }

            @Override
            boolean isFree(JSRegExp regexp) {
                return !regexp.isGlobal() || startsAtZero(regexp);
            }
        },
        REPLACE_ALL(StringPrototype::replaceAll) {
            @Override
            boolean accepts(JSRegExp regexp, JSValue option) {
                return option instanceof JSString && regexp.isGlobal();
            }

            @Override
            JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option) {
                return RegExpMatching.replace(context, regexp, subject, option);
            }

            @Override
            JSValue applyText(JSContext context, JSString subject, JSString search, JSValue option) {
                return option instanceof JSString template
                        ? replaceMatches(context, subject, search.value(), null, template.value(), true)
                        : null;
            }

            @Override
            boolean isFree(JSRegExp regexp) {
                return startsAtZero(regexp);
            }
        },
        SEARCH(StringPrototype::search) {
            @Override
            JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option) {
                return RegExpMatching.search(context, regexp, subject);
            }
        },
        SPLIT(StringPrototype::split) {
            @Override
            boolean accepts(JSRegExp regexp, JSValue option) {
                return (option instanceof JSUndefined || option instanceof JSNumber) && !regexp.isSticky();
            }

            @Override
            JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option) {
                return RegExpMatching.split(context, regexp, subject,
                        option instanceof JSUndefined
                                ? RegExpMatching.MAX_PARTS
                                : JSTypeConversions.toUint32(context, option));
            }

            @Override
            JSValue applyText(JSContext context, JSString subject, JSString search, JSValue option) {
                return option instanceof JSUndefined
                        ? splitText(context, subject, search, RegExpMatching.MAX_PARTS)
                        : null;
            }
        };

        /** What the method does with other arguments. */
        private final Primitive ordinary;

        Matching(JSNativeCallback ordinary) {
            this.ordinary = new Primitive(ordinary, JSString.class);
        }

        /**
         * Whether the method can match a regular expression with its second argument, which is undefined if missing.
         */
        boolean accepts(JSRegExp regexp, JSValue option) {
            return true;
        }

        abstract JSValue apply(JSContext context, JSRegExp regexp, JSString subject, JSValue option);

        /** Search for a text. Return null if the arguments need a conversion, or if the method does something else. */
        JSValue applyText(JSContext context, JSString subject, JSString search, JSValue option) {
            return null;
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return ordinary.call(context, thisArg, args);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!(receiver instanceof JSString subject)) {
                return null;
            }
            JSRegExp regexp = first instanceof JSRegExp pattern ? pattern : null;
            if (regexp != null
                    && (!accepts(regexp, second) || !isFree(regexp) || !context.hasIntrinsicRegExpProtocol(regexp))) {
                return null;
            }
            JSValue lastIndex = regexp == null ? null : regexp.getLastIndexValue();
            JSValue result = null;
            try {
                if (regexp != null) {
                    result = apply(context, regexp, subject, second);
                } else if (first instanceof JSString search) {
                    result = applyText(context, subject, search, second);
                }
            } catch (JSErrorException | StackOverflowError e) {
                // The ordinary call meets the same error, and reports it to the script.
                result = null;
            }
            if (context.hasPendingException()) {
                context.clearPendingException();
                result = null;
            }
            if (result == null && regexp != null) {
                regexp.updateLastIndex(lastIndex);
            }
            // A pattern that is a string becomes a regular expression, whose methods a script can replace.
            return result != null || regexp != null || this != REPLACE && this != REPLACE_ALL && this != SPLIT
                    ? result
                    : ordinary.evaluate(context, receiver, arity, first, second);
        }

        /** Whether the match leaves {@code lastIndex} as it is. */
        boolean isFree(JSRegExp regexp) {
            return true;
        }

        @Override
        public JSValue sample(JSContext context, JSValue receiver, JSValue first, JSValue second) {
            if (first == null || second == null) {
                return null;
            }
            RegExpLegacyStatics.Match match = context.getRegExpLegacyStatics().getMatch();
            try {
                return evaluate(context, receiver, 2, first, second);
            } finally {
                context.getRegExpLegacyStatics().setMatch(match);
            }
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!(first instanceof JSRegExp regexp)) {
                return Recording.super.tryCall(context, receiver, arity, first, second);
            }
            if (this == MATCH_ALL) {
                context.getVirtualMachine().checkExecutionInterrupt();
            }
            return receiver instanceof JSString subject && accepts(regexp, second)
                    && context.hasIntrinsicRegExpProtocol(regexp) ? apply(context, regexp, subject, second) : null;
        }

        /** Whether {@code lastIndex} is positive zero, which it has after a search for all matches as well. */
        private static boolean startsAtZero(JSRegExp regexp) {
            return regexp.getLastIndexValue() instanceof JSNumber number
                    && Double.doubleToRawLongBits(number.value()) == 0;
        }
    }

    /**
     * The methods that copy a range of a string share receiver and index conversion, but differ in how the two numbers
     * select the range.
     */
    public enum Range implements JSNativeCallback.Pure {
        SLICE("slice"),
        SUBSTR("substr"),
        SUBSTRING("substring");

        private final String methodName;

        Range(String methodName) {
            this.methodName = methodName;
        }

        /** The operands are the results of ToIntegerOrInfinity. A missing second operand is the length. */
        private JSString apply(JSString value, long first, long second) {
            int length = value.length();
            int start = stringIndex(first, length, this != SUBSTRING);
            if (this == SUBSTR) {
                return value.substring(start, start + (int) Math.max(0, Math.min(second, length - start)));
            }
            int end = stringIndex(second, length, this == SLICE);
            return this == SUBSTRING && end < start ? value.substring(end, start) : value.substring(start, end);
        }

        /**
         * Bounds for a temporary substring in a compiled loop. Compute the offset and count directly, keeping the
         * ordinary path in {@link #apply} on the two indices that {@link JSString#substring} takes. The high word is
         * the offset into the original string and the low word is the count. A whole string starts at zero, so its
         * length alone describes it.
         */
        public long bounds(long parent, long first, long second) {
            int length = (int) parent;
            int start = stringIndex(first, length, this != SUBSTRING);
            int count = this == SUBSTR
                    ? stringIndex(second, length - start, false)
                    : stringIndex(second, length, this == SLICE) - start;
            if (this == SUBSTRING && count < 0) {
                start += count;
                count = -count;
            }
            return ((parent >>> 32) + start) << 32 | Math.max(0, count);
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            JSString value = toStringCheckObject(context, thisArg, methodName);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            long first = integerArgument(context, args, 0, 0);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            long second = integerArgument(context, args, 1, value.length());
            return context.hasPendingException() ? context.getPendingException() : apply(value, first, second);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            return receiver instanceof JSString string
                    ? apply(string, arity > 0 ? (long) first : 0, arity > 1 ? (long) second : string.length())
                    : null;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            // An undefined operand is a missing argument, whatever the arity.
            if (!(receiver instanceof JSString string) || !(first instanceof JSNumber || first instanceof JSUndefined)
                    || !(second instanceof JSNumber || second instanceof JSUndefined)) {
                return null;
            }
            return apply(string, first instanceof JSNumber start ? (long) start.value() : 0,
                    second instanceof JSNumber end ? (long) end.value() : string.length());
        }
    }

    private enum SearchMode {
        INCLUDES("includes"),
        PREFIX("startsWith"),
        SUFFIX("endsWith");

        private final String methodName;

        SearchMode(String methodName) {
            this.methodName = methodName;
        }
    }
}
