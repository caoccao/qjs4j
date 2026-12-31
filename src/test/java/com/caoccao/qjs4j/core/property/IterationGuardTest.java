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
package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;

import static org.assertj.core.api.Assertions.assertThat;

/** What tells whether iterating a collection runs only the engine's own code. */
public class IterationGuardTest extends BaseTest {
    private boolean covers(CollectionType type, String source) {
        return context.getIterationGuard(type).covers((JSObject) context.eval(source));
    }

    @Test
    public void testChanges() {
        record Change(CollectionType type, String script, String undo) {
        }
        Change[] changes = {
                new Change(CollectionType.MAP,
                        "var original = Map.prototype[Symbol.iterator]; Map.prototype[Symbol.iterator] = () => 1;",
                        "Map.prototype[Symbol.iterator] = original;"),
                new Change(CollectionType.SET,
                        "var holder = Object.getPrototypeOf(new Set().values()), next = holder.next; holder.next = () => 1;",
                        "holder.next = next;"),
                new Change(CollectionType.STRING,
                        "var symbol = String.prototype[Symbol.iterator]; delete String.prototype[Symbol.iterator];",
                        "String.prototype[Symbol.iterator] = symbol;"),
                new Change(CollectionType.TYPED_ARRAY,
                        "var typed = Object.getPrototypeOf(Uint8Array.prototype), values = typed[Symbol.iterator]; typed[Symbol.iterator] = 1;",
                        "typed[Symbol.iterator] = values;")};
        for (Change change : changes) {
            IterationGuard guard = context.getIterationGuard(change.type);
            assertThat(guard.isIntact()).as(change.script).isTrue();
            context.eval(change.script);
            assertThat(guard.isIntact()).as(change.script).isFalse();
            assertThat(context.isArrayIterationIntact()).as(change.script).isTrue();
            context.eval(change.undo);
            assertThat(guard.isIntact()).as(change.undo).isTrue();
        }
        // All iterators have this prototype in common.
        context.eval(
                "var iterator = Object.getPrototypeOf(Object.getPrototypeOf([].keys())); iterator.return = () => 1;");
        for (CollectionType type : CollectionType.values()) {
            assertThat(context.getIterationGuard(type).isIntact()).as(type.name()).isFalse();
        }
        context.eval("delete iterator.return; var identity = iterator[Symbol.iterator];");
        context.eval("iterator[Symbol.iterator] = function () { return this; };");
        for (CollectionType type : CollectionType.values()) {
            assertThat(context.getIterationGuard(type).isIntact()).as(type.name()).isTrue();
            assertThat(context.getIterationGuard(type).isIntactForIterators()).as(type.name()).isFalse();
        }
        context.eval("iterator[Symbol.iterator] = identity;");
        for (CollectionType type : CollectionType.values()) {
            assertThat(context.getIterationGuard(type).isIntactForIterators()).as(type.name()).isTrue();
        }
        context.eval("Object.getPrototypeOf(new Map().keys())[Symbol.iterator] = () => 1;");
        assertThat(context.getIterationGuard(CollectionType.MAP).isIntactForIterators()).isFalse();
        assertThat(context.getIterationGuard(CollectionType.SET).isIntactForIterators()).isTrue();
    }

    /** The guard remembers the last class that it has seen, but does not keep it alive. */
    @Test
    public void testClassesOfTheScript() throws InterruptedException {
        context.eval("function check(value) { return typeof value; }");
        for (String source : new String[]{"class extends Map { }", "class extends Set { }",
                "class extends Uint8Array { }"}) {
            JSObject collection = (JSObject) context.eval("new (" + source + ")()");
            WeakReference<JSObject> reference = new WeakReference<>(collection.getPrototype());
            assertThat(context.getIterationGuard(CollectionType.of(collection)).covers(collection)).isTrue();
            collection = null;
            // Other calls use the operand stack slots again that held the class.
            assertThat(context.eval("check({ }, 0, 0, 0, 0, 0)").toString()).isEqualTo("object");
            assertThat(ReclamationCheck.isReclaimed(reference)).as(source).isTrue();
        }
    }

    @Test
    public void testObjects() {
        assertThat(covers(CollectionType.MAP, "new Map()")).isTrue();
        assertThat(covers(CollectionType.MAP, "Object.assign(new Map(), { extra: 1 })")).isTrue();
        assertThat(covers(CollectionType.MAP, "class Plain extends Map { }; new Plain()")).isTrue();
        assertThat(covers(CollectionType.MAP, "new Plain()")).isTrue();
        assertThat(covers(CollectionType.MAP, "Plain.prototype[Symbol.iterator] = () => 1; new Plain()")).isFalse();
        assertThat(covers(CollectionType.MAP, "delete Plain.prototype[Symbol.iterator]; new Plain()")).isTrue();
        assertThat(covers(CollectionType.MAP, "new (class extends Map { [Symbol.iterator]() { } })()")).isFalse();
        assertThat(covers(CollectionType.MAP, "Object.assign(new Map(), { [Symbol.iterator]: 1 })")).isFalse();
        assertThat(covers(CollectionType.MAP, "Object.setPrototypeOf(new Map(), null)")).isFalse();
        assertThat(covers(CollectionType.MAP, "Object.setPrototypeOf(new Map(), new Proxy(Map.prototype, {}))"))
                .isFalse();
        assertThat(covers(CollectionType.MAP, "new Set()")).isFalse();
        assertThat(covers(CollectionType.TYPED_ARRAY, "new Uint8Array(1)")).isTrue();
        assertThat(covers(CollectionType.TYPED_ARRAY, "new Float64Array(1)")).isTrue();
        assertThat(covers(CollectionType.TYPED_ARRAY, "Uint8Array.prototype[Symbol.iterator] = 1; new Uint8Array(1)"))
                .isFalse();
        assertThat(covers(CollectionType.TYPED_ARRAY, "new Float64Array(1)")).isTrue();
        assertThat(CollectionType.of(context.eval("'text'"))).isEqualTo(CollectionType.STRING);
        assertThat(CollectionType.of(context.eval("new WeakMap()"))).isNull();
    }
}
