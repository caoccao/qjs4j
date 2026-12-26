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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The caches of names a function resolves in the global scope: global lexical bindings, which the cache holds by their
 * slot, and global object properties, which it finds by the global object's shape.
 */
public class GlobalVariableCacheTest extends BaseJavetTest {
    @Test
    public void testAFunctionWhoseEvalDeclaresVariablesResolvesGlobalsByName() {
        // A sloppy direct eval may declare a binding that shadows a global, so the function's global references are
        // resolved by name rather than through the cache.
        assertStringWithJavet("""
                var g1 = 0;
                function f() {
                  eval('var local = 1');
                  g1 = 2;
                  g1 += 3;
                  g1++;
                  return [typeof g1, g1, typeof local].join();
                }
                [f(), g1].join(' ')""");
    }

    @Test
    public void testAssignmentToReadOnlyGlobal() {
        // A read-only property is left to the general assignment: silently ignored in sloppy code, a TypeError in
        // strict code.
        assertStringWithJavet("""
                (() => {
                  const results = [];
                  for (let i = 0; i < 3; i++) {
                    try {
                      NaN = i;
                      results.push(String(NaN));
                    } catch (e) {
                      results.push(e.name);
                    }
                  }
                  return results.join();
                })()""");
    }

    @Test
    public void testClosedRealmKeepsNoCachedValue() throws InterruptedException {
        // An embedder keeps a function and its compiled code past the realm's close; the value the function's cache
        // found is the realm's, and goes with it.
        JSRuntime realmRuntime = new JSRuntime();
        JSContext realm = realmRuntime.createContext();
        realm.eval("let cached = { payload: 'realm' }; function readCached() { return cached; }");
        JSBytecodeFunction readCached = (JSBytecodeFunction) realm.eval("readCached");
        WeakReference<JSValue> value = new WeakReference<>(realm.eval("readCached()"));
        assertThat(realm.eval("readCached().payload").toJavaObject()).isEqualTo("realm");
        Bytecode bytecode = readCached.getBytecode();
        realm.close();
        realmRuntime.close();
        assertThat(ReclamationCheck.isReclaimed(value)).as("the closed realm's value is still cached").isTrue();
        Reference.reachabilityFence(readCached);
        Reference.reachabilityFence(bytecode);
    }

    @Test
    public void testGlobalAssignmentChecksSourceAndTarget() {
        assertStringWithJavet("""
                globalThis.sourceValue = 7;
                globalThis.destination = 0;
                function copy(n) { destination = sourceValue + n; return destination; }
                function assign(v) { destination = v; return destination === v; }
                const log = [copy(1), copy(2), copy(3), assign('text'), assign({})];
                Object.defineProperty(globalThis, 'sourceValue', {
                  configurable: true, get() { log.push('read'); return 40; }
                });
                log.push(copy(4));
                Object.defineProperty(globalThis, 'destination', { writable: false });
                for (const n of [5, 6]) {
                  try { log.push(assign(n)); } catch (e) { log.push(e.name); }
                }
                delete globalThis.sourceValue;
                try { copy(6); } catch (e) { log.push(e.name); }
                log.push(destination);
                log.join()
                """);
    }

    @Test
    public void testGlobalLexicalBindings() {
        assertStringWithJavet("""
                let counter = 0;
                const limit = 3;
                (() => {
                  const bump = () => { counter = counter + 1; return counter; };
                  for (let i = 0; i < limit; i++) {
                    bump();
                  }
                  let attempt;
                  try {
                    limit = 4;
                  } catch (e) {
                    attempt = e.name;
                  }
                  return counter + ' ' + limit + ' ' + attempt;
                })()""");
    }

    @Test
    public void testGlobalPropertyChanges() {
        // The cache follows the global object as properties are added, deleted and redefined.
        assertStringWithJavet("""
                var shared = 1;
                (() => {
                  const read = () => shared;
                  const write = (v) => { shared = v; };
                  const results = [read()];
                  write(2);
                  results.push(read());
                  globalThis.extra = 'grow';
                  results.push(read());
                  Object.defineProperty(globalThis, 'shared', { get() { return 'getter'; }, configurable: true });
                  results.push(read());
                  delete globalThis.shared;
                  results.push(typeof globalThis.shared);
                  return results.join();
                })()""");
    }

    @Test
    public void testGlobalShadowedByLaterLexicalDeclaration() {
        resetContext();
        context.eval("""
                globalThis.shadowed = 'property';
                var readShadowed = () => shadowed;
                readShadowed();""");
        context.eval("let shadowed = 'lexical';");
        assertThat(context.eval("readShadowed()").toJavaObject()).isEqualTo("lexical");
    }

