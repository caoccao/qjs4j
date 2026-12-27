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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.fail;

/**
 * Unit tests for Iterator constructor static methods.
 */
public class IteratorConstructorTest extends BaseJavetTest {
    private JSValue evalError(String code) {
        try {
            context.eval(code);
            fail("Expected JSException for code: " + code);
            return null;
        } catch (JSException e) {
            return e.getErrorValue();
        }
    }

    @Test
    void testIteratorCannotBeConstructedDirectly() {
        assertErrorWithJavet("new Iterator()", "Iterator()");
    }

    @Test
    void testIteratorConcat() {
        assertEvalJavaValue("typeof Iterator.concat", "function");
        assertEvalJavaValue("Iterator.concat([1, 2], new Set([3, 4])).toArray().join(',')", "1,2,3,4");
        assertStringWithJavet("Object.prototype.toString.call(Iterator.concat([1]))");
    }

    @Test
    void testIteratorConcatErrors() {
        assertTypeError(evalError("Iterator.concat(1)"));
        assertTypeError(evalError("Iterator.concat({})"));
        assertTypeError(evalError(
                "(() => { let it; const src = { [Symbol.iterator]() { return { next() { return it.next(); } }; } }; it = Iterator.concat(src); it.next(); })();"));
    }

    @Test
    void testIteratorName() throws Exception {
        assertStringWithJavet("Iterator.name");
    }

    @Test
    void testIteratorPrototypeConstructorDescriptor() {
        assertStringWithJavet(
                "(() => { const d = Object.getOwnPropertyDescriptor(Iterator.prototype, 'constructor'); return typeof d.get + ',' + typeof d.set + ',' + d.enumerable + ',' + d.configurable; })();");
    }

    @Test
    void testIteratorRegistrationSemantics() {
        assertStringWithJavet("Object.prototype.toString.call(Iterator.prototype);",
                "Object.prototype.toString.call(Iterator.from([1]).map(v => v));");
        assertBooleanWithJavet(
                "(() => { try { Iterator.prototype.constructor = 1; return false; } catch (e) { return e instanceof TypeError; } })();");
    }

    @Test
    void testIteratorToStringTagSemantics() {
        assertEvalJavaValue(
                "(() => { try { Iterator.prototype[Symbol.toStringTag] = 'X'; return 'OK'; } catch (e) { return e.name; } })();",
                "TypeError");
        assertEvalJavaValue(
                "(() => { const it = Iterator.from([1]).map(v => v); it[Symbol.toStringTag] = 'X'; return Object.prototype.toString.call(it); })();",
                "[object Iterator Helper]");
    }

    @Test
    public void testTypeof() {
        assertStringWithJavet("typeof Iterator;", "typeof Iterator.from", "typeof Iterator.prototype",
                "typeof Iterator.prototype.map", "typeof Iterator.prototype.filter",
                "typeof Iterator.prototype.toArray");
        assertIntegerWithJavet("Iterator.length;");
    }

