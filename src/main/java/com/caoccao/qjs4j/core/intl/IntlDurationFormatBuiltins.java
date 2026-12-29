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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.error.BuiltinErrors;

import com.caoccao.qjs4j.core.*;

import java.util.*;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.createPartObject;

/** Intl.DurationFormat construction and prototype methods. */
public final class IntlDurationFormatBuiltins {
    private IntlDurationFormatBuiltins() {
    }

    /**
     * Intl.DurationFormat constructor.
     */
    static JSValue createDurationFormat(JSContext context, JSObject prototype, JSValue[] args, String service) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "DurationFormat");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        JSValue optionsArgument = JSValue.argumentOrUndefined(args, 1);
        IntlOptions options = IntlOptions.require(context, optionsArgument, service);
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        String numberingSystemOption = options.numberingSystem();
        String style = options.choice(JSPropertyKey.STYLE, "short", "long", "short", "narrow", "digital");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        IntlFormatOptions.NumberingLocale numbering = IntlFormatOptions.NumberingLocale.resolve(constructor.locale(),
                numberingSystemOption);
        // V8 names the constructor in the errors of these options, whatever the caller is.
        options = new IntlOptions(context, options.object(), "Intl.DurationFormat");

        // Process unit options
        String previousStyle = null;
        String[] unitStyles = new String[JSIntlDurationFormat.UNIT_NAMES.size()];
        String[] unitDisplays = new String[JSIntlDurationFormat.UNIT_NAMES.size()];

        for (int i = 0; i < JSIntlDurationFormat.UNIT_NAMES.size(); i++) {
            String unitName = JSIntlDurationFormat.UNIT_NAMES.get(i);

            // GetDurationUnitOptions: the style is validated before the display is read.
            String unitStyle = options.choice(JSPropertyKey.fromString(unitName), null,
                    JSIntlDurationFormat.getValidStylesForUnit(i));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            boolean subsecondUnit = i >= 7;
            boolean previousNumeric = JSIntlDurationFormat.isNumericStyle(previousStyle);
            String displayDefault = "always";
            if (unitStyle == null) {
                if ("digital".equals(style)) {
                    unitStyle = JSIntlDurationFormat.getDigitalDefault(i);
                    if (i < 4 || subsecondUnit) {
                        displayDefault = "auto";
                    }
                } else if (previousNumeric) {
                    unitStyle = "numeric";
                    if (!"minutes".equals(unitName) && !"seconds".equals(unitName)) {
                        displayDefault = "auto";
                    }
                } else {
                    unitStyle = style;
                    displayDefault = "auto";
                }
            }
            // A numeric sub-second unit is the spec's "fractional" style: it is folded into the unit before it.
            boolean fractional = subsecondUnit && "numeric".equals(unitStyle);
            if (fractional) {
                displayDefault = "auto";
            }
            String display = options.choice(JSPropertyKey.fromString(unitName + "Display"), displayDefault, "auto",
                    "always");
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            // ValidateDurationUnitStyle
            if (fractional && "always".equals(display)
                    || previousNumeric && !JSIntlDurationFormat.isNumericStyle(unitStyle)) {
                return context.throwRangeError("Invalid object : " + JSCall.describeValue(options.object()));
            }
            if (previousNumeric && ("minutes".equals(unitName) || "seconds".equals(unitName))) {
                unitStyle = "2-digit";
            }

            unitStyles[i] = unitStyle;
            unitDisplays[i] = display;
            if (i >= 4) {
                previousStyle = unitStyle;
            }
        }

        Integer fractionalDigits = options.integer(JSPropertyKey.FRACTIONAL_DIGITS, 0, 9);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        JSIntlDurationFormat durationFormat = new JSIntlDurationFormat(context, numbering.locale(),
                numbering.numberingSystem(), style, unitStyles, unitDisplays, fractionalDigits);
        return constructor.finish(durationFormat);
    }

    /**
     * Intl.DurationFormat.prototype.format(duration)
     */
    public static JSValue format(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDuration(context, thisArg, args, false);
    }

    private static JSValue formatDuration(JSContext context, JSValue thisArg, JSValue[] args, boolean partsRequested) {
        if (!(thisArg instanceof JSIntlDurationFormat durationFormat)) {
            String method = partsRequested ? "formatToParts" : "format";
            return BuiltinErrors.incompatibleReceiver(context, "Intl.DurationFormat.prototype." + method, thisArg);
        }

        Map<String, Double> durationRecord = JSIntlDurationFormat.toDurationRecord(context,
                JSValue.argumentOrUndefined(args, 0));
        if (durationRecord == null) {
            return JSUndefined.INSTANCE;
        }

        if (!partsRequested) {
            return new JSString(durationFormat.formatDuration(durationRecord));
        }
        List<JSIntlDurationFormat.FormatPart> parts = durationFormat.partitionDurationFormatPattern(durationRecord);
        JSArray result = context.createJSArray();
        for (int i = 0; i < parts.size(); i++) {
            JSIntlDurationFormat.FormatPart part = parts.get(i);
            JSObject partObject = createPartObject(context, part.type(), part.value());
            if (part.unit() != null) {
                partObject.createDataProperty(JSPropertyKey.UNIT, new JSString(part.unit()));
            }
            result.set(i, partObject);
        }
        return result;
    }

    /**
     * Intl.DurationFormat.prototype.formatToParts(duration)
     */
    public static JSValue formatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDuration(context, thisArg, args, true);
    }

    /**
     * Intl.DurationFormat.prototype.resolvedOptions()
     */
    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlDurationFormat.class, "DurationFormat");
    }
}
