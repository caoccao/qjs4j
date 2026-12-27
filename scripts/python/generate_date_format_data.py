"""Generate the CLDR 48 data that date formats need; no runtime library or network dependency.

Usage: python3 scripts/python/generate_date_format_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

Every text is named by its path in the data of CLDR, such as gregorian/availableFormats/yMMMd. A locale has the numbers
of its paths and texts, without those that it inherits.
Run spotlessApply afterwards.
"""
import re

from icu_resources import Alias, DATA, TARGET, chain, constant, dependencies, groups, header, load, locales, method, parse, quote

DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-'
CHUNK = 64
SECTIONS = 'AmPmMarkers AmPmMarkersAbbr AmPmMarkersNarrow DateTimePatterns DateTimePatterns%atTime appendItems ' \
    'availableFormats cyclicNameSets dayNames dayPeriod eras intervalFormats monthNames monthPatterns'.split()
FIELDS = [field + width for field in 'era year quarter month week weekday day dayperiod hour minute second zone'.split()
          for width in ('', '-short', '-narrow')]
# Between the parts of a pattern with numbers that are not digits, which are its text and the kind of numbers.
OVERRIDE = '\x01'


def texts(locale):
    """The texts of a locale by their paths. A list has tabs between its elements."""
    result = {}

    def visit(node, path):
        if '%' in path.replace('%atTime', '') or '-count-' in path:
            return
        if isinstance(node, Alias):
            ALIASES.setdefault(path, node.removeprefix('calendar/'))
        elif isinstance(node, dict):
            for key, value in node.items():
                visit(value, path + '/' + key)
        elif isinstance(node, list):
            result[path] = '\t'.join(part if isinstance(part, str) else OVERRIDE.join(part) for part in node)
        else:
            result[path] = node

    content = load('locales', locale)
    for calendar, sections in (content.get('calendar') or {}).items():
        if isinstance(sections, dict):
            for section in SECTIONS:
                if section in sections:
                    # The cycles of days, months and the like have no field in a pattern.
                    node = sections[section]
                    if section == 'cyclicNameSets' and isinstance(node, dict):
                        node = {'years': node['years']} if 'years' in node else {}
                    visit(node, calendar + '/' + section)
        elif isinstance(sections, Alias):
            visit(sections, calendar)
    for field in FIELDS:
        name = (content.get('fields') or {}).get(field, {})
        if isinstance(name, Alias):
            visit(name, 'fields/' + field)
        elif 'dn' in name:
            result['fields/' + field] = name['dn']
    # generate_zone_name_data.py has the names of time zones.
    for name, node in (load('zone', locale).get('zoneStrings') or {}).items():
        if name in ('fallbackFormat', 'gmtFormat', 'hourFormat', 'regionFormat'):
            result['zones/' + name] = node
    return result


ALIASES = {}
TEXTS = {locale: texts(locale) for locale in locales('locales')}


def number(value):
    """A number in digits of five bits, the lowest first; the sixth bit says that another one follows."""
    text = ''
    while value > 31:
        text += DIGITS[value & 31 | 32]
        value >>= 5
    return text + DIGITS[value]


def supplemental(name):
    return load('misc', 'supplementalData')[name]


def hour_cycles():
    return groups((region, table['preferred']) for region, table in supplemental('timeData').items())


def known_regions():
    """The languages, with or without a script, with the regions that CLDR knows them for. A language that has all from a
    locale of another one, such as ars from ar_SA, has none."""
    result = {}
    for name in locales('locales'):
        if name in dependencies('locales')['aliases'] and '_' not in name:
            result.setdefault(name, [])
        language, _, region = name.rpartition('_')
        if re.fullmatch('[A-Z]{2}|[0-9]{3}', region):
            result.setdefault(language, []).append(region)
    return [' '.join([language] + regions) for language, regions in sorted(result.items())]


def calendars():
    """The calendars of the regions. The first one is the usual one."""
    return groups((region, ' '.join([names] if isinstance(names, str) else names))
                  for region, names in supplemental('calendarPreferenceData').items())


def weeks():
    """The regions with their first day of the week and weekend. ICU counts from Sunday, and has the parts of a day."""
    def week(region, numbers):
        first, _, onset, onset_time, cease, cease_time = map(int, numbers)
        assert onset_time == 0 and cease_time == 86400000, region
        return ' '.join(str((day + 5) % 7 + 1) for day in (first, onset, cease))

    return groups((region, week(region, numbers)) for region, numbers in supplemental('weekData').items())


