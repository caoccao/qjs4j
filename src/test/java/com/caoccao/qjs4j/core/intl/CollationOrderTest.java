package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The order of texts in Intl.Collator and localeCompare. */
public class CollationOrderTest extends BaseJavetTest {
    @Test
    public void testAccentsAndCase() {
        assertStringWithJavet(
                """
                        const words = ['cote', 'côte', 'coté', 'côté', 'Cote', 'COTE', 'resume', 'résumé', 'Résumé', 'Resume', 'ａ', 'a', 'A', 'á', 'Ａ', 'ⓐ', 'ª', 'aﬁ', 'afi', 'aFi', 'ß', 'ss', 'SS', 'ẞ', 'œ', 'oe', 'Æ', 'ae', 'ı', 'i', 'ŉ', 'n'];
                        JSON.stringify(['en', 'fr', 'fr-CA', 'de', 'tr', 'lt'].map((locale) =>
                          [{}, { caseFirst: 'upper' }, { caseFirst: 'lower' }].map((options) => words.toSorted(new Intl.Collator(locale, options).compare).join())));""",
                """
                        const words = ['a', 'A', 'á', 'Á', 'b', 'ä', 'a\\u0308', 'a\\u0323\\u0308', 'a\\u0308\\u0323', 'ạ\\u0308'];
                        JSON.stringify(['base', 'accent', 'case', 'variant'].map((sensitivity) => {
                          const { compare } = new Intl.Collator('en', { sensitivity });
                          return words.map((left) => words.map((right) => compare(left, right)).join('')).join();
                        }));""");
    }

    @Test
    public void testCanonicalEquivalence() {
        assertStringWithJavet(
                """
                        const { compare } = new Intl.Collator('en');
                        const texts = ['é', 'e\\u0301', 'ǖ', 'u\\u0308\\u0304', 'ü\\u0304', '가', '\\u1100\\u1161', '각', '가\\u11A8', 'Å', 'Å', 'A\\u030A', 'ṩ', 's\\u0323\\u0307', 's\\u0307\\u0323', 'ཱི', '\\u0F71\\u0F72', '豈', '豈'];
                        texts.map((left) => texts.map((right) => compare(left, right)).join('')).join();""",
                """
                        // Danish has å as aa, and marks between the letters keep them apart. A mark below does not.
                        const { compare } = new Intl.Collator('da');
                        const texts = ['aa', 'å', 'a\\u030A', 'a\\u0323\\u030A', 'a\\u030A\\u0323', 'a\\u0301a', 'aa\\u0301', 'z', 'ø', 'o\\u0338', 'o\\u0323\\u0338'];
                        texts.map((left) => texts.map((right) => compare(left, right)).join('')).join();""");
    }

    @Test
    public void testChineseAndJapanese() {
        assertStringWithJavet(
                """
                        const words = ['中', '国', '一', '丁', '啊', '阿', '㐀', '𠀀', '龥', 'a', '1', 'ㄅ', '鿕', '〇', '々', '，', '。'];
                        JSON.stringify(['zh', 'zh-Hant', 'zh-u-co-stroke', 'zh-u-co-zhuyin', 'ja', 'ja-u-co-unihan', 'ko', 'en'].map((locale) => words.toSorted(new Intl.Collator(locale).compare).join('')));""",
                """
                        const words = ['か', 'が', 'カ', 'ガ', 'ｶ', 'ｶﾞ', 'かー', 'かあ', 'カー', 'カア', 'かゝ', 'かか', 'がゞ', 'ぁ', 'あ', 'ァ', 'ア', 'きゃ', 'きや', '㍿', '亜', '唖'];
                        JSON.stringify(['ja', 'en'].map((locale) => ['base', 'accent', 'variant'].map((sensitivity) => {
                          const { compare } = new Intl.Collator(locale, { sensitivity });
                          return words.map((left) => words.map((right) => compare(left, right)).join('')).join();
                        })));""");
    }

