/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

import java.util.HashMap;
import java.util.Map;

/**
 * CLDR replacements used when canonicalizing Unicode locale identifiers. The larger replacement lists are tables, one
 * replacement per line: the values it replaces, then their replacement. A lookup is a hash table probe, where a
 * {@code switch} on a string compiles to a method of several kilobytes that the JIT compiler handles badly.
 */
final class IntlLocaleAliases {
    /** ISO 639-2 and other language codes with a shorter or preferred replacement. */
    private static final Map<String, String> LANGUAGES = table("""
            aar aa
            abk ab
            afr af
            aka ak
            amh am
            ara ar
            arg an
            asm as
            ava av
            ave ae
            aym ay
            aze az
            bak ba
            bam bm
            bel be
            ben bn
            bis bi
            bod bo
            bos bs
            bre br
            bul bg
            cat ca
            ces cs
            cha ch
            che ce
            chu cu
            chv cv
            cor kw
            cos co
            cre cr
            cym cy
            dan da
            deu de
            div dv
            dzo dz
            ell el
            eng en
            epo eo
            est et
            eus eu
            ewe ee
            fao fo
            fas fa
            fij fj
            fin fi
            fra fr
            fry fy
            ful ff
            gla gd
            gle ga
            glg gl
            glv gv
            grn gn
            guj gu
            hat ht
            hau ha
            hbs srp sh cnr sr
            heb he
            her hz
            hin hi
            hmo ho
            hrv hr
            hun hu
            hye hy
            ibo ig
            ido io
            iii ii
            iku iu
            ile ie
            ina ia
            ind id
            ipk ik
            isl is
            ita it
            jav jw jv
            jpn ja
            kal kl
            kan kn
            kas ks
            kat ka
            kau kr
            kaz kk
            khm km
            kik ki
            kin rw
            kir ky
            kom kv
            kon kg
            kor ko
            kua kj
            kur ku
            lao lo
            lat la
            lav lv
            lim li
            lin ln
            lit lt
            ltz lb
            lub lu
            lug lg
            mah mh
            mal ml
            mar mr
            mkd mk
            mlg mg
            mlt mt
            mon mn
            mri mi
            msa ms
            mya my
            nau na
            nav nv
            nbl nr
            nde nd
            ndo ng
            nep ne
            nld nl
            nno nn
            nob nb
            nor no
            nya ny
            oci oc
            oji oj
            ori or
            orm om
            oss os
            pan pa
            pli pi
            pol pl
            por pt
            pus ps
            que qu
            roh rm
            ron mo ro
            run rn
            rus ru
            sag sg
            san sa
            sin si
            slk sk
            slv sl
            sme se
            smo sm
            sna sn
            snd sd
            som so
            sot st
            spa es
            sqi sq
            srd sc
            ssw ss
            sun su
            swa sw
            swe sv
            tah ty
            tam ta
            tat tt
            tel te
            tgk tg
            tgl tl
            tha th
            tir ti
            ton to
            tsn tn
            tso ts
            tuk tk
            tur tr
            twi tw
            uig ug
            ukr uk
            urd ur
            uzb uz
            ven ve
            vie vi
            vol vo
            wln wa
            wol wo
            xho xh
            yid yi
            yor yo
            zha za
            zho cmn zh
            zul zu
            tl fil""");
    /** Deprecated region codes and their replacement. */
    private static final Map<String, String> REGIONS = table("""
            DD DE
            YD YE
            AN 530 532 CW
            BU MM
            CS YU 890 RS
            TP TL
            ZR CD
            200 CZ
            536 SA
            582 FM
            736 SD
            554 NZ""");
    /**
     * The replacement of the former Soviet Union's region code ({@code SU}, {@code 810}) by the locale's language.
     */
    private static final Map<String, String> SOVIET_UNION_REGIONS = table("""
            hy AM
            ka GE
            az AZ
            be BY
            et EE
            lv LV
            lt LT
            tk TM
            uk UA
            uz UZ
            kk KZ
            ky KG
            tg TJ
            mn MN""");
    /** Collation strength ({@code ks}) values with a replacement. */
    private static final Map<String, String> STRENGTHS = table("""
            primary level1
            secondary level2
            tertiary level3
            quaternary level4
            identical level5""");
    /** Subdivision ({@code sd}) and region override ({@code rg}) values with a replacement. */
    private static final Map<String, String> SUBDIVISIONS = table("""
            no23 no50
            cn11 cnbj
            cz10a cz110
            fra frg frges
            lud lucl""");
    /** Time zone ({@code tz}) values with a replacement. */
    private static final Map<String, String> TIME_ZONES = table("""
            cnckg cnsha
            eire iedub
            est papty
            gmt0 gmt
            uct zulu utc""");

    private IntlLocaleAliases() {
    }

    static String calendar(String value) {
        return switch (value) {
            case "ethiopic-amete-alem" -> "ethioaa";
            case "islamicc" -> "islamic-civil";
            default -> value;
        };
    }

    static String language(String value) {
        return LANGUAGES.getOrDefault(value, value);
    }

    static String region(String region, String language, String script) {
        // The former Soviet Union and the Neutral Zone have context-dependent replacements.
        if (region.equals("SU") || region.equals("810")) {
            String replacement = SOVIET_UNION_REGIONS.get(language);
            return replacement != null ? replacement : regionForScript(script, "RU");
        }
        if (region.equals("NT")) {
            return language.equals("az") ? "SA" : regionForScript(script, "SA");
        }
        return REGIONS.getOrDefault(region, region);
    }

    private static String regionForScript(String script, String fallback) {
        return switch (script) {
            case "Armn" -> "AM";
            case "Geor" -> "GE";
            default -> fallback;
        };
    }

    static String signLanguage(String value) {
        return switch (value) {
            case "sgn-gr" -> "gss";
            case "sgn-be-fr" -> "sfb";
            case "sgn-be-nl" -> "vgt";
            case "sgn-ch-de" -> "sgg";
            default -> null;
        };
    }

    /**
     * Parse a replacement table: each line lists the values it replaces, then their replacement.
     *
     * @param lines
     *            the table
     * @return the replacement of each value
     */
    private static Map<String, String> table(String lines) {
        Map<String, String> table = new HashMap<>();
        for (String line : lines.split("\n")) {
            String[] words = line.trim().split(" +");
            for (int index = 0; index < words.length - 1; index++) {
                table.put(words[index], words[words.length - 1]);
            }
        }
        return Map.copyOf(table);
    }

    static String unicodeValue(String key, String value) {
        return switch (key) {
            case "ca" -> calendar(value);
            case "ks" -> STRENGTHS.getOrDefault(value, value);
            case "ms" -> value.equals("imperial") ? "uksystem" : value;
            case "sd", "rg" -> SUBDIVISIONS.getOrDefault(value, value);
            case "tz" -> TIME_ZONES.getOrDefault(value, value);
            case "kb", "kc", "kh", "kk", "kn" -> value.equals("yes") || value.equals("true") ? "" : value;
            default -> value;
        };
    }

    static String variantLanguage(String value) {
        return switch (value) {
            case "arevela" -> "hy";
            case "arevmda" -> "hyw";
            case "lojban" -> "jbo";
            case "gaulish" -> "xtg";
            case "guoyu" -> "zh";
            case "hakka" -> "hak";
            case "xiang" -> "hsn";
            default -> null;
        };
    }
}
