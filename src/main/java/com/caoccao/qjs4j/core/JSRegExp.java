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

import com.caoccao.qjs4j.core.regexp.RegExpCompilationCache;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.utils.regexp.RegExpBytecode;
import com.caoccao.qjs4j.utils.regexp.RegExpCompiler;
import com.caoccao.qjs4j.utils.regexp.RegExpEngine;
import com.caoccao.qjs4j.utils.regexp.RegExpFlags;

/**
 * Represents a JavaScript RegExp object. Uses QuickJS-based regex compiler and execution engine.
 */
public final class JSRegExp extends JSObject implements RegExpFlags {
    private static final int LAST_INDEX_OFFSET = 0;
    public static final String NAME = "RegExp";
    /** The pattern and what has been made of it, which objects with the same source and flags share. */
    private RegExpCompilationCache.Entry compiled;
    private boolean legacyFeatures = true;

    /** Create a RegExp with a pattern that has been compiled. */
    private JSRegExp(JSContext context, JSObject prototype, RegExpCompilationCache.Entry compiled) {
        // lastIndex is an own data property that is writable, but neither enumerable nor configurable.
        super(context, prototype, context.getRegExpShape(), new JSValue[]{JSNumber.of(0)});
        this.compiled = compiled;
    }

    /**
     * Create a RegExp with pattern and flags.
     */
    public JSRegExp(JSContext context, String pattern, String flags) {
        this(context, null, compile(context, pattern, flags));
    }

    /**
     * Create another object with the same pattern and flags, whose {@code lastIndex} is zero.
     *
     * @param prototype
     *            the prototype of the new object
     */
    public JSRegExp copy(JSContext context, JSObject prototype) {
        return new JSRegExp(context, prototype, compiled);
    }

    /** Mark an object constructed with another {@code new.target}; see {@link #hasLegacyFeatures()}. */
    public void disableLegacyFeatures() {
        legacyFeatures = false;
    }

    @Override
    public int flags() {
        return compiled.bytecode().flags();
    }

    /**
     * Get the bytecode for this regex.
     */
    public RegExpBytecode getBytecode() {
        return compiled.bytecode();
    }

    /** The pattern and what has been made of it, which another object can share. */
    public RegExpCompilationCache.Entry getCompiled() {
        return compiled;
    }

    /**
     * Get the execution engine.
     */
    public RegExpEngine getEngine() {
        return compiled.engine();
    }

    /**
     * Get the flags string.
     */
    public String getFlags() {
        return compiled.flags();
    }

    /**
     * Get lastIndex property.
     */
    public int getLastIndex() {
        JSValue lastIndexValue = get("lastIndex");
        if (lastIndexValue instanceof JSNumber number) {
            return (int) number.value();
        }
        return 0;
    }

    /**
     * What the {@code lastIndex} property holds. A regular expression has it as its first property and never loses it,
     * and no getter can take its place.
     */
    public JSValue getLastIndexValue() {
        return propertyValues[LAST_INDEX_OFFSET];
    }

    /**
     * Get the pattern string.
     */
    public String getPattern() {
        return compiled.pattern();
    }

    /**
     * Whether {@code RegExp.prototype.compile} accepts the object: only one that {@code RegExp} itself constructed, not
     * a subclass (the proposal for the legacy features of regular expressions, which Test262 follows).
     */
    public boolean hasLegacyFeatures() {
        return legacyFeatures;
    }

