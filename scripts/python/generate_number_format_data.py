"""Generate the CLDR 48 data that number formats need; no runtime library or network dependency.

Usage: python3 scripts/python/generate_number_format_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

The data covers every locale and the numbering systems that ECMA-402 lists.
Run spotlessApply afterwards.
"""
from functools import lru_cache
import re

from icu_resources import Alias, TARGET, by_value, chain, constant, header, inherited, load, locale_method, locales, \
    merge, parent, quote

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
HEADER = header('com.caoccao.qjs4j.core.intl', 'generate_number_format_data.py')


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


def currencies():
    """The currencies that have a name. ECMA-402 wants all of them, also former ones, where ICU has a list of those in
    use."""
    return sorted(code for code in inherited('curr', 'en', 'Currencies') if re.fullmatch('[A-Z]{3}', code))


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


def currency_names():
    """Lines with the code of a currency, its name after a number, the names for other plural categories, and the name on
    its own unless that is the one for the category "one"."""
    codes = sorted({code for locale in locales('curr') for table in ('Currencies', 'CurrencyPlurals')
                    for code in load('curr', locale).get(table) or {} if re.fullmatch('[A-Z]{3}', code)})

    @lru_cache(None)
    def names(locale):
        singles, plurals = inherited('curr', locale, 'Currencies'), inherited('curr', locale, 'CurrencyPlurals')
        result = {}
        for code in codes:
            if code not in singles and code not in plurals:
                continue
            # A few currencies only have a name after a number.
            name = singles[code][1] if code in singles else code
            forms = dict(plurals.get(code) or {})
            other = forms.pop('other', name)
            forms = {category: form for category, form in sorted(forms.items()) if form != other}
            if name != forms.get('one', other):
                forms['name'] = name
            result[code] = '\t'.join([code, other] + [key + '=' + form for key, form in forms.items()])
        return result

    cases = {}
    for locale in locales('curr'):
        above = parent('curr', locale)
        inherited_names = names(above) if above else {}
        own = [line for code, line in names(locale).items() if inherited_names.get(code) != line]
        if own:
            cases[locale] = '\n'.join(own)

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
    '    /** The currencies that have a name. */\n    static final String CURRENCIES = ' + quote(' '.join(currencies())) + ';\n',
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
(TARGET / 'CurrencyNameData.java').write_text(HEADER + 'final class CurrencyNameData {\n'
    '    private CurrencyNameData() {\n    }\n\n'
    + locale_method('The names of currencies that a locale does not inherit: lines with the code, the name after a number, '
                    'the names for other plural categories, and the name on its own unless it is the one for one.', CASES)
    + '}\n', encoding='utf-8')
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
