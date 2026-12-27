package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The names of Intl.DisplayNames, which are those of CLDR. */
public class DisplayNamesTest extends BaseJavetTest {
    private void assertNames(String script, String expected) {
        assertThat(resetContext().eval(script).toString()).isEqualTo(expected);
    }

    @Test
    public void testCalendars() {
        assertStringWithJavet(
                """
                        ['en', 'de', 'ar', 'ja', 'fa', 'zh-Hant', 'he', 'th'].flatMap((locale) => ['long', 'short'].map((style) => {
                          const names = new Intl.DisplayNames(locale, { type: 'calendar', style });
                          return ['buddhist', 'chinese', 'coptic', 'dangi', 'ethioaa', 'ethiopic', 'ethiopic-amete-alem', 'gregory', 'hebrew', 'indian', 'islamic', 'islamic-civil', 'islamic-rgsa', 'islamic-tbla', 'islamic-umalqura', 'iso8601', 'japanese', 'persian', 'roc', 'abc-def'].map((code) => names.of(code)).join();
                        })).join('\\n');""");
    }

    @Test
    public void testCanonicalCodes() {
        // V8 only looks for the code as it is written, where the specification wants the canonical one.
        assertNames(
                """
                        const names = (type, codes, options) => codes.map((code) => new Intl.DisplayNames('en', { type, ...options }).of(code)).join();
                        [names('region', ['us', 'Tr', 'uk', 'xy']), names('script', ['latn', 'HANS', 'qaaa']), names('currency', ['usd', 'zzz']), names('calendar', ['ROC', 'GREGORY', 'Abc-Def']), names('language', ['EN-us', 'QAA-latn-xy'])].join('|');""",
                "United States,Türkiye,United Kingdom,XY|Latin,Simplified,Qaaa|US Dollar,ZZZ|Minguo Calendar,Gregorian Calendar,abc-def|American English,qaa (Latin, XY)");
        assertNames(
                """
                        ['region:xy', 'script:qaaa', 'currency:zzz', 'calendar:abc-def', 'language:qaa', 'language:en-Qaaa', 'language:en-XY', 'language:en-foobar', 'region:US']
                          .map((entry) => entry.split(':')).map(([type, code]) => String(new Intl.DisplayNames('en', { type, fallback: 'none' }).of(code))).join();""",
                "undefined,undefined,undefined,undefined,undefined,undefined,undefined,undefined,United States");
        // There are locales without a name for this calendar, where ICU has its own name for it.
        assertNames("new Intl.DisplayNames('agq', { type: 'calendar' }).of('gregory')", "gregory");
    }

    @Test
    public void testCurrencies() {
        assertStringWithJavet(
                """
                        ['en', 'en-AU', 'de', 'de-CH', 'fr', 'es-MX', 'pt-PT', 'ru', 'ar', 'he', 'ja', 'zh', 'zh-Hant', 'hi', 'fil', 'sw'].flatMap((locale) => ['long', 'short', 'narrow'].map((style) => {
                          const names = new Intl.DisplayNames(locale, { type: 'currency', style });
                          return ['USD', 'EUR', 'JPY', 'GBP', 'CHF', 'CNY', 'INR', 'TRY', 'BRL', 'ILS', 'MXN', 'KRW', 'UAH', 'HRK', 'BYN', 'AED', 'XAF'].map((code) => names.of(code)).join();
                        })).join('\\n');""");
    }

    @Test
    public void testDateTimeFields() {
        assertStringWithJavet(
                """
                        ['en', 'en-GB', 'de', 'fr', 'es', 'es-MX', 'pt-PT', 'ru', 'ar', 'he', 'ja', 'zh', 'zh-Hant', 'ko', 'hi', 'fil', 'sr-Latn', 'th'].flatMap((locale) => ['long', 'short', 'narrow'].map((style) => {
                          const names = new Intl.DisplayNames(locale, { type: 'dateTimeField', style });
                          return ['era', 'year', 'quarter', 'month', 'weekOfYear', 'weekday', 'day', 'dayPeriod', 'hour', 'minute', 'second', 'timeZoneName'].map((code) => names.of(code)).join();
                        })).join('\\n');""");
    }

