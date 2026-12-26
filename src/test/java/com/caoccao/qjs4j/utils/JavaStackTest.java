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
package com.caoccao.qjs4j.utils;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

public class JavaStackTest {
    @Test
    public void testRoomAtTheEndOfTheStack() throws InterruptedException {
        List<Integer> rooms = new ArrayList<>(100_000);
        Thread thread = new Thread(null, () -> {
            try {
                descend(new JavaStack(), rooms);
            } catch (StackOverflowError e) {
                // The callers have looked for room.
            }
        }, "small-stack", 512 * 1024);
        thread.start();
        thread.join();
        // Each caller gives some of the stack back, until there is enough.
        assertThat(rooms.get(0)).isBetween(0, JavaStack.LEVELS / 2);
        assertThat(rooms.get(rooms.size() / 2)).isBetween(rooms.get(0), JavaStack.LEVELS - 1);
        assertThat(rooms.get(rooms.size() - 1)).isEqualTo(JavaStack.LEVELS);
    }

    @Test
    public void testRoomFarFromTheEndOfTheStack() {
        assertThat(new JavaStack().measure()).isEqualTo(JavaStack.LEVELS);
        assertThatCode(JavaStack::reserve).doesNotThrowAnyException();
    }

    private static void descend(JavaStack stack, List<Integer> rooms) {
        try {
            descend(stack, rooms);
        } catch (StackOverflowError e) {
            if (rooms.isEmpty() || rooms.get(rooms.size() - 1) < JavaStack.LEVELS) {
                rooms.add(stack.measure());
            }
            throw e;
        }
    }
}
