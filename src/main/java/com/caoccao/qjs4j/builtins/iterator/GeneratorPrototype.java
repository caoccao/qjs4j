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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSGenerator;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

/**
 * Generator.prototype methods. Based on QuickJS js_generator_next (js_generator_proto_funcs).
 */
public final class GeneratorPrototype {
    private GeneratorPrototype() {
    }

    /**
     * Generator.prototype.next(value)
     */
    public static JSValue next(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSGenerator generator)) {
            return BuiltinErrors.incompatibleReceiver(context, "[Generator].prototype.next", thisArg);
        }
        JSValue value = JSValue.argumentOrUndefined(args, 0);
        return generator.next(value);
    }

    /**
     * Generator.prototype.return(value)
     */
    public static JSValue returnMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSGenerator generator)) {
            return BuiltinErrors.incompatibleReceiver(context, "[Generator].prototype.return", thisArg);
        }
        JSValue value = JSValue.argumentOrUndefined(args, 0);
        return generator.returnMethod(value);
    }

    /**
     * Generator.prototype.throw(exception)
     */
    public static JSValue throwMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSGenerator generator)) {
            return BuiltinErrors.incompatibleReceiver(context, "[Generator].prototype.throw", thisArg);
        }
        JSValue exception = JSValue.argumentOrUndefined(args, 0);
        return generator.throwMethod(exception);
    }
}
