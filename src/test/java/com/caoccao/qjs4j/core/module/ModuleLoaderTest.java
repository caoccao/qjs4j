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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.IJSModuleLoader;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUint8Array;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ModuleLoader}: which module an import or an evaluation is of, what happens to one that cannot be loaded, and
 * the payloads whose default export the engine makes. JavaScript cannot see most of it, so these cases have no V8
 * counterpart.
 */
public class ModuleLoaderTest extends ModuleFileTest {
    private JSException importFailure(String specifier) {
        try {
            importModule(specifier, null);
        } catch (JSException failure) {
            assertThat(context.hasPendingException()).as("the exception carries the error alone").isFalse();
            return failure;
        }
        throw new AssertionError("import of " + specifier + " must fail");
    }

    private JSObject importModule(String specifier, Map<String, String> attributes) {
        return context.loadDynamicImportModule(specifier, moduleDirectory.resolve("main.mjs").toString(), attributes);
    }

    @Test
    public void testADeferredModuleIsEvaluatedWhenItsNamespaceIsUsed() throws IOException {
        writeModule("awaiting.mjs", "await null; globalThis.log.push('awaiting');");
        writeModule("lazy.mjs", "import './awaiting.mjs'; globalThis.log.push('lazy'); export const x = 1;");
        context.eval("globalThis.log = []");
        JSObject namespace = context.loadDynamicImportModuleDeferred("./lazy.mjs",
                moduleDirectory.resolve("main.mjs").toString(), null);
        assertThat(context.eval("log.join()").toString()).as("only what has a top-level await").isEqualTo("awaiting");
        assertThat(read(namespace, "x")).isEqualTo("1");
        assertThat(context.eval("log.join()").toString()).isEqualTo("awaiting,lazy");
    }

    @Test
    public void testADeferredNamespaceHasThePropertiesOfTheModule() throws IOException {
        for (int i = 0; i < 9; i++) {
            writeModule("lazy" + i + ".mjs", "runs.push(" + i + "); export let x = 1; export default 'value';");
        }
        assertThat(evaluateModuleResult("main.mjs", """
                import defer * as n0 from './lazy0.mjs';
                import defer * as n1 from './lazy1.mjs';
                import defer * as n2 from './lazy2.mjs';
                import defer * as n3 from './lazy3.mjs';
                import defer * as n4 from './lazy4.mjs';
                import defer * as n5 from './lazy5.mjs';
                import defer * as n6 from './lazy6.mjs';
                import defer * as n7 from './lazy7.mjs';
                import defer * as n8 from './lazy8.mjs';
                globalThis.runs = [];
                const symbol = Symbol.toStringTag;
                const lines = [n8[symbol], symbol in n8, delete n8.then, n8.then, Object.getPrototypeOf(n8),
                  Object.hasOwn(n8, symbol), Object.isExtensible(n8), Reflect.defineProperty(n8, 'then', { value: 1 })];
                lines.push('runs ' + runs.length, n0.x, 'x' in n1, 'y' in n1, Object.hasOwn(n2, 'x'), Object.keys(n3),
                  Reflect.ownKeys(n4).length, Reflect.deleteProperty(n5, 'x'), Reflect.deleteProperty(n5, 'y'),
                  Reflect.defineProperty(n6, 'x', { value: 1 }), Reflect.defineProperty(n6, 'x', { value: 2 }),
                  JSON.stringify(Object.getOwnPropertyDescriptor(n7, 'default')), Object.create(n8).x);
                globalThis.result = [...lines, 'runs ' + runs.join('')].join('|');
                """)).isEqualTo("Deferred Module|true|true|||true|false|false|runs 0|1|true|false|true|default,x|3|"
                + "false|true|true|false|{\"value\":\"value\",\"writable\":true,\"enumerable\":true,"
                + "\"configurable\":false}|1|runs 012345678");
    }

    @Test
    public void testAFailedEvaluationIsTheErrorOfEveryImport() throws IOException {
        writeModule("throws.mjs", "globalThis.runs = (globalThis.runs || 0) + 1;\nthrow new Error('once');\n");
        JSException first = importFailure("./throws.mjs");
        assertThat(first).hasMessageContaining("once");
        assertThat(importFailure("./throws.mjs").getErrorValue()).isSameAs(first.getErrorValue());
        assertThat(context.eval("runs").toString()).isEqualTo("1");
    }

