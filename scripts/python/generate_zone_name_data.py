"""Generate the CLDR 48 names of time zones; no runtime library or network dependency.

Usage: python3 scripts/python/generate_zone_name_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

Most time zones have the names of a group of zones, which CLDR calls a meta zone. A locale has a line for each one that
it does not inherit, in the order of the list of names. The names of cities are not there, because V8 has them in English
only.
Run spotlessApply afterwards.
"""
import re

from icu_resources import TARGET, chain, constant, groups, header, load, locale_method, locales, quote

# The names for the standard time, the summer time and both of them, first the long and then the short ones.
KINDS = 'ls ld lg ss sd sg'.split()
ZONES = {locale: load('zone', locale).get('zoneStrings') or {} for locale in locales('locales')}


def zone_name(key):
    """The name of a time zone or of a meta zone."""
    return key.removeprefix('meta:').replace(':', '/')


def zone_texts(locale):
    """The names of the time zones and the meta zones in a locale."""
    return {(zone_name(key), kind): node[kind] for key, node in ZONES[locale].items() if isinstance(node, dict)
            for kind in KINDS if kind in node}


NAMES = {locale: zone_texts(locale) for locale in ZONES}
NAMED = sorted({name for table in NAMES.values() for name, _ in table})


def meta_zones():
    """The time zones that have the same names, with the time until when they have them."""
    result = []
    for zone, periods in load('misc', 'metaZones')['metazoneInfo'].items():
        periods = [[periods]] if isinstance(periods, str) else [periods] if isinstance(periods[0], str) else periods
        if any(period[0] in NAMED for period in periods):
            result.append((zone_name(zone), '\t'.join(
                period[0] + ('' if len(period) < 3 else '=' + '='.join(part.replace(' ', 'T') for part in period[1:]))
                for period in periods if period[0] in NAMED)))
    return groups(result)


def reference_zones():
    """The meta zones with the time zone that they are named for, and with those of other regions."""
    return [name + ' ' + ' '.join([zones['001']] + [region + '=' + zone for region, zone in zones.items()
                                                    if region != '001'])
            for name, zones in load('misc', 'metaZones')['mapTimezones'].items() if name in NAMED]


def zone_regions():
    """The regions with their time zones. The first one has the name of the region, unless it is a dash."""
    zones = load('misc', 'zoneinfo64')
    canonical = {zone_name(zone) for zone in load('misc', 'metaZones')['metazoneInfo']}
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
    return groups((zone_name(alias), zone) for alias, zone in sorted(aliases.items()))


def own(tables):
    """The texts of the locales without those that they inherit."""
    result = {}
    for locale, table in tables.items():
        inherited = {}
        for name in reversed(list(chain('zone', locale))[1:]):
            inherited.update(tables[name])
        table = {key: text for key, text in table.items() if inherited.get(key) != text}
        if table:
            result[locale] = table
    return result


def write(name, fields, methods):
    content = fields + ['    private ' + name + '() {\n    }\n'] + methods
    (TARGET / 'date' / (name + '.java')).write_text(
        header('com.caoccao.qjs4j.core.intl.date', 'generate_zone_name_data.py')
        + 'final class ' + name + ' {\n' + '\n'.join(content) + '}\n', encoding='utf-8')


def main():
    regions = zone_regions()
    codes = [line.split()[0] for line in regions]
    names = own(NAMES)
    countries = own({locale: {code: name for code, name in (load('region', locale).get('Countries') or {}).items()
                              if code in codes} for locale in ZONES})
    assert not re.search('[\t\n]', ''.join(text for tables in (names, countries) for table in tables.values()
                                           for text in table.values()))

    def lines(table):
        return '\n'.join('\t'.join(table.get((name, kind), '') for kind in KINDS).rstrip('\t')
                         for name in NAMED).rstrip('\n')

    write('ZoneData', [
        constant('The groups of time zones with common names, with the first and the last time, and their zones.',
                 'META_ZONES', meta_zones()),
        '    /** The groups and the time zones that have names, in the order of the lines of ZoneNameData. */\n'
        '    static final String NAMED = ' + quote(' '.join(NAMED)) + ';\n',
        constant('The groups with the time zone that they are named for, also in regions with another one.',
                 'REFERENCE_ZONES', reference_zones()),
        constant('The regions with their time zones. The first one has the name of the region, unless it is a dash.',
                 'REGIONS', regions),
        constant('The time zones with their other names.', 'ALIASES', zone_aliases())], [])
    write('ZoneNameData', [], [locale_method(
        'The names that a locale does not inherit: a line for each group or time zone, with those of the standard time, '
        'the summer time and both, first the long and then the short ones.',
        {locale: lines(table) for locale, table in names.items()})])
    write('ZoneRegionNameData', [], [locale_method(
        'The names of the regions with time zones that a locale does not inherit, in the order of ZoneData.',
        {locale: '\n'.join(table.get(code, '') for code in codes).rstrip('\n')
         for locale, table in countries.items()})])
    print(len(NAMED), 'groups and zones', len(codes), 'regions', len(names), 'and', len(countries), 'locales')


main()
