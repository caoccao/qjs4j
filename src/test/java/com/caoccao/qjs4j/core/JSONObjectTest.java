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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.json.JSONParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for JSONObject methods.
 */
public class JSONObjectTest extends BaseJavetTest {

    private void assertIndentation(JSObject object, JSValue space, String indent) {
        String expected = indent.isEmpty()
                ? "{\"name\":\"test\",\"value\":123}"
                : "{\n" + indent + "\"name\": \"test\",\n" + indent + "\"value\": 123\n}";
        assertThat(stringifyIndented(object, space)).as("indent %s", space).isEqualTo(expected);
    }

    private JSFunction doubleNumbers(String name) {
        return new JSNativeFunction(context, name, 2, (context, receiver,
                args) -> args[1] instanceof JSNumber number ? new JSNumber(number.value() * 2) : args[1]);
    }

    @Test
    void jsonSourceMetadataIsAbsentWithoutReviver() throws Exception {
        var sources = JSONParser.class.getDeclaredField("elementSources");
        sources.setAccessible(true);
        String text = "{\"a\":[1,2,3],\"b\":42}";
        JSONParser plain = new JSONParser(context, text, null);
        plain.parse();
        assertThat(sources.get(plain)).isNull();

        JSFunction identity = new JSNativeFunction(context, "reviver", 2, (context, receiver, args) -> args[1]);
        JSONParser tracked = new JSONParser(context, text, identity);
        tracked.parse();
        assertThat((Map<?, ?>) sources.get(tracked)).isNotEmpty();
    }

    private JSValue parse(JSValue... args) {
        return context.getJSGlobalObject().getJSONObject().parse(JSUndefined.INSTANCE, args);
    }

    private JSValue parse(String source) {
        return parse(new JSString(source));
    }

    private JSValue stringify(JSValue... args) {
        return context.getJSGlobalObject().getJSONObject().stringify(JSUndefined.INSTANCE, args);
    }

    private String stringifyIndented(JSValue value, JSValue space) {
        return stringify(value, JSUndefined.INSTANCE, space).asString().orElseThrow().value();
    }

    @Test
    public void testComplexJSON() {
        // Test complex nested structure
        String complexJson = """
                {
                  "users": [
                    {
                      "name": "Alice",
                      "age": 30,
                      "active": true,
                      "tags": ["developer", "admin"]
                    },
                    {
                      "name": "Bob",
                      "age": 25,
                      "active": false,
                      "tags": ["user"]
                    }
                  ],
                  "metadata": {
                    "version": "1.0",
                    "count": 2
                  }
                }
                """;

        JSValue result = parse(new JSString(complexJson));
        JSObject root = result.asObject().orElseThrow();

        // Check users array
        JSArray users = root.get("users").asArray().orElseThrow();
        assertThat(users.getLength()).isEqualTo(2);

        // Check first user
        JSObject user1 = users.get(0).asObject().orElseThrow();
        assertStringValue(user1.get("name"), "Alice");
        assertNumberValue(user1.get("age"), 30.0);
        assertThat(user1.get("active")).isEqualTo(JSBoolean.TRUE);

        JSArray tags1 = user1.get("tags").asArray().orElseThrow();
        assertThat(tags1.getLength()).isEqualTo(2);
        assertStringElements(tags1, 0, "developer", "admin");

        // Check metadata
        JSObject metadata = root.get("metadata").asObject().orElseThrow();
        assertStringValue(metadata.get("version"), "1.0");
        assertNumberValue(metadata.get("count"), 2.0);

        // Test stringify back
        JSValue stringified = stringify(result);
        assertThat(stringified.isString()).isTrue();

        // Parse again to ensure round-trip works
        JSObject reparsedObject = parse(stringified).asObject().orElseThrow();
    }

    @Test
    public void testDeeplyNestedJsonParses() throws Exception {
        assertIntegerWithJavet("JSON.parse('['.repeat(100000) + ']'.repeat(100000)).length", """
                var value = JSON.parse('{"a":'.repeat(50000) + '1' + '}'.repeat(50000));
                var depth = 0;
                while (typeof value === 'object') { value = value.a; depth++; }
                depth + value""");
        // On a thread whose stack holds only a few hundred recursive calls.
        Object length = runOnSmallStack(
                () -> context.eval("JSON.parse('['.repeat(200000) + ']'.repeat(200000)).length").toJavaObject());
        assertThat(length).isEqualTo(1.0);
    }