def japanese_eras():
    eras = supplemental('calendarData')['japanese']['eras']
    return ' '.join(':'.join([era, *eras[era]['start']]) for era in sorted(eras, key=int) if 'start' in eras[era])


def day_periods():
    """The day periods of the locales: whether they have midnight and noon, and the period of each hour."""
    content = parse((DATA / 'misc/dayPeriods.txt').read_text(encoding='utf-8-sig').replace('(nofallback)', ''))
    names = {}
    for locale, rule in content['locales'].items():
        names.setdefault(rule, []).append(locale)
    result = []
    for rule, table in content['rules'].items():
        hours, special = [''] * 24, ''
        for period, limits in table.items():
            if period in ('midnight', 'noon'):
                special += ' ' + period
                continue
            start, end = int(limits.get('from', limits.get('after', '0')).split(':')[0]), \
                int(limits['before'].split(':')[0])
            hour = start
            while hour % 24 != end % 24:
                hours[hour % 24] = period
                hour += 1
        if rule in names:
            result.append(' '.join(hours) + special + '\t' + ' '.join(names[rule]))
    return result


def main():
    own = {}
    for locale, table in TEXTS.items():
        # A text that another path has does not count, because a locale that inherits from this one may change that.
        inherited = {}
        for name in reversed(list(chain('locales', locale))[1:]):
            inherited.update(TEXTS[name])
        own[locale] = {path: text for path, text in table.items() if inherited.get(path) != text}
    paths = sorted({path for table in own.values() for path in table})
    counts = {}
    for table in own.values():
        for text in table.values():
            counts[text] = counts.get(text, 0) + 1
    # The most frequent texts have the shortest numbers.
    values = sorted(counts, key=lambda text: (-counts[text], text))
    path_numbers = {path: index for index, path in enumerate(paths)}
    value_numbers = {text: index for index, text in enumerate(values)}
    lines = []
    for locale, table in own.items():
        previous, line = 0, ''
        for path in sorted(table):
            line += number(path_numbers[path] - previous) + number(value_numbers[table[path]])
            previous = path_numbers[path]
        if line:
            lines.append((locale, line))
    assert not any('\n' in text for text in values)

    def chunks(items):
        return ['\n'.join(items[start:start + CHUNK]) for start in range(0, len(items), CHUNK)]

    content = header('com.caoccao.qjs4j.core.intl.date', 'generate_date_format_data.py') \
        + 'final class DateFormatData {\n' + '\n'.join([
            constant('The paths that have the texts of another path if no locale has its own.', 'ALIASES',
                     [path + ' ' + target for path, target in sorted(ALIASES.items())]),
            constant('The regions with their calendars, the usual one first.', 'CALENDARS', calendars()),
            '    /** The number of paths and texts in a chunk. */\n    static final int CHUNK = %d;\n' % CHUNK,
            constant('The languages with the regions that CLDR has them for.', 'LANGUAGE_REGIONS', known_regions()),
            constant('The locales with the day period of each hour, and whether they have midnight and noon.',
                     'DAY_PERIODS', day_periods()),
            constant('The regions with the hours that they prefer.', 'HOUR_CYCLES', hour_cycles()),
            '    /** The numbers of the Japanese eras with their first days. */\n    static final String JAPANESE_ERAS = '
            + quote(japanese_eras()) + ';\n',
            constant('The regions with the first day of the week and the first and the last one of the weekend, from 1 for '
                     'Monday to 7 for Sunday.', 'WEEKS', weeks()),
            '    private DateFormatData() {\n    }\n',
            method('The numbers of the paths of a locale, each one as the difference to the one before, and of their '
                   'texts.', 'String locale', [(quote(name), line) for name, line in lines], 'null'),
            method('A chunk of the paths, which are in alphabetical order.', 'int chunk',
                   enumerate(chunks(paths)), '""', 'paths'),
            method('A chunk of the texts.', 'int chunk', enumerate(chunks(values)), '""', 'texts'),
        ]) + '}\n'
    (TARGET / 'date/DateFormatData.java').write_text(content, encoding='utf-8')
    print(len(paths), 'paths', sum(map(len, paths)), len(values), 'texts', sum(len(text.encode()) for text in values),
          'locales', sum(len(line) for _, line in lines))


main()
