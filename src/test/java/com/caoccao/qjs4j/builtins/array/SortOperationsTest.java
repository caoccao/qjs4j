package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class SortOperationsTest extends BaseJavetTest {
    @Test
    void callbacksCanRetainArgumentsAcrossComparisons() {
        assertStringWithJavet("""
                const saved = [];
                const values = [5, 1, 4, 2, 3].sort(function (a, b) {
                  saved.push(arguments);
                  return a - b;
                });
                [values, saved.map(pair => Array.from(pair).join('/'))].join('|')
                """);
        List<JSValue[]> saved = new ArrayList<>();
        JSNativeFunction comparator = new JSNativeFunction(context, "compare", 2, (context, receiver, args) -> {
            saved.add(args);
            return JSNumber.of(((JSNumber) args[0]).value() - ((JSNumber) args[1]).value());
        });
        callBuiltin(ArrayPrototype::sort, context.eval("[1, 2, 3]"), comparator);
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0)).isNotSameAs(saved.get(1));
        assertThat(saved.get(0)).containsExactly(JSNumber.of(2), JSNumber.of(1));
        assertThat(saved.get(1)).containsExactly(JSNumber.of(3), JSNumber.of(2));
    }

    @Test
    void callbacksPreserveParameterOrderAndEqualValues() {
        assertStringWithJavet("""
                const values = [Infinity, 2, -0, , undefined, 0, -Infinity, 2, Infinity, -0];
                const asc = values.toSorted((a, b) => a - b);
                const desc = values.sort((a, b) => b - a);
                function show(xs) { return xs.map(x => Object.is(x, -0) ? '-0' : String(x)).join(); }
                [show(asc), show(desc), Object.keys(desc).join()].join('|')
                """, """
                const values = [3, NaN, 1, NaN, -2];
                [values.toSorted((a, b) => a - b), values.toSorted((a, b) => a - a),
                 values.toSorted((a, b, c) => a - c), values.toSorted((a, b) => a < b)].join('|')
                """, """
                const values = new Float64Array([3, -0, 0, 1, -0, 2]);
                const asc = values.toSorted((a, b) => a - b);
                const desc = values.sort((a, b) => b - a);
                [asc, desc].map(xs => Array.from(xs, x => Object.is(x, -0) ? '-0' : x).join()).join('|')
                """);
    }

    @Test
    void callbacksRetainCoercionAndAbruptCompletion() {
        assertStringWithJavet("""
                const log = [];
                const obj = { valueOf() { log.push('value'); return 3; } };
                const values = [4, 1, obj, 2, '0', 5];
                const result = values.sort((a, b) => b - a);
                [result.map(x => x === obj ? 'obj' : x).join(), log.join()].join('|')
                """, """
                const values = [3, 1, { valueOf() { throw new RangeError(); } }, 2];
                try { values.sort((a, b) => a - b); } catch (e) { values.push(e.name); }
                values.join()
                """, """
                const values = [4, 2, 1, 3];
                const compare = new Proxy((a, b) => a - b, { apply(fn, receiver, args) {
                  return Reflect.apply(fn, receiver, args.reverse());
                } });
                [values.toSorted(compare), values.toSorted(async (a, b) => a - b),
                 values.toSorted(function* (a, b) { return a - b; })].join('|')
                """, """
                const symbol = Symbol(), values = [2, symbol, 1];
                let error;
                try { values.sort((a, b) => a - b); } catch (e) { error = e.name; }
                [error, values[0], values[1] === symbol, values[2]].join()
                """);
        assertErrorWithJavet("[3n, 1n].sort((a, b) => a - b)", "new BigInt64Array([2n, 1n]).toSorted((a, b) => b - a)");
    }

    @Test
    void defaultOrderConvertsPrimitivesOnceAndObjectsAtEachComparison() {
        assertStringWithJavet("""
                var q = [];
                for (var i = 0; i < 2000; i++) q.push((i * 7919) % 2000);
                q.sort();
                [q[0], q[1], q[2], q[1999], q.length].join()""", """
                var mixed = [10, '9', true, null, 2n, -0, 0.5, 'b', NaN, Infinity, 'a', false, 1e21];
                JSON.stringify(mixed.sort().map(String))""", """
                var calls = 0;
                var objects = [3, 1, 2].map(v => ({ v, toString() { calls++; return 'k' + this.v; } }));
                var sorted = [5, objects[0], 'k2', objects[1], objects[2], 4].sort();
                [sorted.map(String).join(), calls > 3].join('|')""", """
                var a = [3, , undefined, 1, , 2];
                var b = [undefined, 'b', 'a', undefined];
                [JSON.stringify(a.sort()), Object.keys(a).join(), JSON.stringify(b.toSorted()), b.join()].join('|')""");
        assertErrorWithJavet("[Symbol('s'), 1].sort()",
                "[1, { toString() { throw new RangeError('stop'); } }, 2].sort()");
    }

    @Test
    void localeCompareWithoutOptionsReusesOneCollatorPerDefaultLocale() {
        assertStringWithJavet("""
                var words = ['banana', 'apple', 'Cherry', 'apple', 'éclair'];
                var sorted = words.slice().sort((a, b) => a.localeCompare(b));
                [sorted.join(), 'a'.localeCompare('b'), 'a'.localeCompare('a'), 'b'.localeCompare('a', 'en'),
                  'a'.localeCompare('A', undefined, { sensitivity: 'base' })].join()""");
        Locale original = Locale.getDefault();
        try {
            context.eval("'a'.localeCompare('b')");
            JSValue first = context.getDefaultLocaleCompareCollator(original);
            assertThat(first).isNotNull();
            context.eval("'c'.localeCompare('d')");
            assertThat(context.getDefaultLocaleCompareCollator(original)).isSameAs(first);
            Locale other = original.equals(Locale.GERMANY) ? Locale.FRANCE : Locale.GERMANY;
            Locale.setDefault(other);
            assertThat(context.getDefaultLocaleCompareCollator(other)).isNull();
            assertThat(context.eval("'a'.localeCompare('b')").toString()).isEqualTo("-1");
            assertThat(context.getDefaultLocaleCompareCollator(other)).isNotNull().isNotSameAs(first);
            // Closing the context releases the cached collator with the realm's other objects.
            context.close();
            assertThat(context.getDefaultLocaleCompareCollator(other)).isNull();
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void nativeCallbackPendingExceptionStopsSortWithoutWriteback() {
        JSNativeFunction comparator = new JSNativeFunction(context, "compare", 2,
                (context, receiver, args) -> context.throwTypeError("native failure"));
        JSArray array = (JSArray) context.eval("[3,2,1]");
        callBuiltin(ArrayPrototype::sort, array, comparator);
        assertThat(context.hasPendingException()).isTrue();
        context.clearPendingException();
        assertThat(callBuiltin(ArrayPrototype::join, array).toString()).isEqualTo("3,2,1");
    }

    @Test
    void sortWritesBackThroughTheGenericAlgorithmWhenItMust() {
        assertStringWithJavet(
                """
                        var sparse = [3, 1, 2];
                        sparse[100000] = 0;
                        sparse.sort();
                        var accessor = [3, 1, 2];
                        var writes = [];
                        Object.defineProperty(accessor, 1, { get() { return 9; }, set(v) { writes.push(v); }, configurable: true });
                        accessor.sort();
                        var shrinking = [5, 4, 3, 2, 1];
                        shrinking.sort((x, y) => { shrinking.length = 3; return x - y; });
                        JSON.stringify([sparse.slice(0, 4), sparse.length, writes, accessor[0], shrinking])""");
    }

    @Test
    public void testSortingArraysWithoutDenseStorage() {
        assertStringWithJavet("""
                var a = [3, 1, 2]; Object.defineProperty(a, 'length', { writable: false });
                var b = [3, 1, 2]; Object.preventExtensions(b);
                var c = [3, undefined, 1, , 2];
                var d = Array.prototype.sort.call({ length: 3, 0: 'b', 1: 'c', 2: 'a' });
                [a.sort(), b.sort(), c.sort(), d].map(x => JSON.stringify(x)).join(' ')""");
    }
}
