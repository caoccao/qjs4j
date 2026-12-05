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
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;

public class Tutorial06SettleAPromise {
    public static void main(String[] args) {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            JSPromise receipt = context.eval("""
                    const ticket = Promise.withResolvers();
                    ticket.promise.then(cents => 'Paid ' + cents + ' cents');
                    """).asPromise().orElseThrow();
            System.out.println("Before payment = " + receipt.getState());

            JSFunction resolve = context.eval("ticket.resolve").asFunction().orElseThrow();
            resolve.call(context, JSUndefined.INSTANCE, JSNumber.of(450));
            System.out.println("Before processing jobs = " + receipt.getState());
            context.processMicrotasks();
            System.out.println("After processing jobs = " + receipt.getState());
            System.out.println(receipt.getResult());
        }
    }
}
