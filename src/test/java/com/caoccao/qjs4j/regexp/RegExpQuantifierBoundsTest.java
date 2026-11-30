package com.caoccao.qjs4j.regexp;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Counted quantifiers keep their bounds whatever the compiler does with them: copy the atom for small mandatory
 * repetitions, or loop over it with a counter. Copying is bounded in bytes per quantifier and per pattern, so nested
 * counted quantifiers cannot multiply into an uncatchable {@code OutOfMemoryError}.
 */
class RegExpQuantifierBoundsTest extends BaseJavetTest {
    @Test
    void largeBoundsUseCompactBytecode() {
        RegExpBytecode bytecode = new RegExpCompiler(new com.caoccao.qjs4j.unicode.UnicodePropertyResolver())
                .compile("a{1000000}", "");
        assertThat(bytecode.instructions().length).isLessThan(100);
    }

    @Test
    void largeExactAndBoundedQuantifiersPreserveBounds() {
        assertStringWithJavet(
                "JSON.stringify([0,4095,4096,4097,4098,4099,8194].map(n=>/^a{4097}$/.test('a'.repeat(n))))",
                "JSON.stringify([0,4095,4096,4097,4098,4099,8194].map(n=>/^a{4096,4098}$/.test('a'.repeat(n))))",
                "JSON.stringify([0,4095,4096,4097,4098,4099,8194].map(n=>/^a{4096,4098}?$/.test('a'.repeat(n))))",
                "JSON.stringify([0,4095,4096,4097,4098,4099,8194].map(n=>/^a{4097,}$/.test('a'.repeat(n))))",
                "JSON.stringify([0,4095,4096,4097,4098,4099,8194].map(n=>/^(?:aa){4097}$/.test('a'.repeat(n))))",
                "JSON.stringify(/^(a|b){4097}(a{1,2})$/.exec('a'.repeat(4099)).slice(1))",
                "JSON.stringify(/^(?:a{2}){4097}?$/.test('a'.repeat(8194)))", "JSON.stringify(/^(?:){4097}$/.test(''))",
                "JSON.stringify(/^(?=a{4097})a{4097}$/.test('a'.repeat(4097)))");
    }

    @Test
    void mandatoryRepetitionsOfAnEmptyAtomEmitNothing() {
        // (?:) emits no instructions, so its repetitions are not copied one by one: the pattern compiles to the same
        // bytecode whatever the count, and matches as V8 does.
        RegExpCompiler compiler = new RegExpCompiler(new com.caoccao.qjs4j.unicode.UnicodePropertyResolver());
        byte[] once = compiler.compile("x(?:)y", "").instructions();
        assertThat(compiler.compile("x(?:){2000000000}y", "").instructions()).isEqualTo(once);
        assertThat(compiler.compile("x(?:){2000000000}?y", "").instructions()).isEqualTo(once);
        assertStringWithJavet("""
                JSON.stringify([/^x(?:){2000000000}y$/.test('xy'), /^(?:){2000000000}$/.test(''),
                  /^x(?:){2000000000,}y$/.test('xy'), /^x(?:){5,2000000000}y$/.test('xy'), /^x(?:){3}y$/.test('xzy'),
                  'xy'.replace(/(?:){1000}/g, '-')])""");
    }

    @Test
    void nestedCountedQuantifiersLoopInsteadOfMultiplying() {
        // The inner a{4096} is copied; the two outer levels loop over it. Unrolled, this was 2^36 copies.
        assertStringWithJavet("""
                var start = Date.now();
                var re = new RegExp('(?:(?:a{4096}){4096}){4096}');
                [re.test('a'), re.test('a'.repeat(5000)), Date.now() - start < 5000].join()""", """
                JSON.stringify([/^(?:(?:ab{3}){2}c){2}$/.test('abbbabbbcabbbabbbc'), /^(?:a{2}){3}$/.test('aaaaaa'),
                  /^(?:a{2}){3}$/.test('aaaaa'), /(?:(?:a{100}){100}){10}/.test('a'.repeat(100000)),
                  /(?:(?:a{100}){100}){10}/.test('a'.repeat(99999))])""", """
                var m = /^(?:(x)|y){6000}(z{2})$/.exec('xy'.repeat(3000) + 'zz');
                JSON.stringify([m[1], m[2], /^(?:(x)|y){6000}$/.exec('x'.repeat(5999) + 'y')[1]])""");
        RegExpBytecode bytecode = new RegExpCompiler(new com.caoccao.qjs4j.unicode.UnicodePropertyResolver())
                .compile("(?:(?:a{4096}){4096}){4096}", "");
        assertThat(bytecode.instructions().length).isLessThan(64 * 1024);
    }

    @Test
    void siblingQuantifiersShareOneCopyingBudget() {
        // Each a{4096} is within the per-quantifier limit; once the pattern's copies reach its own limit, the rest
        // loop, so a pattern of many siblings stays linear in size.
        assertStringWithJavet("""
                var re = new RegExp('^' + 'a{4096}'.repeat(100) + '$');
                [re.test('a'.repeat(409600)), re.test('a'.repeat(409599))].join()""");
        RegExpBytecode bytecode = new RegExpCompiler(new com.caoccao.qjs4j.unicode.UnicodePropertyResolver())
                .compile("a{4096}".repeat(100), "");
        assertThat(bytecode.instructions().length).isLessThan(512 * 1024);
    }
}
