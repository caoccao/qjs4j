/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl.date;

import java.util.Set;
import java.util.TreeSet;

/**
 * The kinds of values that Intl.DateTimeFormat formats. A Temporal object only has some of the fields of a date, so the
 * format for it leaves out the others.
 */
public enum DateKind {
    /** A Temporal.Instant. */
    INSTANT("EcGyrUMLdhHkKjmsBbaS", "yMdjms"),
    /** A number or a Date. */
    NUMBER("", ""),
    /** A Temporal.PlainDate. */
    PLAIN_DATE("EcGyrUMLd", "yMd"),
    /** A Temporal.PlainDateTime. */
    PLAIN_DATE_TIME("EcGyrUMLdhHkKjmsBbaS", "yMdjms"),
    /** A Temporal.PlainMonthDay. */
    PLAIN_MONTH_DAY("MLd", "Md"),
    /** A Temporal.PlainTime. */
    PLAIN_TIME("hHkKjmsBbaS", "jms"),
    /** A Temporal.PlainYearMonth. */
    PLAIN_YEAR_MONTH("GyrUML", "yM"),
    /** A Temporal.ZonedDateTime, which has a time zone of its own and is not formatted. */
    ZONED_DATE_TIME("", "");

    /** The fields that a format gets if a script asks for none. */
    private final String defaults;
    /** The fields that the value has. */
    private final String fields;

    DateKind(String fields, String defaults) {
        this.fields = fields;
        this.defaults = defaults;
    }

    /** Whether the value is a time in no particular time zone. */
    public boolean isPlain() {
        return this != NUMBER && this != INSTANT;
    }

    /**
     * The skeleton of the format for a value of this kind: GetDateTimeFormat and AdjustDateTimeStyleFormat of ECMA-402.
     *
     * @param settings
     *            the settings of the format
     * @param skeleton
     *            the skeleton of the format for a number
     * @return the skeleton, which is empty if the format has none of the fields of the value
     */
    public String skeleton(DateFormatSettings settings, String skeleton) {
        if (this == NUMBER || this == INSTANT && settings.hasStyle()) {
            return skeleton;
        }
        if (settings.hasStyle()) {
            return filter(skeleton, fields);
        }
        String options = filter(skeleton, settings.components());
        StringBuilder result = new StringBuilder(this == INSTANT
                ? options
                : (fields.indexOf('G') >= 0 ? filter(options, "G") : "")
                        + (fields.indexOf('h') >= 0 ? filter(options, "hHkK") : ""));
        Set<Character> missing = new TreeSet<>();
        for (int index = 0; index < defaults.length(); index++) {
            missing.add(defaults.charAt(index));
        }
        boolean needsDefaults = true;
        for (String token : DateSkeleton.tokens(options)) {
            char letter = token.charAt(0);
            if (fields.indexOf(letter) >= 0) {
                missing.remove(letter);
                missing.remove(equivalent(letter));
                for (int index = result.indexOf(token.substring(0, 1)); index >= 0; index = result
                        .indexOf(token.substring(0, 1))) {
                    result.deleteCharAt(index);
                }
                result.append(token);
                // An era alone does not keep the defaults away.
                needsDefaults &= letter == 'G';
            }
        }
        if (needsDefaults) {
            if (this != INSTANT && settings.hasFields()) {
                return "";
            }
            missing.forEach(result::append);
            if (this == INSTANT && settings.zoned() && filter(result.toString(), "zOv").isEmpty()) {
                result.append('z');
            }
        }
        return result.toString();
    }

    /** The letter that a skeleton can have in place of another one. */
    private static char equivalent(char letter) {
        return switch (letter) {
            case 'L' -> 'M';
            case 'h', 'H', 'k', 'K' -> 'j';
            case 'r', 'U' -> 'y';
            default -> '\0';
        };
    }

    private static String filter(String skeleton, String letters) {
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < skeleton.length(); index++) {
            if (letters.indexOf(skeleton.charAt(index)) >= 0) {
                result.append(skeleton.charAt(index));
            }
        }
        return result.toString();
    }
}
