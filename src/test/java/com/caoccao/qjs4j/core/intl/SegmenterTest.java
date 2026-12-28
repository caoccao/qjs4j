/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The boundaries that {@code Intl.Segmenter} finds, which must not depend on the version of Java. */
public class SegmenterTest extends BaseJavetTest {
    @Test
    public void testChineseAndJapaneseWords() {
        assertStringWithJavet("""
                (() => {
                  const results = [];
                  for (const [locale, text] of [
                    ["ja", "吾輩は猫である。名前はまだ無い。コンピューターとｺﾝﾋﾟｭｰﾀｰを使う。東京都に住んでいます。インターナショナルビジネスマシーンズコーポレーション、㍿と㌔㌘。ﾊﾞｽ々 ～ー"],
                    ["zh", "中华人民共和国成立于一九四九年。我们都是好朋友,今天天气很好！臺灣大學的學生。研究生命起源。１２３ＡＢＣ 豈更車"],
                  ]) {
                    for (const granularity of ["grapheme", "word", "sentence"]) {
                      const segmenter = new Intl.Segmenter(locale, { granularity });
                      for (const { segment, isWordLike } of segmenter.segment(text)) {
                        results.push(segment, isWordLike);
                      }
                      results.push("---");
                    }
                  }
                  return JSON.stringify(results);
                })()""");
    }

    @Test
    public void testContaining() {
        assertStringWithJavet("""
                (() => {
                  const results = [];
                  for (const text of ["ประเทศไทยเป็นประเทศ ok", "コンピューターとｺﾝﾋﾟｭｰﾀｰを使う。", "नमस्ते दुनिया", "a-b"]) {
                    for (const granularity of ["grapheme", "word", "sentence"]) {
                      const segments = new Intl.Segmenter("en", { granularity }).segment(text);
                      for (let i = text.length - 1; i >= 0; i--) {
                        const { segment, index } = segments.containing(i);
                        results.push(index, segment);
                      }
                    }
                  }
                  return JSON.stringify(results);
                })()""");
    }

    @Test
    public void testEmojiAndIndicGraphemes() {
        assertStringWithJavet(
                """
                        (() => {
                          const results = [];
                          for (const [locale, text] of [
                            ["en", "👨‍👩‍👧‍👦👍🏽🇫🇷🇩🇪🇺🇸🏴󠁧󠁢󠁥󠁮󠁧󠁿❤️✂️1️⃣ e\\u0301 a\\u0308\\u0301 😀😃 🧑🏻‍💻 \\u200d👩 \\ud83d x \\udc00"],
                            ["hi", "नमस्ते दुनिया। क्षत्रिय कर्त्तव्य स्त्री र्क ক্ষ বাংলা ଓଡ଼ିଆ ગુજરાતી తెలుగు ಕನ್ನಡ മലയാളം தமிழ் සිංහල"],
                            ["ko", "대한민국의 수도는 서울입니다. 안녕하세요 여러분! ㄱㄴㄷ 각"],
                          ]) {
                            for (const granularity of ["grapheme", "word", "sentence"]) {
                              const segmenter = new Intl.Segmenter(locale, { granularity });
                              for (const { segment, isWordLike } of segmenter.segment(text)) {
                                results.push(segment, isWordLike);
                              }
                              results.push("---");
                            }
                          }
                          return JSON.stringify(results);
                        })()""");
    }

