"""Generate the CLDR 48 replacements of subtags and values in locale identifiers; no runtime library or network
dependency.

Usage: python3 scripts/python/generate_locale_alias_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

A line has a replacement, a tab and what it replaces, in lower case. A withdrawn region can have several replacements,
of which the first one is for the locales without a better one.
Run spotlessApply afterwards.
"""
import re

from icu_resources import TARGET, constant, groups, header, load

LANGUAGE = '[a-z]{2,3}|[a-z]{5,8}'
REGION = '[A-Z]{2}|[0-9]{3}'
VARIANT = '[a-z0-9]{5,8}|[0-9][a-z0-9]{3}'
VALUE = '[a-z0-9]{3,8}(-[a-z0-9]{3,8})*'


def aliases(name, pattern):
    """What a locale identifier can have and its replacement."""
    return [(key, entry['replacement']) for key, entry in load('misc', 'metadata')['alias'][name].items()
            if re.fullmatch(pattern, key)]


def languages():
    result = []
    for key, value in aliases('language', '(%s)(_(%s))?(_(%s))?' % (LANGUAGE, REGION, VARIANT)):
        # The code relies on this: no language is replaced only with both a region and a variant, and no replacement has
        # a variant, or a region in place of another one.
        assert key.count('_') < 2, key
        assert re.fullmatch('(%s)(_[A-Z][a-z]{3})?(_(%s))?' % (LANGUAGE, REGION), value), value
        assert '_' not in value or '_' not in key or key.startswith('und_'), key
        result.append((key.replace('_', '-').lower(), value.replace('_', '-')))
    return groups(result)


def subdivisions():
    """The parts of regions. One that is a region now has it with four letters z, which stand for all of it."""
    result = []
    for key, value in aliases('subdivision', '([a-z]{2}|[0-9]{3})[a-z0-9]{1,4}'):
        first = value.split()[0].lower()
        result.append((key, first + 'zzzz' if len(first) == 2 else first))
    return groups(result)


def values():
    """The values of extensions after their keys. ICU has names of its own for some of them."""
    content = load('misc', 'keyTypeData')
    zones = load('misc', 'timezoneTypes')
    result = []
    for name, key in content['keyMap'].items():
        def table(section):
            tables = zones if name == 'timezone' else content
            return (tables.get(section) or {}).get(key if section == 'bcpTypeAlias' and key else name) or {}

        names = {old: value or old for old, value in table('typeMap').items()}
        names.update({old: names[value.replace('/', ':')] for old, value in table('typeAlias').items()})
        names.update(table('bcpTypeAlias'))
        result += [((key or name) + '-' + old.lower(), value) for old, value in names.items()
                   if old.lower() != value and re.fullmatch(VALUE, old.lower())]
    return groups(result)


def main():
    fields = [
        constant('The languages with a language identifier in place of those that have a region or a variant, too.',
                 'LANGUAGES', languages()),
        constant('The regions, with several in place of one that has been divided.', 'REGIONS',
                 groups(aliases('territory', REGION))),
        constant('The scripts.', 'SCRIPTS', groups(aliases('script', '[A-Z][a-z]{3}'))),
        constant('The parts of regions.', 'SUBDIVISIONS', subdivisions()),
        constant('The values of extensions, after their keys.', 'VALUES', values()),
        constant('The variants.', 'VARIANTS', groups(aliases('variant', VARIANT)))]
    (TARGET / 'LocaleAliasData.java').write_text(
        header('com.caoccao.qjs4j.core.intl', 'generate_locale_alias_data.py') + 'final class LocaleAliasData {\n'
        + '\n'.join(fields + ['    private LocaleAliasData() {\n    }\n']) + '}\n', encoding='utf-8')


main()
