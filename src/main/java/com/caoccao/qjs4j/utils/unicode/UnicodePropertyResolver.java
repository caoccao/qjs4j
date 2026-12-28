/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.utils.unicode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.caoccao.qjs4j.utils.unicode.UnicodePropertyTables.*;

/**
 * Resolves Unicode property names to code point ranges. Ported from QuickJS libunicode.c.
 * <p>
 * Each JSContext owns its own instance, so the caches are per-context and require no synchronization.
 */
public final class UnicodePropertyResolver {

    private static final int SCRIPT_COMMON = 26;
    private static final int SCRIPT_INHERITED = 59;
    private static final int SCRIPT_UNKNOWN = 0;

    private final Map<String, int[]> categoryCache = new HashMap<>();
    private final Map<String, int[]> propertyCache = new HashMap<>();
    private final Map<String, int[]> scriptCache = new HashMap<>();

    public UnicodePropertyResolver() {
    }

    /**
     * Resolve a binary property name (or alias) to code point ranges. Returns null if the name is not recognized.
     */
    public int[] resolveBinaryProperty(String name) {
        int[] cached = propertyCache.get(name);
        if (cached != null) {
            return cached;
        }

        int[] ranges = resolveBinaryPropertyUncached(name);
        if (ranges != null) {
            propertyCache.put(name, ranges);
        }
        return ranges;
    }

    /**
     * Resolve a General Category name (or alias) to code point ranges. Returns null if the name is not recognized.
     */
    public int[] resolveGeneralCategory(String name) {
        int[] cached = categoryCache.get(name);
        if (cached != null) {
            return cached;
        }

        int categoryIndex = findName(GC_NAME_TABLE, name);
        if (categoryIndex < 0) {
            return null;
        }

        long categoryMask;
        if (categoryIndex >= 30) {
            // Composite categories: LC, L, M, N, S, P, Z, C
            categoryMask = getCompositeCategoryMask(categoryIndex);
        } else {
            categoryMask = 1L << categoryIndex;
        }

        int[] ranges = decodeGeneralCategory(categoryMask);
        categoryCache.put(name, ranges);
        return ranges;
    }

    /**
     * Resolve a script name (or alias) to code point ranges. Returns null if the name is not recognized.
     */
    public int[] resolveScript(String name, boolean extensions) {
        String cacheKey = (extensions ? "scx:" : "sc:") + name;
        int[] cached = scriptCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        int scriptIndex = findName(SCRIPT_NAME_TABLE, name);
        if (scriptIndex < 0) {
            return null;
        }

        int[] ranges = decodeScript(scriptIndex, extensions);
        if (ranges != null) {
            scriptCache.put(cacheKey, ranges);
        }
        return ranges;
    }

    /**
     * Build ranges of code points that change under case operations. Ported from QuickJS unicode_case1().
     *
     * @param caseMask
     *            bitmask of CASE_U, CASE_L, CASE_F
     */
    private static int[] buildCaseChangeRanges(int caseMask) {
        if (caseMask == 0) {
            return new int[0];
        }

        // Run type masks for each case operation (from QuickJS)
        // CASE_U types: U, UF, UL, LSU, U2L_399_EXT2, UF_D20, UF_D1_EXT, U_EXT, UF_EXT2, UF_EXT3
        int upperMask = (1 << 0) | (1 << 2) | (1 << 4) | (1 << 5) | (1 << 6) | (1 << 7) | (1 << 8) | (1 << 9)
                | (1 << 11) | (1 << 13);
        // CASE_L types: L, LF, UL, LSU, U2L_399_EXT2, LF_EXT, LF_EXT2
        int lowerMask = (1 << 1) | (1 << 3) | (1 << 4) | (1 << 5) | (1 << 6) | (1 << 10) | (1 << 12);
        // CASE_F types: UF, LF, UL, LSU, U2L_399_EXT2, LF_EXT, LF_EXT2, UF_D20, UF_D1_EXT, UF_EXT2, UF_EXT3
        int foldMask = (1 << 2) | (1 << 3) | (1 << 4) | (1 << 5) | (1 << 6) | (1 << 10) | (1 << 12) | (1 << 7)
                | (1 << 8) | (1 << 11) | (1 << 13);

        int mask = 0;
        if ((caseMask & CASE_U) != 0) {
            mask |= upperMask;
        }
        if ((caseMask & CASE_L) != 0) {
            mask |= lowerMask;
        }
        if ((caseMask & CASE_F) != 0) {
            mask |= foldMask;
        }

        UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        for (int index = 0; index < CASE_CONVERSION_TABLE.length; index++) {
            int entry = CASE_CONVERSION_TABLE[index];
            int type = (entry >> 4) & 0xF;
            int code = entry >>> 15;
            int length = (entry >> 8) & 0x7F;

            if (((mask >> type) & 1) != 0) {
                if (type == RUN_TYPE_UL) {
                    if ((caseMask & CASE_U) != 0 && (caseMask & (CASE_L | CASE_F)) != 0) {
                        // Both upper and lower/fold: add entire range
                        ranges.add(code, code + length - 1);
                    } else {
                        // Only upper or only lower/fold: add alternating code points
                        int start = code + (((caseMask & CASE_U) != 0) ? 1 : 0);
                        for (int i = start; i < code + length; i += 2) {
                            ranges.add(i, i);
                        }
                    }
                } else if (type == RUN_TYPE_LSU) {
                    if ((caseMask & CASE_U) != 0 && (caseMask & (CASE_L | CASE_F)) != 0) {
                        // Both: add entire range
                        ranges.add(code, code + length - 1);
                    } else {
                        if ((caseMask & CASE_U) == 0) {
                            ranges.add(code, code);
                        }
                        ranges.add(code + 1, code + 1);
                        if ((caseMask & CASE_U) != 0) {
                            ranges.add(code + 2, code + 2);
                        }
                    }
                } else {
                    // Default: add entire range
                    ranges.add(code, code + length - 1);
                }
            }
        }

        return UnicodeRangeBuilder.normalize(ranges.toArray());
    }