    @Test
    public void testAFailureInACycleFailsAllOfIt() throws IOException {
        // Node's outcome: b has completed when c throws, but its cycle has not.
        writeModule("a.mjs", "import './b.mjs'; import './c.mjs'; ran.push('a');");
        writeModule("b.mjs", "import './a.mjs'; await null; ran.push('b');");
        writeModule("c.mjs", "import './a.mjs'; import './b.mjs'; ran.push('c'); throw new Error('of c');");
        assertThat(evaluateModuleResult("main.mjs", """
                globalThis.ran = [];
                globalThis.outcomes = [];
                for (const name of ['a', 'b', 'c', 'a']) {
                  await import('./' + name + '.mjs').then(() => outcomes.push('ok'), e => outcomes.push(e.message));
                }
                """, "[ran, outcomes].join('|')")).isEqualTo("b,c|of c,of c,of c,of c");
    }

    @Test
    public void testAFileImportedAsSeveralKindsIsSeveralModules() throws IOException {
        writeModule("data.json", "{\"answer\": 42}");
        JSObject json = importModule("./data.json", Map.of("type", "json"));
        JSObject text = importModule("./data.json", Map.of("type", "text"));
        JSObject bytes = importModule("./data.json", Map.of("type", "bytes"));
        assertThat(json.get(JSPropertyKey.fromString("default"))).isInstanceOfSatisfying(JSObject.class,
                value -> assertThat(read(value, "answer")).isEqualTo("42"));
        assertThat(read(text, "default")).isEqualTo("{\"answer\": 42}");
        assertThat(bytes.get(JSPropertyKey.fromString("default"))).isInstanceOfSatisfying(JSUint8Array.class,
                value -> assertThat(value.getLength()).isEqualTo(14));
        assertThat(importModule("./data.json", Map.of("type", "json"))).isSameAs(json);
        assertThat(importModule("./data.json", Map.of("type", "text"))).isSameAs(text);
        assertThat(importModule("./data.json", Map.of("type", "bytes"))).isSameAs(bytes);
    }

    @Test
    public void testAModuleImportedWhileItRuns() throws IOException {
        // The host runs the jobs while the statements of a module run.
        context.getGlobalObject().set("runJobs",
                new JSNativeFunction(context, "runJobs", 0, (childContext, thisArg, args) -> {
                    context.processMicrotasks();
                    return JSUndefined.INSTANCE;
                }));
        context.eval("globalThis.log = [];");
        String source = """
                import('./main.mjs').then(m => log.push('x ' + m.x), e => log.push(e.message));
                runJobs();
                export const x = 1;
                log.push('end');
                if (globalThis.failing) throw new Error('failed');
                """;
        assertThat(evaluateModuleResult("main.mjs", source, "log.join()")).isEqualTo("end,x 1");
        context.eval("log = []; globalThis.failing = true;");
        context.moduleLoader().clearModuleCache();
        assertThat(moduleFailure(writeModule("main.mjs", source), source)).hasMessageContaining("failed");
        context.processMicrotasks();
        assertThat(context.eval("log.join()").toString()).isEqualTo("end,failed");

        // A module with a top-level await can complete before the cycle that it is in.
        context.eval("log = []; globalThis.failing = false;");
        writeModule("waits.mjs", "import './cycle.mjs'; await null; log.push('waited');");
        writeModule("runs.mjs", "import './cycle.mjs'; runJobs(); log.push('ran');");
        assertThat(evaluateModuleResult("cycle.mjs", """
                import './waits.mjs';
                import './runs.mjs';
                log.push('cycle');
                export const x = 1;
                """, "log.join()")).isEqualTo("waited,ran,cycle");
        assertThat(read(importModule("./cycle.mjs", null), "x")).isEqualTo("1");
    }

    @Test
    public void testAModuleOfAWaitingOneIsImportedWhileThatRuns() throws IOException {
        // The host imports a module while one that it names runs. That one had waited, and so does the import.
        context.getGlobalObject().set("importNow", new JSNativeFunction(context, "importNow", 1, (childContext, thisArg,
                args) -> context.loadDynamicImportModule(args[0].toString(), moduleDirectory + "/main.mjs")));
        writeModule("leaf.mjs", "await null; log.push('leaf');");
        writeModule("runs.mjs", "import './leaf.mjs'; log.push('runs'); importNow('./late.mjs'); log.push('ran');");
        writeModule("late.mjs", "import './runs.mjs'; log.push('late'); export const x = 1;");
        context.eval("globalThis.log = [];");
        importModule("./runs.mjs", null);
        assertThat(context.eval("log.join()").toString()).isEqualTo("leaf,runs,ran,late");
        assertThat(read(importModule("./late.mjs", null), "x")).isEqualTo("1");

        // A script imports a module that waits. The host needs the module now, so its jobs run.
        writeModule("waits.mjs", "await null; export const x = 'waited';");
        assertThat(context.eval("importNow('./waits.mjs').x").toString()).isEqualTo("waited");
    }