    @Test
    public void testCollationTypes() {
        assertStringWithJavet(
                """
                        const words = ['ö', 'oe', 'o', 'of', 'od', 'ä', 'ad', 'af', 'ñ', 'nz', 'n', 'ch', 'cz', 'd', 'll', 'lz', 'm', '😀', '🐶', '❤', '☺', '+', '€'];
                        JSON.stringify([['de'], ['de', { collation: 'phonebk' }], ['de-u-co-phonebk'], ['de', { usage: 'search' }], ['es'], ['es', { collation: 'trad' }], ['en', { collation: 'emoji' }], ['en', { collation: 'eor' }], ['sv'], ['sv', { collation: 'trad' }], ['fi'], ['da', { usage: 'search' }]]
                          .map((args) => words.toSorted(new Intl.Collator(...args).compare).join()));""",
                """
                        JSON.stringify(['de', 'es', 'ar', 'ko', 'ja', 'sv', 'fr', 'vi'].map((locale) => new Intl.Locale(locale).getCollations()));""",
                """
                        JSON.stringify(['da', 'th', 'en', 'fr-CA', 'de-u-kf-upper-kn', 'de-u-co-pinyin', 'en-u-co-search'].map((locale) => ['sort', 'search'].map((usage) => new Intl.Collator(locale, { usage }).resolvedOptions())));""");
    }

    @Test
    public void testControlCharactersAndUnassignedCodePoints() {
        assertStringWithJavet(
                """
                        const { compare } = new Intl.Collator('en');
                        const texts = ['', '\\0', '\\t', '\\n', ' ', '\\u00A0', '\\u200B', '\\u00AD', '\\uFEFF', '\\uFFFE', '\\uFFFF', '\\uFFFD', '\\uD800', '\\uDC00', '\\uDBFF\\uDFFF', '\\u0378', '\\uE000', 'z', '一', '\\uFDD1', '\\uFDD0'];
                        texts.map((left) => texts.map((right) => compare(left, right)).join('')).join();""");
    }

    @Test
    public void testIgnoredPunctuation() {
        assertStringWithJavet(
                """
                        const words = ['co-op', 'coop', 'co op', 'CO-OP', 'c.o.o.p', 'coop!', '-', '', '$', '-\\u0301', '(a)', 'a', '[b]', 'a b', 'ab', 'a_b', '+a', '%a'];
                        JSON.stringify([['en', { ignorePunctuation: true }], ['th'], ['th', { ignorePunctuation: false }], ['en', { ignorePunctuation: true, numeric: true, sensitivity: 'base' }]].map((args) => {
                          const { compare } = new Intl.Collator(...args);
                          return words.map((left) => words.map((right) => compare(left, right)).join('')).join();
                        }));""");
    }

    @Test
    public void testLanguages() {
        assertStringWithJavet(
                """
                        const words = ['c', 'č', 'ch', 'cz', 'h', 'i', 'd', 'dz', 'dž', 'đ', 'e', 'l', 'lj', 'ľ', 'ł', 'm', 'n', 'nj', 'ng', 'r', 'ř', 's', 'š', 'z', 'ž', 'å', 'ä', 'æ', 'ø', 'ö', 'ü', 'y', 'v', 'w', 'aa', 'ss', 'cs', 'sz', 'gy', 'õ', 'ğ', 'ı', 'ş', 'ơ', 'ư', 'ă', 'â', 'ē', 'ģ', 'þ', 'ð'];
                        JSON.stringify(['cs', 'sk', 'hr', 'pl', 'hu', 'da', 'nb', 'sv', 'fi', 'et', 'lv', 'lt', 'tr', 'vi', 'ro', 'sl', 'es'].map((locale) => words.toSorted(new Intl.Collator(locale).compare).join()));""",
                """
                        const words = ['a', 'я', 'й', 'и', 'ё', 'е', 'α', 'ά', 'ω', 'ב', 'א', 'ا', 'ب', 'پ', 'क', 'ख', 'ক', 'ก', 'เก', 'ไก่', 'กา', 'ა', 'ա', 'አ', '가', '나', 'あ', 'ア', '一', '1', '٣', '-'];
                        JSON.stringify(['ru', 'uk', 'bg', 'el', 'he', 'ar', 'fa', 'hi', 'bn', 'th', 'am', 'ko', 'ja', 'zh', 'en', 'sr'].map((locale) => words.toSorted(new Intl.Collator(locale).compare).join()));""");
    }

