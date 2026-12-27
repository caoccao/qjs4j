"""Read the CLDR data in the sources of ICU, and write what scripts generate from it as Java."""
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
package %s;

/** Generated from the CLDR 48 data of ICU 78 by scripts/python/%s. */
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
                key, _, kind = name.partition(':') if name else (string, '', '')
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


def header(package, script):
    """The beginning of a generated class."""
    return HEADER % (package, script)


# Chrome's copy of ICU has no formats and names for some languages, whose files say that they are abridged.
ABRIDGED = {tree: parse('root{' + Path(__file__).with_name(name).read_text(encoding='utf-8') + '}')
            for tree, name in (('locales', 'abridged_locales.txt'), ('lang', 'abridged_language_names.txt'))}


@lru_cache(None)
def load(tree, locale):
    if locale in ABRIDGED.get(tree, {}):
        return ABRIDGED[tree][locale]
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


def own(tables):
    """The texts of the locales without those that they inherit, which is the same in all trees."""
    result = {}
    for locale, table in tables.items():
        inherited = {}
        for name in reversed(list(chain('locales', locale))[1:]):
            inherited.update(tables[name])
        table = {key: text for key, text in table.items() if inherited.get(key) != text}
        if table:
            result[locale] = table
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


def constant(comment, name, lines):
    return '    /** ' + comment + ' */\n    static final String[] ' + name + ' = {\n' \
        + ',\n'.join('            ' + quote(line) for line in lines) + '};\n'


def groups(values):
    """Lines with a value and the names that have it."""
    result = {}
    for name, value in values:
        result.setdefault(value, []).append(name)
    return [value + '\t' + ' '.join(names) for value, names in result.items()]


def method(comment, parameter, cases, other, name='numbers'):
    """A method with a text for each value, which Java only loads when it is asked for."""
    return '    /** ' + comment + ' */\n    static String ' + name + '(' + parameter + ') {\n        return switch (' \
        + parameter.split()[1] + ') {\n' \
        + ''.join('            case %s -> %s;\n' % (key, quote(text)) for key, text in cases) \
        + '            default -> ' + other + ';\n        };\n    }\n'


def locale_method(comment, texts):
    """A method with a text for each locale. The texts are in classes by the first letter of the locales, so that Java
    loads only a small part of them."""
    letters = {}
    for locale, text in texts.items():
        letters.setdefault(locale[0], []).append((quote(locale), text))
    parts = sorted(letters.items())
    return '    /** ' + comment + ' */\n    static String names(String locale) {\n        return switch (locale.charAt(0)) {\n' \
        + ''.join("            case '%s' -> %s.names(locale);\n" % (letter, letter.upper()) for letter, _ in parts) \
        + '            default -> "";\n        };\n    }\n' \
        + ''.join('\n    private static final class ' + letter.upper() + ' {\n'
                  + method('The names of the locales with this letter.', 'String locale', cases, '""', 'names') + '    }\n'
                  for letter, cases in parts)
