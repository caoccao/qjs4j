package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The present codes that a locale identifier gets in place of withdrawn ones. */
public class LocaleAliasTest extends BaseJavetTest {
    private void assertCanonicalLocale(String tag, String expected) {
        assertThat(resetContext().eval("Intl.getCanonicalLocales('" + tag + "')[0]").toString()).isEqualTo(expected);
        assertThat(resetContext().eval("new Intl.Locale('" + tag + "').toString()").toString()).isEqualTo(expected);
    }

    @Test
    public void testDifferencesFromV8() {
        // V8 does not look for a replacement of these languages of two letters.
        assertCanonicalLocale("tw", "ak");
        assertCanonicalLocale("bh", "bho");
        // V8 has some replacements that are not in the data of CLDR.
        assertCanonicalLocale("jaw", "jaw");
        assertCanonicalLocale("sgn-NO", "nsi");
        assertCanonicalLocale("en-US-posix", "en-US-posix");
        // Test262 wants the value "yes" for the keys that are on or off only.
        assertCanonicalLocale("en-u-ka-yes", "en-u-ka-yes");
        // V8 reads the variant as another subtag.
        assertCanonicalLocale("az-baku1926", "az-baku1926");
    }

    @Test
    public void testExtensionValues() {
        assertStringWithJavet(
                """
                        ['ca-islamicc', 'ca-ethiopic-amete-alem', 'ca-islamic', 'ca-true', 'ks-primary', 'ks-tertiary', 'ms-imperial', 'kn-yes', 'kn-true', 'kn-false', 'kb-yes-kc-yes', 'nu-true', 'cu-usd']
                          .map((value) => Intl.getCanonicalLocales('en-u-' + value)[0]).join('\\n');""",
                """
                        ['aqams', 'caffs', 'camtr', 'cnckg', 'cuba', 'eire', 'est', 'gaza', 'hst', 'japan', 'navajo', 'prc', 'uct', 'umjon', 'uaozh', 'usnyc', 'zulu']
                          .map((zone) => Intl.getCanonicalLocales('en-u-tz-' + zone)[0]).join('\\n');""",
                """
                        ['cn11', 'cn71', 'cz10a', 'fra', 'frg', 'frgf', 'fi01', 'lud', 'no23', 'usas', 'gbsct', 'uszzzz', 'TWTXQ']
                          .flatMap((part) => ['rg', 'sd'].map((key) => Intl.getCanonicalLocales(`en-u-${key}-${part}`)[0])).join('\\n');""",
                """
                        ['iw', 'sh-uk', 'mo-md-fonipa', 'sgn-br', 'ja-latn-hepburn-heploc', 'zh-hakka', 'en-m0-names', 'm0-names-d0-name', 'm0-ies-jes', 'en-m0-true', 'en-k0-qwertz-i0-pinyin', 'm0-din-k0-qwertz-m0-names']
                          .map((value) => Intl.getCanonicalLocales('en-t-' + value)[0]).join('\\n');""");
    }

    @Test
    public void testLanguages() {
        assertStringWithJavet(
                """
                        const letters = [...'abcdefghijklmnopqrstuvwxyz'];
                        const codes = letters.flatMap((first) => letters.flatMap((second) => [first + second, ...letters.map((third) => first + second + third)]));
                        // V8 has other results for these; see testDifferencesFromV8.
                        codes.filter((code) => !['bh', 'jaw', 'tw'].includes(code)).map((code) => Intl.getCanonicalLocales(code)[0])
                          .map((code, index) => `${index} ${code}`).join('\\n');""",
                """
                        ['sh', 'sh-Cyrl', 'sh-RS', 'hbs-Cyrl-ME', 'cnr', 'cnr-Latn', 'cnr-RS', 'prs', 'prs-IR', 'swc', 'swc-Latn', 'swc-UK', 'mo-MD', 'tl-PH', 'iw-IL', 'in-ID', 'ji', 'sgn-BR', 'sgn-US', 'sgn-DE-fonipa', 'sgn-Latn-GB', 'sgn-XX', 'aa-saaho', 'no-bokmal', 'no-nynorsk',
                          'art-lojban', 'cel-gaulish', 'zh-guoyu', 'zh-hakka', 'zh-xiang', 'zh-Hant-TW-hakka', 'hy-arevela', 'hy-arevmda', 'en-arevela', 'und-aaland', 'sv-aaland', 'fi-FI-aaland', 'en-lojban']
                          .map((tag) => `${tag} ${Intl.getCanonicalLocales(tag)[0]}`).join('\\n');""");
    }

