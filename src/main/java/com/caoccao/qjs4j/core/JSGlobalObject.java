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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.eval.GlobalEval;
import com.caoccao.qjs4j.core.global.GlobalNumberParser;
import com.caoccao.qjs4j.core.global.GlobalObjectInitializer;
import com.caoccao.qjs4j.core.global.UriCodec;

/**
 * The global object with built-in functions. Based on ECMAScript specification global properties and functions.
 * <p>
 * Implements: - Global value properties (NaN, Infinity, undefined) - Global function properties (parseInt, parseFloat,
 * isNaN, isFinite, eval) - URI handling functions (encodeURI, decodeURI, encodeURIComponent, decodeURIComponent)
 */
public final class JSGlobalObject {
    private final JSConsole console;
    private final JSContext context;
    private final JSObject globalObject;
    private final JSONObject jsonObject;

    public JSGlobalObject(JSContext context) {
        this.context = context;
        this.console = new JSConsole();
        this.globalObject = new JSObject(context);
        this.jsonObject = new JSONObject(context);
    }

    public JSConsole getConsole() {
        return console;
    }

    public JSObject getGlobalObject() {
        return globalObject;
    }

    public JSONObject getJSONObject() {
        return jsonObject;
    }

    /**
     * Initialize the global object with all built-in global properties and functions.
     */
    public void initialize() {
        GlobalObjectInitializer.initialize(context, globalObject, console, jsonObject);
    }

    public static class GlobalFunction {

        private static String argumentString(JSContext context, JSValue[] args) {
            JSValue value = JSValue.argumentOrUndefined(args, 0);
            return value instanceof JSString string ? string.value() : JSTypeConversions.toJavaString(context, value);
        }

        /**
         * decodeURI(encodedURI) Decode a URI that was encoded by encodeURI.
         *
         * @see <a href="https://tc39.es/ecma262/#sec-decodeuri-encodeduri">ECMAScript decodeURI</a>
         */
        public static JSValue decodeURI(JSContext context, JSValue thisArg, JSValue[] args) {
            return UriCodec.decode(context, argumentString(context, args), false);
        }

        /**
         * decodeURIComponent(encodedURIComponent) Decode a URI component that was encoded by encodeURIComponent.
         *
         * @see <a href="https://tc39.es/ecma262/#sec-decodeuricomponent-encodeduricomponent">ECMAScript
         *      decodeURIComponent</a>
         */
        public static JSValue decodeURIComponent(JSContext context, JSValue thisArg, JSValue[] args) {
            return UriCodec.decode(context, argumentString(context, args), true);
        }

        /**
         * encodeURI(uri) Encode a URI by escaping certain characters. Does not encode:
         * {@code A-Z a-z 0-9 ; , / ? : @ & = + $ - _ . ! ~ * ' ( ) #}
         *
         * @see <a href="https://tc39.es/ecma262/#sec-encodeuri-uri">ECMAScript encodeURI</a>
         */
        public static JSValue encodeURI(JSContext context, JSValue thisArg, JSValue[] args) {
            return UriCodec.encode(context, argumentString(context, args), false);
        }

        /**
         * encodeURIComponent(uriComponent) Encode a URI component by escaping certain characters. More aggressive than
         * encodeURI - also encodes: {@code ; , / ? : @ & = + $ #}
         *
         * @see <a href="https://tc39.es/ecma262/#sec-encodeuricomponent-uricomponent">ECMAScript encodeURIComponent</a>
         */
        public static JSValue encodeURIComponent(JSContext context, JSValue thisArg, JSValue[] args) {
            return UriCodec.encode(context, argumentString(context, args), true);
        }

        /**
         * escape(string) Deprecated function that encodes a string for use in a URL. Encodes all characters except: A-Z
         * a-z 0-9 @ * _ + - . / Uses %XX for characters {@code < 256} and %uXXXX for characters {@code >= 256}.
         *
         * @see <a href="https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/escape">MDN
         *      escape</a>
         */
        public static JSValue escape(JSContext context, JSValue thisArg, JSValue[] args) {
            return UriCodec.escape(argumentString(context, args));
        }

        /**
         * eval(code) Evaluate JavaScript code in the realm context.
         * <p>
         * Per ES spec, eval evaluates code in the realm of the eval function itself, not the calling realm. This
         * matters for cross-realm calls like other.eval('code').
         *
         * @param realmContext
         *            the context where this eval function was created (the eval's realm)
         * @param callerContext
         *            the context of the calling code, which gets the exception
         * @see <a href="https://tc39.es/ecma262/#sec-eval-x">ECMAScript eval</a>
         */
        public static JSValue eval(JSContext realmContext, JSContext callerContext, JSValue[] args) {
            return eval(realmContext, callerContext, args, false);
        }

        public static JSValue eval(JSContext realmContext, JSContext callerContext, JSValue[] args,
                boolean forceDirectEvalCall) {
            return GlobalEval.evaluate(realmContext, callerContext, args, forceDirectEvalCall);
        }

        /**
         * isFinite(value) Determine whether a value is a finite number.
         *
         * @see <a href="https://tc39.es/ecma262/#sec-isfinite-number">ECMAScript isFinite</a>
         */
        public static JSValue isFinite(JSContext context, JSValue thisArg, JSValue[] args) {
            return testNumber(context, args, false);
        }

        /**
         * isNaN(value) Determine whether a value is NaN.
         *
         * @see <a href="https://tc39.es/ecma262/#sec-isnan-number">ECMAScript isNaN</a>
         */
        public static JSValue isNaN(JSContext context, JSValue thisArg, JSValue[] args) {
            return testNumber(context, args, true);
        }

        /**
         * parseFloat(string) Parse a string and return a floating point number.
         *
         * @see <a href="https://tc39.es/ecma262/#sec-parsefloat-string">ECMAScript parseFloat</a>
         */
        public static JSValue parseFloat(JSContext context, JSValue thisArg, JSValue[] args) {
            return GlobalNumberParser.parseFloat(argumentString(context, args));
        }

        /**
         * parseInt(string, radix) Parse a string and return an integer of the specified radix.
         *
         * @see <a href="https://tc39.es/ecma262/#sec-parseint-string-radix">ECMAScript parseInt</a>
         */
        public static JSValue parseInt(JSContext context, JSValue thisArg, JSValue[] args) {
            JSValue value = JSTypeConversions.toPrimitiveNatively(context, JSValue.argumentOrUndefined(args, 0),
                    JSTypeConversions.PreferredType.STRING);
            return context.hasPendingException()
                    ? context.getPendingException()
                    : GlobalNumberParser.parseInt(context, args, JSTypeConversions.toJavaString(context, value));
        }

        private static JSValue testNumber(JSContext context, JSValue[] args, boolean nan) {
            JSValue value = JSValue.argumentOrUndefined(args, 0);
            JSValue error = GlobalNumberParser.numberConversionError(context, value);
            if (error != null) {
                return error;
            }
            double number = JSTypeConversions.toDouble(context, value);
            return JSBoolean.valueOf(nan ? Double.isNaN(number) : Double.isFinite(number));
        }

        /**
         * unescape(string) Deprecated function that decodes a string encoded by escape(). Decodes %XX and %uXXXX
         * sequences.
         *
         * @see <a href="https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/unescape">MDN
         *      unescape</a>
         */
        public static JSValue unescape(JSContext context, JSValue thisArg, JSValue[] args) {
            return UriCodec.unescape(argumentString(context, args));
        }

    }

}
