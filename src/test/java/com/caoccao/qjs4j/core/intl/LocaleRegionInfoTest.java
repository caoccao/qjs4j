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
    public void testWeekInfo() {
        assertStringWithJavet(
                """
                        const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                        const withdrawn = ['CT', 'DD', 'DY', 'FQ', 'FX', 'HV', 'JT', 'MI', 'NH', 'NQ', 'PC', 'PU', 'PZ', 'QU', 'RH', 'SU', 'TP', 'UK', 'VD', 'WK', 'YD', 'ZR'];
                        letters.flatMap((first) => letters.map((second) => first + second))
                          .filter((region) => !withdrawn.includes(region))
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
