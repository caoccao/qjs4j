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

package com.caoccao.qjs4j.tutorials;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSString;

import java.util.Map;

public class Tutorial04ExposeAJavaFunction {
    public static void main(String[] args) {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            Map<String, Integer> prices = Map.of("tea", 225, "coffee", 300);
            JSNativeFunction priceOf = new JSNativeFunction(context, "priceOf", 1,
                    (childContext, receiver, arguments) -> {
                        if (arguments.length == 0 || !(arguments[0] instanceof JSString drink)) {
                            return childContext.throwTypeError("Expected a drink name");
                        }
                        Integer price = prices.get(drink.value());
                        if (price == null) {
                            return childContext.throwRangeError("Unknown drink: " + drink.value());
                        }
                        return JSNumber.of(price);
                    });
            context.getGlobalObject().set("priceOf", priceOf);
            System.out.println("Tea and coffee = " + context.eval("priceOf('tea') + priceOf('coffee')"));

            System.out.println(context.eval("""
                    try {
                      priceOf('cocoa');
                    } catch (error) {
                      error.name + ': ' + error.message;
                    }
                    """));
        }
    }
}