    @Test
    public void testAModuleThatCannotBeReadIsTriedAgain() throws IOException {
        // A specifier can resolve to something that exists and still not be a module: a directory is the usual case.
        Files.createDirectory(moduleDirectory.resolve("late.mjs"));
        for (int i = 0; i < 2; i++) {
            assertThat(importFailure("./late.mjs")).hasMessageContaining("Cannot find module");
        }
        writeModule("importer.mjs", "export { value } from './late.mjs';");
        assertThat(importFailure("./importer.mjs")).hasMessageContaining("Cannot find module");
        Files.delete(moduleDirectory.resolve("late.mjs"));
        writeModule("late.mjs", "export const value = 'there now';");
        assertThat(read(importModule("./importer.mjs", null), "value")).isEqualTo("there now");
    }

    @Test
    public void testAModuleThatDoesNotLinkIsTriedAgain() throws IOException {
        writeModule("dep.mjs", "globalThis.dependencyRan = true; export const a = 1;");
        writeModule("importer.mjs", "import { b } from './dep.mjs'; export { b };");
        for (int i = 0; i < 2; i++) {
            assertThat(importFailure("./importer.mjs")).hasMessageContaining("does not provide an export named 'b'");
        }
        assertThat(context.eval("globalThis.dependencyRan")).isSameAs(JSUndefined.INSTANCE);
        assertThat(read(importModule("./dep.mjs", null), "a")).isEqualTo("1");
    }

