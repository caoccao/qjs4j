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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;

/**
 * Modules that import each other. Linking creates the variables and the functions of every module before the first
 * statement of any runs, so a function can be called before its module is evaluated, a {@code var} is undefined until
 * then, and any other variable is in its temporal dead zone. Compared with V8.
 */
public class JSModuleCycleTest extends ModuleJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        writeModule("log.mjs",
                """
                        export const lines = [];
                        export function log(name, read) {
                          try { lines.push(name + '=' + String(read())); } catch (e) { lines.push(name + '=' + e.name + ': ' + e.message); }
                        }
                        """);
    }

    @Test
    public void testAssigningToAnImport() throws IOException {
        writeModule("a.mjs", "export let x = 1; export function set(value) { x = value; }");
        assertModuleWithJavet("""
                import { x, set } from './a.mjs';
                import * as ns from './a.mjs';
                import { log, lines } from './log.mjs';
                log('assign', () => { x = 2; });
                log('compound', () => { x += 2; });
                log('update', () => x++);
                log('pattern', () => { [x] = [2]; });
                log('eval', () => eval('x = 2'));
                log('closure', () => (() => { x = 2; })());
                log('namespace', () => { ns.x = 2; });
                log('shadow', () => { let x = 5; x = 6; return x; });
                set(7);
                log('live', () => [x, ns.x, eval('x')]);
                globalThis.read = () => lines.join('\\n');
                """, "read()");
    }

    @Test
    public void testAssigningToAnImportWithoutAValue() throws IOException {
        writeModule("a.mjs", "import './b.mjs'; export let x = 1; export const c = 2;");
        writeModule("b.mjs", """
                import { x, c } from './a.mjs';
                import { log } from './log.mjs';
                let evaluated = 0;
                log('assign', () => { x = evaluated++; });
                log('constant', () => { c = 5; });
                log('compound', () => { x += evaluated++; });
                log('logical', () => { x ||= evaluated++; });
                log('update', () => ++x);
                log('pattern', () => { [x] = [evaluated++]; });
                log('closure', () => (() => { x = 2; })());
                log('evaluated', () => evaluated);
                """);
        assertModuleWithJavet(
                "import './a.mjs'; import { lines } from './log.mjs'; globalThis.read = () => lines.join('\\n');",
                "read()");
    }

    @Test
    public void testEvalSeesAnImportThatNothingElseNames() throws IOException {
        writeModule("a.mjs", "export let x = 1; export function set(value) { x = value; } export default 'value';");
        assertModuleWithJavet(
                """
                        import value, { x, set } from './a.mjs';
                        import * as ns from './a.mjs';
                        function inFunction(source) { return (() => eval(source))(); }
                        const atTheTop = eval('x + value');
                        inFunction('set(2)');
                        globalThis.read = () => [atTheTop, inFunction('x'), inFunction('ns.x + value'), inFunction('typeof y')].join();
                        """,
                "read()");
    }

    @Test
    public void testFunctionsAreCalledBeforeTheirModuleRuns() throws IOException {
        writeModule("a.mjs", """
                import { lines, log } from './log.mjs';
                import './b.mjs';
                export function f() { return 'f' + g(); }
                function g() { return 'g' + typeof lines; }
                export { g as renamed };
                export async function asynchronous() {}
                export function* generator() { yield 1; }
                export default function () { return 'the default'; }
                export function state() { return variable + lexical; }
                export var variable = 'variable';
                export let lexical = 'lexical';
                log('a', () => state());
                """);
        writeModule("b.mjs", """
                import byDefault, { f, renamed, asynchronous, generator, state } from './a.mjs';
                import * as ns from './a.mjs';
                import { log } from './log.mjs';
                log('f', () => f());
                log('renamed', () => renamed());
                log('default', () => byDefault() + byDefault.name);
                log('kinds', () => [asynchronous.name, [...generator()]]);
                log('namespace', () => ns.f === f && ns.default === byDefault);
                log('state', () => state());
                log('eval', () => eval('f()'));
                """);
        assertModuleWithJavet(
                "import './a.mjs'; import { lines } from './log.mjs'; globalThis.read = () => lines.join('\\n');",
                "read()");
    }

    @Test
    public void testFunctionsReachModulesThatRunLater() throws IOException {
        // a names b before c: when b runs and calls a function of a, that one calls a function of c.
        writeModule("a.mjs", "import './b.mjs'; import { h, late } from './c.mjs';"
                + " export function f() { return h(); } export function g() { return late; }");
        writeModule("b.mjs", "import { f, g } from './a.mjs'; import { log } from './log.mjs';"
                + " log('f', () => f()); log('g', () => g());");
        writeModule("c.mjs", "export function h() { return 'h of c'; } export const late = 'late';");
        assertModuleWithJavet("""
                import { f, g } from './a.mjs';
                import { lines } from './log.mjs';
                globalThis.read = () => [...lines, f(), g()].join('\\n');
                """, "read()");
    }

    @Test
    public void testVariablesBeforeTheirModuleRuns() throws IOException {
        writeModule("a.mjs", """
                import './b.mjs';
                export var variable = 1;
                export let lexical = 2;
                export const constant = 3;
                export class C {}
                export default 'value';
                """);
        writeModule("b.mjs",
                """
                        import value, { variable, lexical, constant, C } from './a.mjs';
                        import * as ns from './a.mjs';
                        import { log } from './log.mjs';
                        log('variable', () => variable);
                        log('lexical', () => lexical);
                        log('typeof', () => typeof lexical);
                        log('constant', () => constant);
                        log('class', () => new C());
                        log('default', () => value);
                        log('eval', () => eval('constant'));
                        log('namespace', () => ns.constant);
                        log('namespace variable', () => ns.variable);
                        log('in', () => 'constant' in ns);
                        log('names', () => Object.getOwnPropertyNames(ns));
                        log('descriptor', () => Object.getOwnPropertyDescriptor(ns, 'constant'));
                        log('later', () => globalThis.readLater = () => [variable, lexical, constant, C.name, value, ns.constant]);
                        """);
        assertModuleWithJavet("""
                import './a.mjs';
                import { lines } from './log.mjs';
                globalThis.read = () => [...lines, readLater()].join('\\n');
                """, "read()");
    }
}
