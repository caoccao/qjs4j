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
package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSUndefined;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

public class ArrayJoinStackTest extends BaseTest {
    @Test
    public void testArraysThatAreBeingJoined() {
        Set<JSObject> stack = context.getArrayJoinStack();
        List<List<JSObject>> seen = new ArrayList<>();
        context.getGlobalObject().set("look",
                new JSNativeFunction(context, "look", 0, (callContext, receiver, args) -> {
                    seen.add(new ArrayList<>(stack));
                    assertThat(stack).hasSize(seen.get(seen.size() - 1).size());
                    return JSUndefined.INSTANCE;
                }));
        JSObject arrays = (JSObject) context.eval("""
                const inner = [{ toString() { look(); return 'x'; } }];
                const outer = [inner, { toString() { look(); return inner.join(); } }];
                look();
                outer.join();
                look();
                [outer, inner]""");
        JSObject outer = (JSObject) arrays.get(0);
        JSObject inner = (JSObject) arrays.get(1);
        assertThat(seen).hasSize(5);
        assertThat(seen.get(0)).isEmpty();
        assertThat(seen.get(1)).containsExactlyInAnyOrder(outer, inner);
        assertThat(seen.get(2)).containsExactly(outer);
        assertThat(seen.get(3)).containsExactlyInAnyOrder(outer, inner);
        assertThat(seen.get(4)).isEmpty();
    }

    @Test
    public void testArraysThatTheHostAdds() {
        Set<JSObject> stack = context.getArrayJoinStack();
        JSObject array = (JSObject) context.eval("var array = [1, 2]; array");
        assertThat(stack.add(array)).isTrue();
        assertThat(stack.add(array)).isFalse();
        assertThat(context.eval("array.join() + String([[3], array, 4])").toString()).isEqualTo("3,,4");
        assertThat(stack).containsExactly(array);
        assertThat(stack.remove(array)).isTrue();
        assertThat(stack.remove(array)).isFalse();
        assertThat(context.eval("array.join() + String([[3], array, 4])").toString()).isEqualTo("1,23,1,2,4");
    }

    @Test
    public void testSetOperations() {
        Set<JSObject> stack = context.getArrayJoinStack();
        JSObject first = context.createJSArray();
        JSObject second = context.createJSArray();
        stack.addAll(List.of(first, second));
        assertThat(stack).hasSize(2).contains(first, second).doesNotContain(context.createJSArray());
        assertThat(stack.contains("text")).isFalse();
        Iterator<JSObject> iterator = stack.iterator();
        assertThatThrownBy(iterator::remove).isInstanceOf(IllegalStateException.class);
        JSObject removed = iterator.next();
        iterator.remove();
        assertThat(stack).hasSize(1).doesNotContain(removed);
        iterator.next();
        assertThatThrownBy(iterator::next).isInstanceOf(NoSuchElementException.class);
        // The place of the outermost array is free, but the other one is still there.
        assertThat(stack.add(second)).isFalse();
        assertThatThrownBy(() -> stack.add(null)).isInstanceOf(NullPointerException.class);
        stack.clear();
        assertThat(stack).isEmpty();
    }
}