    @Test
    public void testRandomTexts() {
        assertStringWithJavet(
                """
                        (() => {
                          // The same random texts in each engine: characters of several scripts, and unpaired surrogates.
                          let seed = 20261228;
                          const random = (n) => (seed = (Math.imul(seed, 1103515245) + 12345) >>> 0, (seed >>> 8) % n);
                          const ranges = [
                            [0x20, 0x7e], [0x300, 0x320], [0x2000, 0x206f], [0x5d0, 0x5f4], [0x600, 0x6ff], [0x900, 0x97f],
                            [0xe01, 0xe5b], [0xe81, 0xedf], [0x1000, 0x109f], [0x1100, 0x11ff], [0x1780, 0x17e9], [0x3000, 0x30ff],
                            [0x3300, 0x33ff], [0x4e00, 0x9fff], [0xac00, 0xac80], [0xd800, 0xdfff], [0xfe0f, 0xfe0f],
                            [0xff01, 0xff9f], [0x1f1e6, 0x1f1ff], [0x1f3fb, 0x1f3ff], [0x1f400, 0x1f64f], [0x20000, 0x200ff],
                          ];
                          const results = [];
                          for (let i = 0; i < 400; i++) {
                            let text = "";
                            for (let parts = 1 + random(4); parts > 0; parts--) {
                              const [first, last] = ranges[random(ranges.length)];
                              for (let length = 1 + random(12); length > 0; length--) {
                                text += String.fromCodePoint(first + random(last - first + 1));
                              }
                            }
                            for (const granularity of ["grapheme", "word", "sentence"]) {
                              const segments = new Intl.Segmenter(["en", "el"][random(2)], { granularity }).segment(text);
                              results.push([...segments].map((x) => x.index + (x.isWordLike ? "+" : "")).join());
                            }
                          }
                          return results.join("|");
                        })()""");
    }

    @Test
    public void testSentencesAndWordsOfOtherScripts() {
        assertStringWithJavet(
                """
                        (() => {
                          const results = [];
                          for (const [locale, text] of [
                            ["en", "Hello, world! It's 3.14 o'clock. can't a-b e.g. U.S.A. \\r\\n\\n x_y foo@bar.com 1,000.50 #tag \\u200bzero Mr. Smith went. \\"Quoted?\\" Yes! (ok.) next"],
                            ["el", "Τι κάνεις; Καλά είμαι; ναι. Ελλάδα· ωραία"],
                            ["he", "שלום עולם צה\\"ל ג'ירפה العربية جميلة، هل أنت؟ نعم. فارسی می‌شود ܫܠܡܐ"],
                            ["en", "Ⅳ Ⅻ ⅓ ½ ٣٫١٤ ០១ ꧋ ꦗꦮ ᬩᬮᬶ ᜀ བོད་ཡིག་ ᠮᠣᠩᠭᠣᠯ ᥖᥭᥰ ᨠᩣ ꩜ ꧦ ᧐ 𑄌𑄋𑄴 ㋿ ㈱ ﬁ ẞ \\u00ad so\\u00adft \\ufeff \\u2028 \\u0085 a:b a.b a·b 1:2 ’tis"],
                          ]) {
                            for (const granularity of ["grapheme", "word", "sentence"]) {
                              const segmenter = new Intl.Segmenter(locale, { granularity });
                              for (const { segment, isWordLike } of segmenter.segment(text)) {
                                results.push(segment, isWordLike);
                              }
                              results.push("---");
                            }
                          }
                          return JSON.stringify(results);
                        })()""");
    }

    @Test
    public void testSoutheastAsianWords() {
        assertStringWithJavet(
                """
                        (() => {
                          const results = [];
                          for (const [locale, text] of [
                            ["th", "ประเทศไทยเป็นประเทศที่ตั้งอยู่ในทวีปเอเชีย ฯลฯ เด็กๆ กรุงเทพฯ มีคนมากๆ ฯ ๆ ข้าพเจ้าไม่ชอบ กขค การที่ได้ต้องแสดงว่างานดี"],
                            ["lo", "ປະເທດລາວ ເປັນປະເທດທີ່ບໍ່ມີທາງອອກສູ່ທະເລ ພາສາລາວ ໜຶ່ງ ໝາ ສະບາຍດີ ຂໍຂອບໃຈຫຼາຍໆ"],
                            ["km", "ប្រទេសកម្ពុជា ជាប្រទេសមួយនៅអាស៊ីអាគ្នេយ៍ ភាសាខ្មែរ ខ្ញុំស្រឡាញ់អ្នក។ ការសិក្សា"],
                            ["my", "မြန်မာနိုင်ငံသည် အရှေ့တောင်အာရှတွင် တည်ရှိသည်။ ကျွန်တော် မြန်မာစကား ပြောတတ်တယ်"],
                          ]) {
                            for (const granularity of ["grapheme", "word", "sentence"]) {
                              const segmenter = new Intl.Segmenter(locale, { granularity });
                              for (const { segment, isWordLike } of segmenter.segment(text)) {
                                results.push(segment, isWordLike);
                              }
                              results.push("---");
                            }
                          }
                          return JSON.stringify(results);
                        })()""");
    }
}
