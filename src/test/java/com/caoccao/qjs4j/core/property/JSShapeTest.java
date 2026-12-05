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

package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared shapes: objects built the same way share one, and an object that deletes, reconfigures or keeps adding
 * properties moves to a shape of its own.
 */
public class JSShapeTest extends BaseJavetTest {
    @Test
    public void testAttributeChangeGivesTheObjectItsOwnShape() {
        JSShape root = JSShape.createRoot();
        JSShape shared = root.addProperty(key("a"), JSShape.DEFAULT_DATA);
        assertThat(shared.changeFlags(0, JSShape.DEFAULT_DATA)).isSameAs(shared);
        JSShape owned = shared.changeFlags(0, JSShape.ENUMERABLE);
        assertThat(owned).isNotSameAs(shared);
        assertThat(owned.isShared()).isFalse();
        assertThat(owned.getFlagsAt(0)).isEqualTo(JSShape.ENUMERABLE);
        assertThat(shared.getFlagsAt(0)).isEqualTo(JSShape.DEFAULT_DATA);
        int version = owned.getVersion();
        assertThat(owned.changeFlags(0, JSShape.WRITABLE)).isSameAs(owned);
        assertThat(owned.getVersion()).isGreaterThan(version);
    }

    @Test
    public void testCompactionKeepsTheLiveProperties() {
        JSShape shape = JSShape.createRoot().addProperty(key("a"), JSShape.DEFAULT_DATA);
        shape = shape.addProperty(key("b"), JSShape.DEFAULT_DATA).addProperty(key("c"), JSShape.ENUMERABLE);
        JSShape owned = shape.removeProperty(1);
        assertThat(owned.isShared()).isFalse();
        assertThat(shape.getPropertyOffset(key("b"))).isEqualTo(1);
        int version = owned.getVersion();
        owned.compact();
        assertThat(owned.getVersion()).isGreaterThan(version);
        assertThat(owned.getPropertyCount()).isEqualTo(2);
        assertThat(owned.getPropertyOffset(key("c"))).isEqualTo(1);
        assertThat(owned.getFlagsAt(1)).isEqualTo(JSShape.ENUMERABLE);
        // Nothing left to compact: the shape stays as it is.
        version = owned.getVersion();
        owned.compact();
        assertThat(owned.getVersion()).isEqualTo(version);
        assertThat(owned.toString()).isEqualTo("JSShape{properties=[a, c], total=2, deleted=0, shared=false}");
    }

    @Test
    public void testLiveShapeKeepsItsPathFromTheRoot() throws InterruptedException {
        // Only the {x, y} shape refers to the {x} shape it was added to, and that keeps the transition through it.
        JSShape root = JSShape.createRoot();
        JSShape xy = root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA);
        WeakReference<JSShape> x = new WeakReference<>(root.addProperty(key("x"), JSShape.DEFAULT_DATA));
        assertThat(ReclamationCheck.isReclaimed(x)).as("the {x} shape under a live {x, y} shape").isFalse();
        assertThat(root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA))
                .isSameAs(xy);
    }

    @Test
    public void testObjectsBuiltAlikeShareShapes() {
        JSShape root = JSShape.createRoot();
        JSShape first = root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA);
        JSShape second = root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA);
        assertThat(second).isSameAs(first);
        assertThat(first.isShared()).isTrue();
        assertThat(first.getVersion()).isZero();
        // Another key, or the same key with other attributes, is another transition.
        JSShape other = root.addProperty(key("x"), JSShape.ENUMERABLE);
        assertThat(other).isNotSameAs(root.addProperty(key("x"), JSShape.DEFAULT_DATA));
        assertThat(root.addProperty(key("x"), JSShape.ENUMERABLE)).isSameAs(other);
        assertThat(root.addProperty(key("z"), JSShape.DEFAULT_DATA))
                .isSameAs(root.addProperty(key("z"), JSShape.DEFAULT_DATA));
        assertThat(first.toString()).isEqualTo("JSShape{properties=[x, y], total=2, deleted=0, shared=true}");
    }

    @Test
    public void testShapeAttributesThroughScript() {
        assertStringWithJavet("""
                (() => {
                  const make = () => ({ a: 1, b: 2 });
                  const plain = make();
                  const reconfigured = make();
                  Object.defineProperty(reconfigured, 'a', { enumerable: false });
                  const deleted = make();
                  delete deleted.a;
                  deleted.a = 3;
                  return [Object.keys(plain), Object.keys(reconfigured), Object.keys(deleted)].join(' | ');
                })()""");
    }

    @Test
    public void testSharedTreeStopsGrowing() {
        JSShape root = JSShape.createRoot();
        // Held, so that the children the root refers to weakly stay alive.
        List<JSShape> children = new ArrayList<>();
        for (int i = 0; i <= JSShape.MAX_TRANSITIONS; i++) {
            JSShape child = root.addProperty(key("k" + i), JSShape.DEFAULT_DATA);
            assertThat(child.isShared()).isTrue();
            children.add(child);
        }
        // The root records its first transition and as many more as it may: the next property is the object's own.
        JSShape beyond = root.addProperty(key("beyond"), JSShape.DEFAULT_DATA);
        assertThat(beyond.isShared()).isFalse();
        assertThat(beyond.getPropertyOffset(key("beyond"))).isZero();

        JSShape wide = root.addProperty(key("k0"), JSShape.DEFAULT_DATA);
        for (int i = 1; i < JSShape.MAX_SHARED_PROPERTY_COUNT; i++) {
            wide = wide.addProperty(key("p" + i), JSShape.DEFAULT_DATA);
        }
        assertThat(wide.isShared()).isTrue();
        assertThat(wide.getPropertyOffset(key("p40"))).isEqualTo(40);
        JSShape dictionary = wide.addProperty(key("last"), JSShape.DEFAULT_DATA);
        assertThat(dictionary.isShared()).isFalse();
        assertThat(dictionary.getPropertyCount()).isEqualTo(JSShape.MAX_SHARED_PROPERTY_COUNT + 1);
        // An owned shape grows in place.
        assertThat(dictionary.addProperty(key("more"), JSShape.DEFAULT_DATA)).isSameAs(dictionary);
        assertThat(dictionary.getPropertyOffset(key("more"))).isEqualTo(JSShape.MAX_SHARED_PROPERTY_COUNT + 1);
        assertThat(children).hasSize(JSShape.MAX_TRANSITIONS + 1);
    }

    private static JSPropertyKey key(String name) {
        return JSPropertyKey.fromString(name);
    }
}