    @Test
    public void testLocaleOptions() {
        assertStringWithJavet(
                """
                        const options = [{}, { language: 'mo' }, { language: 'sh' }, { region: 'UK' }, { region: 'su' }, { script: 'qaai' }, { language: 'de', script: 'latn', region: 'dd' }, { language: 'sgn', region: 'BR' }, { calendar: 'islamicc' }, { calendar: 'islamic' }, { calendar: 'ISLAMIC-CIVIL' }, { collation: 'DICT' }, { numberingSystem: 'ARAB' }, { numeric: true }, { variants: 'heploc-hepburn' }, { variants: 'arevela' }, { region: 'UK', variants: 'oxendict' }];
                        const names = ['baseName', 'language', 'script', 'region', 'variants', 'calendar', 'collation', 'numberingSystem', 'numeric'];
                        ['en', 'en-UK', 'sh', 'hy-SU', 'und-172', 'zh-Qaai-CN', 'sgn-GB', 'en-u-ca-islamicc-nu-thai', 'ja-Latn-hepburn-heploc', 'en-t-iw-uk-m0-names-u-kn-true-kf', 'de-a-foo-x-UK', 'en-0-abc-u-kn-false', 'und-x-foo', 'art-lojban']
                          .flatMap((tag) => options.map((option) => new Intl.Locale(tag, option)))
                          .map((locale) => [locale, ...names.map((name) => locale[name]), locale.maximize(), locale.minimize()].join(' ')).join('\\n');""",
                """
                        // The tag is replaced before the options, and once more with them.
                        [new Intl.Locale('sh', { language: 'en' }), new Intl.Locale('en-SU', { language: 'hy' }), new Intl.Locale('zh-hakka', { language: 'zh' }), new Intl.Locale('und-SU', { language: 'ka' })].join();""");
    }

    @Test
    public void testRegions() {
        assertStringWithJavet(
                """
                        const letters = [...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'];
                        const regions = [...letters.flatMap((first) => letters.map((second) => first + second)), ...Array.from({ length: 1000 }, (_, number) => String(number).padStart(3, '0'))];
                        regions.map((region) => `${region} ${new Intl.Locale('en-' + region).region}`).join('\\n');""",
                """
                        // The region where most people speak the language is the one that a divided region gets.
                        const languages = ['en', 'und', 'az', 'be', 'et', 'hr', 'hy', 'ka', 'kk', 'ku', 'ky', 'lt', 'lv', 'mk', 'pau', 'ro', 'ru', 'sk', 'sq', 'sr', 'tg', 'tk', 'uk', 'uz', 'uz-Arab', 'und-Armn', 'und-Geor', 'und-Cyrl', 'und-Latn', 'sr-Latn', 'sr-Cyrl', 'pap', 'nl'];
                        ['SU', '172', '810', 'YU', 'CS', '890', '891', '200', 'AN', '530', '532', 'NT', '536', 'PC', '582', 'FQ', '830', '062']
                          .flatMap((region) => languages.map((language) => Intl.getCanonicalLocales(`${language}-${region}`)[0])).join('\\n');""",
                """
                        ['en-UK', 'en-uk-oxendict', 'en-Latn-UK', 'EN-BU', 'de-DD', 'fr-FX', 'en-RH', 'nl-AN', 'pt-TP', 'ar-YD', 'en-840', 'en-826', 'de-276', 'zh-Hans-156']
                          .map((tag) => `${tag} ${Intl.getCanonicalLocales(tag)[0]} ${Intl.NumberFormat.supportedLocalesOf(tag)[0]}`).join('\\n');""");
    }

    @Test
    public void testScriptsAndVariants() {
        assertStringWithJavet(
                """
                        ['en-Qaai', 'zh-Qaai-CN', 'el-polytoni', 'ja-heploc', 'ja-Latn-hepburn-heploc', 'ja-Latn-JP-heploc-fonipa', 'ja-hepburn', 'ja-alalc97-heploc', 'de-1996-1901', 'sl-rozaj-biske-1994']
                          .map((tag) => `${tag} ${Intl.getCanonicalLocales(tag)[0]}`).join('\\n');""");
    }

    @Test
    public void testStructure() {
        assertStringWithJavet(
                """
                        ['en-0-abc', 'en-0-abc-a-bcd', 'en-z-abc-a-bcd-0-xyz-x-b-a', 'EN-LATN-us-U-CA-Gregory-X-PriV', 'en-u-nu-latn-ca-gregory-nu-thai', 'en-u-foo-bar-foo-ca-gregory', 'en-x-UK-iw', 'en-a-uk-iw', 'en-a', 'en-x', 'en-u', 'en-u-1a-foo', 'en-u-a1-foo', 'en-', '-en', 'en--US', 'en_US', 'en-é', 'x-foo', 'i-klingon', 'zh-min-nan', 'en-GB-oed', 'de-1996-1996', 'en-a-foo-a-bar', 'en-x-abcdefghi', 'abcd', '']
                          .map((tag) => {
                            try {
                              return `${tag} ${Intl.getCanonicalLocales(tag)[0]}`;
                            } catch (error) {
                              return `${tag} ${error.name}`;
                            }
                          }).join('\\n');""");
    }
}
