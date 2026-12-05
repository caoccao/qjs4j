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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import org.junit.jupiter.api.Test;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A captured local is a {@link VarRef} into its frame's locals array, and the frame closes its VarRefs when it exits,
 * so a closure keeps only the variables it captured alive (QuickJS {@code close_var_refs}). The scripts check that
 * every way of sharing a captured variable still sees one binding after the frame is gone, compared with V8; the Java
 * assertions check that the VarRefs really are closed and the uncaptured locals really are released.
 */
public class ClosureVarRefLifetimeTest extends BaseJavetTest {
    @Test
    public void testAFrameKeptAsADirectEvalScopeStaysAttached() {
        // A closure whose body calls eval resolves the creating frame's locals by name after it exits, so that
        // frame keeps its VarRefs on its locals.
        assertStringWithJavet("""
                function outer() {
                  var x = 1;
                  var inc = () => x++;
                  var get = function () { return eval('x'); };
                  return [inc, get];
                }
                var [inc, get] = outer();
                inc();
                var afterInc = get();
                [afterInc, inc(), get()].join()""", """
                function outer(a) {
                  eval('var a = 5');
                  return [() => a, (v) => { a = v; }, function () { return eval('a'); }];
                }
                var [read, write, evalRead] = outer(1);
                write(7);
                [read(), evalRead()].join()""");
        JSBytecodeFunction getter = (JSBytecodeFunction) context.eval("""
                function outer() { var x = 1; var inc = () => x++; return function () { return eval('x') + inc(); }; }
                var getter = outer();
                getter""");
        assertThat(Arrays.stream(getter.getVarRefs()).anyMatch(VarRef::isOpen)).isTrue();
        assertThat(context.eval("[getter(), getter()].join()").toString()).isEqualTo("2,4");
    }

    @Test
    public void testCapturedVariablesStaySharedAfterTheFrameExits() {
        assertStringWithJavet("""
                function counter() {
                  var count = 0;
                  return { inc: () => ++count, get: function () { return count; }, reset() { count = 0; } };
                }
                var c = counter();
                c.inc(); c.inc();
                var before = c.get();
                c.reset();
                [before, c.get(), c.inc(), c.get()].join()""", """
                function make(a, b) {
                  var args = arguments;
                  return [() => a, (v) => { args[0] = v; }, () => args[0], (v) => { a = v; }, () => b];
                }
                var [readA, writeArgs, readArgs, writeA, readB] = make(1, 2);
                writeArgs(5);
                var afterArgsWrite = [readA(), readArgs()].join();
                writeA(9);
                [afterArgsWrite, readA(), readArgs(), readB()].join('|')""", """
                function* gen() {
                  var seen = 0;
                  var peek = () => seen;
                  seen = yield peek;
                  return () => seen + 100;
                }
                var g = gen();
                var peek = g.next().value;
                var late = g.next(5).value;
                [peek(), late(), g.next().done].join()""", """
                var fs = [];
                for (let i = 0; i < 3; i++) { const k = i * 10; fs.push(() => i + k); }
                function make() { var out = []; for (let j = 0; j < 2; j++) out.push(() => j); return out; }
                fs.concat(make()).map(f => f()).join()""");
    }

    @Test
    public void testClosuresSurviveAFrameLeftByAnEngineException() {
        // A native getter that throws a carrier ends the frame outside the opcode handlers; the closure the frame
        // made keeps its variable.
        JSNativeFunction jsException = new JSNativeFunction(context, "jsException", 0, (ctx, thisArg, args) -> {
            throw new JSException(new JSString("thrown value"));
        });
        JSNativeFunction rangeError = new JSNativeFunction(context, "rangeError", 0, (ctx, thisArg, args) -> {
            throw new JSRangeErrorException("from native getter");
        });
        PropertyDescriptor first = new PropertyDescriptor();
        first.setGetter(jsException);
        context.getGlobalObject().defineProperty(PropertyKey.fromString("throwsJSException"), first);
        PropertyDescriptor second = new PropertyDescriptor();
        second.setGetter(rangeError);
        context.getGlobalObject().defineProperty(PropertyKey.fromString("throwsRangeError"), second);
        assertThat(context.eval("""
                var saved = [];
                function leave(read) { let x = 'kept ' + saved.length; saved.push(() => x); return read(); }
                var outcomes = [];
                try { leave(() => throwsJSException); } catch (e) { outcomes.push(String(e)); }
                try { leave(() => throwsRangeError); } catch (e) { outcomes.push(e.name); }
                outcomes.concat(saved.map(f => f())).join()""").toString())
                .isEqualTo("thrown value,RangeError,kept 0,kept 1");
    }

