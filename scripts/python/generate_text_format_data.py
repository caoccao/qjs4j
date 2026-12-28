"""Generate the CLDR 48 data for lists and relative times; no runtime library or network dependency.

Usage: python3 scripts/python/generate_text_format_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

Run spotlessApply afterwards.
"""
from icu_resources import Alias, TARGET, chain, constant, header, inherited, load, locale_method, locales, parent

LIST_KINDS = [kind + width for kind in ('standard', 'or', 'unit') for width in ('', '-short', '-narrow')]
WIDTHS = ('long', 'narrow', 'short')
UNITS = 'second minute hour day week month quarter year'.split()
HEADER = header('com.caoccao.qjs4j.core.intl', 'generate_text_format_data.py')


def list_patterns():
    """Lines with the kind of the list, its patterns for two elements, the start, the middle and the end, and the
    locales that do not inherit them."""
    def patterns(locale, kind):
        return '\t'.join(inherited('locales', locale, 'listPattern/' + kind + '/' + part)
                         for part in ('2', 'start', 'middle', 'end'))

    groups = {}
    for kind in LIST_KINDS:
        for locale in locales('locales'):
            above = parent('locales', locale)
            value = patterns(locale, kind)
            if above is None or value != patterns(above, kind):
                groups.setdefault((kind, value), []).append(locale)
    return ['\t'.join((kind, value, ' '.join(names))) for (kind, value), names in groups.items()]


def own_fields(locale, width, unit):
    """What a locale itself has for a unit, by the kind of the text and the plural category or the offset."""
    table = load('locales', locale).get('fields', {})
    table = table.get(unit + ('' if width == 'long' else '-' + width), {})
    result = {}
    if not isinstance(table, Alias):
        for kind, forms in (('now', table.get('relative')), ('future', (table.get('relativeTime') or {}).get('future')),
                            ('past', (table.get('relativeTime') or {}).get('past'))):
            for key, text in (forms or {}).items():
                if kind != 'now' or key in ('-2', '-1', '0', '1', '2'):
                    result[kind, key] = text
    return result


def relative_times():
    """Lines with the width, the unit and the direction, and the patterns by plural category; for the direction "now",
    the texts by offset. As in ICU, a search goes through the inherited locales for a width, and then to the next one."""
    fields = {}

    def find(locale, width, unit, key):
        return next((fields[name, width, unit][key] for name in chain('locales', locale)
                     if key in fields.get((name, width, unit), {})), None)

    texts = {}
    for locale in sorted(locales('locales'), key=lambda name: (len(list(chain('locales', name))), name)):
        lines = {}
        for width in WIDTHS:
            for unit in UNITS:
                for key, text in own_fields(locale, width, unit).items():
                    # A text that is the same for another width stays, as a locale that inherits it can change the other.
                    if find(locale, width, unit, key) != text:
                        fields.setdefault((locale, width, unit), {})[key] = text
                        lines.setdefault((width, unit, key[0]), []).append(key[1] + '=' + text)
        if lines:
            texts[locale] = '\n' + ''.join(' '.join(name) + '\t' + '\t'.join(sorted(forms)) + '\n'
                                           for name, forms in lines.items())
    return texts


for unit in UNITS:
    assert load('locales', 'root')['fields'][unit + '-narrow'] == 'fields/' + unit + '-short'
    assert load('locales', 'root')['fields'][unit + '-short'] == 'fields/' + unit
(TARGET / 'ListPatternData.java').write_text(HEADER + 'final class ListPatternData {\n' + constant(
    'The kinds of lists with their patterns for two elements, the start, the middle and the end, and the locales.',
    'PATTERNS', list_patterns()) + '\n    private ListPatternData() {\n    }\n}\n', encoding='utf-8')
(TARGET / 'RelativeTimeData.java').write_text(HEADER + 'final class RelativeTimeData {\n'
    '    private RelativeTimeData() {\n    }\n\n'
    + locale_method('The texts that a locale does not inherit: lines with the width, the unit and the direction, and the '
                    'patterns by plural category, or the texts by offset for the direction "now".', relative_times())
    + '}\n', encoding='utf-8')
