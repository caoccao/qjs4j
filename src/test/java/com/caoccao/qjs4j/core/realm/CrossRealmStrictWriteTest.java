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

package com.caoccao.qjs4j.core.realm;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.module.JSImportNamespaceObject;
import org.junit.jupiter.api.Test;

import java.util.TreeMap;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a failed assignment or {@code delete} throws is decided by the strictness of the code that performs it, and
 * the TypeError belongs to that code's realm. The object's realm decides neither. The expected results are V8's, from
 * Node's {@code vm} contexts: Javet runs one realm, so these cases cannot be compared with it directly.
 */
public class CrossRealmStrictWriteTest extends BaseTest {
    private static final String CHECK = """
            (function () { try { %s; return 'no throw'; }
              catch (e) { return 'threw ' + e.name + (e instanceof TypeError ? ' (this realm)' : ' (other realm)'); } })()""";

    private JSContext[] realms() {
        JSContext firstRealm = resetContext();
        JSContext secondRealm = firstRealm.getRuntime().createContext();
        JSObject global = firstRealm.getGlobalObject();
        global.set(JSPropertyKey.fromString("frozenB"), secondRealm.eval("Object.freeze({ x: 1 })"));
        global.set(JSPropertyKey.fromString("nonExtensibleB"), secondRealm.eval("Object.preventExtensions({ y: 1 })"));
        global.set(JSPropertyKey.fromString("frozenArrayB"), secondRealm.eval("Object.freeze([1, 2])"));
        global.set(JSPropertyKey.fromString("getterB"), secondRealm.eval("({ get g() { return 1; } })"));
        global.set(JSPropertyKey.fromString("sealedB"), secondRealm.eval("Object.seal({ s: 1 })"));
        global.set(JSPropertyKey.fromString("namespaceB"), new JSImportNamespaceObject(secondRealm, new TreeMap<>()));
        return new JSContext[]{firstRealm, secondRealm};
    }

    @Test
    public void testAnErrorFromAnotherRealmsObjectBelongsToTheRunningRealm() {
        JSContext firstRealm = realms()[0];
        firstRealm.getGlobalObject().set(JSPropertyKey.fromString("arrB"),
                firstRealm.getRuntime().createContext().eval("[1, 2]"));
        for (String code : new String[]{"arrB.length = -1", "'use strict'; arrB.length = 1.5"}) {
            assertThat(firstRealm
                    .eval("""
                            (function () { try { %s; return 'no throw'; } catch (e) {
                              return e.name + ' ' + (e instanceof RangeError ? 'this realm' : 'other realm') + ': ' + e.message; } })()"""
                            .formatted(code))
                    .toString()).as(code).isEqualTo("RangeError this realm: Invalid array length");
        }
    }

    @Test
    public void testCodeOfOneRealmWritingToObjectsOfAnother() {
        for (boolean strict : new boolean[]{true, false}) {
            JSContext firstRealm = realms()[0];
            for (Map.Entry<String, String> operation : operations(strict).entrySet()) {
                String code = (strict ? "'use strict'; " : "") + CHECK.formatted(operation.getKey());
                assertThat(firstRealm.eval(code).toString()).as(code).isEqualTo(operation.getValue());
            }
        }
    }

    @Test
    public void testTheRunningFunctionDecidesNotTheCaller() {
        JSContext[] realms = realms();
        JSContext firstRealm = realms[0];
        JSContext secondRealm = realms[1];
        JSObject global = firstRealm.getGlobalObject();
        global.set(JSPropertyKey.fromString("strictCallerB"),
                secondRealm.eval("(function (cb) { 'use strict'; return cb(); })"));
        global.set(JSPropertyKey.fromString("sloppyCallerB"), secondRealm.eval("(function (cb) { return cb(); })"));
        global.set(JSPropertyKey.fromString("strictWriterB"), secondRealm
                .eval("""
                        (function (o) { 'use strict'; try { o.x = 2; return 'no throw'; } catch (e) { return 'threw ' + e.name; } })"""));
        global.set(JSPropertyKey.fromString("sloppyWriterB"), secondRealm.eval("""
                (function (o) { try { o.x = 2; return 'no throw'; } catch (e) { return 'threw ' + e.name; } })"""));
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put(
                """
                        strictCallerB(function () { try { frozenB.x = 2; return 'no throw'; } catch (e) { return 'threw ' + e.name; } })""",
                "no throw");
        cases.put("""
                sloppyCallerB(function () { 'use strict'; try { frozenB.x = 2; return 'no throw'; }
                  catch (e) { return 'threw ' + e.name; } })""", "threw TypeError");
        cases.put("var frozenA = Object.freeze({ x: 1 }); strictWriterB(frozenA)", "threw TypeError");
        cases.put("var frozenA2 = Object.freeze({ x: 1 }); sloppyWriterB(frozenA2)", "no throw");
        cases.put("'use strict'; var frozenA3 = Object.freeze({ x: 1 }); sloppyWriterB(frozenA3)", "no throw");
        cases.put("'use strict'; strictWriterB(frozenB)", "threw TypeError");
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            assertThat(firstRealm.eval(entry.getKey()).toString()).as(entry.getKey()).isEqualTo(entry.getValue());
        }
        assertThat(secondRealm.hasPendingException()).isFalse();
    }

    private static Map<String, String> operations(boolean strict) {
        Map<String, String> operations = new LinkedHashMap<>();
        String thisRealm = strict ? "threw TypeError (this realm)" : "no throw";
        for (String operation : new String[]{"frozenB.x = 2", "frozenB['x'] = 2", "frozenB.fresh = 2",
                "nonExtensibleB.z = 2", "frozenArrayB[0] = 9", "frozenArrayB.length = 0", "getterB.g = 2",
                "delete frozenB.x", "frozenB.x++", "[frozenB.x] = [2]", "({ a: frozenB.x } = { a: 2 })",
                "delete sealedB.s", "frozenArrayB[5] = 1", "namespaceB.x = 1"}) {
            operations.put(operation, thisRealm);
        }
        // Object.assign throws whatever the caller's mode; push is a function of the other realm, which throws in its
        // own realm; Reflect.set reports false.
        operations.put("Object.assign(frozenB, { x: 2 })", "threw TypeError (this realm)");
        operations.put("frozenArrayB.push(3)", "threw TypeError (other realm)");
        operations.put("Reflect.set(frozenB, 'x', 2)", "no throw");
        return operations;
    }
}
