package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The patterns that Intl.DateTimeFormat takes for the fields and hours of a format, and the names of time zones. */
public class DateFormatPatternTest extends BaseJavetTest {
    @Test
    public void testDayPeriods() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'de', 'fr', 'hi', 'ko', 'zh', 'zh-TW', 'ja-JP', 'es', 'ru', 'pl']) {
                          for (const dayPeriod of ['long', 'short', 'narrow']) {
                            for (const options of [{ hour: 'numeric', hour12: true }, { hour: 'numeric', minute: '2-digit', hour12: true }, {}]) {
                              const format = new Intl.DateTimeFormat(locale, { ...options, dayPeriod, timeZone: 'UTC' });
                              lines.push(`${locale} ${[0, 0.5, 3, 5, 6, 9, 11, 12, 12.5, 15, 18, 20, 21, 23].map((hour) => format.format(hour * 3600000)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testFields() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const values = { weekday: ['short', 'long'], era: ['short'], year: ['numeric', '2-digit'], month: ['numeric', '2-digit', 'long', 'short', 'narrow'], day: ['numeric', '2-digit'], hour: ['numeric', '2-digit'], minute: ['2-digit'], second: ['numeric'], fractionalSecondDigits: [2] };
                        const names = Object.keys(values);
                        for (const locale of ['en', 'en-GB', 'de', 'fr', 'es', 'ja', 'ar', 'ru', 'hu', 'vi']) {
                          for (let bits = 1; bits < 512; bits += 7) {
                            const options = Object.fromEntries(names.filter((_, index) => bits >> index & 1).map((name, index) => [name, values[name][(bits + index) % values[name].length]]));
                            lines.push(`${locale} ${JSON.stringify(options)} ${new Intl.DateTimeFormat(locale, { ...options, timeZone: 'UTC' }).format(1234567890123)}`);
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testHourCycles() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'en-GB', 'de', 'ja-JP', 'ko', 'zh-TW', 'ar', 'bg', 'en-u-hc-h23', 'de-u-hc-h12', 'kn-u-hc-h11', 'bg-u-hc-h24']) {
                          for (const cycle of [{}, ...locale.includes('-u-') ? [] : [{ hour12: true }, { hour12: false }, { hourCycle: 'h11' }, { hourCycle: 'h12' }, { hourCycle: 'h23' }, { hourCycle: 'h24' }]]) {
                            for (const options of [{ timeStyle: 'short' }, { dateStyle: 'short', timeStyle: 'medium' }, { hour: 'numeric' }, { day: 'numeric', hour: 'numeric', minute: 'numeric' }]) {
                              const format = new Intl.DateTimeFormat(locale, { ...options, ...cycle, timeZone: 'UTC' });
                              lines.push(`${locale} ${JSON.stringify(cycle)} ${format.format(0)} | ${format.format(43200000)} ${format.resolvedOptions().hourCycle}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testHourCyclesOfTemporalObjects() {
        // V8 formats Temporal objects with the usual hours of the locale instead.
        assertThat(resetContext()
                .eval("""
                        const time = new Temporal.PlainTime(0, 5), date = new Temporal.PlainDateTime(2024, 5, 6, 0, 5), instant = Temporal.Instant.fromEpochMilliseconds(0);
                        const lines = [{ hour12: true }, { hour12: false }, { hourCycle: 'h11' }, { hourCycle: 'h12' }, { hourCycle: 'h23' }, { hourCycle: 'h24' }].map((cycle) => {
                          const options = { ...cycle, timeZone: 'UTC' };
                          return [time.toLocaleString('en', options), date.toLocaleString('de', options), instant.toLocaleString('ja', options), new Intl.DateTimeFormat('en', options).format(time), new Intl.DateTimeFormat('en', options).formatRange(time, time.add({ minutes: 1 }))].join(' | ');
                        });
                        lines.join('\\n').replaceAll('\\u202f', ' ');""")
                .toString()).isEqualTo(
                        """
                                12:05:00 AM | 6.5.2024, 12:05:00 AM | 1970/1/1 午前0:00:00 | 12:05:00 AM | 12:05:00 AM – 12:06:00 AM
                                00:05:00 | 6.5.2024, 00:05:00 | 1970/1/1 0:00:00 | 00:05:00 | 00:05:00 – 00:06:00
                                0:05:00 AM | 6.5.2024, 0:05:00 AM | 1970/1/1 午前0:00:00 | 0:05:00 AM | 0:05:00 AM – 0:06:00 AM
                                12:05:00 AM | 6.5.2024, 12:05:00 AM | 1970/1/1 午前12:00:00 | 12:05:00 AM | 12:05:00 AM – 12:06:00 AM
                                00:05:00 | 6.5.2024, 00:05:00 | 1970/1/1 0:00:00 | 00:05:00 | 00:05:00 – 00:06:00
                                24:05:00 | 6.5.2024, 24:05:00 | 1970/1/1 24:00:00 | 24:05:00 | 24:05:00 – 24:06:00""");
    }

    @Test
    public void testHourCyclesThatReplaceTheExtension() {
        // In V8 the extension still counts for the width of the hour and for the cycle of hour12.
        assertThat(resetContext()
                .eval("""
                        const lines = [];
                        for (const locale of ['en-u-hc-h11', 'en-u-hc-h23', 'ja', 'ja-u-hc-h12', 'de-u-hc-h24']) {
                          for (const cycle of [{ hour12: true }, { hour12: false }, { hourCycle: 'h12' }, { hourCycle: 'h23' }]) {
                            const format = new Intl.DateTimeFormat(locale, { ...cycle, timeStyle: 'short', timeZone: 'UTC' });
                            lines.push(`${locale} ${JSON.stringify(cycle)} ${format.format(0)} ${format.format(18000000)} ${format.resolvedOptions().hourCycle} ${format.resolvedOptions().locale}`);
                          }
                        }
                        lines.join('\\n').replaceAll('\\u202f', ' ');""")
                .toString()).isEqualTo("""
                        en-u-hc-h11 {"hour12":true} 12:00 AM 5:00 AM h12 en
                        en-u-hc-h11 {"hour12":false} 00:00 05:00 h23 en
                        en-u-hc-h11 {"hourCycle":"h12"} 12:00 AM 5:00 AM h12 en
                        en-u-hc-h11 {"hourCycle":"h23"} 00:00 05:00 h23 en
                        en-u-hc-h23 {"hour12":true} 12:00 AM 5:00 AM h12 en
                        en-u-hc-h23 {"hour12":false} 00:00 05:00 h23 en
                        en-u-hc-h23 {"hourCycle":"h12"} 12:00 AM 5:00 AM h12 en
                        en-u-hc-h23 {"hourCycle":"h23"} 00:00 05:00 h23 en-u-hc-h23
                        ja {"hour12":true} 午前0:00 午前5:00 h11 ja
                        ja {"hour12":false} 0:00 5:00 h23 ja
                        ja {"hourCycle":"h12"} 午前12:00 午前5:00 h12 ja
                        ja {"hourCycle":"h23"} 0:00 5:00 h23 ja
                        ja-u-hc-h12 {"hour12":true} 午前0:00 午前5:00 h11 ja
                        ja-u-hc-h12 {"hour12":false} 0:00 5:00 h23 ja
                        ja-u-hc-h12 {"hourCycle":"h12"} 午前12:00 午前5:00 h12 ja-u-hc-h12
                        ja-u-hc-h12 {"hourCycle":"h23"} 0:00 5:00 h23 ja
                        de-u-hc-h24 {"hour12":true} 12:00 AM 05:00 AM h12 de
                        de-u-hc-h24 {"hour12":false} 00:00 05:00 h23 de
                        de-u-hc-h24 {"hourCycle":"h12"} 12:00 AM 05:00 AM h12 de
                        de-u-hc-h24 {"hourCycle":"h23"} 00:00 05:00 h23 de""");
    }

    @Test
    public void testLanguagesThatJavetLacks() {
        assertThat(resetContext()
                .eval("""
                        ['mn', 'cy', 'eu', 'ku', 'tg', 'ka', 'lrc'].map((locale) => new Intl.DateTimeFormat(locale, { dateStyle: 'long', timeStyle: 'short', timeZone: 'UTC' }).format(Date.UTC(2024, 4, 6, 15, 7))).join('\\n');""")
                .toString()).isEqualTo("""
                        2024 оны тавдугаар сарын 6 15:07
                        6 Mai 2024 am 15:07
                        2024(e)ko maiatzaren 6(a) (15:07)
                        6ê gulana 2024an 15:07
                        06 Май 2024 соати 15:07
                        6 მაისი, 2024, 15:07
                        AP ۱۴۰۳ Ordibehesht ۱۷ ۱۵:۰۷""");
    }

    @Test
    public void testNumberingSystems() {
        assertStringWithJavet(
                """
                        JSON.stringify(['ar', 'ar-EG', 'fa', 'mr', 'en-u-nu-thai', 'zh-u-nu-hanidec', 'en-u-nu-fullwide'].map((locale) => ['short', 'full'].map((style) => new Intl.DateTimeFormat(locale, { dateStyle: style, timeStyle: style, timeZone: '+05:30' }).format(1234567890123))));""");
    }

    @Test
    public void testTimeZoneNames() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'en-GB', 'de', 'it', 'ar', 'es']) {
                          for (const timeZone of ['UTC', '+05:30', '-08:00', '+00:00', 'Europe/Berlin', 'Europe/London', 'America/New_York', 'Asia/Kolkata', 'GMT', 'Etc/GMT-3', 'Asia/Shanghai']) {
                            for (const timeZoneName of ['short', 'long', 'shortOffset', 'longOffset', 'shortGeneric', 'longGeneric']) {
                              const format = new Intl.DateTimeFormat(locale, { hour: 'numeric', timeZone, timeZoneName });
                              lines.push(`${locale} ${timeZone} ${timeZoneName} ${[-1e12, 16e11, 161e10].map((time) => format.format(time)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }
}