    @Test
    public void testParse() {
        assertThat(parse("null")).isEqualTo(JSNull.INSTANCE);
        assertThat(parse("true")).isSameAs(JSBoolean.TRUE);
        assertThat(parse("false")).isSameAs(JSBoolean.FALSE);
        assertNumberValue(parse("42"), 42.0);
        assertNumberValue(parse("-123.45"), -123.45);
        assertStringValue(parse("\"hello world\""), "hello world");
        assertStringValue(parse("\"hello\\nworld\""), "hello\nworld");

        assertThat(parse("[]").asArray().orElseThrow().getLength()).isEqualTo(0);

        JSArray array = parse("[1, \"two\", true]").asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(3);
        assertNumberValue(array.get(0), 1.0);
        assertStringValue(array.get(1), "two");
        assertThat(array.get(2)).isEqualTo(JSBoolean.TRUE);

        parse("{}").asObject().orElseThrow();

        JSObject object = parse("{\"name\": \"test\", \"value\": 123}").asObject().orElseThrow();
        assertStringValue(object.get("name"), "test");
        assertNumberValue(object.get("value"), 123.0);

        assertThat(parse("{\"data\": {\"nested\": true}}").asObject().orElseThrow().get("data").asObject().orElseThrow()
                .get("nested")).isEqualTo(JSBoolean.TRUE);

        assertStringValue(parse("  {  \"key\"  :  \"value\"  }  ").asObject().orElseThrow().get("key"), "value");
        assertPendingSyntaxError(parse(""));
        assertPendingSyntaxError(parse("{invalid}"));
        assertPendingSyntaxError(parse("\"unterminated"));
        assertPendingSyntaxError(parse());
        assertNumberValue(parse(nativeArguments(123)), 123.0);
    }

    @Test
    public void testParseArrayElement() {
        assertIntegerWithJavet("JSON.parse('[1,2,3]')[1]");
    }

    @Test
    public void testParseArrayLength() {
        assertIntegerWithJavet("JSON.parse('[1,\"two\",true,null]').length");
    }

    @Test
    public void testParseBoolean() {
        assertBooleanWithJavet("JSON.parse('true')");
    }

    @Test
    public void testParseComplexNested() {
        assertStringWithJavet("""
                var json = '{"users":[{"name":"Alice","age":30},{"name":"Bob","age":25}],"metadata":{"version":"1.0"}}';
                var obj = JSON.parse(json);
                obj.users[0].name""");
    }

    @Test
    void testParseInvalidInputs() {
        assertErrorWithJavet("JSON.parse('')", "JSON.parse('{invalid}')", "JSON.parse('01')", "JSON.parse()",
                "JSON.parse('{\"a\":1,}')", "JSON.parse('[1,2,3')", "JSON.parse('{\"a\":1')",
                "JSON.parse('\"unterminated')", "JSON.parse('{\"' + String.fromCharCode(1) + '\":1}')",
                "JSON.parse('\"' + String.fromCharCode(1) + '\"')");
    }

    @Test
    public void testParseNestedArray() {
        assertIntegerWithJavet("JSON.parse('{\"items\":[1,2,3]}').items[1]");
    }

    @Test
    public void testParseNestedObject() {
        assertStringWithJavet("JSON.parse('{\"user\":{\"name\":\"Alice\",\"age\":30}}').user.name");
    }

    @Test
    public void testParseNull() {
        assertStringWithJavet("String(JSON.parse('null'))");
    }

    @Test
    public void testParseNumber() {
        assertIntegerWithJavet("JSON.parse('42')");
    }

    @Test
    public void testParseObjectProperty() {
        assertIntegerWithJavet("JSON.parse('{\"a\":1,\"b\":2}').a");
    }

    @Test
    public void testParseObjectStringProperty() {
        assertStringWithJavet("JSON.parse('{\"name\":\"test\",\"value\":42}').name");
    }

    @Test
    public void testParseResultsAndErrors() {
        assertStringWithJavet(
                """
                        JSON.stringify([
                          '[]', '{}', '[1,2,[3,{"a":[4]}]]', '{"a":1,"b":{"c":[true,false,null]},"__proto__":5}', ' [ 1 , 2 ] ',
                          '"str"', '-0', '1e400', '{"a":1,"a":2}', '\\t\\n[\\r1\\n]\\t', '{"":{"":{"":0}}}', '{"\\\\u0041":"\\\\n"}',
                        ].map(s => [JSON.parse(s), Object.keys(JSON.parse(s) ?? {})]))""",
                """
                        var log = [];
                        JSON.parse('{"a":[1, 2.50, {"b": "x"}], "c": -0}', function (k, v, ctx) {
                          log.push(k + '=' + JSON.stringify(ctx));
                          return v;
                        });
                        log.join(';')""", """
                        var parsed = JSON.parse('{"__proto__": [1], "x": {"__proto__": null}}');
                        [Object.getPrototypeOf(parsed) === Object.prototype, Array.isArray(parsed.__proto__),
                          Object.hasOwn(parsed.x, '__proto__')].join()""",
                // V8's own wording for these is different; what matters here is that every malformed input is a
                // SyntaxError at the same place.
                """
                        ['[', '[1', '[1,', '[1,]', '[1 2]', '{', '{"a"', '{"a":', '{"a":1', '{"a":1,', '{"a":1,}', '{"a" 1}',
                          '{a:1}', '{"a":1 "b":2}', '[[[]]]x', '', ' ', '[}', '{]', '{"a":[}', '[1]]', '{"a":1}}', 'nul', '[tru]']
                          .map(s => { try { JSON.parse(s); return 'parsed' } catch (e) { return e.name } }).join()""");
    }

