package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The ranges of Intl.DateTimeFormat, which only have once what both dates have in common. Compared with V8. */
public class DateRangeFormatTest extends BaseJavetTest {
    @Test
    public void testCalendars() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['buddhist', 'chinese', 'coptic', 'hebrew', 'islamic-civil', 'japanese', 'persian', 'roc', 'iso8601']) {
                          for (const locale of ['en', 'de', 'ja']) {
                            for (const options of [{}, { dateStyle: 'long' }, { year: 'numeric', month: 'short' }, { era: 'short' }]) {
                              const format = new Intl.DateTimeFormat(locale, { ...options, calendar, timeZone: 'UTC' });
                              lines.push(`${calendar} ${locale} ${[1, 40, 400, 11000].map((days) => format.formatRange(951782400000, 951782400000 + days * 86400000)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testFieldsThatTheFormatLacks() {
        // A range shows a field that differs even if nobody asked for it.
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'fr', 'zh', 'kn']) {
                          for (const options of [{ day: 'numeric' }, { month: 'long' }, { weekday: 'long' }, { year: 'numeric' }, { hour: 'numeric' }, { minute: 'numeric' }, { timeStyle: 'short' }, { era: 'short', year: 'numeric' }, { day: '2-digit', calendar: 'japanese' }, { month: 'short', day: 'numeric', hour: 'numeric' }]) {
                            const format = new Intl.DateTimeFormat(locale, { ...options, timeZone: 'UTC' });
                            lines.push(`${locale} ${JSON.stringify(options)} ${[1, 1000, 60000, 3600000, 36000000, 86400000, 2678400000, 31622400000, -6e12].map((time) => format.formatRange(951782400000, 951782400000 + time)).join(' | ')}`);
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testParts() {
        assertStringWithJavet(
                """
                        const parts = (locale, options, start, end) => new Intl.DateTimeFormat(locale, { ...options, timeZone: 'UTC' }).formatRangeToParts(start, end).map(({ type, value, source }) => `${type}=${value}/${source}`).join(';');
                        const start = 951782400000;
                        [['en', { dateStyle: 'medium' }, start, start + 86400000], ['en', { dateStyle: 'medium' }, start, start + 1000], ['en', { dateStyle: 'medium', timeStyle: 'short' }, start, start + 3600000], ['de', { dateStyle: 'full' }, start, start + 86400000 * 400],
                          ['ja', { calendar: 'japanese', dateStyle: 'long' }, start, start + 86400000 * 9000], ['en', {}, start, start], ['es', { hour: 'numeric', minute: 'numeric' }, start, start + 5e7], ['hu', { month: 'long', day: 'numeric' }, start, start + 86400000], ['en', { calendar: 'islamic-civil' }, start, start + 86400000 * 30]]
                          .map((args) => parts(...args)).join('\\n');""");
    }

    @Test
    public void testTemporal() {
        assertStringWithJavet(
                """
                        const format = new Intl.DateTimeFormat('en-u-ca-hebrew', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'America/New_York' });
                        const first = Temporal.PlainDateTime.from('2024-03-08T20:15').withCalendar('hebrew'), last = first.add({ days: 40, hours: 5 });
                        [format.formatRange(first, last), format.formatRange(first.toPlainDate(), last.toPlainDate()), format.formatRange(first.toPlainTime(), last.toPlainTime()),
                          format.formatRange(first.toPlainDate().toPlainYearMonth(), last.toPlainDate().toPlainYearMonth()), format.formatRange(first.toPlainDate().toPlainMonthDay(), last.toPlainDate().toPlainMonthDay()),
                          format.formatRange(first.toZonedDateTime('UTC').toInstant(), last.toZonedDateTime('UTC').toInstant())].join('\\n');""");
    }
}
