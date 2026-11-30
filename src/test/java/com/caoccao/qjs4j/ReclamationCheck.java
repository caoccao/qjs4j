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

package com.caoccao.qjs4j;

import org.junit.jupiter.api.Assumptions;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;

/**
 * Whether an object the engine should have released was reclaimed, told apart from a JVM that did not collect at all.
 * <p>
 * A weak reference that survives a few {@code System.gc()} calls proves nothing by itself: the JVM may ignore them, as
 * with {@code -XX:+DisableExplicitGC}, or simply not have collected yet. A control object that nothing else references
 * is requested alongside: once it is gone a collection has happened, and a target that survived it is really retained.
 * When the control survives every attempt the check is aborted, as JUnit's assumptions abort, rather than failed.
 */
public final class ReclamationCheck {
    private static final int ATTEMPTS = 50;

    private ReclamationCheck() {
    }

    /**
     * Request collections until the target is cleared, or until one has demonstrably happened.
     *
     * @param target
     *            the reference whose referent should be unreachable
     * @return whether the target was cleared; false only after a collection that kept it
     * @throws InterruptedException
     *             when interrupted between attempts
     */
    public static boolean isReclaimed(Reference<?> target) throws InterruptedException {
        WeakReference<Object> control = new WeakReference<>(new Object());
        for (int attempt = 0; attempt < ATTEMPTS && !(control.refersTo(null) && target.refersTo(null)); attempt++) {
            System.gc();
            Thread.sleep(10);
        }
        Assumptions.assumeTrue(control.refersTo(null),
                "the JVM collected nothing, so reclamation cannot be observed (is explicit GC disabled?)");
        return target.refersTo(null);
    }
}