    @Test
    void testParseStrings() {
        assertStringWithJavet("JSON.parse('\"hello\\\\nworld\"')", "JSON.parse('\"tab\\\\there\"')",
                "JSON.parse('\"hello\"')");
    }

    @Test
    public void testParseTrailingData() {
        assertBooleanWithJavet("""
                (() => {
                  try {
                    JSON.parse('1 2');
                    return false;
                  } catch (e) {
                    return e instanceof SyntaxError;
                  }
                })()""");
    }

    @Test
    public void testParseWithProtoPropertyUsesDataProperty() {
        assertBooleanWithJavet("""
                var o = JSON.parse('{"__proto__":{"x":1}}');
                Object.getPrototypeOf(o) === Object.prototype
                    && Object.getOwnPropertyDescriptor(o, '__proto__').value.x === 1""");
    }

    @Test
    public void testParseWithReviver() {
        // Test basic reviver functionality
        String json = "{\"a\":1,\"b\":2,\"c\":3}";

        JSFunction reviver = doubleNumbers("reviver");

        JSObject object = parse(new JSString(json), reviver).asObject().orElseThrow();

        assertNumberValue(object.get("a"), 2.0);
        assertNumberValue(object.get("b"), 4.0);
        assertNumberValue(object.get("c"), 6.0);
    }

    @Test
    public void testParseWithReviverAndComplexStructure() {
        assertIntegerWithJavet("""
                var json = '{"numbers":[1,2,3],"data":{"x":10,"y":20}}';
                var result = JSON.parse(json, function(key, value) {
                  if (typeof value === 'number') {
                    return value + 1;
                  }
                  return value;
                });
                result.data.x""");
    }

    @Test
    public void testParseWithReviverArray() {
        // Test reviver with arrays - simplified test
        String json = "[1,2]";

        JSFunction reviver = doubleNumbers("reviver");

        JSArray array = parse(new JSString(json), reviver).asArray().orElseThrow();

        assertNumberElements(array, 0, 2.0, 4.0);
    }

    @Test
    public void testParseWithReviverArrayWithJavet() {
        assertIntegerWithJavet("""
                JSON.parse('[1,2,3,4,5]', function(key, value) {
                  if (typeof value === 'number') {
                    return value * 2;
                  }
                  return value;
                })[2]""");
    }

    @Test
    public void testParseWithReviverFilter() {
        // Test reviver that filters out properties
        String json = "{\"name\":\"Alice\",\"age\":30,\"internal\":\"secret\"}";

        // Create a reviver that removes properties starting with "internal"
        JSFunction reviver = new JSNativeFunction(context, "reviver", 2, (context, thisArg, args) -> {
            String key = args[0].asString().map(JSString::value).orElseThrow();
            JSValue value = args[1];

            if (key.equals("internal")) {
                return JSUndefined.INSTANCE; // Remove this property
            }
            return value;
        });

        JSObject object = parse(new JSString(json), reviver).asObject().orElseThrow();

        assertStringValue(object.get("name"), "Alice");
        assertNumberValue(object.get("age"), 30.0);
        assertThat(object.get("internal")).isInstanceOf(JSUndefined.class);
    }

    @Test
    public void testParseWithReviverFilterWithJavet() {
        assertBooleanWithJavet("""
                var result = JSON.parse('{"a":1,"b":2,"c":3}', function(key, value) {
                  if (key === 'b') {
                    return undefined;
                  }
                  return value;
                });
                result.b === undefined""");
    }

    @Test
    public void testParseWithReviverNested() {
        // Test reviver with nested objects
        String json = "{\"user\":{\"name\":\"Bob\",\"age\":25},\"count\":5}";

        // Create a reviver that converts age to string
        JSFunction reviver = new JSNativeFunction(context, "reviver", 2, (context, thisArg, args) -> {
            String key = args[0].asString().map(JSString::value).orElseThrow();
            JSValue value = args[1];

            if (key.equals("age") && value instanceof JSNumber number) {
                return new JSString((int) number.value() + " years");
            }
            return value;
        });

        assertStringValue(parse(new JSString(json), reviver).asObject().orElseThrow().get("user").asObject()
                .orElseThrow().get("age"), "25 years");
    }

