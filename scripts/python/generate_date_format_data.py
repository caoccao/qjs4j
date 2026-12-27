"""Generate the CLDR 48 data that date formats need; no runtime library or network dependency.

Usage: python3 scripts/python/generate_date_format_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

Every text is named by its path in the data of CLDR, such as gregorian/availableFormats/yMMMd. A locale has the numbers
of its paths and texts, without those that it inherits.
Run spotlessApply afterwards.
"""
import re

from icu_resources import Alias, DATA, TARGET, chain, constant, header, load, locales, parse, quote

DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-'
CHUNK = 64
SECTIONS = 'AmPmMarkers AmPmMarkersAbbr AmPmMarkersNarrow DateTimePatterns DateTimePatterns%atTime appendItems ' \
    'availableFormats cyclicNameSets dayNames dayPeriod eras intervalFormats monthNames monthPatterns'.split()
FIELDS = 'era year month weekday day dayperiod hour minute second zone'.split()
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
        if isinstance(name, dict) and 'dn' in name:
            result['fields/' + field] = name['dn']
    zones = load('zone', locale).get('zoneStrings') or {}
    for name, node in zones.items():
        if name in ('gmtFormat', 'hourFormat', 'regionFormat'):
            result['zones/' + name] = node
        elif isinstance(node, dict):
            # Java has the long names. Few locales have short ones.
            result.update(('zones/' + name.replace('/', ':') + '/' + kind, node[kind])
                          for kind in ('ss', 'sd', 'sg') if kind in node)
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


def groups(values):
    """Lines with a value and the names that have it."""
    result = {}
    for name, value in values:
        result.setdefault(value, []).append(name)
    return [value + '\t' + ' '.join(names) for value, names in result.items()]


def supplemental(name):
    return load('misc', 'supplementalData')[name]


def hour_cycles():
    return groups((region, table['preferred']) for region, table in supplemental('timeData').items())


def known_regions():
    """The languages, with or without a script, with the regions that CLDR knows them for."""
    result = {}
    for name in locales('locales'):
        language, _, region = name.rpartition('_')
        if re.fullmatch('[A-Z]{2}|[0-9]{3}', region):
            result.setdefault(language, []).append(region)
    return [language + ' ' + ' '.join(regions) for language, regions in sorted(result.items())]


