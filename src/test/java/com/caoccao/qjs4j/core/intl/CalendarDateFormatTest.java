package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Dates of Intl.DateTimeFormat in the calendars of all languages: their eras, patterns and names. */
public class CalendarDateFormatTest extends BaseJavetTest {
    @Test
    public void testCalendarsOfRegions() {
        assertStringWithJavet(
                """
                        JSON.stringify(['th', 'th-TH-u-ca-gregory', 'fa', 'ar-SA', 'ar-EG', 'ar', 'ja', 'en-TH', 'de-US', 'ar-TH', 'he', 'zh-TW', 'de', 'bn', 'mr'].map((locale) => {
                          const format = new Intl.DateTimeFormat(locale, { timeZone: 'UTC' });
                          const { calendar, numberingSystem } = format.resolvedOptions();
                          return [locale, calendar, numberingSystem, format.format(Date.UTC(2024, 4, 6))];
                        }));""",
                """
                        JSON.stringify(['th', 'fa', 'ar', 'ja', 'he', 'zh-Hant', 'de', 'ko', 'hi', 'am'].map((locale) => new Intl.Locale(locale).getCalendars()));""",
                """
                        ['de-US', 'th-US', 'en-TH', 'ar-US', 'und', 'und-TH', 'xx', 'en-001', 'th-001', 'en-US-u-rg-thzzzz', 'de-u-sd-usca', 'en-u-rg-001zzz', 'de-u-hc-h11-rg-uszzzz']
                          .map((tag) => { const locale = new Intl.Locale(tag); return `${tag} ${locale.getHourCycles()} ${locale.getCalendars()} ${new Intl.DateTimeFormat(tag === 'xx' || tag.startsWith('und') ? 'en' : tag, { hour: 'numeric' }).resolvedOptions().calendar}`; }).join('\\n');""");
    }