    /**
     * Decode a binary property table into ranges [start, end, start, end, ...] where ranges are inclusive on both ends.
     * Ported from QuickJS unicode_prop1().
     */
    private static int[] decodeBinaryProperty(int propertyIndex) {
        if (propertyIndex < 0 || propertyIndex >= PROPERTY_TABLES.length) {
            return new int[0];
        }
        byte[] table = PROPERTY_TABLES[propertyIndex];
        UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        int position = 0;
        int codePoint = 0;
        boolean bit = false;

        while (position < table.length) {
            int start = codePoint;
            int lead = table[position++] & 0xFF;
            if (lead < 64) {
                // Two packed 3-bit lengths
                codePoint += (lead >> 3) + 1;
                if (bit) {
                    ranges.add(start, codePoint - 1);
                }
                bit = !bit;
                start = codePoint;
                codePoint += (lead & 7) + 1;
            } else if (lead >= 0x80) {
                codePoint += (lead - 0x80) + 1;
            } else if (lead < 0x60) {
                codePoint += (((lead - 0x40) << 8) | (table[position++] & 0xFF)) + 1;
            } else {
                codePoint += (((lead - 0x60) << 16) | ((table[position++] & 0xFF) << 8) | (table[position++] & 0xFF))
                        + 1;
            }
            if (bit) {
                ranges.add(start, codePoint - 1);
            }
            bit = !bit;
        }

        return ranges.toArray();
    }

    /**
     * Decode the General Category table for a given bitmask of categories. Returns ranges [start, end, start, end, ...]
     * (inclusive). Ported from QuickJS unicode_general_category1().
     */
    private static int[] decodeGeneralCategory(long categoryMask) {
        byte[] table = GC_TABLE;
        UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        int position = 0;
        int codePoint = 0;

        while (position < table.length) {
            int lead = table[position++] & 0xFF;
            int runLength = lead >> 5;
            int category = lead & 0x1F;
            if (runLength == 7) {
                int extra = table[position++] & 0xFF;
                if (extra < 128) {
                    runLength = extra + 7;
                } else if (extra < 128 + 64) {
                    runLength = ((extra - 128) << 8) | (table[position++] & 0xFF);
                    runLength += 7 + 128;
                } else {
                    runLength = ((extra - 128 - 64) << 16) | ((table[position++] & 0xFF) << 8)
                            | (table[position++] & 0xFF);
                    runLength += 7 + 128 + (1 << 14);
                }
            }
            int start = codePoint;
            codePoint += runLength + 1;
            if (category == 31) {
                // Run of alternating Lu/Ll
                long letterMask = categoryMask & ((1L << GC_LU) | (1L << GC_LL));
                if (letterMask != 0) {
                    if (letterMask == ((1L << GC_LU) | (1L << GC_LL))) {
                        ranges.addSorted(start, codePoint - 1);
                    } else {
                        int letter = start + (((categoryMask & (1L << GC_LL)) != 0) ? 1 : 0);
                        for (; letter < codePoint; letter += 2) {
                            ranges.addSorted(letter, letter);
                        }
                    }
                }
            } else if (((categoryMask >> category) & 1) != 0) {
                ranges.addSorted(start, codePoint - 1);
            }
        }

        return ranges.toArray();
    }

    /**
     * Decode script table for a given script index. Ported from QuickJS unicode_script().
     */
    private static int[] decodeScript(int scriptIndex, boolean extensions) {
        int[] baseRanges = decodeScriptBase(scriptIndex);

        if (scriptIndex == SCRIPT_UNKNOWN) {
            baseRanges = invertRanges(baseRanges);
        }

        if (!extensions) {
            return baseRanges;
        }

        boolean isCommon = (scriptIndex == SCRIPT_COMMON || scriptIndex == SCRIPT_INHERITED);
        int[] extensionRanges = decodeScriptExtensions(scriptIndex, isCommon);

        if (isCommon) {
            // For Common/Inherited: remove code points that have script extensions
            int[] invertedExtensions = invertRanges(extensionRanges);
            return intersectRanges(baseRanges, invertedExtensions);
        } else {
            // For other scripts: union base with extensions
            return unionRanges(baseRanges, extensionRanges);
        }
    }