    @Test
    public void testParseWithReviverNestedWithJavet() {
        assertIntegerWithJavet("""
                JSON.parse('{"user":{"name":"Bob","age":25}}', function(key, value) {
                  if (key === 'age' && typeof value === 'number') {
                    return value + 10;
                  }
                  return value;
                }).user.age""");
    }

    @Test
    public void testParseWithReviverSourceForPrimitiveProperty() {
        assertStringWithJavet("""
                var source;
                JSON.parse('{"a":123}', function (key, value, context) {
                    if (key === 'a') {
                        source = context.source;
                    }
                    return value;
                });
                source""");
    }

    @Test
    public void testParseWithReviverSourceForRootPrimitive() {
        assertStringWithJavet("""
                var source;
                JSON.parse('123', function (key, value, context) {
                    if (key === '') {
                        source = context.source;
                    }
                    return value;
                });
                source""");
    }

    @Test
    public void testParseWithReviverSourceUndefinedForStructuredValue() {
        assertBooleanWithJavet("""
                var source;
                JSON.parse('{"o":{}}', function (key, value, context) {
                    if (key === 'o') {
                        source = context.source;
                    }
                    return value;
                });
                source === undefined""");
    }

    @Test
    public void testParseWithReviverTransform() {
        assertStringWithJavet("""
                JSON.parse('{"date":"2023-01-01"}', function(key, value) {
                  if (key === 'date') {
                    return 'Transformed: ' + value;
                  }
                  return value;
                }).date""");
    }

    @Test
    public void testParseWithReviverWithJavet() {
        assertIntegerWithJavet("""
                JSON.parse('{"a":1,"b":2,"c":3}', function(key, value) {
                  if (typeof value === 'number') {
                    return value * 2;
                  }
                  return value;
                }).b""");
    }

    @Test
    public void testParseWithWhitespace() {
        assertIntegerWithJavet("JSON.parse('  {  \"a\"  :  1  }  ').a");
    }

    @Test
    public void testParseWithWhitespaceFormFeed() {
        assertBooleanWithJavet("""
                (() => {
                  try {
                    JSON.parse('\\f1\\f');
                    return false;
                  } catch (e) {
                    return e instanceof SyntaxError;
                  }
                })()""");
    }

    @Test
    public void testRawJSONAndIsRawJSON() {
        assertBooleanWithJavet("""
                var raw = JSON.rawJSON('1');
                JSON.isRawJSON(raw) && !JSON.isRawJSON(1) && !JSON.isRawJSON({rawJSON: '1'})""");
    }

    @Test
    void testRawJSONInvalidInputs() {
        assertErrorWithJavet("JSON.rawJSON('')", "JSON.rawJSON('1 2')", "JSON.rawJSON()", "JSON.rawJSON(' 1')");
    }

    @Test
    public void testRawJSONObjectAndArrayErrorMessage() {
        assertErrorWithJavet("JSON.rawJSON('{}')", "JSON.rawJSON('[]')");
    }

    @Test
    public void testReviverSourceForSubstitutedObjectWithEmptyKey() {
        assertBooleanWithJavet("""
                let observed;
                JSON.parse('{"first":1,"second":2}', function (key, value, context) {
                    if (key === 'first') this.second = { '': 42 };
                    if (key === '' && value === 42) observed = !('source' in context);
                    return value;
                });
                observed""");
    }

    @Test
    public void testRoundTrip() {
        // Test round-trip: stringify then parse
        JSObject original = new JSObject(context);
        original.set("string", new JSString("hello"));
        original.set("number", new JSNumber(42));
        original.set("boolean", JSBoolean.TRUE);
        original.set("null", JSNull.INSTANCE);

        JSArray array = new JSArray(context, new JSString("item1"), new JSNumber(2));
        original.set("array", array);

        // Stringify
        JSValue jsonString = stringify(original);
        // Should be a string containing the JSON
        assertThat(jsonString.asString().isPresent()).isTrue();

        // Parse back
        JSObject parsedObject = parse(jsonString).asObject().orElseThrow();
        assertStringValue(parsedObject.get("string"), "hello");
        assertNumberValue(parsedObject.get("number"), 42.0);
        assertThat(parsedObject.get("boolean")).isEqualTo(JSBoolean.TRUE);
        assertThat(parsedObject.get("null")).isEqualTo(JSNull.INSTANCE);

        JSArray parsedArray = parsedObject.get("array").asArray().orElseThrow();
        assertThat(parsedArray.getLength()).isEqualTo(2);
        assertStringValue(parsedArray.get(0), "item1");
        assertNumberValue(parsedArray.get(1), 2.0);
    }

    @Test
    public void testRoundTripWithJavet() {
        assertIntegerWithJavet("""
                var original = {name: 'test', value: 42, items: [1, 2, 3]};
                var json = JSON.stringify(original);
                var parsed = JSON.parse(json);
                parsed.value""");
    }