    /**
     * Whether the object only has the property that it was created with, which can still change, and its value is a
     * number. A method that reads or writes {@code lastIndex} does nothing else then.
     */
    public boolean hasOnlyLastIndex() {
        return shape == context.getRegExpShape() && propertyValues[LAST_INDEX_OFFSET] instanceof JSNumber;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Check if unicodeSets flag is set.
     */
    public boolean isUnicodeSets() {
        return compiled.bytecode().hasUnicodeSets();
    }

    /**
     * Reinitialize this RegExp in-place (AnnexB RegExp.prototype.compile).
     */
    public void reinitialize(String pattern, String flags) {
        // An invalid pattern leaves the object as it is.
        compiled = compile(getContext(), pattern, flags);
        // The caller resets lastIndex after compilation since that property can be non-writable.
    }

    /**
     * Set lastIndex property.
     */
    public void setLastIndex(int index) {
        set("lastIndex", JSNumber.of(index));
    }

    @Override
    public String toString() {
        return "JSRegExp[/" + getPattern() + "/" + getFlags() + "]";
    }

    /** Set {@code lastIndex} of an object that {@linkplain #hasOnlyLastIndex() has no other property}. */
    public void updateLastIndex(int index) {
        updateLastIndex(JSNumber.of(index));
    }

    /** Set {@code lastIndex} of an object that {@linkplain #hasOnlyLastIndex() has no other property}. */
    public void updateLastIndex(JSValue index) {
        propertyValues[LAST_INDEX_OFFSET] = index;
    }

    private static RegExpCompilationCache.Entry compile(JSContext context, String pattern, String flags) {
        return context.getRegExpCompilationCache().compile(pattern != null ? pattern : "", flags != null ? flags : "");
    }

    public static JSValue create(JSContext context, JSValue... args) {
        JSValue[] rawArgs = extractRawArgs(context, args);
        return rawArgs == null ? JSUndefined.INSTANCE : createFromRawArgs(context, rawArgs[0], rawArgs[1]);
    }

    /**
     * {@link #create(JSContext, JSValue...)} for a caller that has asked whether the pattern is a regular expression,
     * which reads its {@code Symbol.match}.
     */
    public static JSValue create(JSContext context, JSValue[] args, boolean patternIsRegExp) {
        JSValue[] rawArgs = extractRawArgs(context, args, patternIsRegExp);
        return rawArgs == null ? JSUndefined.INSTANCE : createFromRawArgs(context, rawArgs[0], rawArgs[1]);
    }

    /**
     * ES2024 22.2.3.1 steps 7-10: ToString the raw args and compile the RegExp. Called AFTER RegExpAlloc (prototype
     * resolution).
     */
    public static JSValue createFromRawArgs(JSContext context, JSValue patternValue, JSValue flagsValue) {
        String pattern = "";
        String flags = "";
        if (!(patternValue instanceof JSUndefined)) {
            pattern = JSTypeConversions.toJavaString(context, patternValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
        if (!(flagsValue instanceof JSUndefined)) {
            flags = JSTypeConversions.toJavaString(context, flagsValue);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }

        try {
            return context.createJSRegExp(pattern, flags);
        } catch (RegExpCompiler.RegExpSyntaxException | JSSyntaxErrorException e) {
            return context.throwSyntaxError(describeSyntaxError(pattern, flags, e));
        }
    }

    /**
     * V8's message for a pattern or flags the RegExp constructor rejects:
     * {@code Invalid regular expression: /pattern/flags: reason}, or
     * {@code Invalid flags supplied to RegExp constructor 'flags'}. Both include the flags.
     *
     * @param pattern
     *            the pattern source
     * @param flags
     *            the flags
     * @param failure
     *            the compiler's exception
     * @return the message
     */
    public static String describeSyntaxError(String pattern, String flags, Exception failure) {
        String reason = failure.getMessage();
        if ("Invalid regular expression flags".equals(reason)) {
            return "Invalid flags supplied to RegExp constructor '" + flags + "'";
        }
        return "Invalid regular expression: /" + pattern + "/" + flags + ": " + reason;
    }

    /**
     * ES2024 22.2.3.1 steps 4-5: Extract raw pattern/flags values from arguments. This must be called BEFORE
     * RegExpAlloc (prototype resolution) per spec ordering. Returns [patternValue, flagsValue] as raw JSValues (not yet
     * ToString'd).
     */
    public static JSValue[] extractRawArgs(JSContext context, JSValue[] args) {
        // ES2024 22.2.3.1 step 1: Always call IsRegExp first (may access @@match).
        boolean patternIsRegExp = JSTypeChecking.isRegExp(context, JSValue.argumentOrUndefined(args, 0)) == 1;
        return context.hasPendingException() ? null : extractRawArgs(context, args, patternIsRegExp);
    }

    private static JSValue[] extractRawArgs(JSContext context, JSValue[] args, boolean patternIsRegExp) {
        JSValue patternArg = JSValue.argumentOrUndefined(args, 0);
        JSValue flagsArg = JSValue.argumentOrUndefined(args, 1);
        JSValue patternValue;
        JSValue flagsValue;

        if (patternArg instanceof JSRegExp patternRegExp) {
            // ES2024 22.2.3.1 step 4: pattern has [[RegExpMatcher]] internal slot
            // Use internal slots directly, NOT property getters
            patternValue = new JSString(patternRegExp.getPattern());
            if (flagsArg instanceof JSUndefined) {
                flagsValue = new JSString(patternRegExp.getFlags());
            } else {
                flagsValue = flagsArg;
            }
        } else if (patternIsRegExp) {
            // ES2024 22.2.3.1 step 5: patternIsRegExp but no [[RegExpMatcher]]
            if (!(patternArg instanceof JSObject patternObject)) {
                return context.rejectTypeError("Invalid RegExp pattern");
            }
            patternValue = patternObject.get(JSPropertyKey.fromString("source"));
            if (context.hasPendingException()) {
                return null;
            }
            if (flagsArg instanceof JSUndefined) {
                flagsValue = patternObject.get(JSPropertyKey.fromString("flags"));
                if (context.hasPendingException()) {
                    return null;
                }
            } else {
                flagsValue = flagsArg;
            }
        } else {
            patternValue = patternArg instanceof JSUndefined ? JSString.EMPTY : patternArg;
            flagsValue = flagsArg instanceof JSUndefined ? JSString.EMPTY : flagsArg;
        }

        return new JSValue[]{patternValue, flagsValue};
    }

}