    @Test
    public void testDirectEvalThatRedeclaresACapturedLocal() {
        assertStringWithJavet("""
                function f() { var x = 1; var g = () => x; eval('var x = 5'); return g; }
                function h() { var x = 1; var g = () => x; eval('x = 7'); return [g, () => x]; }
                function k() { var x = 1; eval('var x = 9'); var g = () => x; return g; }
                function m(a) { var x = a; var g = function () { return x; }; eval('var x = x + 1'); x++; return g; }
                var hh = h();
                [f()(), hh[0](), hh[1](), k()(), m(3)()].join()""");
    }

    @Test
    public void testFramesThatExitByExceptionOrTailCallCloseToo() {
        assertStringWithJavet("""
                var leaked;
                function failing() {
                  var secret = 'kept';
                  leaked = () => secret;
                  throw new Error('out');
                }
                try { failing(); } catch (e) { }
                leaked()""", """
                'use strict';
                var keep;
                function target(v) { return v + 1; }
                function tail(n) { var captured = n * 2; keep = () => captured; return target(captured); }
                [tail(4), keep()].join()""", """
                async function work() {
                  var state = 'start';
                  var read = () => state;
                  await null;
                  state = 'after await';
                  return read;
                }
                work().then(read => read())""");
    }

    @Test
    public void testTheExitingFrameClosesItsVarRefsAndReleasesUncapturedLocals() throws InterruptedException {
        JSBytecodeFunction closure = (JSBytecodeFunction) context.eval("""
                var holder = { big: new Array(1000).fill(1) };
                function make(h) {
                  var big = h.big;
                  h.big = null;
                  var small = big.length;
                  return function () { return small; };
                }
                make({ big: [1, 2, 3] })""");
        assertThat(closure.getVarRefs()).isNotEmpty();
        assertThat(Arrays.stream(closure.getVarRefs()).noneMatch(VarRef::isOpen)).isTrue();

        WeakReference<JSValue> big = weakly(context.eval("holder.big"));
        assertThat(big.refersTo(null)).isFalse();
        // The second call reuses the operand-stack slot the first one popped the array from, so afterwards only the
        // first call's frame could still reach it.
        context.eval("var kept = make(holder); holder = null; make({ big: [0] }); 0");
        assertThat(context.eval("kept()").toString()).isEqualTo("1000");
        assertThat(ReclamationCheck.isReclaimed(big)).as("the uncaptured array outlived its frame").isTrue();
        Reference.reachabilityFence(closure);
    }

    @Test
    public void testVarRefCells() {
        JSValue[] slots = new JSValue[2];
        VarRef open = new VarRef(slots, 1);
        assertThat(open.isOpen()).isTrue();
        assertThat(open.get().isUndefined()).isTrue();
        open.set(context.eval("'shared'"));
        assertThat(slots[1].toString()).isEqualTo("shared");
        open.close();
        assertThat(open.isOpen()).isFalse();
        open.close();
        open.set(context.eval("'own'"));
        assertThat(open.get().toString()).isEqualTo("own");
        assertThat(slots[1].toString()).as("a closed cell no longer writes through").isEqualTo("shared");
        VarRef standalone = new VarRef(context.eval("42"));
        assertThat(standalone.isOpen()).isFalse();
        assertThat(standalone.get().toString()).isEqualTo("42");
    }

    private static WeakReference<JSValue> weakly(JSValue value) {
        return new WeakReference<>(value);
    }
}
