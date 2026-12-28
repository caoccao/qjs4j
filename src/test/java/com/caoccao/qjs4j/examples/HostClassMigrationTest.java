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

package com.caoccao.qjs4j.examples;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The migration the 0.2.0 release notes give for the removed {@code JSClassBuilder} and atom APIs, compiled and run: a
 * host class is a native constructor function with a prototype object, and a property name is a {@link JSPropertyKey}
 * made from its string. The calls are ones 0.1.1 has too, so an embedder can migrate before upgrading.
 */
public class HostClassMigrationTest {
    @Test
    public void testAHostClassFromANativeConstructor() {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            // The constructor: `new Widget(size)` gives the callback the new object as `this`.
            JSNativeFunction widget = new JSNativeFunction(context, "Widget", 1, (childContext, thisArg, args) -> {
                ((JSObject) thisArg).set("size", args.length > 0 ? args[0] : JSUndefined.INSTANCE);
                return JSUndefined.INSTANCE;
            }, true, true);
            // Instance methods live on the prototype, static methods on the constructor.
            JSObject prototype = context.createJSObject();
            prototype.set("area", new JSNativeFunction(context, "area", 0, (childContext, thisArg, args) -> {
                double size = JSTypeConversions.toNumber(childContext, ((JSObject) thisArg).get("size")).value();
                return JSNumber.of(size * size);
            }));
            prototype.defineProperty(JSPropertyKey.CONSTRUCTOR, widget,
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
            widget.defineProperty(JSPropertyKey.PROTOTYPE, prototype, JSPropertyDescriptor.DataState.None);
            widget.set("unit",
                    new JSNativeFunction(context, "unit", 0,
                            (childContext, thisArg, args) -> JSReflectObject.construct(childContext,
                                    JSUndefined.INSTANCE,
                                    new JSValue[]{widget, childContext.createJSArray(JSNumber.of(1))})));
            context.getGlobalObject().set(JSPropertyKey.fromString("Widget"), widget);

            assertThat(context.eval("""
                    var w = new Widget(3);
                    [w.area(), w instanceof Widget, Widget.unit().area(), Object.getPrototypeOf(w) === Widget.prototype,
                      (() => { try { Widget(1); return 'called'; } catch (e) { return e.name; } })()].join()""")
                    .toString()).isEqualTo("9,true,1,true,TypeError");
        }
    }

    @Test
    public void testPropertyKeysReplaceAtoms() {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            // A name is a JSPropertyKey made from its string, and a string value is a JSString: neither carries an
            // index.
            JSObject object = context.createJSObject();
            object.set(JSPropertyKey.fromString("name"), new JSString("qjs4j"));
            assertThat(object.get(JSPropertyKey.fromString("name"))).isEqualTo(new JSString("qjs4j"));
            assertThat(JSPropertyKey.fromString("name")).isEqualTo(JSPropertyKey.fromString("name"));
        }
    }
}
