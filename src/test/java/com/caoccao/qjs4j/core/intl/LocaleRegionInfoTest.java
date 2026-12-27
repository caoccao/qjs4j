package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What Intl.Locale tells about the region of a locale. */
public class LocaleRegionInfoTest extends BaseJavetTest {
    @Test
    public void testLikelySubtags() {
        assertStringWithJavet(
                """
                        const tags = ['en', 'ars', 'bho', 'brx', 'ckb', 'dv', 'sa', 'ti', 'xh', 'yue', 'kxv', 'sr', 'sr-ME', 'sr-Latn', 'sr-Cyrl-ME', 'ha', 'ha-SD', 'ms-Arab', 'sd', 'sd-Deva', 'pa', 'pa-Arab', 'pa-PK', 'az-IR', 'az-Arab', 'ku-Arab', 'uz-AF', 'kk-CN', 'zh', 'zh-TW', 'zh-US', 'zh-Bopo', 'zh-Hant-MO', 'hak-TW', 'ff-Adlm', 'ff-Latn-NG', 'mn-CN', 'iu-Latn',
                          'und', 'und-Latn', 'und-Arab', 'und-Arab-PK', 'und-Cyrl', 'und-Hebr', 'und-Thaa', 'und-Latn-IR', 'und-Latn-CN', 'und-CH', 'und-VN', 'und-MV', 'und-419', 'und-150', 'und-001', 'en-Zzzz', 'en-ZZ', 'qqq', 'qqq-Latn', 'qqq-US', 'qqq-Latn-US', 'de-1996', 'zh-Hant-u-co-stroke', 'en-Latn-US-x-test'];
                        tags.map((tag) => {
                          const locale = new Intl.Locale(tag);
                          return `${tag} ${locale.maximize()} ${locale.minimize()} ${locale.maximize().minimize()}`;
                        }).join('\\n');""");
        // V8 overlooks the change because the result is as long as the tag.
        assertThat(resetContext().eval("""
                String(new Intl.Locale('de-Zzzz-ZZ').maximize())""").toString()).isEqualTo("de-Latn-DE");
    }

    @Test
    public void testTimeZones() {
        // Java has the time zone America/Coyhaique in Chile only since 2025.
        assertStringWithJavet("""
                const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                letters.flatMap((first) => letters.map((second) => first + second)).filter((region) => region !== 'CL')
                  .map((region) => `${region} ${new Intl.Locale('en-' + region).getTimeZones().length}`).join();""",
                """
                        ['AD', 'AE', 'AQ', 'AU', 'BR', 'CD', 'CN', 'CY', 'DE', 'EC', 'ES', 'ID', 'KZ', 'MN', 'MX', 'MY', 'NZ', 'PF', 'PG', 'PS', 'PT', 'RU', 'SJ', 'TF', 'UM', 'UZ', 'BV', 'HM', 'XK', 'UK', 'AN', 'SU', '826', '419', '150', '999']
                          .map((region) => `${region} ${new Intl.Locale('en-' + region).getTimeZones()}`).join('\\n');""",
                """
                        ['de', 'pt-PT', 'ar-Arab', 'de-u-rg-atzzzz', 'fr-u-sd-chge', 'de-DE-u-rg-atzzzz', 'fa-IR-u-nu-latn', 'zh-Hant-TW'].map((tag) => new Intl.Locale(tag))
                          .map((locale) => [locale, locale.maximize(), locale.minimize(), new Intl.Locale(locale, { region: 'NZ' })].map((value) => `${value} ${value.getTimeZones()}`).join()).join('\\n');""",
                """
                        const locale = new Intl.Locale('de-DE');
                        const zones = locale.getTimeZones();
                        zones.push('Etc/GMT+1');
                        `${Array.isArray(zones)} ${locale.getTimeZones()} ${new Intl.Locale('fr-BV').getTimeZones().length}`;""");
    }

