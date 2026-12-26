"""Generate the CLDR 48 data that number formats need; no runtime library or network dependency.

Usage: python3 scripts/python/generate_number_format_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

The names of currencies cover the languages and currencies that V8 has them for. All other data covers every locale and
the numbering systems that ECMA-402 lists.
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
# The numbering systems of ECMA-402, table "Numbering systems with simple digit mappings".
SYSTEMS = 'latn ' \
    'adlm ahom arab arabext bali beng bhks brah cakm cham deva diak fullwide gara gong gonm gujr gukh guru hanidec ' \
    'hmng hmnp java kali kawi khmr knda krai lana lanatham laoo lepc limb mathbold mathdbl mathmono mathsanb ' \
    'mathsans mlym modi mong mroo mtei mymr mymrepka mymrpao mymrshan mymrtlng nagm newa nkoo olck onao orya osma ' \
    'outlined rohg saur segment shrd sind sinh sora sund sunu takr talu tamldec telu thai tibt tirh tnsa tols vaii ' \
    'wara wcho'
SYSTEMS = SYSTEMS.split()
# The units of ECMA-402, table "Single units sanctioned for use in ECMAScript".
UNITS = 'acre bit byte celsius centimeter day degree fahrenheit fluid-ounce foot gallon gigabit gigabyte gram ' \
    'hectare hour inch kilobit kilobyte kilogram kilometer liter megabit megabyte meter microsecond mile ' \
    'mile-scandinavian milliliter millimeter millisecond minute month nanosecond ounce percent petabyte pound ' \
    'second stone terabit terabyte week yard year'
UNITS = UNITS.split()
CATEGORIES = 'zero one two few many other per'.split()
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


class Alias(str):
    """The path of the table or string that stands in this place."""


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
                key, _, kind = (name or string).partition(':')
                content = value()
                table[key] = Alias(content.removeprefix('/LOCALE/')) if kind == 'alias' else content
            else:
                while string is not None and tokens[position][1] is not None:
                    string += tokens[position][1]
                    position += 1
                items.append(name if string is None
                             else re.sub(r'\\u([0-9A-Fa-f]{4})', lambda match: chr(int(match[1], 16)), string))
        position += 1
        return table or (items[0] if len(items) == 1 else items)

    return value()


# Chrome's copy of ICU has no number formats for some languages, whose files say that they are abridged.
ABRIDGED = parse('root{' + Path(__file__).with_name('abridged_number_formats.txt').read_text(encoding='utf-8') + '}')


@lru_cache(None)
def load(tree, locale):
    if tree == 'locales' and locale in ABRIDGED:
        return ABRIDGED[locale]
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
    """The table or string at a path. A table has everything that the locale inherits, also through an alias."""
    result = {}
    keys = path.split('/')
    for name in chain(tree, locale):
        node = load(tree, name)
        for index, key in enumerate(keys):
            node = node.get(key) if isinstance(node, dict) else None
            if isinstance(node, Alias):
                # As ICU does, begin again with the first locale at the other path.
                node = inherited(tree, locale, '/'.join([node] + keys[index + 1:]))
                break
        if isinstance(node, dict):
            merge(result, node)
        elif node is not None:
            return node
    return result


def quote(value):
    """A string of Java, with escapes for characters that an editor does not show."""
    return re.sub('[\u00a0\u061c\u2009\u200b\u200e\u200f\u202f]', lambda match: '\\u%04X' % ord(match[0]),
                  json.dumps(value, ensure_ascii=False))


def by_value(tree, describe):
    """Lines with the locales that have a value of their own, a tab and the value."""
    groups = {}
    for locale in locales(tree):
        value = describe(locale)
        above = parent(tree, locale)
        if above is None or value != describe(above):
            groups.setdefault(value, []).append(locale)
    return [' '.join(names) + '\t' + value for value, names in groups.items()]


def by_system(describe):
    """Lines as from by_value, for all numbering systems. A name such as ar@arab is for a system other than latn. Only
    what a search for the system, and then one for latn, would not find gets a line."""
    groups, values = {}, {}

    def find(locale, system):
        names = list(chain('locales', locale))
        return next((values[name, key] for key in (system, 'latn') for name in names if (name, key) in values), None)

    for locale in sorted(locales('locales'), key=lambda name: (len(list(chain('locales', name))), name)):
        for system in SYSTEMS:
            value = describe(locale, system)
            if value != find(locale, system):
                values[locale, system] = value
                groups.setdefault(value, []).append(locale if system == 'latn' else locale + '@' + system)
    return [' '.join(names) + '\t' + value for value, names in groups.items()]


def elements(locale, system, path):
    """A part of the data for a numbering system, which is the one for latn where the system has none."""
    return inherited('locales', locale, 'NumberElements/' + system + '/' + path) \
        or inherited('locales', locale, 'NumberElements/latn/' + path)


def number_patterns(locale, system):
    return '\t'.join(elements(locale, system, 'patterns/' + name + 'Format')
                     for name in ('decimal', 'percent', 'currency', 'accounting'))


def time_separator(locale, system):
    """The separator of hours and minutes, which ICU only takes from the nearest table with symbols."""
    for name in chain('locales', locale):
        table = load('locales', name)
        for key in ('NumberElements', system, 'symbols'):
            table = table.get(key) if isinstance(table, dict) else None
        if isinstance(table, Alias):
            return time_separator(locale, table.split('/')[1])
        if isinstance(table, dict):
            return table.get('timeSeparator', ':')
    return ':'


def number_symbols(locale, system):
    symbols = dict(elements(locale, system, 'symbols'))
    merge(symbols, inherited('locales', locale, 'NumberElements/latn/symbols'))
    symbols.setdefault('currencyDecimal', symbols['decimal'])
    symbols.setdefault('currencyGroup', symbols['group'])
    symbols['timeSeparator'] = time_separator(locale, system)
    return '\t'.join(symbols[name] for name in (
        'decimal', 'group', 'currencyDecimal', 'currencyGroup', 'minusSign', 'plusSign', 'percentSign', 'exponential',
        'infinity', 'nan', 'approximatelySign', 'timeSeparator'))


def compact_patterns(kind):
    @lru_cache(None)
    def describe(locale, system):
        """Lines with the first power of ten, the power that it is divided by, and the patterns by plural category."""
        table, lines = elements(locale, system, kind), []
        for key in sorted(table, key=len):
            magnitude, power, patterns = len(key) - 1, 0, {}
            for category, pattern in table[key].items():
                zeros = re.search('0+', pattern)
                if pattern != '0' and zeros and not power:
                    power = magnitude + 1 - len(zeros.group())
                patterns[category] = '' if pattern == '0' else re.sub('0+', '0', pattern)
            other = patterns.pop('other')
            line = [str(power), other] + [category + '=' + pattern
                                          for category, pattern in sorted(patterns.items()) if pattern != other]
            if not lines or lines[-1][1:] != line:
                lines.append([str(magnitude)] + line)
        return '\n'.join('\t'.join(line) for line in lines)

    return by_system(describe)


def currency_digits():
    groups = {}
    for code, digits in load('curr', 'supplementalData')['CurrencyMeta'].items():
        if code != 'DEFAULT' and digits[0] != '2':
            groups.setdefault(digits[0], []).append(code)
    return [digits + ' ' + ' '.join(codes) for digits, codes in sorted(groups.items())]


def currency_patterns(locale):
    """The currencies that have a pattern, a decimal separator and a group separator of their own in a locale."""
    fields = {code: entry[2] for code, entry in inherited('curr', locale, 'Currencies').items() if len(entry) > 2}
    return '\t'.join(code + '=' + '|'.join(entry) for code, entry in sorted(fields.items()))


def currency_symbols(table):
    """Lines with a locale and the symbols that it does not inherit, by the code of the currency."""
    def symbols(locale):
        # An entry has the symbol and the name, but for narrow symbols it is the symbol alone.
        return {code: entry if isinstance(entry, str) else entry[0]
                for code, entry in inherited('curr', locale, table).items()}

    lines = []
    for locale in locales('curr'):
        above = parent('curr', locale)
        inherits = symbols(above) if above else {}
        own = {code: symbol for code, symbol in symbols(locale).items() if inherits.get(code, code) != symbol}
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


def unit_names():
    """The patterns of units that a locale does not inherit: lines with the width, the unit, the pattern and the patterns
    for other plural categories. The pattern "per" is the one after another unit."""
    paths = {unit: kind + '/' + unit for kind, table in load('unit', 'root')['unitsShort'].items()
             if isinstance(table, dict) for unit in table if all(part in UNITS for part in unit.split('-per-'))}
    values, cases = {}, []

    def patterns(locale, tree, path):
        table = inherited('unit', locale, tree + '/' + path)
        forms = {key: value for key, value in table.items() if key in CATEGORIES}
        other = forms.pop('other', '')
        return '\t'.join([other] + [key + '=' + value for key, value in sorted(forms.items())
                                    if key == 'per' or value != other])

    for locale in sorted(locales('unit'), key=lambda name: (len(list(chain('unit', name))), name)):
        lines = []
        for width, tree in (('short', 'unitsShort'), ('long', 'units'), ('narrow', 'unitsNarrow')):
            for unit, value in [('per', inherited('unit', locale, tree + '/compound/per'))] \
                    + [(unit, patterns(locale, tree, path)) for unit, path in sorted(paths.items())]:
                found = next((values[name, key, unit] for key in (width, 'short') for name in chain('unit', locale)
                              if (name, key, unit) in values), None)
                if value != found:
                    values[locale, width, unit] = value
                    lines.append(width + ' ' + unit + '\t' + value)
        if lines:
            cases.append('            case ' + quote(locale) + ' -> ' + quote('\n'.join([''] + lines + [''])) + ';\n')
    return sorted(cases)


CASES, PATTERNS = currency_names()
(TARGET / 'NumberFormatData.java').write_text(HEADER + 'final class NumberFormatData {\n' + '\n'.join([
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
    constant('The locales with currencies that have a pattern, a decimal and a group separator of their own there.',
             'CURRENCY_PATTERNS', by_value('curr', currency_patterns)),
    constant('The symbols of currencies that a locale does not inherit, unless they are the code.', 'CURRENCY_SYMBOLS',
             currency_symbols('Currencies')),
    constant('The locales with the least number of digits before the last group separator.', 'MINIMUM_GROUP_DIGITS',
             by_value('locales', lambda locale: inherited('locales', locale, 'NumberElements/minimumGroupingDigits'))),
    constant('The narrow symbols of currencies that a locale does not inherit.', 'NARROW_SYMBOLS',
             currency_symbols('Currencies%narrow')),
    constant('The locales with their numbering systems.', 'NUMBERING_SYSTEMS',
             by_value('locales', lambda locale: inherited('locales', locale, 'NumberElements/default'))),
    constant('The locales with their patterns of numbers, percentages, currencies and accounting.', 'NUMBER_PATTERNS',
             by_system(number_patterns)),
    constant('The locales with their symbols in numbers; see {@link NumberSymbols}.', 'NUMBER_SYMBOLS',
             by_system(number_symbols)),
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
(TARGET / 'UnitNameData.java').write_text(HEADER + '''final class UnitNameData {
    private UnitNameData() {
    }

    /**
     * The patterns of units that a locale does not inherit: lines with the width and the unit, the pattern, and the
     * patterns for other plural categories and after another unit.
     */
    static String patterns(String locale) {
        return switch (locale) {
''' + ''.join(unit_names()) + '''            default -> null;
        };
    }
}
''', encoding='utf-8')