    @Test
    public void testZipClosesAndPadsAsTheProposalSays() {
        // V8 has no Iterator.zip yet, so the expected results follow the joint iteration proposal: a strict zip
        // checks the other iterators once the first ends, a step that throws closes the iterators still open, a
        // return closes them last to first, and padding is read for each iterator and closed when values remain.
        assertEvalText(
                """
                        function attempt(f) { try { return JSON.stringify(f()); } catch (e) { return e.name + ': ' + e.message; } }
                        function source(values, log, name, extra) {
                          var i = 0;
                          var it = { [Symbol.iterator]() { return this; },
                            next() { log.push(name + '.next'); if (extra && extra.next) return extra.next(i); return i < values.length ? { value: values[i++], done: false } : { value: undefined, done: true }; },
                            return() { log.push(name + '.return'); if (extra && extra.ret) return extra.ret(); return {}; } };
                          return it;
                        }
                        var out = [];
                        // strict: the first ends, the second still has a value
                        var log = []; var z = Iterator.zip([source([1], log, 'a'), source([3, 4], log, 'b')], { mode: 'strict' });
                        out.push(attempt(() => z.next()), attempt(() => z.next()), log.join());
                        // strict: all end together
                        log = []; z = Iterator.zip([source([1], log, 'a'), source([3], log, 'b')], { mode: 'strict' });
                        out.push(attempt(() => z.next()), attempt(() => z.next()), attempt(() => z.next()), log.join());
                        // strict: the second throws once the first has ended
                        log = []; var bCalls = 0; z = Iterator.zip([source([1], log, 'a'), source([3], log, 'b', { next() { if (bCalls++ > 0) throw new EvalError('b'); return { value: 3, done: false }; } })], { mode: 'strict' });
                        out.push(attempt(() => z.next()), attempt(() => z.next()), log.join());
                        // re-entrant next and return
                        var zz; var inner = { [Symbol.iterator]() { return this; }, next() { return zz.next(); } };
                        zz = Iterator.zip([inner]); out.push(attempt(() => zz.next()));
                        inner = { [Symbol.iterator]() { return this; }, next() { return zz.return(); } };
                        zz = Iterator.zip([inner]); out.push(attempt(() => zz.next()));
                        // return: a throwing return is the completion, later ones close after it
                        log = []; z = Iterator.zip([source([1], log, 'a'), source([2], log, 'b', { ret() { throw new RangeError('b.return'); } }), source([3], log, 'c')]);
                        out.push(attempt(() => z.next()), attempt(() => z.return()), log.join());
                        // a next that throws closes the others
                        log = []; z = Iterator.zip([source([1], log, 'a'), source([2], log, 'b', { next() { throw new SyntaxError('b.next'); } }), source([3], log, 'c')]);
                        out.push(attempt(() => z.next()), log.join());
                        // padding: more values than iterators, fewer, a throwing padding next, a throwing padding return
                        log = []; z = Iterator.zip([[1, 2], [3]], { mode: 'longest', padding: source(['p', 'q', 'r'], log, 'pad') });
                        out.push(attempt(() => Array.from(z)), log.join());
                        log = []; z = Iterator.zip([[1, 2], [3], [4]], { mode: 'longest', padding: source(['p'], log, 'pad') });
                        out.push(attempt(() => Array.from(z)), log.join());
                        log = []; out.push(attempt(() => Iterator.zip([source([1], log, 'a')], { mode: 'longest', padding: source([], log, 'pad', { next() { throw new EvalError('pad.next'); } }) })), log.join());
                        log = []; out.push(attempt(() => Iterator.zip([source([1], log, 'a')], { mode: 'longest', padding: source(['p'], log, 'pad', { ret() { throw new EvalError('pad.return'); } }) })), log.join());
                        out.push(attempt(() => Iterator.zip([[1]], { mode: 'longest', padding: {} })), attempt(() => Iterator.zip([[1]], { mode: 'longest', padding: { [Symbol.iterator]() { return 5; } } })));
                        out.push(attempt(() => Iterator.zip({ [Symbol.iterator]() { return 5; } })));
                        out.join('\\n')""",
                """
                        {"value":[1,3],"done":false}
                        TypeError: Iterators passed to Iterator.zip in 'strict' mode must have the same length
                        a.next,b.next,a.next,b.next,b.return
                        {"value":[1,3],"done":false}
                        {"done":true}
                        {"done":true}
                        a.next,b.next,a.next,b.next
                        {"value":[1,3],"done":false}
                        EvalError: b
                        a.next,b.next,a.next,b.next
                        TypeError: Generator is already running
                        TypeError: Generator is already running
                        {"value":[1,2,3],"done":false}
                        RangeError: b.return
                        a.next,b.next,c.next,c.return,b.return,a.return
                        SyntaxError: b.next
                        a.next,b.next,c.return,a.return
                        [[1,3],[2,"q"]]
                        pad.next,pad.next,pad.return
                        [[1,3,4],[2,null,null]]
                        pad.next,pad.next
                        EvalError: pad.next
                        pad.next,a.return
                        EvalError: pad.return
                        pad.next,pad.return,a.return
                        TypeError: object is not iterable (cannot read property Symbol(Symbol.iterator))
                        TypeError: Result of the Symbol.iterator method is not an object
                        TypeError: Result of the Symbol.iterator method is not an object""");
    }

    @Test
    public void testZipRowsKeepTheirOwnValuesAndProperties() {
        assertEvalText("""
                (() => {
                    const rows = Iterator.zip([[1, 2, 3], [4, 5, 6]]);
                    const first = rows.next().value;
                    first[0] = 9;
                    const rest = Array.from(rows);
                    const keyed = Iterator.zipKeyed({a: [1, 2], b: [3, 4]});
                    const before = keyed.next().value;
                    delete before.b;
                    const after = keyed.next().value;
                    return JSON.stringify([first, rest, before, after]);
                })()
                """, "[[9,4],[[2,5],[3,6]],{\"a\":1},{\"a\":2,\"b\":4}]");
    }
}