    @Test
    public void testAnInterruptedEvaluationCanBeRepeated() throws IOException {
        // The host ends the evaluation of a graph, whose code cannot run again. Its modules are loaded anew.
        writeModule("slow.mjs", "if (globalThis.slow) { while (true) {} } export const x = 'done';");
        writeModule("importer.mjs", "import { x } from './slow.mjs'; export { x };");
        context.eval("globalThis.slow = true");
        context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() + 50);
        assertThatThrownBy(() -> importModule("./importer.mjs", null)).isInstanceOf(JSTerminationException.class);
        context.getVirtualMachine().setExecutionDeadline(0);
        context.eval("globalThis.slow = false");
        assertThat(read(importModule("./importer.mjs", null), "x")).isEqualTo("done");
    }

    @Test
    public void testBytesAreReadOnly() throws IOException {
        writeModule("payload.bin", "AB");
        assertThat(importModule("./payload.bin", Map.of("type", "bytes")).get(JSPropertyKey.fromString("default")))
                .isInstanceOfSatisfying(JSUint8Array.class,
                        value -> assertThat(value.getBuffer().isImmutable()).isTrue());
    }

    @Test
    public void testClearingTheCacheLoadsAndEvaluatesAModuleAgain() throws IOException {
        writeModule("counter.mjs", "export const runs = globalThis.runs = (globalThis.runs || 0) + 1;"
                + " export const meta = import.meta;");
        JSObject first = importModule("./counter.mjs", null);
        assertThat(importModule("./counter.mjs", null)).isSameAs(first);
        context.moduleLoader().clearModuleCache();
        JSObject second = importModule("./counter.mjs", null);
        assertThat(read(second, "runs")).isEqualTo("2");
        assertThat(second.get(JSPropertyKey.fromString("meta")))
                .isNotSameAs(first.get(JSPropertyKey.fromString("meta")));
    }

    @Test
    public void testErrorsOfADeferredModuleReachTheRealmThatUsesIt() throws IOException {
        writeModule("lazy.mjs", "throw new Error('of lazy');");
        JSObject namespace = context.loadDynamicImportModuleDeferred("./lazy.mjs",
                moduleDirectory.resolve("main.mjs").toString(), null);
        try (JSContext other = context.getRuntime().createContext()) {
            other.getGlobalObject().set("lazy", namespace);
            assertThat(other.eval("""
                    const errors = [];
                    for (const use of [() => lazy.x, () => 'x' in lazy, () => Object.keys(lazy), () => delete lazy.x]) {
                      try { use(); errors.push('none'); } catch (e) { errors.push(e.message); }
                    }
                    errors.join()""").toString()).isEqualTo("of lazy,of lazy,of lazy,of lazy");
        }
        assertThat(context.hasPendingException()).isFalse();
    }

    @Test
    public void testImportMetaBelongsToTheModuleAndNotToItsName() {
        String name = moduleDirectory.resolve("same.mjs").toString();
        context.eval("""
                globalThis.metas = [import.meta];
                import.meta.x = 42;
                export const read = () => import.meta;
                globalThis.read = [read, () => (() => import.meta)()];""", name, true);
        context.eval("metas.push(import.meta); export const read = () => import.meta; globalThis.later = read;", name,
                true);
        assertEvalText("[metas[0] === metas[1], metas[1].x, metas[0].url === metas[1].url].join()", "false,,true");
        // Closures keep the object of their own module.
        assertEvalText("[...read.map(f => f() === metas[0]), later() === metas[1]].join()", "true,true,true");

        // A module that has thrown leaves nothing to the next attempt with the same source.
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> context.eval("""
                    globalThis.attempts ??= [];
                    attempts.push(import.meta.failed);
                    import.meta.failed = true;
                    export const v = 1;
                    throw new Error('failed');""", name, true)).isInstanceOf(JSException.class);
        }
        assertEvalText("attempts.map(String).join()", "undefined,undefined");

        // Modules without a name are no exception.
        context.eval("globalThis.unnamed = [import.meta]", "<eval>", true);
        context.eval("unnamed.push(import.meta)", "<eval>", true);
        assertEvalText("unnamed[0] === unnamed[1]", "false");
    }

    @Test
    public void testImportMetaCanBePreparedByTheHost() throws IOException {
        Path file = writeModule("prepared.mjs", "export default import.meta.dirname + ',' + Object.keys(import.meta);");
        JSObject prepared = context.createImportMetaObject(file.toString());
        prepared.set("dirname", new JSString("here"));
        assertThat(read(importModule("./prepared.mjs", null), "default")).isEqualTo("here,url,dirname");
        assertThat(context.createImportMetaObject(file.toString())).isSameAs(prepared);
        context.moduleLoader().clearModuleCache();
        assertThat(read(importModule("./prepared.mjs", null), "default")).isEqualTo("undefined,url");
        assertThat(context.createImportMetaObject(file.toString())).isNotSameAs(prepared);
    }

    @Test
    public void testImportMetaIsOneObjectPerModuleAndCarriesItsUrl() {
        ModuleLoader loader = context.moduleLoader();
        JSObject first = loader.createImportMetaObject("/modules/a.mjs");
        assertThat(loader.createImportMetaObject("/modules/a.mjs")).isSameAs(first);
        assertThat(read(first, "url")).isEqualTo("/modules/a.mjs");
        assertThat(first.getPrototype()).isNull();
        assertThat(loader.createImportMetaObject("/modules/b.mjs")).isNotSameAs(first);

        // A synthetic name is not a URL, and neither is no name at all.
        assertThat(loader.createImportMetaObject("<eval>").has(JSPropertyKey.fromString("url"))).isFalse();
        assertThat(loader.createImportMetaObject("").has(JSPropertyKey.fromString("url"))).isFalse();
        assertThat(loader.createImportMetaObject(null)).as("a module with no name still gets exactly one import.meta")
                .isSameAs(loader.createImportMetaObject(""));
    }

    @Test
    public void testJobsRunWhenTheHostImportsAModule() throws IOException {
        writeModule("jobs.mjs", "Promise.resolve().then(() => { globalThis.job = 'ran'; }); export const x = 1;");
        writeModule("throws.mjs", "Promise.resolve().then(() => { job = 'ran again'; }); throw new Error('later');");
        importModule("./jobs.mjs", null);
        assertThat(read(context.getGlobalObject(), "job")).isEqualTo("ran");
        assertThat(importFailure("./throws.mjs")).hasMessageContaining("later");
        assertThat(read(context.getGlobalObject(), "job")).isEqualTo("ran again");
    }

    @Test
    public void testJsonIsParsedByTheRealmAndNeedsItsAttribute() throws IOException {
        writeModule("data.json", "[1, 2]");
        writeModule("malformed.json", "{ not json }");
        for (int i = 0; i < 2; i++) {
            assertThat(importFailure("./data.json")).hasMessageContaining("Import attribute type must be 'json'");
        }
        context.eval("JSON.parse = () => 'replaced'");
        assertThat(
                importModule("./data.json", Map.of("type", "json")).get(JSPropertyKey.fromString("default")).toString())
                .isEqualTo("[1, 2]");
        assertThat(importFailure("./data.json")).as("although the JSON module exists now")
                .hasMessageContaining("Import attribute type must be 'json'");
        assertThatThrownBy(() -> importModule("./malformed.json", Map.of("type", "json")))
                .isInstanceOf(JSException.class).hasMessageContaining("SyntaxError");
        // The attribute says what the payload is, whatever the name of the file does.
        writeModule("data.txt", "{\"a\": 1}");
        assertThat(importModule("./data.txt", Map.of("type", "json")).get(JSPropertyKey.fromString("default")))
                .isInstanceOfSatisfying(JSObject.class, value -> assertThat(read(value, "a")).isEqualTo("1"));
    }

    @Test
    public void testNamesOfModulesAreOpaque() {
        // The names are those that a module loader could mistake for the text of another module, and the other way
        // round.
        Map<String, String> sources = Map.of("payload", "plain", "payload\0type=text", "export default 42",
                "data.json\0type=json", "export default 'code'", "data.json", "\"data\"");
        for (String source : List.of("""
                import a from 'payload' with { type: 'text' };
                import b from 'payload\\0type=text';
                import c from 'data.json' with { type: 'json' };
                import d from 'data.json\\0type=json';
                globalThis.values = [a, b, c, d];""", """
                import d from 'data.json\\0type=json';
                import c from 'data.json' with { type: 'json' };
                import b from 'payload\\0type=text';
                import a from 'payload' with { type: 'text' };
                globalThis.values = [a, b, c, d];""")) {
            JSRuntimeOptions options = new JSRuntimeOptions().setModuleLoader(new IJSModuleLoader() {
                @Override
                public byte[] load(String key) {
                    return sources.get(key).getBytes(StandardCharsets.UTF_8);
                }

                @Override
                public String resolve(String specifier, String referrer) {
                    return sources.containsKey(specifier) ? specifier : null;
                }
            });
            try (JSRuntime runtime = new JSRuntime(options); JSContext realm = runtime.createContext()) {
                realm.eval(source, "main.mjs", true);
                assertThat(realm.eval("values.join()").toString()).isEqualTo("plain,42,data,code");
            }
        }
    }

    @Test
    public void testSourceOfTheHostIsEvaluatedOnceWhenItCanBeImported() throws IOException {
        String source = "globalThis.runs = (globalThis.runs || 0) + 1; export const x = 1; 'value';";
        Path entry = writeModule("entry.mjs", source);
        assertThat(context.eval(source, entry.toString(), true)).as("a module that exports something has no value")
                .isSameAs(JSUndefined.INSTANCE);
        context.eval(source, entry.toString(), true);
        context.eval(source, moduleDirectory + "/./sub/../entry.mjs", true);
        assertThat(read(importModule("./entry.mjs", null), "x")).isEqualTo("1");
        assertThat(context.eval("runs").toString()).isEqualTo("1");
        // Other source under the name is another module, which later imports find.
        context.eval("export const x = 2;", entry.toString(), true);
        assertThat(read(importModule("./entry.mjs", null), "x")).isEqualTo("2");
    }

    @Test
    public void testSourceOfTheHostThatFailsRunsAgain() throws IOException {
        String source = "export const x = 1; if (!globalThis.ready) throw new Error('not ready');";
        Path entry = writeModule("entry.mjs", source);
        assertThat(moduleFailure(entry, source)).hasMessageContaining("not ready");
        context.eval("globalThis.ready = true");
        context.eval(source, entry.toString(), true);
        assertThat(read(importModule("./entry.mjs", null), "x")).isEqualTo("1");

        // An import had failed before.
        writeModule("other.mjs", source.replace("ready", "prepared"));
        assertThat(importFailure("./other.mjs")).hasMessageContaining("not prepared");
        context.eval("globalThis.prepared = true");
        context.eval(source.replace("ready", "prepared"), moduleDirectory.resolve("other.mjs").toString(), true);
        assertThat(read(importModule("./other.mjs", null), "x")).isEqualTo("1");
    }

    @Test
    public void testSourceOfTheHostWithoutExportsRunsEachTime() throws IOException {
        writeModule("dep.mjs", "globalThis.dependencyRuns = (globalThis.dependencyRuns || 0) + 1;");
        String entry = writeModule("plain.mjs", "throw new Error('the host has other source');").toString();
        for (String source : new String[]{"globalThis.runs = (globalThis.runs || 0) + 1; runs;",
                "/* import */ runs += 1;", "import './dep.mjs'; runs += 1;", "await null; runs += 1;"}) {
            Object first = context.eval(source, entry, true).toJavaObject();
            Object second = context.eval(source, entry, true).toJavaObject();
            assertThat(((Number) second).intValue()).as(source).isEqualTo(((Number) first).intValue() + 1);
        }
        assertThat(context.eval("[runs, dependencyRuns].join()").toString()).isEqualTo("8,1");
        // An import finds the last evaluation.
        importModule("./plain.mjs", null);
        assertThat(context.eval("runs").toString()).isEqualTo("8");
        // One that still waits is not in the way of another.
        String waiting = "runs += 1; await new Promise(resolve => { globalThis.resume = resolve; });";
        assertThat(context.eval(waiting, entry, true)).isNotSameAs(context.eval(waiting, entry, true));
        assertThat(context.eval("runs").toString()).isEqualTo("10");
        // A module without a name of its own cannot be imported, whatever it exports.
        String exporting = "globalThis.runs++; export const x = 1;";
        context.eval(exporting, "<eval>", true);
        context.eval(exporting, "<eval>", true);
        assertThat(context.eval("runs").toString()).isEqualTo("12");
    }

    @Test
    public void testSourceThatDoesNotLoadLeavesTheModuleOfItsName() throws IOException {
        Path entry = writeModule("entry.mjs", "export const x = 1;");
        JSObject namespace = importModule("./entry.mjs", null);
        moduleFailure(entry, "import './absent.mjs';");
        assertThat(importModule("./entry.mjs", null)).isSameAs(namespace);
    }

    @Test
    public void testSpecifiersAreRelativeToTheModuleOfTheCode() throws IOException {
        // The functions run after their module has, called by a script of another directory.
        Files.createDirectory(moduleDirectory.resolve("inner"));
        writeModule("inner/dep.mjs", "export const x = 'inner';");
        writeModule("dep.mjs", "export const x = 'outer';");
        writeModule("inner/functions.mjs", """
                export const load = () => import('./dep.mjs');
                export const loadAsync = async () => { await null; return import('./dep.mjs'); };
                export const evals = [
                  () => eval("import('./dep.mjs')"),
                  () => (0, eval)("import('./dep.mjs')"),
                  () => ["import('./dep.mjs')"].map(eval)[0],
                  () => eval("eval(\\"import('./dep.mjs')\\")"),
                  eval("() => import('./dep.mjs')"),
                  () => new Function("return import('./dep.mjs')")(),
                  new Function("return (() => import('./dep.mjs'))()"),
                  () => (() => import('./dep.mjs'))(),
                ];
                export const url = () => import.meta.url;
                """);
        context.eval("import * as functions from './inner/functions.mjs'; globalThis.functions = functions;",
                moduleDirectory.resolve("main.mjs").toString(), true);
        context.eval("""
                globalThis.loaded = [];
                functions.load().then(m => loaded.push(m.x));
                functions.loadAsync().then(m => loaded.push(m.x));
                functions.evals.forEach(load => load().then(m => loaded.push(m.x), e => loaded.push(e.message)));""",
                "/elsewhere/script.js", false);
        context.processMicrotasks();
        assertThat(context.eval("loaded.join()").toString())
                .isEqualTo("inner,inner,inner,inner,inner,inner,inner,inner,inner,inner");
        assertThat(context.eval("functions.url()").toString()).endsWith("functions.mjs");
    }

    @Test
    public void testTextIsDataAndNotSource() throws IOException {
        String content = "export {}; this is arbitrary text";
        writeModule("payload.txt", content);
        assertThat(read(importModule("./payload.txt", Map.of("type", "text")), "default")).isEqualTo(content);
    }

    @Test
    public void testWithoutAHostLoaderNothingCanBeImported() throws IOException {
        Path payload = writeModule("payload.txt", "data");
        try (JSRuntime runtime = new JSRuntime(); JSContext loaderContext = runtime.createContext()) {
            assertThat(runtime.getOptions().getModuleLoader()).isNull();
            assertThatThrownBy(
                    () -> loaderContext.loadDynamicImportModule(payload.toString(), null, Map.of("type", "text")))
                    .isInstanceOf(JSException.class).hasMessageContaining("Cannot find module");
        }
    }

    private static String read(JSObject object, String name) {
        return object.get(JSPropertyKey.fromString(name)).toString();
    }
}
