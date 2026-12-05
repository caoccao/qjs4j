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
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.module.JSFileSystemModuleLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class Tutorial07LoadESModules {
    public static void main(String[] args) throws IOException {
        Path root = Path.of("src", "test", "resources", "tutorials").toAbsolutePath();
        Path entry = root.resolve("checkout.mjs");
        JSRuntimeOptions options = new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader(root));
        try (JSRuntime runtime = new JSRuntime(options); JSContext context = runtime.createContext()) {
            JSObject order = context.createJSObject();
            order.set("drink", new JSString("tea"));
            order.set("unitPrice", JSNumber.of(225));
            order.set("cups", JSNumber.of(3));
            context.getGlobalObject().set("order", order);

            context.eval(Files.readString(entry), entry.toString(), true);
            System.out.println(context.getGlobalObject().get("receipt"));
        }
    }
}
