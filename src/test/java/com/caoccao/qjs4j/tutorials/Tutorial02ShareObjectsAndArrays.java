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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSString;

public class Tutorial02ShareObjectsAndArrays {
    public static void main(String[] args) {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            JSArray drinks = context.createJSArray(new JSString("tea"));
            JSObject order = context.createJSObject();
            order.set("customer", new JSString("Ada"));
            order.set("drinks", drinks);
            context.getGlobalObject().set("order", order);

            System.out.println(context.eval("order.customer + ' ordered ' + order.drinks[0]"));

            context.eval("order.drinks.push('coffee');");
            String secondDrink = drinks.get(1).asString().orElseThrow().value();
            System.out.println("Drinks = " + drinks.getLength());
            System.out.println("Second drink = " + secondDrink);
        }
    }
}
