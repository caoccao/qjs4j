"""Generate the CLDR 48 data for currencies, compact notation and number ranges; no runtime library or network dependency.

Usage: python3 scripts/python/generate_number_format_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

The names of currencies cover the languages and currencies that V8 has them for. All other data covers every locale.
Run spotlessApply afterwards.
"""
from functools import lru_cache
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
TARGET = ROOT / 'src/main/java/com/caoccao/qjs4j/core/intl'
ICU = Path(sys.argv[1])
DATA = ICU / 'source/data'
TOKEN = re.compile(r'\s+|//[^\n]*|/\*.*?\*/|([{},])|"([^"]*)"|([^\s{},"]+)', re.S)
HEADER = '''/*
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

// Generated CLDR data: Copyright © 1991-2025 Unicode, Inc. See LICENSE-UNICODE.
package com.caoccao.qjs4j.core.intl;

/** Generated from the CLDR 48 data of ICU 78 by scripts/python/generate_number_format_data.py. */
'''


def read_json(path):
    return json.loads(re.sub(r'^\s*//.*$', '', path.read_text(encoding='utf-8'), flags=re.M))


def parse(text):
    """Read a resource of ICU as nested dictionaries; a table has names, everything else is a string or a list."""
    tokens = [match.groups() for match in TOKEN.finditer(text) if any(group is not None for group in match.groups())]
    position = 2

    def value():
        nonlocal position
        table, items = {}, []
        while tokens[position][0] != '}':
            mark, string, name = tokens[position]
            position += 1
            if mark == ',':
                continue
            if mark == '{':
                items.append(value())
            elif tokens[position][0] == '{':
                position += 1
                table[(name or string).split(':')[0]] = value()
            else:
                while string is not None and tokens[position][1] is not None:
                    string += tokens[position][1]
                    position += 1
                items.append(name if string is None else string)
        position += 1
        return table or (items[0] if len(items) == 1 else items)

    return value()


@lru_cache(None)
def load(tree, locale):
    path = DATA / tree / (locale + '.txt')
    content = parse(path.read_text(encoding='utf-8-sig')) if path.exists() else None
    return content if isinstance(content, dict) else {}


@lru_cache(None)
def dependencies(tree):
    return read_json(DATA / tree / 'LOCALE_DEPS.json')


def locales(tree):
    names = {path.stem for path in (DATA / tree).glob('*.txt')} | set(dependencies(tree)['aliases'])
    return sorted(name for name in names
                  if re.fullmatch(r'root|[a-z]{2,3}(_[A-Z][a-z]{3})?(_[A-Z]{2}|_[0-9]{3})?', name)
                  and not name.endswith(('_XA', '_XB')))


def parent(tree, locale):
    data = dependencies(tree)
    if locale == 'root':
        return None
    return data['aliases'].get(locale) or data['parents'].get(locale) \
        or (locale.rsplit('_', 1)[0] if '_' in locale else 'root')


def chain(tree, locale):
    while locale:
        yield locale
        locale = parent(tree, locale)


def merge(target, source):
    for key, value in source.items():
        if not isinstance(value, dict):
            target.setdefault(key, value)
        elif isinstance(target.setdefault(key, {}), dict):
            merge(target[key], value)


@lru_cache(None)
def inherited(tree, locale, path):
    """The table at a path, with everything that the locale inherits."""
    result = {}
    for name in chain(tree, locale):
        node = load(tree, name)
        for key in path.split('/'):
            node = node.get(key) if isinstance(node, dict) else None
        if isinstance(node, dict):
            merge(result, node)
    return result


def quote(value):
    return json.dumps(value, ensure_ascii=False).replace('\u200e', '\\u200E').replace('\u200f', '\\u200F') \
        .replace('\u00a0', '\\u00A0').replace('\u202f', '\\u202F').replace('\u2009', '\\u2009')


def by_value(tree, describe):
    """Lines with the locales that have a value of their own, a tab and the value."""
    groups = {}
    for locale in locales(tree):
        value = describe(locale)
        above = parent(tree, locale)
        if above is None or value != describe(above):
            groups.setdefault(value, []).append(locale)
    return [' '.join(names) + '\t' + value for value, names in groups.items()]


def compact_patterns(kind):
    @lru_cache(None)
    def describe(locale):
        """Lines with the first power of ten, the power that it is divided by, and the patterns by plural category."""
        table, lines = inherited('locales', locale, 'NumberElements/latn/' + kind), []
        for key in sorted(table, key=len):
            magnitude, power, patterns = len(key) - 1, 0, {}
            for category, pattern in table[key].items():
                zeros = re.sub("'[^']*'", '', pattern).count('0')
                if pattern != '0' and zeros and not power:
                    power = magnitude + 1 - zeros
                patterns[category] = '' if pattern == '0' else re.sub('0+', '0', pattern)
            other = patterns.pop('other')
            line = [str(power), other] + [category + '=' + pattern
                                          for category, pattern in sorted(patterns.items()) if pattern != other]
            if not lines or lines[-1][1:] != line:
                lines.append([str(magnitude)] + line)
        return '\n'.join('\t'.join(line) for line in lines)

    return by_value('locales', describe)


