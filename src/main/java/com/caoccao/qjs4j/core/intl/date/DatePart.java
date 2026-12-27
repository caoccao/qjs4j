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

/**
 * A part of a formatted date or range.
 *
 * @param type
 *            the type as ECMA-402 names it
 * @param value
 *            the text
 * @param source
 *            the date of a range that the part is from: startRange, endRange or shared, or null without a range
 */
public record DatePart(String type, String value, String source) {
    static final String END = "endRange";
    static final String LITERAL = "literal";
    /** The source of what both dates of a range have in common. */
    public static final String SHARED = "shared";
    static final String START = "startRange";
}
