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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** {@code Intl.PluralRules} finds the category of the number that a formatter with the same options would show. */
public class PluralRulesRoundingTest extends BaseJavetTest {
    @Test
    public void testCategoriesOfRoundedNumbers() {
        assertStringWithJavet(
                """
                        (() => {
                          const results = [];
                          const numbers = [0, 1, -1, 1.04, 1.05, 1.5, -1.5, 1.96, 2.5, 0.5, 5, 21, 99.5, 101, 1000, 1234, 999999, 1e6, 2e6];
                          for (const locale of ["en", "ru", "ar", "fr", "es", "pl", "lv", "da", "de"]) {
                            for (const options of [
                              { roundingMode: "floor", maximumFractionDigits: 0 },
                              { roundingMode: "ceil", maximumFractionDigits: 1 },
                              { roundingMode: "halfEven", maximumFractionDigits: 0 },
                              { roundingIncrement: 5, minimumFractionDigits: 1, maximumFractionDigits: 1 },
                              { roundingIncrement: 50, maximumFractionDigits: 0 },
                              { roundingPriority: "morePrecision", maximumSignificantDigits: 2, maximumFractionDigits: 1 },
                              { roundingPriority: "lessPrecision", maximumSignificantDigits: 2, maximumFractionDigits: 1 },
                              { trailingZeroDisplay: "stripIfInteger", minimumFractionDigits: 2 },
                              { notation: "compact", compactDisplay: "long" },
                              { notation: "compact", roundingMode: "floor" },
                              { notation: "scientific", maximumFractionDigits: 0 },
                            ]) {
                              const rules = new Intl.PluralRules(locale, options);
                              results.push(numbers.map((number) => rules.select(number)).join(), rules.selectRange(1, 1.99));
                            }
                          }
                          return JSON.stringify(results);
                        })()""");
    }

    @Test
    public void testResolvedOptions() {
        assertStringWithJavet("JSON.stringify(new Intl.PluralRules('en').resolvedOptions())", """
                JSON.stringify(new Intl.PluralRules("fr", {
                  type: "ordinal", minimumIntegerDigits: 2, minimumFractionDigits: 2, maximumFractionDigits: 2,
                  roundingIncrement: 25, roundingMode: "trunc", trailingZeroDisplay: "stripIfInteger",
                }).resolvedOptions())""", """
                JSON.stringify(new Intl.PluralRules("de", {
                  notation: "compact", compactDisplay: "long", maximumFractionDigits: 1,
                }).resolvedOptions())""",
                "JSON.stringify(new Intl.PluralRules('en', { maximumSignificantDigits: 3 }).resolvedOptions())");
        // V8 leaves out the fraction digits, which ECMA-402 has whenever they matter.
        assertEvalText(
                """
                        (() => {
                          const { minimumFractionDigits, maximumFractionDigits, minimumSignificantDigits, maximumSignificantDigits,
                            roundingPriority } = new Intl.PluralRules("en", {
                            roundingPriority: "morePrecision", maximumFractionDigits: 1, maximumSignificantDigits: 4,
                          }).resolvedOptions();
                          return [minimumFractionDigits, maximumFractionDigits, minimumSignificantDigits, maximumSignificantDigits,
                            roundingPriority].join();
                        })()""",
                "0,1,1,4,morePrecision");
    }
}