    @Test
    public void testGlobalUpdateFallsBackBeforeCoercion() {
        assertStringWithJavet("""
                globalThis.updateTarget = 1;
                function change(n) { updateTarget = updateTarget + n; }
                change(1);
                change(2);
                const log = [];
                change({ valueOf() {
                  log.push('convert', updateTarget);
                  Object.defineProperty(globalThis, 'updateTarget', {
                    configurable: true,
                    get() { log.push('get'); return 10; },
                    set(v) { log.push('set', v); }
                  });
                  return 3;
                }});
                change(4);
                delete globalThis.updateTarget;
                try { change(5); } catch (e) { log.push(e.name); }
                log.join()
                """, """
                let total = 0;
                function add(v) { total += v; return total; }
                [add(1), add(2), add('3'), add(4)].join()
                """, """
                var count = 1;
                function update(n) { return count += n; }
                function reset() { count = 40; return 3; }
                const log = [update(1), update(2), count++, ++count];
                count += reset();
                log.push(count, update(5), count);
                log.join()
                """);
    }

    @Test
    public void testGlobalUpdateRejectsInvalidWrites() {
        assertStringWithJavet("""
                globalThis.fixedNumber = 4;
                function increase(n) { fixedNumber += n; }
                increase(1);
                increase(1);
                Object.defineProperty(globalThis, 'fixedNumber', { writable: false });
                const log = [];
                for (let i = 0; i < 3; i++) {
                  try { increase(i); } catch (e) { log.push(e.name); }
                  log.push(fixedNumber);
                }
                log.join()
                """, """
                const log = [];
                function increase() { locked = locked + 1; }
                try { increase(); } catch (e) { log.push(e.name); }
                const locked = 42;
                for (let i = 0; i < 2; i++) {
                  try { increase(); } catch (e) { log.push(e.name); }
                }
                log.push(locked);
                log.join()
                """);
    }

    @Test
    public void testNumericGlobalUpdates() {
        assertStringWithJavet("""
                var numericTotal = 0;
                let numericBits = 0;
                function update(n) {
                  numericTotal = (numericTotal + n) | 0;
                  numericBits = (numericBits + n) & 255;
                  numericBits ^= 3;
                  numericBits *= -1;
                  return numericTotal + ':' + numericBits;
                }
                [1, 2, 2147483647, 0.5, -1, NaN, Infinity, 4294967301].map(update).join()
                """, """
                let product = 1;
                function multiply(n) {
                  product *= n;
                  return Object.is(product, -0) ? '-0' : String(product);
                }
                [1, -2, 0, -1, Infinity].map(multiply).join()
                """, """
                var firstNumber = 2, secondNumber = 10;
                function change(n) {
                  firstNumber = secondNumber + n;
                  secondNumber = secondNumber / n;
                  return [firstNumber, secondNumber].join();
                }
                [change(2), change(4), change(0)].join()
                """);
    }

    @Test
    public void testRealmsSharingCodeKeepToTheirOwnGlobals() {
        // Independent functions can share the instruction stream and cache each realm's global separately.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcodeAtom(Opcode.GET_VAR, "shared");
        emitter.emitOpcode(Opcode.RETURN);
        Bytecode bytecode = emitter.build(0);
        try (JSRuntime otherRuntime = new JSRuntime(); JSContext other = otherRuntime.createContext()) {
            context.eval("var shared = 'first'");
            other.eval("var shared = 'second'");
            JSBytecodeFunction first = new JSBytecodeFunction(context, bytecode, "read", 0, JSValue.NO_ARGS, null, true,
                    false, false, false, true, "function read() { [bytecode] }");
            JSBytecodeFunction second = new JSBytecodeFunction(other, bytecode, "read", 0, JSValue.NO_ARGS, null, true,
                    false, false, false, true, "function read() { [bytecode] }");
            for (int i = 0; i < 3; i++) {
                assertThat(context.getVirtualMachine().execute(first, JSUndefined.INSTANCE, JSValue.NO_ARGS)
                        .toJavaObject()).isEqualTo("first");
                assertThat(
                        other.getVirtualMachine().execute(second, JSUndefined.INSTANCE, JSValue.NO_ARGS).toJavaObject())
                        .isEqualTo("second");
            }
            GlobalVariableCache cache = first.getTemplate().getCaches().getGlobalVariableCache(0);
            GlobalVariableCache otherCache = second.getTemplate().getCaches().getGlobalVariableCache(0);
            assertThat(otherCache).isNotSameAs(cache);
            assertThat(otherCache.get(other).toJavaObject()).isEqualTo("second");
            assertThat(otherCache.get(context)).isNull();
            assertThat(cache.get(context).toJavaObject()).isEqualTo("first");
            assertThat(cache.get(other)).isNull();
            assertThat(cache.record(other)).isNull();
            assertThat(cache.get(context).toJavaObject()).isEqualTo("first");
        }
    }

    @Test
    public void testWriteGlobalLexicalBindingCreatesBinding() {
        resetContext();
        context.writeGlobalLexicalBinding("embedded", new JSString("from Java"));
        assertThat(context.eval("(() => embedded)()").toJavaObject()).isEqualTo("from Java");
        assertThat(context.hasGlobalLexicalBinding("embedded")).isTrue();
    }
}
