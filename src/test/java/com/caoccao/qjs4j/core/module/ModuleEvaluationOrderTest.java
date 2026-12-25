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
package com.caoccao.qjs4j.core.module;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The order in which the modules of a graph run when some have a top-level await: those that do not depend on each
 * other go on while one waits, and those that wait for several run once, in the order in which they began to wait. The
 * expected orders are Node's.
 */
public class ModuleEvaluationOrderTest extends ModuleFileTest {
    private void assertOrder(String entrySource, String expected) throws IOException {
        context.eval("globalThis.ran = [];");
        assertThat(evaluateModuleResult("main.mjs", entrySource, "ran.join()")).isEqualTo(expected);
    }

    @Test
    public void testADeferredModuleDoesNotWaitForACycle() throws IOException {
        // t has completed when main uses the deferred module, and the cycle that both are in has not.
        writeModule("t.mjs", "import './main.mjs'; await null; ran.push('t'); export const t = 1;");
        writeModule("lazy.mjs", "import { t } from './t.mjs'; ran.push('lazy'); export const v = t + 1;");
        assertOrder("""
                import defer * as lazy from './lazy.mjs';
                import './t.mjs';
                ran.push('main');
                ran.push(lazy.v, lazy.v);
                """, "t,main,lazy,2,2");
    }

    @Test
    public void testADiamondOverAWaitingModuleRunsOnce() throws IOException {
        writeModule("leaf.mjs", "ran.push('leaf'); await null; ran.push('leaf after');");
        writeModule("left.mjs", "import './leaf.mjs'; ran.push('left');");
        writeModule("right.mjs", "import './leaf.mjs'; ran.push('right');");
        writeModule("top.mjs", "import './right.mjs'; import './left.mjs'; ran.push('top');");
        assertOrder("import './left.mjs'; import './right.mjs'; import './top.mjs'; ran.push('main');",
                "leaf,leaf after,left,right,top,main");
    }

    @Test
    public void testAModuleOfAFailedCycleDoesNotRun() throws IOException {
        // The cycle has failed when what m waits for completes.
        writeModule("r.mjs", "import './m.mjs'; import './fails.mjs'; ran.push('r');");
        writeModule("m.mjs", "import './r.mjs'; import './slow.mjs'; ran.push('m');");
        writeModule("slow.mjs", "ran.push('slow'); await null; await null; await null; ran.push('slow after');");
        writeModule("fails.mjs", "ran.push('fails'); await null; throw new Error('failed');");
        assertOrder("""
                const outcome = await import('./r.mjs').catch(e => e.message);
                await import('./slow.mjs');
                ran.push(outcome, await import('./m.mjs').catch(e => e.message));
                """, "slow,fails,slow after,failed,failed");
    }

    @Test
    public void testAnErrorReachesTheModulesThatWait() throws IOException {
        writeModule("leaf.mjs", "ran.push('leaf'); await null; throw new Error('of the leaf');");
        writeModule("middle.mjs", "import './leaf.mjs'; ran.push('middle');");
        writeModule("other.mjs", "ran.push('other'); await null; await null; await null; ran.push('other after');");
        assertOrder("""
                await import('./middle.mjs').catch(e => ran.push(e.message));
                await import('./leaf.mjs').catch(e => ran.push(e.message));
                await import('./other.mjs');
                """, "leaf,of the leaf,of the leaf,other,other after");
    }

    @Test
    public void testIndependentModulesGoOnWhileOneWaits() throws IOException {
        writeModule("slow.mjs", "ran.push('slow'); await null; await null; await null; ran.push('slow after');");
        writeModule("fast.mjs", "ran.push('fast'); await null; ran.push('fast after');");
        writeModule("plain.mjs", "ran.push('plain');");
        writeModule("needs-slow.mjs", "import './slow.mjs'; ran.push('needs slow');");
        writeModule("needs-both.mjs", "import './fast.mjs'; import './slow.mjs'; ran.push('needs both');");
        assertOrder("""
                import './needs-both.mjs';
                import './needs-slow.mjs';
                import './plain.mjs';
                ran.push('main');
                """, "fast,slow,plain,fast after,slow after,needs both,needs slow,main");
    }

    @Test
    public void testTheModulesOfACycleWaitForEachOther() throws IOException {
        writeModule("a.mjs", "import './b.mjs'; ran.push('a'); await null; ran.push('a after');");
        writeModule("b.mjs", "import './a.mjs'; import './c.mjs'; ran.push('b');");
        writeModule("c.mjs", "import './b.mjs'; ran.push('c'); await null; ran.push('c after');");
        writeModule("d.mjs", "import './c.mjs'; ran.push('d');");
        assertOrder("import './a.mjs'; import './d.mjs'; ran.push('main');", "c,c after,b,a,a after,d,main");
    }
}
