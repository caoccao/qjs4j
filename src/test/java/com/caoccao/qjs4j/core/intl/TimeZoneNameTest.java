package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The names of time zones in formatted dates. */
public class TimeZoneNameTest extends BaseJavetTest {
    @Test
    public void testCountriesWithNewNames() {
        // The Java versions have different names for these, for the country as well as for the time.
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'de', 'fr', 'tr', 'ja', 'ru', 'ar', 'pt-PT', 'es-MX', 'zh-Hant']) {
                          for (const timeZone of ['Europe/Istanbul', 'Asia/Almaty', 'Africa/Lagos', 'Pacific/Wallis', 'Pacific/Port_Moresby', 'Indian/Maldives', 'America/Whitehorse', 'Asia/Srednekolymsk', 'Europe/Kyiv', 'Europe/Skopje', 'Africa/Mbabane', 'Africa/Porto-Novo']) {
                            for (const timeZoneName of ['long', 'longGeneric', 'shortGeneric']) {
                              const format = new Intl.DateTimeFormat(locale, { timeZone, timeZoneName, hour: 'numeric' });
                              lines.push(`${locale} ${timeZone} ${timeZoneName} ${[17e11, 172e10].map((time) => format.format(time)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testGenericNames() {
        // The names in summer, in winter, half a year after the last summer time and long after it.
        assertStringWithJavet(
                """
                        const lines = [];
                        const times = ['1979-01-10', '1995-03-01', '1995-07-01', '2006-07-01', '2008-01-10', '2015-12-24', '2016-03-20', '2016-05-01', '2016-12-01', '2017-02-20', '2017-09-10', '2022-12-01', '2023-07-01'].map((date) => Date.parse(date));
                        for (const locale of ['en', 'en-GB', 'de', 'ja', 'hi']) {
                          for (const timeZone of ['Europe/Istanbul', 'Europe/Moscow', 'Asia/Tehran', 'America/Sao_Paulo', 'America/Los_Angeles', 'America/Phoenix', 'America/Mexico_City', 'Asia/Amman', 'Europe/Minsk', 'Asia/Baku', 'Pacific/Fiji', 'Australia/Brisbane']) {
                            for (const timeZoneName of ['longGeneric', 'shortGeneric']) {
                              const format = new Intl.DateTimeFormat(locale, { timeZone, timeZoneName, hour: 'numeric' });
                              lines.push(`${locale} ${timeZone} ${timeZoneName} ${times.map((time) => format.format(time)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testNamesInManyLanguages() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['af', 'am', 'bg', 'bn', 'ca', 'cs', 'da', 'el', 'et', 'fa', 'fi', 'fil', 'gu', 'he', 'hr', 'hu', 'id', 'it', 'kn', 'ko', 'lt', 'lv', 'ml', 'mr', 'ms', 'nb', 'nl', 'pl', 'pt', 'ro', 'sk', 'sl', 'sr', 'sr-Latn', 'sv', 'sw', 'ta', 'te', 'th', 'uk', 'ur', 'vi', 'zh', 'fr-CA', 'es-419', 'en-AU', 'en-CA', 'en-IN']) {
                          for (const timeZone of ['America/New_York', 'Europe/Paris', 'Asia/Tokyo', 'Australia/Sydney', 'America/Argentina/Buenos_Aires', 'Africa/Johannesburg', 'UTC']) {
                            for (const timeZoneName of ['short', 'long', 'shortGeneric', 'longGeneric']) {
                              const format = new Intl.DateTimeFormat(locale, { timeZone, timeZoneName, hour: 'numeric' });
                              lines.push(`${locale} ${timeZone} ${timeZoneName} ${[17e11, 172e10].map((time) => format.format(time)).join(' | ')}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testNamesOfPlaces() {
        // The name of a group has the place behind it if the time is not the one of the best-known time zone.
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const locale of ['en', 'en-CA', 'de', 'es-MX', 'fr', 'ja']) {
                          for (const [timeZone, date] of [['Africa/Cairo', '1976-05-03'], ['Asia/Baghdad', '1983-04-24'], ['America/Port-au-Prince', '2016-09-27'], ['America/Costa_Rica', '1979-07-05'], ['America/Cuiaba', '2008-01-10'], ['Europe/Rome', '1976-05-03'], ['Australia/Hobart', '1970-01-12'], ['Asia/Gaza', '2003-04-10'], ['America/Vancouver', '2024-01-01'], ['America/Tijuana', '2024-07-01'], ['Africa/Algiers', '1983-04-24']]) {
                            for (const timeZoneName of ['longGeneric', 'shortGeneric']) {
                              lines.push(`${locale} ${timeZone} ${new Intl.DateTimeFormat(locale, { timeZone, timeZoneName, hour: 'numeric' }).format(Date.parse(date))}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testOldNamesOfTimeZones() {
        // Java does not have all of them, and some only as a difference to UTC.
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const timeZone of ['EST', 'MST', 'HST', 'ROC', 'GMT0', 'GMT+0', 'GMT-0', 'PRC', 'ROK', 'Zulu', 'CET', 'US/Pacific', 'Asia/Calcutta', 'America/Buenos_Aires']) {
                          for (const timeZoneName of ['short', 'long', 'shortGeneric', 'longGeneric']) {
                            const format = new Intl.DateTimeFormat('en', { timeZone, timeZoneName, hour: 'numeric', day: 'numeric' });
                            lines.push(`${timeZone} ${timeZoneName} ${format.format(172e10)}`);
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testZonesWithTheSummerTimeOfTheirGroup() {
        // Since 2016, the standard time of Punta Arenas is the summer time of the rest of Chile.
        assertStringWithJavet(
                """
                        [2010, 2016, 2017, 2020, 2026].flatMap(year => [0, 5, 11].flatMap(month =>
                          ['America/Punta_Arenas', 'America/Santiago', 'America/Asuncion'].flatMap(timeZone => ['long', 'longGeneric', 'short', 'longOffset']
                            .map(timeZoneName => new Intl.DateTimeFormat('en', { timeZone, timeZoneName }).formatToParts(Date.UTC(year, month, 15))
                              .find(part => part.type === 'timeZoneName').value)))).join()""");
    }
}