    @Test
    public void testTimeZonesHaveCurrentNames() {
        // V8 has the older names, such as Asia/Calcutta.
        assertThat(resetContext().eval("""
                ['IN', 'NP', 'MM', 'VN', 'UA', 'ER', 'FO', 'GL', 'FM', 'KI', 'AR', '001']
                  .map((region) => `${region} ${new Intl.Locale('en-' + region).getTimeZones()}`).join('\\n');""")
                .toString()).isEqualTo(
                        """
                                IN Asia/Kolkata
                                NP Asia/Kathmandu
                                MM Asia/Yangon
                                VN Asia/Ho_Chi_Minh
                                UA Europe/Kyiv,Europe/Simferopol
                                ER Africa/Asmara
                                FO Atlantic/Faroe
                                GL America/Danmarkshavn,America/Nuuk,America/Scoresbysund,America/Thule
                                FM Pacific/Chuuk,Pacific/Kosrae,Pacific/Pohnpei
                                KI Pacific/Kanton,Pacific/Kiritimati,Pacific/Tarawa
                                AR America/Argentina/Buenos_Aires,America/Argentina/Catamarca,America/Argentina/Cordoba,America/Argentina/Jujuy,America/Argentina/La_Rioja,America/Argentina/Mendoza,America/Argentina/Rio_Gallegos,America/Argentina/Salta,America/Argentina/San_Juan,America/Argentina/San_Luis,America/Argentina/Tucuman,America/Argentina/Ushuaia
                                001 Etc/GMT+1,Etc/GMT+10,Etc/GMT+11,Etc/GMT+12,Etc/GMT+2,Etc/GMT+3,Etc/GMT+4,Etc/GMT+5,Etc/GMT+6,Etc/GMT+7,Etc/GMT+8,Etc/GMT+9,Etc/GMT-1,Etc/GMT-10,Etc/GMT-11,Etc/GMT-12,Etc/GMT-13,Etc/GMT-14,Etc/GMT-2,Etc/GMT-3,Etc/GMT-4,Etc/GMT-5,Etc/GMT-6,Etc/GMT-7,Etc/GMT-8,Etc/GMT-9,UTC""");
        // Formatters accept all of them, and each one is in one region only.
        assertThat(resetContext()
                .eval("""
                        const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                        const present = letters.flatMap((first) => letters.map((second) => first + second)).filter((region) => new Intl.Locale('en-' + region).region === region);
                        const zones = [...present, '001'].flatMap((region) => new Intl.Locale('en-' + region).getTimeZones());
                        const supported = new Set(Intl.supportedValuesOf('timeZone'));
                        `${zones.length > 440} ${new Set(zones).size === zones.length} ${zones.every((timeZone) => supported.has(timeZone) && new Intl.DateTimeFormat('en', { timeZone }).resolvedOptions().timeZone === timeZone)}`;""")
                .toString()).isEqualTo("true true true");
    }

    @Test
    public void testWeekInfo() {
        assertStringWithJavet(
                """
                        const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                        letters.flatMap((first) => letters.map((second) => first + second))
                          .map((region) => `${region} ${JSON.stringify(new Intl.Locale('en-' + region).getWeekInfo())}`).join('\\n');""",
                """
                        ['ar-SA', 'ar', 'ars', 'fa', 'fa-AF', 'he', 'hi', 'ps', 'bn', 'bho', 'brx', 'ckb', 'dv', 'sa', 'sd', 'sd-Deva', 'pa-Arab', 'cgg', 'ceb', 'chr', 'yue', 'tl', 'und', 'und-Arab', 'qqq', 'en-001', 'es-419', 'en-150']
                          .map((tag) => `${tag} ${JSON.stringify(new Intl.Locale(tag).getWeekInfo())}`).join('\\n');""");
    }

    @Test
    public void testWeekInfoWithExtensions() {
        assertStringWithJavet(
                """
                        ['ar-SA-u-fw-tue', 'en-u-rg-aezzzz', 'en-US-u-rg-irzzzz', 'ar-SA-u-rg-uszzzz', 'en-u-sd-inka', 'en-US-u-sd-inka', 'en-u-fw-mon-rg-sazzzz', 'en-u-fw-foo', 'ar-u-rg-aazzzz', 'fa-u-ca-gregory']
                          .map((tag) => new Intl.Locale(tag))
                          .map((locale) => `${locale} ${[locale, locale.maximize(), locale.minimize()].map((value) => JSON.stringify(value.getWeekInfo())).join(' ')}`).join('\\n');""",
                """
                        ['en-u-rg-sazzzz', 'ckb', 'dv', 'tl', 'ars', 'th', 'fa', 'am', 'en-SA', 'ja-u-rg-uszzzz']
                          .map((tag) => new Intl.Locale(tag).maximize())
                          .map((locale) => `${locale} ${locale.getCalendars()} ${locale.getHourCycles()}`).join('\\n');""",
                """
                        const names = Object.getOwnPropertyNames(new Intl.Locale('ar-SA').getWeekInfo());
                        const info = new Intl.Locale('ar-SA', { firstDayOfWeek: 'wed' }).getWeekInfo();
                        `${names} ${info.firstDay} ${info.weekend} ${Array.isArray(info.weekend)} ${info.weekend === new Intl.Locale('ar-SA').getWeekInfo().weekend}`;""");
    }
}
