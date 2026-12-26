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

package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;

/** Overflows the stack before the JVM has run any other code for errors, for {@link StackOverflowTest}. */
public final class StackOverflowProbe {
    private StackOverflowProbe() {
    }

    public static void main(String[] args) {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            context.eval(
                    """
                            class A {
                              constructor(nested) { if (nested) { new A(true); } }
                              method() { this.method(); }
                              static create() { A.create(); }
                            }
                            function f() { f(); }
                            function run(g) { try { g(); } catch (e) { return e.stack.split('\\n')[1].trim().split(' (')[0]; } }""");
            System.out.println(context.eval("run(() => new A().method())"));
            System.out.println(context.eval("run(() => new A(true))"));
            System.out.println(context.eval("run(() => A.create())"));
            System.out.println(context.eval("run(f)"));
            System.out.println(context
                    .eval("""
                            let name;
                            try { (function g() { Promise.resolve([1]).then(String); eval('g()'); })(); } catch (e) { name = e.name; }
                            name"""));
        }
    }
}