    @Test
    public void testRoundTripWithReplacerReviverForBigInt() {
        assertLongWithJavet("""
                var original = {a: 1n, b: 2n, c: 3};
                var json = JSON.stringify(original, function(key, value) {
                  if (typeof value === "bigint") {
                    return value.toString() + "n";
                  }
                  return value;
                });
                var parsed = JSON.parse(json, function(key, value) {
                  if (typeof value === 'string' && /^\\d+n$/.test(value)) {
                    return BigInt(value.slice(0, -1));
                  }
                  return value;
                });
                parsed.b""");
    }

    @Test
    public void testRoundTripWithReplacerReviverForNumber() {
        assertIntegerWithJavet("""
                var original = {a: 1, b: 2, c: 3};
                var json = JSON.stringify(original, function(key, value) {
                  if (typeof value === 'number') {
                    return value * 2;
                  }
                  return value;
                });
                var parsed = JSON.parse(json, function(key, value) {
                  if (typeof value === 'number') {
                    return value / 2;
                  }
                  return value;
                });
                parsed.b""");
    }

    @Test
    public void testRoundTripWithSpace() {
        assertIntegerWithJavet("""
                var original = {a: 1, b: 2};
                var json = JSON.stringify(original, null, 2);
                var parsed = JSON.parse(json);
                parsed.b""");
    }

    @Test
    void testStringifyArrays() {
        assertStringWithJavet("JSON.stringify([1, 'two', true, null])", "JSON.stringify([[1, 2], [3, 4]])",
                "JSON.stringify([1, 2, 3])", "JSON.stringify([1, 'two', true, null, {a: 5}, [6, 7]])",
                "JSON.stringify([1, undefined, 3])", "JSON.stringify([])",
                "JSON.stringify([JSON.rawJSON('1'), JSON.rawJSON('2'), 3])");
    }

    @Test
    public void testStringifyCircularReference() {
        assertErrorWithJavet("""
                var obj = {a: 1};
                obj.self = obj;
                JSON.stringify(obj)""");
    }

    @Test
    public void testStringifyCircularReferenceInArray() {
        assertErrorWithJavet("""
                var arr = [1, 2];
                arr.push(arr);
                JSON.stringify(arr)""");
    }

    @Test
    public void testStringifyCircularReferenceNested() {
        assertErrorWithJavet("""
                var a = {name: 'a'};
                var b = {name: 'b', ref: a};
                a.ref = b;
                JSON.stringify(a)""");
    }

    @Test
    public void testStringifyComplexNested() {
        String code = """
                JSON.stringify({
                  users: [
                    {name: 'Alice', age: 30, tags: ['dev', 'admin']},
                    {name: 'Bob', age: 25, tags: ['user']}
                  ],
                  metadata: {version: '1.0', count: 2}
                })""";
        assertStringWithJavet(code);
    }

    @Test
    public void testStringifyDescriptorAndToStringTag() {
        assertStringWithJavet(
                """
                        var parseDesc = Object.getOwnPropertyDescriptor(JSON, 'parse');
                        var stringifyDesc = Object.getOwnPropertyDescriptor(JSON, 'stringify');
                        var rawJSONDesc = Object.getOwnPropertyDescriptor(JSON, 'rawJSON');
                        var isRawJSONDesc = Object.getOwnPropertyDescriptor(JSON, 'isRawJSON');
                        JSON.stringify([
                          [typeof parseDesc.value, parseDesc.writable, parseDesc.enumerable, parseDesc.configurable, parseDesc.value.length],
                          [typeof stringifyDesc.value, stringifyDesc.writable, stringifyDesc.enumerable, stringifyDesc.configurable, stringifyDesc.value.length],
                          [typeof rawJSONDesc.value, rawJSONDesc.writable, rawJSONDesc.enumerable, rawJSONDesc.configurable, rawJSONDesc.value.length],
                          [typeof isRawJSONDesc.value, isRawJSONDesc.writable, isRawJSONDesc.enumerable, isRawJSONDesc.configurable, isRawJSONDesc.value.length],
                          JSON[Symbol.toStringTag],
                          Object.keys(JSON).length
                        ])""");
    }

    @Test
    public void testStringifyEnumerableOwnStringKeysOnly() {
        assertStringWithJavet("""
                var o = {a: 1};
                o[1] = 3;
                Object.defineProperty(o, 'b', {value: 2, enumerable: false});
                JSON.stringify(o)""");
    }

    @Test
    public void testStringifyEscapeNewline() {
        assertStringWithJavet("JSON.stringify('hello\\nworld')");
    }

    @Test
    public void testStringifyEscapeQuote() {
        assertStringWithJavet("JSON.stringify('quote\\\"test')");
    }