def likely_regions():
    """The regions with the languages, with or without a script, that are most likely from there."""
    likely = load('misc', 'langInfo')['likely']
    trie, numbers = bytes.fromhex(''.join(likely['trie'])), [int(number) for number in likely['lsrnum']]
    found = {}

    def value_at(position, lead):
        """The number with a lead byte, and the position after it."""
        if lead < 0x51:
            return lead - 0x10, position
        if lead < 0x6c:
            return (lead - 0x51) << 8 | trie[position], position + 1
        if lead < 0x7e:
            return (lead - 0x6c) << 16 | trie[position] << 8 | trie[position + 1], position + 2
        size = lead - 0x7e + 3
        return int.from_bytes(trie[position:position + size], 'big'), position + size

    def jump(position):
        lead = trie[position]
        position += 1
        if lead < 0xc0:
            return position + lead
        size = 1 if lead < 0xf0 else 2 if lead < 0xfe else lead - 0xfe + 3
        delta = int.from_bytes(trie[position:position + size], 'big') \
            + ((lead - 0xc0) << 8 if size == 1 else (lead - 0xf0) << 16 if size == 2 else 0)
        return position + size + delta

    def branch(position, length, key):
        while length > 5:
            position += 1
            branch(jump(position), length >> 1, key)
            length -= length >> 1
            lead = trie[position]
            position += 1 + (0 if lead < 0xc0 else 1 if lead < 0xf0 else 2 if lead < 0xfe else lead - 0xfe + 3)
        for index in range(length - 1):
            unit, lead = trie[position], trie[position + 1]
            value, position = value_at(position + 2, lead >> 1)
            if lead & 1:
                found[key + bytes([unit])] = value
            else:
                node(position + value, key + bytes([unit]))
        node(position + 1, key + trie[position:position + 1])

    def node(position, key):
        while True:
            lead = trie[position]
            position += 1
            if lead < 0x10:
                length = lead
                if not length:
                    length = trie[position]
                    position += 1
                branch(position, length + 1, key)
                return
            if lead < 0x20:
                length = lead - 0x10 + 1
                key += trie[position:position + length]
                position += length
            else:
                value, position = value_at(position, lead >> 1)
                found[key] = value
                if lead & 1:
                    return

    node(0, b'')

    def key(*parts):
        return b''.join(part[:-1].encode() + bytes([ord(part[-1]) | 0x80]) if part else b'*' for part in parts)

    def region(language, script):
        for parts in ((language, script, ''), (language, script), (language, '', ''), (language, ''), (language,)):
            number = found.get(key(*parts), 0)
            if number > 1:
                code = (numbers[number] & 0xFFFFFF) // 27 ** 3
                return likely['m49'][code] if code < 27 else chr(code % 27 + 64) + chr(code // 27 % 27 + 64)
        return None

    names = [name for name in locales('locales') if name != 'root' and not re.search(r'_([A-Z]{2}|[0-9]{3})$', name)]
    regions = {name: region(*(name.split('_') + [''])[:2]) for name in names}
    return groups((name, region) for name, region in regions.items()
                  if region and ('_' not in name or regions.get(name.split('_')[0]) != region))


def calendars():
    """The calendars of the regions. The first one is the usual one."""
    return groups((region, ' '.join([names] if isinstance(names, str) else names))
                  for region, names in supplemental('calendarPreferenceData').items())


def japanese_eras():
    eras = supplemental('calendarData')['japanese']['eras']
    return ' '.join(':'.join([era, *eras[era]['start']]) for era in sorted(eras, key=int) if 'start' in eras[era])


def meta_zones():
    """The time zones that have the same names, with the time until when they have them."""
    named = {path.split('/')[1].removeprefix('meta:') for table in TEXTS.values() for path in table
             if path.startswith('zones/meta:')}
    result = []
    for zone, periods in load('misc', 'metaZones')['metazoneInfo'].items():
        periods = [[periods]] if isinstance(periods, str) else [periods] if isinstance(periods[0], str) else periods
        if any(period[0] in named for period in periods):
            result.append((zone.replace(':', '/'), '\t'.join(
                period[0] + ('' if len(period) < 3 else '=' + '='.join(part.replace(' ', 'T') for part in period[1:]))
                for period in periods if period[0] in named)))
    return groups(result)


def zone_regions():
    """The regions with their time zones. The first one has the name of the region, unless it is a dash."""
    zones = load('misc', 'zoneinfo64')
    canonical = {zone.replace(':', '/') for zone in load('misc', 'metaZones')['metazoneInfo']}
    primary = load('misc', 'metaZones')['primaryZones']
    regions = {}
    for zone, region in zip(zones['Names'], zones['Regions']):
        if re.fullmatch('[A-Z]{2}', region) and zone in canonical:
            regions.setdefault(region, []).append(zone)
    result = []
    for region, names in sorted(regions.items()):
        first = names[0] if len(names) == 1 else primary.get(region)
        result.append(region + ' ' + ' '.join(sorted(names, key=lambda name: name != first) if first in names
                                              else ['-'] + names))
    return result


def zone_aliases():
    """The names of the time zones in CLDR with the other names that they have."""
    aliases = load('misc', 'timezoneTypes')['typeAlias']['timezone']
    return groups((alias.replace(':', '/'), zone) for alias, zone in sorted(aliases.items()))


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


def method(comment, parameter, cases, other, name='numbers'):
    """A method with a text for each value, which Java only loads when it is asked for."""
    return '    /** ' + comment + ' */\n    static String ' + name + '(' + parameter + ') {\n        return switch (' \
        + parameter.split()[1] + ') {\n' \
        + ''.join('            case %s -> %s;\n' % (key, quote(text)) for key, text in cases) \
        + '            default -> ' + other + ';\n        };\n    }\n'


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
            constant('The groups of time zones with common names, with the first and the last time, and their zones.',
                     'META_ZONES', meta_zones()),
            constant('The regions with the languages that are most likely from there.', 'REGIONS', likely_regions()),
            constant('The regions with their time zones. The first one has the name of the region, unless it is a dash.',
                     'ZONE_REGIONS', zone_regions()),
            constant('The time zones with their other names.', 'ZONE_ALIASES', zone_aliases()),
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
