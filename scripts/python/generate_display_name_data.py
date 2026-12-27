"""Generate the CLDR 48 names of languages, regions, scripts and calendars; no runtime library or network dependency.

Usage: python3 scripts/python/generate_display_name_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

A locale has a line for each name that it does not inherit, in the order of the list of codes. A code with a dash at its
end is for the short name. generate_number_format_data.py has the names of currencies, and generate_date_format_data.py
those of the fields of a date.
Run spotlessApply afterwards.
"""
from icu_resources import TARGET, by_value, constant, header, inherited, load, locale_method, locales, own, quote


def names(tree, path):
    """The names of the locales by their codes."""
    result = {}
    for locale in locales('locales'):
        table = {}
        for suffix, mark in (('', ''), ('%short', '-')):
            node = load(tree, locale)
            for index, key in enumerate(path.split('/')):
                node = node.get(key + suffix if index == 0 else key) or {}
            table.update({code.replace('_', '-') + mark: name for code, name in node.items()})
        result[locale] = table
    return own(result)


def pattern(locale):
    """The pattern of a name with additions, and the one between two additions."""
    table = inherited('lang', locale, 'localeDisplayPattern')
    return table['pattern'] + '\t' + table['separator']


def main():
    fields, count = [], []
    for name, comment, tree, path in (
            ('CalendarName', 'calendars', 'lang', 'Types/calendar'),
            ('LanguageName', 'languages', 'lang', 'Languages'), ('RegionName', 'regions', 'region', 'Countries'),
            ('ScriptName', 'scripts', 'lang', 'Scripts'), ('VariantName', 'variants', 'lang', 'Variants')):
        tables = names(tree, path)
        codes = sorted({code for table in tables.values() for code in table})
        texts = {locale: '\n'.join(table.get(code, '') for code in codes).rstrip('\n')
                 for locale, table in tables.items()}
        assert all(text.count('\n') < len(codes) for text in texts.values())
        fields.append('    /** The ' + comment + ' in the order of the lines of ' + name + 'Data. */\n'
                      '    static final String ' + comment.upper() + ' = ' + quote(' '.join(codes)) + ';\n')
        (TARGET / (name + 'Data.java')).write_text(
            header('com.caoccao.qjs4j.core.intl', 'generate_display_name_data.py') + 'final class ' + name + 'Data {\n'
            '    private ' + name + 'Data() {\n    }\n\n'
            + locale_method('The names of ' + comment + ' that a locale does not inherit, in the order of '
                            'DisplayNameData.', texts) + '}\n', encoding='utf-8')
        count.append('%d %s' % (len(codes), comment))
    fields.append(constant('The locales with the pattern of a name with additions, and the one between two additions.',
                           'PATTERNS', by_value('locales', pattern)))
    (TARGET / 'DisplayNameData.java').write_text(
        header('com.caoccao.qjs4j.core.intl', 'generate_display_name_data.py') + 'final class DisplayNameData {\n'
        + '\n'.join(fields + ['    private DisplayNameData() {\n    }\n']) + '}\n', encoding='utf-8')
    print(', '.join(count))


main()