    @Test
    public void testStringifyEscapeTab() {
        assertStringWithJavet("JSON.stringify('tab\\there')");
    }

    @Test
    public void testStringifyForIndent() {
        JSObject object = new JSObject(context);
        object.set("name", new JSString("test"));
        object.set("value", new JSNumber(123));

        for (int width : new int[]{0, 1, 2, 4, 10, 20}) {
            assertIndentation(object, JSNumber.of(width), " ".repeat(Math.min(width, 10)));
        }
        for (String space : new String[]{"", " ", "  ", "\t", "abcdefghijk"}) {
            assertIndentation(object, new JSString(space), space.substring(0, Math.min(space.length(), 10)));
        }

        JSArray testArray = new JSArray(context, new JSNumber(1), new JSString("test"), JSBoolean.TRUE);

        assertThat(stringifyIndented(testArray, JSNumber.of(2))).isEqualTo("[\n  1,\n  \"test\",\n  true\n]");

        JSObject nested = new JSObject(context);
        nested.set("inner", new JSString("value"));
        JSObject outer = new JSObject(context);
        outer.set("nested", nested);
        outer.set("array", testArray);

        assertThat(stringifyIndented(outer, JSNumber.of(4)))
                .contains("{\n    \"nested\": {\n        \"inner\": \"value\"\n    }");
    }

    @Test
    public void testStringifyForObjects() {
        JSArray emptyArray = new JSArray(context);
        assertStringValue(stringify(emptyArray), "[]");

        JSArray array = new JSArray(context, new JSNumber(1), new JSString("two"), JSBoolean.TRUE);
        assertStringValue(stringify(array), "[1,\"two\",true]");

        JSObject emptyObject = new JSObject(context);
        assertStringValue(stringify(emptyObject), "{}");

        JSObject object = new JSObject(context);
        object.set("name", new JSString("test"));
        object.set("value", new JSNumber(123));
        JSValue result = stringify(object);
        // Note: property order may vary
        String jsonString = result.asString().map(JSString::value).orElseThrow();
        assertThat(jsonString.contains("\"name\":\"test\"")).isTrue();
        assertThat(jsonString.contains("\"value\":123")).isTrue();

        JSObject nestedObject = new JSObject(context);
        nestedObject.set("nested", JSBoolean.TRUE);
        JSObject parentObject = new JSObject(context);
        parentObject.set("data", nestedObject);
        result = stringify(parentObject);
        jsonString = result.asString().map(JSString::value).orElseThrow();
        assertThat(jsonString.contains("\"data\":{\"nested\":true}")).isTrue();

        assertThat(stringify(JSUndefined.INSTANCE).isUndefined()).isTrue();

        JSFunction function = new JSNativeFunction(context, "test", 0,
                (context, thisArg, args) -> JSUndefined.INSTANCE);
        assertThat(stringify(function).isUndefined()).isTrue();

        assertThat(stringify().isUndefined()).isTrue();

        JSObject objectWithUndefined = new JSObject(context);
        objectWithUndefined.set("defined", new JSString("value"));
        objectWithUndefined.set("undefined", JSUndefined.INSTANCE);
        result = stringify(objectWithUndefined);
        jsonString = result.asString().map(JSString::value).orElseThrow();
        assertThat(jsonString.contains("\"defined\":\"value\"")).isTrue();
        // Note: simplified implementation may or may not include undefined values
    }

    @Test
    public void testStringifyForPrimitives() {
        assertStringValue(stringify(JSNull.INSTANCE), "null");
        assertStringValue(stringify(JSBoolean.TRUE), "true");
        assertStringValue(stringify(JSBoolean.FALSE), "false");
        assertStringValue(stringify(nativeArguments(42)), "42");
        assertStringValue(stringify(nativeArguments(-123.45)), "-123.45");
        assertStringValue(stringify(nativeArguments("hello world")), "\"hello world\"");
        assertStringValue(stringify(nativeArguments("hello\nworld")), "\"hello\\nworld\"");
    }

    @Test
    public void testStringifyForReplacer() {
        // Test replacer function that converts BigInts to strings
        JSObject objectWithBigInt = new JSObject(context);
        objectWithBigInt.set("num", new JSNumber(123)); // Using number instead of BigInt for testing
        objectWithBigInt.set("str", new JSString("test"));

        // Create a replacer function that doubles numbers
        JSFunction replacer = new JSNativeFunction(context, "replacer", 2, (context, thisArg, args) -> {
            JSValue value = args[1];
            if (value instanceof JSNumber number) {
                return new JSNumber(number.value() * 2);
            }
            return value;
        });

        String jsonString = stringify(objectWithBigInt, replacer).asString().map(JSString::value).orElseThrow();
        assertThat(jsonString).contains("\"num\":246");
        assertThat(jsonString).contains("\"str\":\"test\"");
    }