    /**
     * Decode the main script table to find code points matching a script index. Format: high bit = type (has script or
     * not), lower 7 bits = variable-length count. If type=1, next byte is the script ID.
     */
    private static int[] decodeScriptBase(int scriptIndex) {
        byte[] table = SCRIPT_TABLE;
        UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        int position = 0;
        int codePoint = 0;

        while (position < table.length) {
            int lead = table[position++] & 0xFF;
            int type = lead >> 7;
            int runLength = lead & 0x7F;
            if (runLength >= 96 && runLength < 112) {
                runLength = ((runLength - 96) << 8) | (table[position++] & 0xFF);
                runLength += 96;
            } else if (runLength >= 112) {
                runLength = ((runLength - 112) << 16) | ((table[position++] & 0xFF) << 8) | (table[position++] & 0xFF);
                runLength += 96 + (1 << 12);
            }
            int nextCodePoint = codePoint + runLength + 1;
            if (type != 0) {
                int scriptId = table[position++] & 0xFF;
                if (scriptId == scriptIndex || scriptIndex == SCRIPT_UNKNOWN) {
                    ranges.addSorted(codePoint, nextCodePoint - 1);
                }
            }
            codePoint = nextCodePoint;
        }

        return ranges.toArray();
    }

    /**
     * Decode the script extensions table. Format: variable-length count, then v_len byte (number of extension IDs),
     * then v_len script ID bytes. For Common/Inherited: collects code points that have ANY extensions. For other
     * scripts: collects code points where the script appears in extensions.
     */
    private static int[] decodeScriptExtensions(int scriptIndex, boolean isCommon) {
        byte[] table = SCRIPT_EXTENSIONS_TABLE;
        UnicodeRangeBuilder ranges = new UnicodeRangeBuilder();
        int position = 0;
        int codePoint = 0;

        while (position < table.length) {
            int lead = table[position++] & 0xFF;
            int runLength;
            if (lead < 128) {
                runLength = lead;
            } else if (lead < 128 + 64) {
                runLength = ((lead - 128) << 8) | (table[position++] & 0xFF);
                runLength += 128;
            } else {
                runLength = ((lead - 128 - 64) << 16) | ((table[position++] & 0xFF) << 8) | (table[position++] & 0xFF);
                runLength += 128 + (1 << 14);
            }
            int nextCodePoint = codePoint + runLength + 1;
            int extensionCount = table[position++] & 0xFF;
            if (isCommon) {
                if (extensionCount != 0) {
                    ranges.addSorted(codePoint, nextCodePoint - 1);
                }
            } else {
                for (int i = 0; i < extensionCount; i++) {
                    if ((table[position + i] & 0xFF) == scriptIndex) {
                        ranges.addSorted(codePoint, nextCodePoint - 1);
                        break;
                    }
                }
            }
            position += extensionCount;
            codePoint = nextCodePoint;
        }

        return ranges.toArray();
    }

