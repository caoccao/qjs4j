/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.tutorials;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.JSFunction;

public class Tutorial03CallJavaScriptFunctions {
    public static void main(String[] args) {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            JSFunction subtotal = context.eval("(unitPrice, cups) => unitPrice * cups").asFunction().orElseThrow();
            JSValue total = subtotal.call(context, JSUndefined.INSTANCE, JSNumber.of(225), JSNumber.of(2));
            System.out.println("Two teas = " + total);

            JSObject tea = context.eval("""
                    ({
                      unitPrice: 225,
                      subtotal(cups) { return this.unitPrice * cups; }
                    })
                    """).asObject().orElseThrow();
            JSFunction priceTea = tea.get("subtotal").asFunction().orElseThrow();
            System.out.println("Three teas = " + priceTea.call(context, tea, JSNumber.of(3)));
        }
    }
}
