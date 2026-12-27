package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The direction of a locale, which Intl.Locale.prototype.getTextInfo takes from its script. */
public class TextDirectionTest extends BaseJavetTest {
    @Test
    public void testFormsOfScripts() {
        // V8 does not know that these are forms of the Arabic and the Syriac script.
        assertThat(resetContext()
                .eval("""
                        ['ur-Aran', 'syr-Syre', 'syr-Syrj', 'syr-Syrn', 'de-Latf', 'ga-Latg', 'cu-Cyrs', 'ka-Geok', 'ja-Hrkt'].map((tag) => `${tag} ${new Intl.Locale(tag).getTextInfo().direction}`).join();""")
                .toString()).isEqualTo(
                        "ur-Aran rtl,syr-Syre rtl,syr-Syrj rtl,syr-Syrn rtl,de-Latf ltr,ga-Latg ltr,cu-Cyrs ltr,ka-Geok ltr,ja-Hrkt ltr");
    }

    @Test
    public void testLanguages() {
        assertStringWithJavet(
                """
                        const letters = [...'abcdefghijklmnopqrstuvwxyz'];
                        letters.flatMap((first) => letters.flatMap((second) => ['', ...letters].map((third) => first + second + third)))
                          .filter((language) => new Intl.Locale(language).getTextInfo().direction === 'rtl').join();""",
                """
                        ['ar', 'he', 'iw', 'fa', 'ur', 'yi', 'ps', 'sd', 'ckb', 'dv', 'syr', 'nqo', 'acm', 'ku', 'az', 'en', 'de', 'ru', 'hi', 'zh', 'ja', 'ko', 'mn', 'th', 'am', 'und']
                          .map((language) => `${language} ${new Intl.Locale(language).getTextInfo().direction}`).join();""");
    }

    @Test
    public void testRegions() {
        assertStringWithJavet(
                """
                        const regions = ['AE', 'AF', 'CC', 'CN', 'DE', 'EG', 'GN', 'IL', 'IN', 'IQ', 'IR', 'KZ', 'MN', 'PK', 'RU', 'SA', 'SY', 'TJ', 'TR', 'US', '001', '419'];
                        ['und', 'ar', 'az', 'en', 'ff', 'ha', 'kk', 'ks', 'ku', 'ky', 'ms', 'pa', 'sd', 'tg', 'tk', 'tr', 'ug', 'ur', 'uz', 'yi']
                          .map((language) => `${language} ${regions.map((region) => new Intl.Locale(`${language}-${region}`).getTextInfo().direction)}`).join('\\n');""");
    }

    @Test
    public void testScripts() {
        assertStringWithJavet(
                """
                        ['Adlm', 'Arab', 'Armi', 'Avst', 'Beng', 'Brai', 'Chrs', 'Cprt', 'Cyrl', 'Deva', 'Elym', 'Gara', 'Grek', 'Hanb', 'Hans', 'Hant', 'Hatr', 'Hebr', 'Hung', 'Jpan', 'Khar', 'Kore', 'Latn', 'Lydi', 'Mand', 'Mani', 'Mend', 'Merc', 'Mero', 'Mong', 'Narb', 'Nbat', 'Nkoo', 'Orkh', 'Ougr', 'Palm', 'Phag', 'Phli', 'Phlp', 'Phnx', 'Prti', 'Rohg', 'Samr', 'Sarb', 'Sidt', 'Sogd', 'Sogo', 'Syrc', 'Thaa', 'Thai', 'Tibt', 'Yezi']
                          .map((script) => `${script} ${['ar', 'en', 'und', 'qqq'].map((language) => new Intl.Locale(`${language}-${script}`).getTextInfo().direction)}`).join('\\n');""",
                """
                        ['ar-Latn', 'en-Arab-US', 'en-u-rg-ilzzzz', 'ar-u-rg-uszzzz', 'fa-t-en', 'en-x-arab', 'ar-Latn-EG-u-nu-arab', 'uz-AF-u-nu-latn'].map((tag) => new Intl.Locale(tag))
                          .map((locale) => [locale, locale.maximize(), locale.minimize(), new Intl.Locale(locale, { script: 'Hebr' })].map((value) => `${value} ${JSON.stringify(value.getTextInfo())}`).join()).join('\\n');""");
    }

    @Test
    public void testUnknownDirection() {
        // Without a script of a known direction, the specification has undefined, where V8 says ltr.
        assertThat(resetContext()
                .eval("""
                        const info = new Intl.Locale('qqq').getTextInfo();
                        [Object.keys(info), info.direction, ...['qqq-US', 'en-Zzzz', 'en-Zyyy', 'en-Zinh', 'en-Zxxx', 'en-Zsye', 'en-Qaaa', 'qqq-Zzzz-US'].map((tag) => new Intl.Locale(tag).getTextInfo().direction)].map(String).join();""")
                .toString()).isEqualTo(
                        "direction,undefined,undefined,undefined,undefined,undefined,undefined,undefined,undefined,undefined");
    }
}
