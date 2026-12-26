package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The errors of object patterns whose value is null or undefined, or fails when it is read. */
public class PatternErrorTest extends BaseJavetTest {
    @Test
    public void testAssignments() {
        assertStringWithJavet(
                """
                        let a, target = {};
                        const key = 'a', holder = { missing: null };
                        const patterns = [
                            () => { ({ a } = null); }, () => { ({ a: target.x } = null); }, () => { ({ a: this.x } = null); }, () => { ({ a = 1 } = null); }, () => { ({} = null); },
                            () => { ({ ...a } = null); }, () => { ({ [key]: a } = null); }, () => { ({ ['a']: a } = null); }, () => { ({ a: { b: a } } = { a: null }); }, () => { ({ a: {} } = { a: null }); },
                            () => { ({ a } = holder.missing); }, () => { ({ a } = holder?.missing); }, () => { ({ a } = holder.missing || undefined); }, () => { [{ a }] = [null]; },
                            () => { [{}] = [null]; }, () => { ({ 0: a } = undefined); }];
                        patterns.map(pattern => { try { return String(pattern()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""",
                """
                        const log = [];
                        let a;
                        try { ({ [(log.push('key'), 'a')]: a } = null); } catch (e) { log.push(e.message); }
                        try { ({ a: (log.push('target'), {}).x } = null); } catch (e) { log.push(e.message); }
                        log.join('\\n')""");
    }

    @Test
    public void testDeclarations() {
        assertStringWithJavet(
                """
                        const key = 'a', holder = { missing: null };
                        const patterns = [
                            () => { const { a } = null; }, () => { const { a = 1 } = null; }, () => { const { a: b = 1 } = null; }, () => { const { 0: a } = null; }, () => { const { 'a b': a } = null; },
                            () => { const { [key]: a } = null; }, () => { const {} = null; }, () => { const { ...a } = null; }, () => { const { a: {} } = { a: null }; }, () => { const { a: {} = null } = {}; },
                            () => { const { a: { b } = null } = {}; }, () => { const { a: { ...b } } = { a: null }; }, () => { const { [key]: {} } = { a: null }; }, () => { const { 0: {} } = [null]; },
                            () => { const [{}] = [null]; }, () => { const [{ a }] = [null]; }, () => { const [{ a } = null] = []; }, () => { const { a: { b } } = { a: null }; },
                            () => { const { a } = holder.missing; }, () => { const { a } = holder?.missing; }, () => { const { a } = (0, holder.missing); }];
                        patterns.map(pattern => { try { return String(pattern()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testLoopsAndCatchClauses() {
        assertStringWithJavet(
                """
                        const patterns = [
                            value => { for (const { a } of [value]); }, value => { for (const { a = 1 } of [value]); }, value => { for (const {} of [value]); }, value => { for (const { ...a } of [value]); },
                            value => { let a; for ({ a } of [value]); }, value => { for ({} of [value]); }, value => { try { throw value; } catch ({ a }) { } }, value => { try { throw value; } catch ({ a = 1 }) { } },
                            value => { try { throw value; } catch ({}) { } }, value => { for (const { a: { b } } of [{ a: value }]); }];
                        [null, undefined].flatMap(value => patterns.map(pattern => {
                            try { return String(pattern(value)); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

    @Test
    public void testParameters() {
        assertStringWithJavet(
                """
                        const functions = [
                            ({ a }) => a, ({ a = 1 }) => a, ({}) => 1, ({ ...a }) => a, ({ a: { b } }) => b, ({ a: {} }) => 1, ({ a: [b] }) => b, ({ a } = null) => a, ({} = null) => 1, ({ a: [b] } = {}) => b,
                            (a, { b }) => b, (...[{ a }]) => a];
                        [null, undefined, { a: null }, { a: 1 }].flatMap(value => functions.map(callee => {
                            try { return String(callee(value)); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }
}