    @Test
    public void testDateStyles() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['buddhist', 'chinese', 'coptic', 'dangi', 'ethioaa', 'ethiopic', 'gregory', 'hebrew', 'indian', 'islamic-civil', 'islamic-tbla', 'islamic-umalqura', 'iso8601', 'japanese', 'persian', 'roc']) {
                          for (const locale of ['en', 'en-GB', 'de', 'fr', 'ja', 'zh', 'zh-TW', 'ar', 'ru', 'ko']) {
                            for (const dateStyle of ['full', 'long', 'medium', 'short']) {
                              lines.push(`${calendar} ${locale} ${dateStyle} ${new Intl.DateTimeFormat(locale, { calendar, dateStyle, timeZone: 'UTC' }).format(Date.UTC(2000, 1, 29))}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testEras() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['buddhist', 'chinese', 'coptic', 'dangi', 'ethioaa', 'ethiopic', 'gregory', 'hebrew', 'indian', 'islamic-civil', 'islamic-tbla', 'islamic-umalqura', 'iso8601', 'japanese', 'persian', 'roc']) {
                          for (const locale of ['en', 'de', 'ja', 'ar']) {
                            for (const era of [undefined, 'short', 'long', 'narrow']) {
                              const format = new Intl.DateTimeFormat(locale, { calendar, era, timeZone: 'UTC' });
                              lines.push(`${calendar} ${locale} ${era} ${[Date.UTC(2000, 0, 1), Date.UTC(1912, 6, 30), Date.UTC(1905, 5, 7), Date.UTC(1868, 9, 22), ...calendar === 'chinese' || calendar === 'dangi' ? [] : [Date.UTC(1603, 2, 24)]].map((date) => format.format(date)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""",
                """
                        const year = (value, calendar) => { const date = new Date(0); date.setUTCFullYear(value); return new Intl.DateTimeFormat('en', { calendar, year: 'numeric', era: 'short', timeZone: 'UTC' }).format(date); };
                        [-1, 0, 1, 284, 285, 622, 1000].map((value) => ['gregory', 'ethiopic', 'persian', 'hebrew', 'indian', ...value < 285 ? [] : ['coptic'], ...value < 623 ? [] : ['islamic-civil']].map((calendar) => year(value, calendar)).join(', ')).join('\\n');""");
    }

    @Test
    public void testErasOfTemporal() {
        // In V8 the time before the Hijra has negative years of the era after it, and the one before the Coptic era has
        // no era.
        assertThat(resetContext()
                .eval("""
                        const lines = [];
                        for (const calendar of ['coptic', 'islamic-civil', 'islamic-tbla', 'islamic-umalqura']) {
                          for (const year of [-300, 250, 600, 700]) {
                            const date = new Temporal.PlainDate(year, 3, 1, calendar);
                            const parts = new Intl.DateTimeFormat('en', { calendar, era: 'short', year: 'numeric' }).formatToParts(date);
                            const [era, value] = ['era', 'year'].map((name) => parts.find(({ type }) => type === name).value);
                            lines.push(`${calendar} ${year} ${era.toLowerCase() === date.era && value === `${date.eraYear}`} ${date.toLocaleString('en', { calendar, dateStyle: 'medium' })}`);
                          }
                        }
                        lines.join('\\n');""")
                .toString()).isEqualTo("""
                        coptic -300 true Baramhat 9, -584 AM
                        coptic 250 true Baramhat 5, -34 AM
                        coptic 600 true Baramhat 2, 316 AM
                        coptic 700 true Baramhat 1, 416 AM
                        islamic-civil -300 true Rab. II 22, 951 BH
                        islamic-civil 250 true Rab. I 9, 384 BH
                        islamic-civil 600 true Dhuʻl-H. 6, 24 BH
                        islamic-civil 700 true Muh. 1, 81 AH
                        islamic-tbla -300 true Rab. II 23, 951 BH
                        islamic-tbla 250 true Rab. I 10, 384 BH
                        islamic-tbla 600 true Dhuʻl-H. 7, 24 BH
                        islamic-tbla 700 true Muh. 2, 81 AH
                        islamic-umalqura -300 true Rab. II 22, 951 BH
                        islamic-umalqura 250 true Rab. I 9, 384 BH
                        islamic-umalqura 600 true Dhuʻl-H. 6, 24 BH
                        islamic-umalqura 700 true Muh. 1, 81 AH""");
    }

    @Test
    public void testHebrewDatesInHebrew() {
        // Hebrew writes the days and years of the calendar with letters. Javet's V8 has no data for them.
        assertThat(resetContext()
                .eval("""
                        const format = (options, ...date) => new Intl.DateTimeFormat('he-u-ca-hebrew', { ...options, timeZone: 'UTC' }).format(Date.UTC(...date));
                        [format({ dateStyle: 'full' }, 2019, 5, 1), format({ dateStyle: 'long' }, 1999, 1, 28), format({ dateStyle: 'medium' }, 2023, 8, 30), format({ dateStyle: 'short' }, 1983, 8, 8),
                          format({ dateStyle: 'long' }, 2239, 8, 30), format({ year: 'numeric', month: 'long', day: 'numeric' }, 2019, 5, 1)].join('\\n');""")
                .toString()).isEqualTo("""
                        יום שבת, כ״ז באייר תשע״ט
                        י״ב באדר תשנ״ט
                        ט״ו בתשרי תשפ״ד
                        א׳ בתשרי תשד״מ
                        א׳ בתשרי ו׳ אלפים
                        27 באייר 5779""");
    }

    @Test
    public void testHebrewMonths() {
        // Adar is the 6th month, but the 7th one in a leap year, which has two of them.
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const month of ['numeric', '2-digit', 'long', 'short', 'narrow']) {
                          const format = new Intl.DateTimeFormat('en-u-ca-hebrew', { month, timeZone: 'UTC' });
                          for (const year of [2023, 2024]) {
                            lines.push(`${month} ${year} ${Array.from({ length: 13 }, (_, index) => format.format(Date.UTC(year, 0, 20 + index * 29))).join()}`);
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testJapaneseYears() {
        // The first year of an era has a name of its own in Japanese.
        assertStringWithJavet(
                """
                        const dates = [Date.UTC(2019, 3, 30), Date.UTC(2019, 4, 1), Date.UTC(2020, 0, 1), Date.UTC(1989, 0, 7), Date.UTC(1989, 0, 8), Date.UTC(1868, 9, 23)];
                        ['ja', 'en', 'zh'].map((locale) => ['full', 'medium', 'short'].map((dateStyle) => dates.map((date) => new Intl.DateTimeFormat(locale, { calendar: 'japanese', dateStyle, timeZone: 'UTC' }).format(date)).join(' ')).join('\\n')).join('\\n');""");
    }

    @Test
    public void testLunisolarCalendars() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['chinese', 'dangi']) {
                          for (const locale of ['en', 'zh', 'ko', 'ja', 'de']) {
                            for (const options of [{}, { year: 'numeric' }, { month: 'long' }, { month: 'numeric' }, { year: 'numeric', month: 'long', day: 'numeric' }, { year: '2-digit', month: 'short' }, { era: 'short' }]) {
                              const format = new Intl.DateTimeFormat(locale, { ...options, calendar, timeZone: 'UTC' });
                              lines.push(`${calendar} ${locale} ${[Date.UTC(2023, 2, 25), Date.UTC(2023, 1, 25), Date.UTC(2024, 1, 10)].map((date) => format.formatToParts(date).map(({ type, value }) => `${type}=${value}`).join(';')).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testParts() {
        assertStringWithJavet(
                """
                        JSON.stringify(['buddhist', 'coptic', 'islamic-civil', 'japanese', 'roc', 'gregory'].map((calendar) => ['en', 'de', 'ja', 'fa'].map((locale) =>
                          new Intl.DateTimeFormat(locale, { calendar, dateStyle: 'full', timeStyle: 'medium', timeZone: 'UTC' }).formatToParts(951782400000).map(({ type, value }) => `${type}:${value}`))));""");
    }

    @Test
    public void testResolvedOptions() {
        assertStringWithJavet(
                """
                        JSON.stringify([['en', { month: 'numeric' }], ['en', { calendar: 'buddhist' }], ['en', { calendar: 'buddhist', era: 'short' }], ['de', { month: 'long', year: 'numeric' }], ['ja', { calendar: 'japanese', year: '2-digit' }], ['en', { hour: 'numeric', hour12: false }], ['ja-JP', { hour: 'numeric', hour12: true }], ['fr', { hour: 'numeric', hour12: true }], ['en-u-hc-h23', { timeStyle: 'short' }], ['en', { dayPeriod: 'long', hour: '2-digit', fractionalSecondDigits: 2, timeZoneName: 'longOffset' }]]
                          .map(([locale, options]) => new Intl.DateTimeFormat(locale, { ...options, timeZone: 'UTC' }).resolvedOptions()));""");
        // V8 leaves the year out, although the pattern has one.
        assertThat(resetContext().eval("""
                new Intl.DateTimeFormat('en-u-ca-chinese', { year: 'numeric' }).resolvedOptions().year""").toString())
                .isEqualTo("numeric");
    }

    @Test
    public void testTemporal() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['buddhist', 'coptic', 'hebrew', 'islamic-civil', 'japanese', 'persian', 'roc', 'gregory']) {
                          const date = Temporal.PlainDateTime.from('2024-03-15T13:45:30').withCalendar(calendar);
                          for (const options of [undefined, { dateStyle: 'medium', timeStyle: 'short' }, { month: 'long' }, { era: 'long' }]) {
                            for (const value of [date, date.toPlainDate(), date.toPlainDate().toPlainYearMonth(), date.toPlainDate().toPlainMonthDay(), date.toPlainTime(), date.toZonedDateTime('UTC')]) {
                              try { lines.push(value.toLocaleString('en-u-ca-' + calendar, options)); } catch (error) { lines.push(String(error)); }
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testYearsBeforeTheGregorianCalendar() {
        // V8 has these dates of the Buddhist calendar in the Julian calendar, and Temporal does not.
        assertThat(resetContext().eval("""
                new Intl.DateTimeFormat('en-u-ca-buddhist', { timeZone: 'UTC' }).format(Date.UTC(1500, 5, 15))""")
                .toString()).isEqualTo("6/15/2043 BE");
    }
}