    @Test
    public void testInvalidCodes() {
        assertStringWithJavet(
                """
                        const codes = { language: ['', 'a', 'root', 'en_US', 'en-u-ca-gregory', 'en-t-de', 'en-x-foo', 'x-foo', 'abcd', 'de-1996-1996', 'en-US-GB', 'en-', 'i-klingon', 'zh-cmn'], region: ['', 'USA', '12', '1234', 'U1'], script: ['Lat', 'Latin', 'La1n'], currency: ['', 'US', 'USDD', 'U1D'], calendar: ['', 'ab', 'abcdefghi', 'abc_def', 'abc--def', '-abc', 'gregorian'], dateTimeField: ['', 'Era', 'week', 'dayperiod', 'zone'] };
                        Object.entries(codes).flatMap(([type, list]) => list.map((code) => {
                          try {
                            return `${type} ${code} ${new Intl.DisplayNames('en', { type }).of(code)}`;
                          } catch (error) {
                            return `${type} ${code} ${error}`;
                          }
                        })).join('\\n');""");
        // V8 has an empty name for an empty script.
        assertNames("""
                try {
                  new Intl.DisplayNames('en', { type: 'script' }).of('');
                } catch (error) {
                  error.name;
                }""", "RangeError");
    }

    @Test
    public void testLanguages() {
        assertStringWithJavet(
                """
                        const codes = ['en', 'en-US', 'en-GB', 'en-UK', 'en-AU', 'en-IN', 'de-CH', 'fr-CA', 'es-419', 'pt-BR', 'zh-Hans', 'zh-Hant', 'zh-Hant-TW', 'zh-TW', 'sr-ME', 'sr-Latn', 'sr-Latn-RS', 'sh', 'fa-AF', 'prs', 'nl-BE', 'ro-MD', 'mo', 'sw-CD', 'az-Arab-IQ', 'iw', 'tl', 'de-MM', 'und', 'und-DE', 'und-Latn-US', 'xx', 'xx-Latn', 'abcdefgh'];
                        ['en', 'en-GB', 'de', 'fr', 'fr-CA', 'es', 'es-MX', 'pt-PT', 'ru', 'ar', 'fa', 'he', 'ja', 'ko', 'zh', 'zh-Hant', 'zh-Hant-HK', 'hi', 'th', 'sr', 'sr-Latn', 'am', 'ur'].flatMap((locale) => ['dialect', 'standard'].flatMap((languageDisplay) => ['long', 'short', 'narrow'].map((style) => {
                          const names = new Intl.DisplayNames(locale, { type: 'language', languageDisplay, style });
                          return codes.map((code) => names.of(code)).join('|');
                        }))).join('\\n');""",
                """
                        // A part without a name makes the whole name undefined.
                        ['en', 'de', 'zh'].map((locale) => new Intl.DisplayNames(locale, { type: 'language', fallback: 'none' })).flatMap((names) =>
                          ['en', 'en-US', 'xx', 'xx-US', 'en-XX', 'en-Xxxx', 'en-abcde', 'und', 'sr-Latn-RS'].map((code) => String(names.of(code)))).join('|');""");
    }