    /**
     * Find a name in a name table. Each entry in the table contains comma-separated aliases. Returns the index of the
     * matching entry, or -1 if not found.
     */
    public static int findName(String[] nameTable, String name) {
        for (int i = 0; i < nameTable.length; i++) {
            String entry = nameTable[i];
            int start = 0;
            while (start < entry.length()) {
                int comma = entry.indexOf(',', start);
                String alias;
                if (comma < 0) {
                    alias = entry.substring(start);
                    start = entry.length();
                } else {
                    alias = entry.substring(start, comma);
                    start = comma + 1;
                }
                if (alias.equals(name)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * Get the composite bitmask for multi-category groups.
     */
    private static long getCompositeCategoryMask(int categoryIndex) {
        return switch (categoryIndex) {
            case 30 -> // LC = Cased_Letter = Lu|Ll|Lt
                (1L << GC_LU) | (1L << GC_LL) | (1L << GC_LT);
            case 31 -> // L = Letter = Lu|Ll|Lt|Lm|Lo
                (1L << GC_LU) | (1L << GC_LL) | (1L << GC_LT) | (1L << GC_LM) | (1L << GC_LO);
            case 32 -> // M = Mark = Mn|Mc|Me
                (1L << GC_MN) | (1L << GC_MC) | (1L << GC_ME);
            case 33 -> // N = Number = Nd|Nl|No
                (1L << GC_ND) | (1L << GC_NL) | (1L << GC_NO);
            case 34 -> // S = Symbol = Sm|Sc|Sk|So
                (1L << GC_SM) | (1L << GC_SC) | (1L << GC_SK) | (1L << GC_SO);
            case 35 -> // P = Punctuation = Pc|Pd|Ps|Pe|Pi|Pf|Po
                (1L << GC_PC) | (1L << GC_PD) | (1L << GC_PS) | (1L << GC_PE) | (1L << GC_PI) | (1L << GC_PF)
                        | (1L << GC_PO);
            case 36 -> // Z = Separator = Zs|Zl|Zp
                (1L << GC_ZS) | (1L << GC_ZL) | (1L << GC_ZP);
            case 37 -> // C = Other = Cc|Cf|Cs|Co|Cn
                (1L << GC_CC) | (1L << GC_CF) | (1L << GC_CS) | (1L << GC_CO) | (1L << GC_CN);
            default -> 0L;
        };
    }

    /**
     * Intersection of two sorted range arrays.
     */
    public static int[] intersectRanges(int[] first, int[] second) {
        if (first == null || first.length == 0 || second == null || second.length == 0) {
            return new int[0];
        }
        UnicodeRangeBuilder result = new UnicodeRangeBuilder();
        int i = 0;
        int j = 0;
        while (i < first.length && j < second.length) {
            int firstStart = first[i];
            int firstEnd = first[i + 1];
            int secondStart = second[j];
            int secondEnd = second[j + 1];

            int overlapStart = Math.max(firstStart, secondStart);
            int overlapEnd = Math.min(firstEnd, secondEnd);
            if (overlapStart <= overlapEnd) {
                result.add(overlapStart, overlapEnd);
            }

            if (firstEnd < secondEnd) {
                i += 2;
            } else {
                j += 2;
            }
        }
        return result.toArray();
    }

    /**
     * Invert ranges (complement with respect to [0, 0x10FFFF]).
     */
    public static int[] invertRanges(int[] ranges) {
        if (ranges == null || ranges.length == 0) {
            return new int[]{0, 0x10FFFF};
        }
        UnicodeRangeBuilder result = new UnicodeRangeBuilder();
        int previous = 0;
        for (int i = 0; i < ranges.length; i += 2) {
            int start = ranges[i];
            int end = ranges[i + 1];
            if (previous < start) {
                result.add(previous, start - 1);
            }
            previous = end + 1;
        }
        if (previous <= 0x10FFFF) {
            result.add(previous, 0x10FFFF);
        }
        return result.toArray();
    }

    private static SequencePropertyResult resolveBasicEmoji() {
        // Basic_Emoji1: single code points (length-1 sequences -> codePointRanges)
        int[] ranges1 = decodeBinaryProperty(PROPERTY_BASIC_EMOJI1);

        // Basic_Emoji2: each code point becomes the sequence [codePoint, 0xFE0F]
        int[] ranges2 = decodeBinaryProperty(PROPERTY_BASIC_EMOJI2);
        List<int[]> sequences = new ArrayList<>();
        for (int i = 0; i < ranges2.length; i += 2) {
            for (int codePoint = ranges2[i]; codePoint <= ranges2[i + 1]; codePoint++) {
                sequences.add(new int[]{codePoint, 0xFE0F});
            }
        }

        return new SequencePropertyResult(ranges1, sequences);
    }

    /**
     * Resolve a binary property without caching. Used by UnicodeData static initializers that run before any JSContext
     * exists.
     */
    public static int[] resolveBinaryPropertyUncached(String name) {
        int propertyIndex = findName(PROPERTY_NAME_TABLE, name);
        if (propertyIndex < 0) {
            return null;
        }
        propertyIndex += PROPERTY_ASCII_HEX_DIGIT;
        return resolvePropertyByIndex(propertyIndex);
    }

    private static int[] resolveDerivedProperty(int propertyIndex) {
        // These match the QuickJS enum values after the table entries
        // We need to compute them using composition
        // The enum values for these in QuickJS are:
        // ASCII=57, Alphabetic=58, Any=59, Assigned=60, Cased=61,
        // Changes_When_Casefolded=62, Changes_When_Casemapped=63,
        // Changes_When_Lowercased=64, Changes_When_NFKC_Casefolded=65,
        // Changes_When_Titlecased=66, Changes_When_Uppercased=67,
        // Grapheme_Base=68, Grapheme_Extend=69, ID_Continue=70,
        // ID_Compat_Math_Start=71, ID_Compat_Math_Continue=72, InCB=73,
        // Lowercase=74, Math=75, Uppercase=76, XID_Continue=77, XID_Start=78

        // However, the PROPERTY_NAME_TABLE maps from name to these by offset from ASCII_Hex_Digit.
        // So name index 36 = "ASCII" -> propertyIndex = 36 + 21 = 57
        // Let me use a switch on the name directly instead.
        // Actually, the propertyIndex values here already account for the offset.
        // Let me check: PROPERTY_NAME_TABLE has entries starting at index 0.
        // findName returns the position in PROPERTY_NAME_TABLE.
        // We add PROPERTY_ASCII_HEX_DIGIT (21).
        // So "ASCII" is at PROPERTY_NAME_TABLE[36] -> propertyIndex = 36 + 21 = 57.
        // That matches the enum. Good.

        // ASCII (propertyIndex = 57)
        if (propertyIndex == 57) {
            return new int[]{0x00, 0x7F};
        }
        // Any (propertyIndex = 59)
        if (propertyIndex == 59) {
            return new int[]{0x00, 0x10FFFF};
        }
        // Assigned (propertyIndex = 60) = NOT Cn
        if (propertyIndex == 60) {
            int[] unassigned = decodeGeneralCategory(1L << GC_CN);
            return invertRanges(unassigned);
        }
        // Math (propertyIndex = 75) = Sm | Other_Math
        if (propertyIndex == 75) {
            int[] mathSymbols = decodeGeneralCategory(1L << GC_SM);
            int[] otherMath = decodeBinaryProperty(PROPERTY_OTHER_MATH);
            return unionRanges(mathSymbols, otherMath);
        }
        // Lowercase (propertyIndex = 74) = Ll | Other_Lowercase
        if (propertyIndex == 74) {
            int[] lowercaseLetters = decodeGeneralCategory(1L << GC_LL);
            int[] otherLowercase = decodeBinaryProperty(PROPERTY_OTHER_LOWERCASE);
            return unionRanges(lowercaseLetters, otherLowercase);
        }
        // Uppercase (propertyIndex = 76) = Lu | Other_Uppercase
        if (propertyIndex == 76) {
            int[] uppercaseLetters = decodeGeneralCategory(1L << GC_LU);
            int[] otherUppercase = decodeBinaryProperty(PROPERTY_OTHER_UPPERCASE);
            return unionRanges(uppercaseLetters, otherUppercase);
        }
        // Cased (propertyIndex = 61) = Lu|Ll|Lt | Other_Uppercase | Other_Lowercase
        if (propertyIndex == 61) {
            int[] base = decodeGeneralCategory((1L << GC_LU) | (1L << GC_LL) | (1L << GC_LT));
            int[] otherUpper = decodeBinaryProperty(PROPERTY_OTHER_UPPERCASE);
            int[] otherLower = decodeBinaryProperty(PROPERTY_OTHER_LOWERCASE);
            return unionRanges(unionRanges(base, otherUpper), otherLower);
        }
        // Alphabetic (propertyIndex = 58) = Lu|Ll|Lt|Lm|Lo|Nl | Other_Uppercase | Other_Lowercase | Other_Alphabetic
        if (propertyIndex == 58) {
            int[] base = decodeGeneralCategory(
                    (1L << GC_LU) | (1L << GC_LL) | (1L << GC_LT) | (1L << GC_LM) | (1L << GC_LO) | (1L << GC_NL));
            int[] otherUpper = decodeBinaryProperty(PROPERTY_OTHER_UPPERCASE);
            int[] otherLower = decodeBinaryProperty(PROPERTY_OTHER_LOWERCASE);
            int[] otherAlpha = decodeBinaryProperty(PROPERTY_OTHER_ALPHABETIC);
            return unionRanges(unionRanges(unionRanges(base, otherUpper), otherLower), otherAlpha);
        }
        // Grapheme_Base (propertyIndex = 68) = NOT (Cc|Cf|Cs|Co|Cn|Zl|Zp|Me|Mn | Other_Grapheme_Extend)
        if (propertyIndex == 68) {
            long mask = (1L << GC_CC) | (1L << GC_CF) | (1L << GC_CS) | (1L << GC_CO) | (1L << GC_CN) | (1L << GC_ZL)
                    | (1L << GC_ZP) | (1L << GC_ME) | (1L << GC_MN);
            int[] excluded = decodeGeneralCategory(mask);
            int[] otherGraphemeExtend = decodeBinaryProperty(PROPERTY_OTHER_GRAPHEME_EXTEND);
            int[] combined = unionRanges(excluded, otherGraphemeExtend);
            return invertRanges(combined);
        }
        // Grapheme_Extend (propertyIndex = 69) = Me|Mn | Other_Grapheme_Extend
        if (propertyIndex == 69) {
            int[] marks = decodeGeneralCategory((1L << GC_ME) | (1L << GC_MN));
            int[] otherGraphemeExtend = decodeBinaryProperty(PROPERTY_OTHER_GRAPHEME_EXTEND);
            return unionRanges(marks, otherGraphemeExtend);
        }
        // ID_Continue (propertyIndex = 70) = ID_Start XOR ID_Continue1
        if (propertyIndex == 70) {
            int[] idStart = decodeBinaryProperty(PROPERTY_ID_START);
            int[] idContinue1 = decodeBinaryProperty(PROPERTY_ID_CONTINUE1);
            return xorRanges(idStart, idContinue1);
        }
        // XID_Start (propertyIndex = 78)
        if (propertyIndex == 78) {
            long categoryMask = (1L << GC_LU) | (1L << GC_LL) | (1L << GC_LT) | (1L << GC_LM) | (1L << GC_LO)
                    | (1L << GC_NL);
            int[] base = decodeGeneralCategory(categoryMask);
            int[] otherIdStart = decodeBinaryProperty(PROPERTY_OTHER_ID_START);
            int[] patternSyntax = decodeBinaryProperty(PROPERTY_PATTERN_SYNTAX);
            int[] patternWhitespace = decodeBinaryProperty(PROPERTY_PATTERN_WHITE_SPACE);
            int[] xidStart1 = decodeBinaryProperty(PROPERTY_XID_START1);
            int[] result = unionRanges(base, otherIdStart);
            int[] excluded = invertRanges(unionRanges(unionRanges(patternSyntax, patternWhitespace), xidStart1));
            return intersectRanges(result, excluded);
        }
        // XID_Continue (propertyIndex = 77)
        if (propertyIndex == 77) {
            long categoryMask = (1L << GC_LU) | (1L << GC_LL) | (1L << GC_LT) | (1L << GC_LM) | (1L << GC_LO)
                    | (1L << GC_NL) | (1L << GC_MN) | (1L << GC_MC) | (1L << GC_ND) | (1L << GC_PC);
            int[] base = decodeGeneralCategory(categoryMask);
            int[] otherIdStart = decodeBinaryProperty(PROPERTY_OTHER_ID_START);
            int[] otherIdContinue = decodeBinaryProperty(PROPERTY_OTHER_ID_CONTINUE);
            int[] patternSyntax = decodeBinaryProperty(PROPERTY_PATTERN_SYNTAX);
            int[] patternWhitespace = decodeBinaryProperty(PROPERTY_PATTERN_WHITE_SPACE);
            int[] xidContinue1 = decodeBinaryProperty(PROPERTY_XID_CONTINUE1);
            int[] result = unionRanges(unionRanges(base, otherIdStart), otherIdContinue);
            int[] excluded = invertRanges(unionRanges(unionRanges(patternSyntax, patternWhitespace), xidContinue1));
            return intersectRanges(result, excluded);
        }
        // Changes_When_Uppercased (propertyIndex = 67) - use case conversion table
        // Changes_When_Lowercased (propertyIndex = 64)
        // Changes_When_Casemapped (propertyIndex = 63)
        // Changes_When_Titlecased (propertyIndex = 66) = Changes_When_Uppercased XOR Changes_When_Titlecased1
        // Changes_When_Casefolded (propertyIndex = 62) = case_fold XOR Changes_When_Casefolded1
        // Changes_When_NFKC_Casefolded (propertyIndex = 65) = case_fold XOR Changes_When_NFKC_Casefolded1
        if (propertyIndex == 67) {
            return buildCaseChangeRanges(CASE_U);
        }
        if (propertyIndex == 64) {
            return buildCaseChangeRanges(CASE_L);
        }
        if (propertyIndex == 63) {
            return buildCaseChangeRanges(CASE_U | CASE_L | CASE_F);
        }
        if (propertyIndex == 66) {
            int[] upper = buildCaseChangeRanges(CASE_U);
            int[] titlecased1 = decodeBinaryProperty(PROPERTY_CHANGES_WHEN_TITLECASED1);
            return xorRanges(upper, titlecased1);
        }
        if (propertyIndex == 62) {
            int[] fold = buildCaseChangeRanges(CASE_F);
            int[] casefolded1 = decodeBinaryProperty(PROPERTY_CHANGES_WHEN_CASEFOLDED1);
            return xorRanges(fold, casefolded1);
        }
        if (propertyIndex == 65) {
            int[] fold = buildCaseChangeRanges(CASE_F);
            int[] nfkcCasefolded1 = decodeBinaryProperty(PROPERTY_CHANGES_WHEN_NFKC_CASEFOLDED1);
            return xorRanges(fold, nfkcCasefolded1);
        }

        return null;
    }

    private static SequencePropertyResult resolveEmojiKeycapSequence() {
        // Each code point becomes the sequence [codePoint, 0xFE0F, 0x20E3]
        int[] ranges = decodeBinaryProperty(PROPERTY_EMOJI_KEYCAP_SEQUENCE);
        List<int[]> sequences = new ArrayList<>();
        for (int i = 0; i < ranges.length; i += 2) {
            for (int codePoint = ranges[i]; codePoint <= ranges[i + 1]; codePoint++) {
                sequences.add(new int[]{codePoint, 0xFE0F, 0x20E3});
            }
        }
        return new SequencePropertyResult(new int[0], sequences);
    }

    private static int[] resolvePropertyByIndex(int propertyIndex) {
        switch (propertyIndex) {
            case PROPERTY_ASCII_HEX_DIGIT :
            case PROPERTY_BIDI_CONTROL :
            case PROPERTY_DASH :
            case PROPERTY_DEPRECATED :
            case PROPERTY_DIACRITIC :
            case PROPERTY_EXTENDER :
            case PROPERTY_HEX_DIGIT :
            case PROPERTY_IDS_UNARY_OPERATOR :
            case PROPERTY_IDS_BINARY_OPERATOR :
            case PROPERTY_IDS_TRINARY_OPERATOR :
            case PROPERTY_IDEOGRAPHIC :
            case PROPERTY_JOIN_CONTROL :
            case PROPERTY_LOGICAL_ORDER_EXCEPTION :
            case PROPERTY_MODIFIER_COMBINING_MARK :
            case PROPERTY_NONCHARACTER_CODE_POINT :
            case PROPERTY_PATTERN_SYNTAX :
            case PROPERTY_PATTERN_WHITE_SPACE :
            case PROPERTY_QUOTATION_MARK :
            case PROPERTY_RADICAL :
            case PROPERTY_REGIONAL_INDICATOR :
            case PROPERTY_SENTENCE_TERMINAL :
            case PROPERTY_SOFT_DOTTED :
            case PROPERTY_TERMINAL_PUNCTUATION :
            case PROPERTY_UNIFIED_IDEOGRAPH :
            case PROPERTY_VARIATION_SELECTOR :
            case PROPERTY_WHITE_SPACE :
            case PROPERTY_BIDI_MIRRORED :
            case PROPERTY_EMOJI :
            case PROPERTY_EMOJI_COMPONENT :
            case PROPERTY_EMOJI_MODIFIER :
            case PROPERTY_EMOJI_MODIFIER_BASE :
            case PROPERTY_EMOJI_PRESENTATION :
            case PROPERTY_EXTENDED_PICTOGRAPHIC :
            case PROPERTY_DEFAULT_IGNORABLE_CODE_POINT :
            case PROPERTY_HYPHEN :
            case PROPERTY_OTHER_MATH :
            case PROPERTY_OTHER_ALPHABETIC :
            case PROPERTY_OTHER_LOWERCASE :
            case PROPERTY_OTHER_UPPERCASE :
            case PROPERTY_OTHER_GRAPHEME_EXTEND :
            case PROPERTY_OTHER_DEFAULT_IGNORABLE_CODE_POINT :
            case PROPERTY_OTHER_ID_START :
            case PROPERTY_OTHER_ID_CONTINUE :
            case PROPERTY_PREPENDED_CONCATENATION_MARK :
            case PROPERTY_ID_CONTINUE1 :
            case PROPERTY_XID_START1 :
            case PROPERTY_XID_CONTINUE1 :
            case PROPERTY_CHANGES_WHEN_TITLECASED1 :
            case PROPERTY_CHANGES_WHEN_CASEFOLDED1 :
            case PROPERTY_CHANGES_WHEN_NFKC_CASEFOLDED1 :
            case PROPERTY_ID_START :
            case PROPERTY_CASE_IGNORABLE :
                // Direct table lookup
                return decodeBinaryProperty(propertyIndex);
            default :
                // Handled below as special/derived properties
                break;
        }

        // Special cases that match QuickJS enum values beyond the table
        // The property name table has indices starting at ASCII_Hex_Digit (21)
        // but the following derived properties have higher enum values
        return resolveDerivedProperty(propertyIndex);
    }

    private static SequencePropertyResult resolveRgiEmoji() {
        // Union of all sequence properties
        SequencePropertyResult basic = resolveBasicEmoji();
        SequencePropertyResult keycap = resolveEmojiKeycapSequence();
        SequencePropertyResult modifier = resolveRgiEmojiModifierSequence();
        SequencePropertyResult flag = resolveRgiEmojiFlagSequence();
        SequencePropertyResult tag = resolveRgiEmojiTagSequence();
        SequencePropertyResult zwj = resolveRgiEmojiZwjSequence();

        // Merge code point ranges
        int[] mergedRanges = basic.codePointRanges();
        mergedRanges = unionRanges(mergedRanges, keycap.codePointRanges());
        mergedRanges = unionRanges(mergedRanges, modifier.codePointRanges());
        mergedRanges = unionRanges(mergedRanges, flag.codePointRanges());
        mergedRanges = unionRanges(mergedRanges, tag.codePointRanges());
        mergedRanges = unionRanges(mergedRanges, zwj.codePointRanges());

        // Merge sequences
        List<int[]> allSequences = new ArrayList<>();
        allSequences.addAll(basic.sequences());
        allSequences.addAll(keycap.sequences());
        allSequences.addAll(modifier.sequences());
        allSequences.addAll(flag.sequences());
        allSequences.addAll(tag.sequences());
        allSequences.addAll(zwj.sequences());

        return new SequencePropertyResult(mergedRanges, allSequences);
    }

    private static SequencePropertyResult resolveRgiEmojiFlagSequence() {
        // Each code point encodes two letters, codePoint / 26 and codePoint % 26, as regional indicators from 0x1F1E6
        // on
        int[] ranges = decodeBinaryProperty(PROPERTY_RGI_EMOJI_FLAG_SEQUENCE);
        List<int[]> sequences = new ArrayList<>();
        for (int i = 0; i < ranges.length; i += 2) {
            for (int codePoint = ranges[i]; codePoint <= ranges[i + 1]; codePoint++) {
                int firstLetter = codePoint / 26;
                int secondLetter = codePoint % 26;
                sequences.add(new int[]{0x1F1E6 + firstLetter, 0x1F1E6 + secondLetter});
            }
        }
        return new SequencePropertyResult(new int[0], sequences);
    }

    private static SequencePropertyResult resolveRgiEmojiModifierSequence() {
        // Each code point paired with each of 5 skin tone modifiers
        int[] ranges = decodeBinaryProperty(PROPERTY_EMOJI_MODIFIER_BASE);
        List<int[]> sequences = new ArrayList<>();
        for (int i = 0; i < ranges.length; i += 2) {
            for (int codePoint = ranges[i]; codePoint <= ranges[i + 1]; codePoint++) {
                for (int j = 0; j < 5; j++) {
                    sequences.add(new int[]{codePoint, 0x1F3FB + j});
                }
            }
        }
        return new SequencePropertyResult(new int[0], sequences);
    }

    private static SequencePropertyResult resolveRgiEmojiTagSequence() {
        // Each null-terminated string in the byte array becomes:
        // [0x1F3F4, byte1+0xE0000, byte2+0xE0000, ..., 0xE007F]
        byte[] data = UnicodePropertyTablesData.RGI_EMOJI_TAG_SEQUENCE;
        List<int[]> sequences = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= data.length; i++) {
            if (i == data.length || data[i] == 0) {
                if (i > start) {
                    int[] sequence = new int[1 + (i - start) + 1]; // 0x1F3F4 + tag bytes + 0xE007F
                    sequence[0] = 0x1F3F4;
                    for (int j = start; j < i; j++) {
                        sequence[1 + (j - start)] = (data[j] & 0xFF) + 0xE0000;
                    }
                    sequence[sequence.length - 1] = 0xE007F;
                    sequences.add(sequence);
                }
                start = i + 1;
            }
        }
        return new SequencePropertyResult(new int[0], sequences);
    }

    /**
     * Decode RGI Emoji ZWJ Sequences from the compact byte encoding. Ported directly from QuickJS
     * {@code unicode_sequence_prop1} case {@code UNICODE_SEQUENCE_PROP_RGI_Emoji_ZWJ_Sequence} in libunicode.c.
     * <p>
     * Uses a flat array with placeholder slots, exactly matching QuickJS.
     */
    private static SequencePropertyResult resolveRgiEmojiZwjSequence() {
        byte[] table = UnicodePropertyTablesData.RGI_EMOJI_ZWJ_SEQUENCE;
        List<int[]> sequences = new ArrayList<>();
        int offset = 0;

        while (offset < table.length) {
            int length = table[offset++] & 0xFF;
            int[] sequence = new int[length * 4]; // max possible size: code + modifier + FE0F + ZWJ per entry
            int size = 0;
            int modifierMode = 0;
            int modifierCount = 0;
            int[] modifierPositions = new int[2];
            int hairPosition = -1;

            for (int j = 0; j < length; j++) {
                int low = table[offset++] & 0xFF;
                int high = table[offset++] & 0xFF;
                int encoded = low | (high << 8);

                boolean hasEmojiPresentation = (encoded >> 15) != 0;
                int entryModifierMode = (encoded >> 13) & 3;
                int code = encoded & 0x1FFF;

                int codePoint;
                if (code < 0x1000) {
                    codePoint = code + 0x2000;
                } else {
                    codePoint = 0x1F000 + (code - 0x1000);
                }

                if (codePoint == 0x1F9B0) {
                    hairPosition = size;
                }
                sequence[size++] = codePoint;
                if (entryModifierMode != 0) {
                    modifierMode = entryModifierMode;
                    modifierPositions[modifierCount++] = size;
                    sequence[size++] = 0; // placeholder, filled later
                }
                if (hasEmojiPresentation) {
                    sequence[size++] = 0xFE0F;
                }
                if (j < length - 1) {
                    sequence[size++] = 0x200D;
                }
            }

            // Generate all variants
            int modifierVariants;
            switch (modifierMode) {
                case 1 -> modifierVariants = 5;
                case 2 -> modifierVariants = 25;
                case 3 -> modifierVariants = 20;
                default -> modifierVariants = 1;
            }
            int hairVariants = (hairPosition >= 0) ? 4 : 1;

            for (int hairVariant = 0; hairVariant < hairVariants; hairVariant++) {
                for (int modifierVariant = 0; modifierVariant < modifierVariants; modifierVariant++) {
                    if (hairPosition >= 0) {
                        sequence[hairPosition] = 0x1F9B0 + hairVariant;
                    }
                    switch (modifierMode) {
                        case 1 -> sequence[modifierPositions[0]] = 0x1F3FB + modifierVariant;
                        case 2, 3 -> {
                            int firstModifier = modifierVariant / 5;
                            int secondModifier = modifierVariant % 5;
                            if (modifierMode == 3 && firstModifier >= secondModifier) {
                                firstModifier++;
                            }
                            sequence[modifierPositions[0]] = 0x1F3FB + firstModifier;
                            sequence[modifierPositions[1]] = 0x1F3FB + secondModifier;
                        }
                    }
                    int[] result = new int[size];
                    System.arraycopy(sequence, 0, result, 0, size);
                    sequences.add(result);
                }
            }
        }

        return new SequencePropertyResult(new int[0], sequences);
    }

    /**
     * Resolve a Unicode "property of strings" (sequence property) by name. These are used in RegExp with the {@code v}
     * flag for matching multi-codepoint sequences.
     * <p>
     * Known properties: Basic_Emoji, Emoji_Keycap_Sequence, RGI_Emoji_Modifier_Sequence, RGI_Emoji_Flag_Sequence,
     * RGI_Emoji_Tag_Sequence, RGI_Emoji_ZWJ_Sequence, RGI_Emoji.
     * <p>
     * Ported from QuickJS {@code unicode_sequence_prop1()} in libunicode.c.
     *
     * @param name
     *            the sequence property name
     * @return the result, or null if the name is not a known sequence property
     */
    public static SequencePropertyResult resolveSequenceProperty(String name) {
        return switch (name) {
            case "Basic_Emoji" -> resolveBasicEmoji();
            case "Emoji_Keycap_Sequence" -> resolveEmojiKeycapSequence();
            case "RGI_Emoji_Modifier_Sequence" -> resolveRgiEmojiModifierSequence();
            case "RGI_Emoji_Flag_Sequence" -> resolveRgiEmojiFlagSequence();
            case "RGI_Emoji_Tag_Sequence" -> resolveRgiEmojiTagSequence();
            case "RGI_Emoji_ZWJ_Sequence" -> resolveRgiEmojiZwjSequence();
            case "RGI_Emoji" -> resolveRgiEmoji();
            default -> null;
        };
    }

    /**
     * Union of two sorted range arrays.
     */
    public static int[] unionRanges(int[] first, int[] second) {
        if (first == null || first.length == 0) {
            return second;
        }
        if (second == null || second.length == 0) {
            return first;
        }
        UnicodeRangeBuilder result = new UnicodeRangeBuilder();
        int i = 0;
        int j = 0;
        while (i < first.length || j < second.length) {
            if (j == second.length || i < first.length && first[i] <= second[j]) {
                result.addSorted(first[i], first[i + 1]);
                i += 2;
            } else {
                result.addSorted(second[j], second[j + 1]);
                j += 2;
            }
        }
        return result.toArray();
    }

    /**
     * Symmetric difference (XOR) of two sorted range arrays.
     */
    public static int[] xorRanges(int[] first, int[] second) {
        int[] union = unionRanges(first, second);
        int[] intersection = intersectRanges(first, second);
        if (intersection.length == 0) {
            return union;
        }
        int[] outsideIntersection = invertRanges(intersection);
        return intersectRanges(union, outsideIntersection);
    }

    /**
     * Result of resolving a Unicode "property of strings" (sequence property). Used for RegExp with the {@code v} flag.
     *
     * @param codePointRanges
     *            single code point ranges as inclusive start/end pairs
     * @param sequences
     *            multi-codepoint sequences (each int[] is one sequence)
     */
    public record SequencePropertyResult(int[] codePointRanges, List<int[]> sequences) {
    }
}