    @Test
    public void testStringifyFunction() {
        assertStringWithJavet("String(JSON.stringify(function() {}))");
    }

    @Test
    public void testStringifyNestedStructure() {
        assertStringWithJavet("""
                JSON.stringify({
                  user: {
                    name: 'Alice',
                    age: 30
                  },
                  items: [1, 2, 3]
                })""");
    }

    @Test
    void testStringifyObjects() {
        assertStringWithJavet("JSON.stringify({})", "JSON.stringify({name: 'test', value: 42, active: true})",
                "JSON.stringify({a: 1, b: 2})", "JSON.stringify({a: 1, b: function() {}, c: 2})",
                "JSON.stringify({a: 1, b: undefined, c: 3})",
                "JSON.stringify([new Number(1.5), new String('x'), new Boolean(false)])");
    }

    @Test
    void testStringifyPrimitives() {
        assertStringWithJavet("JSON.stringify(true)", "JSON.stringify(0.1 + 0.2)", "JSON.stringify(Infinity)",
                "JSON.stringify(NaN)", "JSON.stringify(-Infinity)", "JSON.stringify(null)", "JSON.stringify(42)",
                "JSON.stringify(1e10)", "JSON.stringify(1e-10)", "JSON.stringify('hello')");
    }

    @Test
    void testStringifyReplacers() {
        assertStringWithJavet("JSON.stringify({'1.5': 'x', '1': 'y'}, [1.5])",
                "JSON.stringify({0: 'a', 1: 'b', 2: 'c'}, [0, 2])",
                "JSON.stringify({a: 1, b: 2}, [{toString: function() { return 'a'; }}, 'b'])",
                "JSON.stringify({a: 1, b: 2, c: 3, d: 4}, ['a', 'c'])");
    }

    @Test
    void testStringifySpacing() {
        assertStringWithJavet("JSON.stringify([1, 2, 3], null, 4)",
                "JSON.stringify({a: 1}, null, {toString: function() { return '  '; }})",
                "JSON.stringify({a: 1, b: 2}, null, 2)", "JSON.stringify({a: 1}, null, 'abcdefghijklmnop')",
                "JSON.stringify({a: 1}, null, new Number(2))", "JSON.stringify({a: 1, b: 2}, null, '  ')",
                "JSON.stringify({a: 1}, null, '\\t')");
    }

    @Test
    public void testStringifyUndefined() {
        assertBooleanWithJavet("JSON.stringify(undefined) === undefined");
    }

    @Test
    public void testStringifyWithBigInt() {
        assertErrorWithJavet("JSON.stringify(1n)", "JSON.stringify({a: 1n})", "JSON.stringify([1n])");
    }

    @Test
    public void testStringifyWithRawJSON() {
        assertStringWithJavet("JSON.stringify({a: JSON.rawJSON('1'), b: JSON.rawJSON('true')})");
    }

    @Test
    public void testStringifyWithReplacerAndSpace() {
        assertStringWithJavet("""
                JSON.stringify(
                  {a: 1, b: 2, c: 3, d: 4},
                  ['a', 'c'],
                  2
                )""");
    }

    @Test
    public void testStringifyWithReplacerAndToJSON() {
        // Test that toJSON is called before replacer
        JSObject object = new JSObject(context);
        object.set("value", new JSNumber(10));

        // Add a toJSON method that returns a different value
        JSFunction toJSON = new JSNativeFunction(context, "toJSON", 0, (context, thisArg, args) -> {
            return new JSNumber(20);
        });
        object.set("toJSON", toJSON);

        JSFunction replacer = doubleNumbers("replacer");

        String jsonString = stringify(object, replacer).asString().map(JSString::value).orElseThrow();

        // toJSON returns 20, then replacer doubles it to 40
        assertThat(jsonString).isEqualTo("40");
    }

    @Test
    public void testStringifyWithReplacerArray() {
        // Test replacer array (property whitelist)
        JSObject object = new JSObject(context);
        object.set("name", new JSString("Alice"));
        object.set("age", new JSNumber(30));
        object.set("internal", new JSString("secret"));
        object.set("password", new JSString("12345"));

        // Create a replacer array with only allowed properties
        JSArray replacer = new JSArray(context, new JSString("name"), new JSString("age"));

        String jsonString = stringify(object, replacer).asString().map(JSString::value).orElseThrow();

        assertThat(jsonString).contains("\"name\":\"Alice\"");
        assertThat(jsonString).contains("\"age\":30");
        assertThat(jsonString).doesNotContain("internal");
        assertThat(jsonString).doesNotContain("password");
    }