    @Test
    public void testNamesOfAllCodes() {
        assertStringWithJavet(
                """
                        const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                        const regions = [...letters.flatMap((first) => letters.map((second) => first + second)), '419'];
                        ['en', 'de', 'fr', 'es-419', 'zh-Hans', 'ar', 'ru', 'tr'].map((locale) => new Intl.DisplayNames(locale, { type: 'region' })).map((names) => regions.map((region) => `${region} ${names.of(region)}`).join()).join('\\n');""",
                """
                        ['Arab', 'Aran', 'Armn', 'Beng', 'Bopo', 'Brai', 'Cyrl', 'Deva', 'Ethi', 'Geor', 'Grek', 'Gujr', 'Guru', 'Hanb', 'Hang', 'Hani', 'Hans', 'Hant', 'Hebr', 'Hira', 'Hrkt', 'Jamo', 'Jpan', 'Kana', 'Khmr', 'Knda', 'Kore', 'Laoo', 'Latn', 'Mlym', 'Mong', 'Mymr', 'Orya', 'Sinh', 'Taml', 'Telu', 'Thaa', 'Thai', 'Tibt', 'Zmth', 'Zsye', 'Zsym', 'Zxxx', 'Zyyy', 'Zzzz', 'Abcd']
                          .flatMap((script) => ['en', 'de', 'ja', 'ar', 'sr-Latn', 'es-MX'].flatMap((locale) => ['long', 'short'].map((style) => new Intl.DisplayNames(locale, { type: 'script', style }).of(script)))).join('\\n');""",
                """
                        const names = new Intl.DisplayNames('en', { type: 'region', style: 'short' });
                        ['US', 'GB', 'UN', 'HK', 'MO', 'PS', 'BA', 'CI', 'CG', 'TR', 'UK', '419'].map((region) => names.of(region)).join();""");
    }

    @Test
    public void testNamesThatV8LacksInTests() {
        // The V8 of the tests has a part of the data only. These are the names that Node.js has.
        assertNames(
                """
                        ['tlh', 'grc', 'gsw', 'jbo', 'nds-NL', 'hi-Latn', 'ca-valencia', 'de-1996', 'de-1901-1996', 'el-polyton', 'sgn-BR', 'art-lojban'].map((code) => new Intl.DisplayNames('en', { type: 'language' }).of(code)).join('|');""",
                "Klingon|Ancient Greek|Swiss German|Lojban|Low Saxon|Hindi (Latin)|Catalan (Valencian)|German (German orthography of 1996)|German (1901_1996)|Greek (Polytonic)|bzs|Lojban");
        assertNames(
                """
                        ['ku', 'tg', 'gsw', 'ksh', 'dz', 'yue', 'vec'].map((locale) => new Intl.DisplayNames(locale, { type: 'language', languageDisplay: 'standard' }).of('en-US')).join('|');""",
                "îngilîzî (Dewletên Amerîkayê yên Yekbûyî)|англисӣ (Иёлоти Муттаҳида)|Änglisch (Veräinigti Schtaate)|Änglesch en de vereineschte Schtaate vun Ammärrika|ཨིང་ལིཤ་ཁ། (ཡུ་ཨེས་ཨེ།)|英文 (美國)|ingleze (Stadi Unìi)");
        assertNames(
                """
                        ['ku', 'tg', 'gsw', 'ksh', 'dz', 'yue', 'vec'].map((locale) => new Intl.DisplayNames(locale, { type: 'region' }).of('TR')).join('|');""",
                "Türkiye|Туркия|Türggei|de Törkei|ཊཱར་ཀི|土耳其|Turchia");
        assertNames(
                """
                        ['ku', 'tg', 'eu', 'gl', 'cy'].flatMap((locale) => ['long', 'short', 'narrow'].map((style) => new Intl.DisplayNames(locale, { type: 'dateTimeField', style }).of('minute'))).join('|');""",
                "deqîqe|dq.|dq.|дақиқа|дақ.|дақ.|minutua|min|min|minuto|min|min|munud|mun.|mun.");
        assertNames(
                """
                        ['XCG', 'DEM', 'ESP', 'ZWG'].map((code) => new Intl.DisplayNames('en', { type: 'currency' }).of(code)).join('|');""",
                "Caribbean guilder|German Mark|Spanish Peseta|Zimbabwean Gold");
        assertNames(
                """
                        [['en', 'XCG'], ['de', 'DEM'], ['ku', 'USD'], ['eu', 'EUR'], ['cy', 'ITL']].map(([locale, currency]) => [1, 2].map((value) => new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay: 'name', maximumFractionDigits: 0 }).format(value)).join()).join('|');""",
                "1 Caribbean guilder,2 Caribbean guilders|1 Deutsche Mark,2 Deutsche Mark|1 dolarê amerîkî,2 dolarên amerîkî|1 euro,2 euro|1 ITL,2 ITL");
    }
}
