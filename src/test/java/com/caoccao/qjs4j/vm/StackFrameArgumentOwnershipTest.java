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
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A stack frame must own its arguments.
 * <p>
 * {@code CallOpcodes.call} passes the VM's single shared reusable buffer whenever the callee is a
 * {@link JSBytecodeFunction}. {@link StackFrame} copied it only when the function declared locals; a bytecode function
 * with no locals adopted the shared array directly, so the next borrow — by anything that frame went on to call — would
 * rewrite this frame's arguments in place.
 */
public class StackFrameArgumentOwnershipTest extends BaseJavetTest {

    private JSBytecodeFunction compile(String source) {
        return (JSBytecodeFunction) context.eval(source);
    }

    @Test
    public void testArgumentCountExceedingBufferLength() {
        JSBytecodeFunction function = compile("(function (a) { var x; return a })");
        JSValue[] buffer = {JSNumber.of(1)};
        assertThatThrownBy(
                () -> new StackFrame(function, JSUndefined.INSTANCE, buffer, 2, null, JSUndefined.INSTANCE, 0))
                .isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    public void testArgumentsSurviveANestedCallFromJavaScript() {
        assertStringWithJavet("""
                (function () {
                  function inner(a, b, c) { return a + b + c }
                  function outer() {
                    const before = arguments[0];
                    const middle = inner(9, 9, 9);
                    return before + '/' + middle + '/' + arguments[0];
                  }
                  return outer(1, 2, 3);
                })()""");
    }

    @Test
    public void testArgumentsSurviveANestedCallInAFunctionWithNoDeclaredLocals() {
        assertStringWithJavet("""
                (function () {
                  function noLocals() { return arguments.length }
                  function outer() {
                    const before = arguments[0];
                    noLocals(7, 7, 7, 7);
                    return before + '/' + arguments[0];
                  }
                  return outer(1, 2, 3);
                })()""");
    }

    @Test
    public void testExactParameterCopyAcceptsOtherValueTypes() {
        JSBytecodeFunction function = compile("(function (a, b) { return a + b })");
        JSNumber[] buffer = {JSNumber.of(1), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, buffer, 2, null, JSUndefined.INSTANCE, 0);
        assertThat(frame.getLocals()).containsExactly(JSNumber.of(1), JSNumber.of(2));
        JSString changed = new JSString("changed");
        frame.setArgument(1, changed);
        assertThat(frame.getLocals()[1]).isSameAs(changed);
        assertThat(frame.getArgument(1)).isSameAs(changed);
        assertThat(buffer[1]).isEqualTo(JSNumber.of(2));
    }

    @Test
    public void testExtraArgumentsLeaveBodyLocalsUndefined() {
        assertStringWithJavet("""
                function g(a) { var x; return typeof x }
                g(1, 'str');""", """
                function g() { var x, y; return [typeof x, typeof y, arguments.length, arguments[2]].join('/') }
                g('one', 2, 'three');""", """
                function g(a) {
                  var x;
                  arguments[1] = 'changed';
                  a = 7;
                  return [typeof x, a, arguments[0], arguments[1]].join('/');
                }
                g(1, 'extra');""", """
                function g(a, b) { var x; return () => [a, b, typeof x].join('/') }
                g(1, 2, 'extra')();""", """
                function many(a, b, c, d, e, f, g, h, i) { var x; return [a, i, typeof x, arguments[10]].join('/') }
                many(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);""");
    }

    @Test
    public void testExtraArgumentsWithNonSimpleParameters() {
        assertStringWithJavet("""
                function g(a = 1, b, {c}, ...rest) {
                  var x;
                  return [a, b, c, rest.join(','), typeof x, arguments.length].join('/');
                }
                g(undefined, 2, {c: 3}, 4, 5, 6, 7, 8);""", """
                const g = ({a}, b) => { var x; return [a, b, typeof x].join('/') };
                g({a: 1}, 2, 3, 4);""", """
                class C {
                  constructor(a, ...rest) { var x; this.result = [a, rest.length, typeof x].join('/') }
                }
                new C(1, 2, 3, 4).result;""", """
                function* g(a = 0) { var x; yield a; return [typeof x, arguments[1]].join('/') }
                const it = g(1, 'extra');
                [it.next().value, it.next().value].join('/');""", """
                async function g(a = 1) { var x; await 0; return [a, typeof x, arguments[1]].join('/') }
                g(undefined, 'extra');""");
    }

    @Test
    public void testFrameDoesNotAliasTheCallersArgumentArray() {
        JSBytecodeFunction function = compile("(function () { return 1 })");
        JSValue[] sharedBuffer = {new JSString("original"), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, sharedBuffer, 2, null, JSUndefined.INSTANCE,
                0);

        assertThat(frame.getArguments()).as("the frame must not adopt the caller's array").isNotSameAs(sharedBuffer);

        // Simulate the next borrow of the shared buffer.
        sharedBuffer[0] = new JSString("clobbered");
        sharedBuffer[1] = JSNumber.of(99);

        assertThat(frame.getArgument(0).toString()).isEqualTo("original");
        assertThat(frame.getArgument(1)).isEqualTo(JSNumber.of(2));
    }

    @Test
    public void testFrameWithDeclaredLocalsAlsoOwnsItsArguments() {
        JSBytecodeFunction function = compile("(function (a, b) { let c = a + b; return c })");
        JSValue[] sharedBuffer = {JSNumber.of(1), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, sharedBuffer, 2, null, JSUndefined.INSTANCE,
                0);

        sharedBuffer[0] = JSNumber.of(99);
        assertThat(frame.getArgument(0)).isEqualTo(JSNumber.of(1));
    }

    @Test
    public void testOnlySuppliedParametersInitializeLocals() {
        JSBytecodeFunction function = compile("(function (a, b, c) { var x; return x })");
        JSNumber[] buffer = {JSNumber.of(1), JSNumber.of(2), JSNumber.of(3), JSNumber.of(4)};
        StackFrame empty = new StackFrame(function, JSUndefined.INSTANCE, buffer, 0, null, JSUndefined.INSTANCE, 0);
        assertThat(empty.getArguments()).isSameAs(JSValue.NO_ARGS);
        assertThat(empty.getLocals()).containsExactly(JSUndefined.INSTANCE, JSUndefined.INSTANCE, JSUndefined.INSTANCE,
                JSUndefined.INSTANCE);

        StackFrame partial = new StackFrame(function, JSUndefined.INSTANCE, buffer, 2, null, JSUndefined.INSTANCE, 0);
        buffer[0] = JSNumber.of(99);
        assertThat(partial.getLocals()).containsExactly(JSNumber.of(1), JSNumber.of(2), JSUndefined.INSTANCE,
                JSUndefined.INSTANCE);
        assertThat(partial.getArguments()).containsExactly(JSNumber.of(1), JSNumber.of(2));
        JSString changed = new JSString("changed");
        partial.setArgument(1, changed);
        assertThat(partial.getArgument(1)).isSameAs(changed);
        assertThat(partial.getLocals()[1]).isSameAs(changed);
        assertThat(buffer[1]).isEqualTo(JSNumber.of(2));
    }

    @Test
    public void testRestArrayIsIndependentOfArguments() {
        assertStringWithJavet("""
                (function (...values) {
                  values[0] = 'changed';
                  arguments[1] = 'other';
                  return [values.join(), arguments[0], arguments[1]].join('/');
                })('a', 'b', 'c')""", """
                (function (a, ...tail) {
                  tail[0] = 'changed';
                  arguments[2] = 'other';
                  tail.push('last');
                  return [a, tail.join(), arguments[1], arguments[2]].join('/');
                })('a', 'b', 'c')""", """
                function collect(a, b, ...tail) { return tail; }
                const first = collect(1);
                first.push(2);
                [first.length, collect().length, collect(1, 2).length].join()""");
    }

    @Test
    public void testSingleArgumentAcrossCallsAndParameterWrites() {
        assertStringWithJavet("""
                (function (a) {
                  function inner(b) { return b + 1; }
                  a = inner(8);
                  return [a, arguments.length, arguments[0]].join();
                })(3)""", """
                (function (a = 7) {
                  var x;
                  a += 1;
                  return [a, typeof x, arguments.length, typeof arguments[0]].join();
                })(undefined)""", """
                (function () {
                  var x;
                  return [typeof x, arguments.length, arguments[0]].join();
                })('extra')""", """
                (function (...values) {
                  return [values.length, values[0], arguments[0]].join();
                })(42)""", """
                function* g(a) {
                  yield a;
                  a = 9;
                  return [a, arguments[0]].join();
                }
                const it = g(3);
                const first = it.next();
                (function (b) { return b; })(42);
                [first.value, it.next().value].join('/')""");
    }

    @Test
    public void testSingleArgumentSnapshot() {
        JSBytecodeFunction function = compile("(function (a) { var x; return a })");
        JSValue[] sharedBuffer = {JSNumber.of(1), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, sharedBuffer, 1, null, JSUndefined.INSTANCE,
                0);
        sharedBuffer[0] = JSNumber.of(99);
        assertThat(frame.getLocals()).containsExactly(JSNumber.of(1), JSUndefined.INSTANCE);
        frame.getLocals()[0] = JSNumber.of(7);
        assertThat(frame.getArgumentCount()).isOne();
        assertThat(frame.getArgument(-1)).isSameAs(JSUndefined.INSTANCE);
        assertThat(frame.getArgument(0)).isEqualTo(JSNumber.of(1));
        assertThat(frame.getArgument(1)).isSameAs(JSUndefined.INSTANCE);

        JSValue[] snapshot = frame.getArguments();
        assertThat(snapshot).containsExactly(JSNumber.of(1));
        frame.setArgument(0, JSNumber.of(3));
        assertThat(frame.getArguments()).isSameAs(snapshot);
        assertThat(snapshot).containsExactly(JSNumber.of(3));
        assertThat(frame.getArgument(0)).isEqualTo(JSNumber.of(3));
        assertThat(frame.getLocals()).containsExactly(JSNumber.of(3), JSUndefined.INSTANCE);
    }

    @Test
    public void testSingleArgumentWithoutLocals() {
        JSBytecodeFunction function = compile("(function () { return 1 })");
        JSValue[] buffer = {JSNumber.of(1), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, buffer, 1, null, JSUndefined.INSTANCE, 0);
        buffer[0] = JSNumber.of(99);
        assertThat(frame.getArguments()).containsExactly(JSNumber.of(1));
        assertThat(frame.getLocals()).isSameAs(frame.getArguments());
    }

    @Test
    public void testTailCallDoesNotCorruptArguments() {
        assertStringWithJavet("""
                (function () {
                  'use strict';
                  function target(a, b) { return a * 10 + b }
                  function viaTail(x, y) { return target(x, y) }
                  function outer() {
                    const before = arguments[0];
                    const result = viaTail(3, 4);
                    return before + '/' + result + '/' + arguments[0];
                  }
                  return outer(5, 6);
                })()""");
    }

    @Test
    public void testWritingAnArgumentOnlyUpdatesItsParameterLocal() {
        JSBytecodeFunction function = compile("(function (a) { var x; return x })");
        JSValue[] args = {JSNumber.of(1), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, args, args.length, null, JSUndefined.INSTANCE,
                0);

        frame.setArgument(0, JSNumber.of(3));
        frame.setArgument(1, JSNumber.of(4));
        assertThat(frame.getLocals()).containsExactly(JSNumber.of(3), JSUndefined.INSTANCE);
        assertThat(frame.getArguments()).containsExactly(JSNumber.of(3), JSNumber.of(4));
    }

    @Test
    public void testWritingSingleArgumentBeforeReadingArguments() {
        JSBytecodeFunction function = compile("(function (a = 7) { return a })");
        JSValue[] sharedBuffer = {JSNumber.of(1)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, sharedBuffer, 1, null, JSUndefined.INSTANCE,
                0);
        frame.setArgument(0, JSNumber.of(5));
        assertThat(frame.getArgument(0)).isEqualTo(JSNumber.of(5));
        assertThat(frame.getLocals()[0]).isSameAs(JSUndefined.INSTANCE);
        assertThat(frame.getArguments()).containsExactly(JSNumber.of(5));
        assertThat(sharedBuffer).containsExactly(JSNumber.of(1));
    }

    @Test
    public void testZeroArgumentDefaultAndFunctionName() {
        assertStringWithJavet("""
                (function self(a = self) {
                  var x;
                  return [a === self, typeof x, arguments.length].join();
                })()""");
    }

    @Test
    public void testZeroArgumentFrameIsWellFormed() {
        JSBytecodeFunction function = compile("(function () { return 1 })");
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, JSValue.NO_ARGS, 0, null,
                JSUndefined.INSTANCE, 0);
        assertThat(frame.getArgumentCount()).isZero();
        assertThat(frame.getArguments()).isSameAs(JSValue.NO_ARGS);
        assertThat(frame.getLocals()).isSameAs(JSValue.NO_ARGS);
        assertThat(frame.getArgument(0)).isEqualTo(JSUndefined.INSTANCE);
    }
}