    @Test
    public void testStringifyWithReplacerArrayNested() {
        // Test replacer array with nested objects
        JSObject inner = new JSObject(context);
        inner.set("x", new JSNumber(1));
        inner.set("y", new JSNumber(2));
        inner.set("z", new JSNumber(3));

        JSObject outer = new JSObject(context);
        outer.set("data", inner);
        outer.set("extra", new JSString("value"));

        // Only allow "data" and "x", "y" properties
        JSArray replacer = new JSArray(context, new JSString("data"), new JSString("x"), new JSString("y"));

        String jsonString = stringify(outer, replacer).asString().map(JSString::value).orElseThrow();

        assertThat(jsonString).contains("\"data\":");
        assertThat(jsonString).contains("\"x\":1");
        assertThat(jsonString).contains("\"y\":2");
        assertThat(jsonString).doesNotContain("\"z\"");
        assertThat(jsonString).doesNotContain("extra");
    }

    @Test
    public void testStringifyWithReplacerArrayNestedWithJavet() {
        assertStringWithJavet("""
                JSON.stringify({
                  name: 'test',
                  data: {x: 1, y: 2, z: 3},
                  extra: 'value'
                }, ['name', 'data', 'x', 'y'])""");
    }

    @Test
    public void testStringifyWithReplacerArrayNumbers() {
        // Test that replacer array can contain numbers (for array indices)
        JSArray array = new JSArray(context, new JSString("a"), new JSString("b"), new JSString("c"));

        JSObject object = new JSObject(context);
        object.set("0", new JSString("zero"));
        object.set("1", new JSString("one"));
        object.set("2", new JSString("two"));

        // Replacer array with numbers
        JSArray replacer = nativeArray(0, 2);

        String jsonString = stringify(object, replacer).asString().map(JSString::value).orElseThrow();

        assertThat(jsonString).contains("\"0\":\"zero\"");
        assertThat(jsonString).contains("\"2\":\"two\"");
        assertThat(jsonString).doesNotContain("\"1\"");
    }

    @Test
    public void testStringifyWithReplacerFilteringOut() {
        assertStringWithJavet("""
                JSON.stringify({a: 1, b: 2, c: 3}, function(key, value) {
                  if (key === 'b') {
                    return undefined;
                  }
                  return value;
                })""");
    }

    @Test
    public void testStringifyWithReplacerFunction() {
        // Test replacer function
        JSObject object = new JSObject(context);
        object.set("name", new JSString("test"));
        object.set("value", new JSNumber(100));
        object.set("active", JSBoolean.TRUE);

        // Create a replacer that filters out boolean values
        JSFunction replacer = new JSNativeFunction(context, "replacer", 2, (context, thisArg, args) -> {
            String key = args[0].asString().map(JSString::value).orElseThrow();
            JSValue value = args[1];

            if (value instanceof JSBoolean) {
                return JSUndefined.INSTANCE; // Filter out booleans
            }
            return value;
        });

        String jsonString = stringify(object, replacer).asString().map(JSString::value).orElseThrow();

        assertThat(jsonString).contains("\"name\":\"test\"");
        assertThat(jsonString).contains("\"value\":100");
        assertThat(jsonString).doesNotContain("active");
    }

    @Test
    public void testStringifyWithReplacerFunctionWithJavet() {
        assertStringWithJavet("""
                JSON.stringify({a: 1, b: 2, c: 3}, function(key, value) {
                  if (typeof value === 'number') {
                    return value * 2;
                  }
                  return value;
                })""");
    }

    @Test
    public void testStringifyWithSpaceLimitNumber() {
        // Space is limited to 10 characters
        assertStringWithJavet("JSON.stringify({a: 1}, null, 20)");
    }

    @Test
    public void testStringifyWithToJSON() {
        // Test toJSON method support
        JSObject object = new JSObject(context);
        object.set("value", new JSNumber(42));

        // Add a toJSON method
        JSFunction toJSON = new JSNativeFunction(context, "toJSON", 0, (context, thisArg, args) -> {
            return new JSString("custom");
        });
        object.set("toJSON", toJSON);

        assertThat(stringify(object).asString().map(JSString::value).orElseThrow()).isEqualTo("\"custom\"");
    }

    @Test
    public void testStringifyWithToJSONAndReplacer() {
        assertStringWithJavet("""
                var obj = {
                  value: 10,
                  toJSON: function() {
                    return this.value * 2;
                  }
                };
                JSON.stringify(obj, function(key, value) {
                  if (typeof value === 'number') {
                    return value + 10;
                  }
                  return value;
                })""");
    }

    @Test
    public void testStringifyWithToJSONWithJavet() {
        assertStringWithJavet("""
                var obj = {
                  value: 42,
                  toJSON: function() {
                    return this.value * 2;
                  }
                };
                JSON.stringify(obj)""");
    }

}