    /** Javet has no data for these languages. The orders are those of a V8 with all data of ICU. */
    @Test
    public void testLanguagesThatJavetLacks() {
        assertThat(resetContext()
                .eval("""
                        const words = ['a', 'á', 'b', 'c', 'ch', 'cz', 'd', 'dd', 'ð', 'f', 'ff', 'g', 'ng', 'h', 'l', 'll', 'o', 'ö', 'p', 'ph', 'r', 'rh', 's', 't', 'th', 'u', 'x', 'y', 'z', 'þ', 'æ', 'å'];
                        ['is', 'cy', 'az', 'sq'].map((locale) => words.toSorted(new Intl.Collator(locale).compare).join()).join('\\n');""")
                .toString()).isEqualTo("""
                        a,á,b,c,ch,cz,d,dd,ð,f,ff,g,h,l,ll,ng,o,p,ph,r,rh,s,t,th,u,x,y,z,þ,æ,ö,å
                        a,á,å,æ,b,c,cz,ch,d,ð,dd,f,ff,g,ng,h,l,ll,o,ö,p,ph,r,rh,s,t,th,u,x,y,z,þ
                        a,á,å,æ,b,c,ch,cz,d,ð,dd,f,ff,g,h,x,l,ll,ng,o,ö,p,ph,r,rh,s,t,th,u,y,z,þ
                        a,á,å,æ,b,c,ch,cz,d,ð,dd,f,ff,g,h,l,ll,ng,o,ö,p,ph,r,rh,s,t,th,u,x,y,z,þ""");
    }

    @Test
    public void testNumbers() {
        assertStringWithJavet(
                """
                        const { compare } = new Intl.Collator('en', { numeric: true });
                        const texts = ['1', '01', '001', '2', '10', '9', '99', '100', '12345', '123456', '9999', '10000', '1' + '0'.repeat(253), '9'.repeat(254), '1' + '0'.repeat(254), 'a10', 'a9', 'a', '0', '00', '-1', '1.5', '1.10', '²', '½', '١٠', '٩', '１０', '10b2', '10b10', '\\u200B5', '5\\u200B0'];
                        texts.map((left) => texts.map((right) => compare(left, right)).join('')).join();""");
        // V8 takes the digits of another script after a common beginning for a number of their own.
        assertThat(resetContext().eval("""
                new Intl.Collator('bg', { numeric: true }).compare('48٣', '48y')""").toString()).isEqualTo("1");
    }

    @Test
    public void testPunctuationAndSymbols() {
        assertStringWithJavet(
                """
                        const texts = [...'_-,;:!?.\\'"()[]{}@*/\\\\&#%`^+<=>|~$0123456789abcXYZ', ' ', '–', '—', '‘', '’', '“', '…', '§', '¶', '©', '®', '°', '±', '×', '÷', '€', '£', '¥', '¢', '¤', '→', '∞', '∑', '√', '♥', '😀', '·', '´', '¨', '¸'];
                        JSON.stringify(['en', 'de', 'ru', 'ja', 'ar'].map((locale) => texts.toSorted(new Intl.Collator(locale).compare).join(' ')));""",
                """
                        ['1', '-1', ' 1', '+1', '1.', '(1)', 'a-b', 'a b', 'ab', 'a_b', 'a.b', "a'b", 'a/b', '#a', '$a'].sort((a, b) => a.localeCompare(b, 'en')).join();""");
    }

    @Test
    public void testResolvedCollationOfChinese() {
        // The specification only allows the name "default" for the usual collation, which V8 calls pinyin or stroke.
        assertThat(resetContext()
                .eval("""
                        ['zh', 'zh-Hant', 'zh-u-co-pinyin'].map((locale) => new Intl.Collator(locale).resolvedOptions().collation).join()""")
                .toString()).isEqualTo("default,default,pinyin");
        // A search does not have the order of the extension, so the locale does not have it either.
        assertThat(resetContext()
                .eval("""
                        const { locale, collation } = new Intl.Collator('de-u-co-phonebk', { usage: 'search' }).resolvedOptions();
                        [locale, collation].join()""")
                .toString()).isEqualTo("de,default");
        assertThat(resetContext().eval("Intl.supportedValuesOf('collation').join()").toString())
                .isEqualTo("compat,dict,emoji,eor,phonebk,phonetic,pinyin,searchjl,stroke,trad,unihan,zhuyin");
    }
}
