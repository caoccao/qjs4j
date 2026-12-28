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

/** Calls of {@code Intl.NumberFormat} and {@code Intl.DateTimeFormat} on existing objects, without {@code new}. */
public class LegacyFormatConstructorTest extends BaseJavetTest {
    @Test
    public void testErrors() {
        assertErrorWithJavet("Object.create(Intl.NumberFormat.prototype).format",
                "Object.create(Intl.DateTimeFormat.prototype).resolvedOptions()",
                "Intl.NumberFormat.call(Object.freeze(Object.create(Intl.NumberFormat.prototype)))", """
                        (() => {
                          const receiver = Object.create(Intl.DateTimeFormat.prototype);
                          Intl.DateTimeFormat.call(receiver);
                          Intl.DateTimeFormat.call(receiver);
                        })()""", """
                        (() => {
                          const receiver = Object.create(Intl.NumberFormat.prototype);
                          Intl.NumberFormat.call(receiver, "en");
                          return receiver.formatToParts(1);
                        })()""", """
                        (() => {
                          const prototype = Intl.NumberFormat.prototype;
                          const receiver = new Proxy(Object.create(prototype), { defineProperty: () => false });
                          Intl.NumberFormat.call(receiver);
                        })()""", """
                        (() => {
                          const receiver = new Proxy(Object.create(Intl.NumberFormat.prototype), {
                            getPrototypeOf() { throw new EvalError("prototype"); },
                          });
                          Intl.NumberFormat.call(receiver);
                        })()""", """
                        (() => {
                          const receiver = Object.create(Intl.NumberFormat.prototype);
                          Intl.NumberFormat.call(receiver);
                          const [key] = Object.getOwnPropertySymbols(receiver);
                          return Object.create(Intl.NumberFormat.prototype, { [key]: { value: {} } }).format;
                        })()""");
    }

    @Test
    public void testFormattersOfReceivers() {
        assertStringWithJavet("""
                (() => {
                  const results = [];
                  const constructors = [[Intl.NumberFormat, {}, 1234.5], [Intl.DateTimeFormat, { timeZone: "UTC" }, 0]];
                  for (const [constructor, options, value] of constructors) {
                    const receiver = Object.create(constructor.prototype);
                    results.push(constructor.call(receiver, "de", options) === receiver);
                    results.push(receiver.format(value), receiver.format === receiver.format);
                    results.push(receiver.resolvedOptions());
                    const [key, ...others] = Object.getOwnPropertySymbols(receiver);
                    const { value: formatter, ...attributes } = Object.getOwnPropertyDescriptor(receiver, key);
                    results.push(key.toString(), others.length, formatter instanceof constructor, attributes);
                    // An instance of the constructor keeps its own formatter.
                    const instance = new constructor("de", options);
                    results.push(constructor.call(instance, "en", options) === instance, instance.format(value));
                  }
                  return JSON.stringify(results);
                })()""");
    }

    @Test
    public void testOtherReceivers() {
        assertStringWithJavet("""
                (() => {
                  const results = [];
                  for (const constructor of [Intl.NumberFormat, Intl.DateTimeFormat, Intl.Collator]) {
                    for (const receiver of [undefined, null, 1, "text", {}, Intl, constructor.prototype]) {
                      const result = constructor.call(receiver);
                      results.push(result === receiver, result instanceof constructor);
                    }
                  }
                  const collator = Object.create(Intl.Collator.prototype);
                  results.push(Intl.Collator.call(collator) === collator);
                  return results.join();
                })()""");
    }
}
