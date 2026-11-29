package com.caoccao.qjs4j.builtins.array;
import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
class SortOperationsTest extends BaseJavetTest {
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
        java.util.Locale original = java.util.Locale.getDefault();
        try {
            context.eval("'a'.localeCompare('b')");
            JSValue first = context.getDefaultLocaleCompareCollator(original);
            assertThat(first).isNotNull();
            context.eval("'c'.localeCompare('d')");
            assertThat(context.getDefaultLocaleCompareCollator(original)).isSameAs(first);
            java.util.Locale other = original.equals(java.util.Locale.GERMANY)
                    ? java.util.Locale.FRANCE
                    : java.util.Locale.GERMANY;
            java.util.Locale.setDefault(other);
            assertThat(context.getDefaultLocaleCompareCollator(other)).isNull();
            assertThat(context.eval("'a'.localeCompare('b')").toString()).isEqualTo("-1");
            assertThat(context.getDefaultLocaleCompareCollator(other)).isNotNull().isNotSameAs(first);
            // Closing the context releases the cached collator with the realm's other objects.
            context.close();
            assertThat(context.getDefaultLocaleCompareCollator(other)).isNull();
        } finally {
            java.util.Locale.setDefault(original);
        }
    }

    @Test
    void nativeCallbackPendingExceptionStopsSortWithoutWriteback() {
        JSNativeFunction comparator = new JSNativeFunction(context, "compare", 2,
                (ctx, receiver, args) -> ctx.throwTypeError("native failure"));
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