def currency_digits():
    groups = {}
    for code, digits in load('curr', 'supplementalData')['CurrencyMeta'].items():
        if code != 'DEFAULT' and digits[0] != '2':
            groups.setdefault(digits[0], []).append(code)
    return [digits + ' ' + ' '.join(codes) for digits, codes in sorted(groups.items())]


def narrow_symbols():
    lines = []
    for locale in locales('curr'):
        above = parent('curr', locale)
        inherits = inherited('curr', above, 'Currencies%narrow') if above else {}
        own = {code: symbol for code, symbol in inherited('curr', locale, 'Currencies%narrow').items()
               if inherits.get(code) != symbol}
        if own:
            lines.append(locale + ''.join('\t' + code + '=' + symbol for code, symbol in sorted(own.items())))
    return lines


def parents():
    children = {}
    for locale in locales('locales'):
        above = parent('locales', locale)
        if above and above != (locale.rsplit('_', 1)[0] if '_' in locale else 'root'):
            children.setdefault(above, []).append(locale)
    return [above + ' ' + ' '.join(names) for above, names in sorted(children.items())]


def constant(comment, name, lines):
    return '    /** ' + comment + ' */\n    static final String[] ' + name + ' = {\n' \
        + ',\n'.join('            ' + quote(line) for line in lines) + '};\n'


def currency_names():
    filters = read_json(ICU / 'filters/common.json')
    languages = set(filters['featureFilters']['curr_tree']['includelist'])
    codes = sorted({rule[-3:] for group in filters['resourceFilters'] if group['categories'] == ['curr_tree']
                    for rule in group['rules'] if re.fullmatch(r'\+/\*/[A-Z]{3}', rule)})

    @lru_cache(None)
    def names(locale):
        singles, plurals = inherited('curr', locale, 'Currencies'), inherited('curr', locale, 'CurrencyPlurals')
        result = {}
        for code in codes:
            forms = dict(plurals.get(code) or ({'other': singles[code][1]} if code in singles else {}))
            if 'other' in forms:
                other = forms.pop('other')
                result[code] = '\t'.join([code, other] + [category + '=' + form
                                                          for category, form in sorted(forms.items()) if form != other])
        return result

    cases = []
    for locale in locales('curr'):
        above = parent('curr', locale)
        if locale.split('_')[0] in languages and locale != 'root':
            own = [line for code, line in names(locale).items() if names(above).get(code) != line]
            if own:
                cases.append('            case ' + quote(locale) + ' -> ' + quote('\n'.join([''] + own + [''])) + ';\n')

    def patterns(locale):
        table = dict(inherited('curr', locale, 'CurrencyUnitPatterns'))
        other = table.pop('other')
        return '\t'.join([other] + [category + '=' + pattern for category, pattern in sorted(table.items())
                                    if pattern != other])

    return cases, by_value('curr', patterns)


CASES, PATTERNS = currency_names()
(TARGET / 'NumberFormatData.java').write_text(HEADER + 'final class NumberFormatData {\n' + '\n'.join([
    constant('The locales with the sign for an approximate number.', 'APPROXIMATELY_SIGNS',
             by_value('locales', lambda locale: inherited('locales', locale, 'NumberElements/latn/symbols')
                      .get('approximatelySign', '~'))),
    constant('The locales with their patterns of compact currencies; see {@link CompactPatterns}.',
             'COMPACT_CURRENCY_PATTERNS', compact_patterns('patternsShort/currencyFormat')),
    constant('The locales with their patterns of long compact numbers.', 'COMPACT_LONG_PATTERNS',
             compact_patterns('patternsLong/decimalFormat')),
    constant('The locales with their patterns of short compact numbers.', 'COMPACT_SHORT_PATTERNS',
             compact_patterns('patternsShort/decimalFormat')),
    constant('The numbers of decimals other than two, with the currencies that have them.', 'CURRENCY_DIGITS',
             currency_digits()),
    constant('The locales with the patterns of an amount and the name of its currency, by plural category.',
             'CURRENCY_NAME_PATTERNS', PATTERNS),
    constant('The narrow symbols of currencies that a locale does not inherit.', 'NARROW_SYMBOLS', narrow_symbols()),
    constant('The locales that others inherit from, unless the name of the other starts with theirs.', 'PARENTS',
             parents()),
    constant('The locales with the pattern of a range.', 'RANGE_PATTERNS',
             by_value('locales', lambda locale: inherited('locales', locale, 'NumberElements/latn/miscPatterns')
                      .get('range', '{0}–{1}'))),
]) + '\n    private NumberFormatData() {\n    }\n}\n', encoding='utf-8')
(TARGET / 'CurrencyNameData.java').write_text(HEADER + '''final class CurrencyNameData {
    private CurrencyNameData() {
    }

    /**
     * The names of currencies that a locale does not inherit: lines with the code, the name, and the names for other
     * plural categories.
     */
    static String names(String locale) {
        return switch (locale) {
''' + ''.join(CASES) + '''            default -> null;
        };
    }
}
''', encoding='utf-8')
