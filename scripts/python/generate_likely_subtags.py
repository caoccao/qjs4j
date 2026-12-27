"""Generate the likely subtags of CLDR 48; no runtime library or network dependency.

Usage: python3 scripts/python/generate_likely_subtags.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

ICU has them in a trie of bytes. The paths of the trie become lines here, such as en-Arab and az-*-TR.
Run spotlessApply afterwards.
"""
import re

from icu_resources import ICU, TARGET, header, load, method

LIKELY = load('misc', 'langInfo')['likely']
# In place of the likely subtags of a language whose paths leave the script out.
SKIP_SCRIPT = 1


def paths(trie):
    """The keys of a BytesTrie of ICU with their numbers."""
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
    return found


def split(key):
    """The parts of a key. The last character of a part has the highest bit; an asterisk is an empty part."""
    return [part if part == '*' else part[:-1] + chr(ord(part[-1]) & 0x7f)
            for part in re.findall(r'\*|[^*]*?[\x80-\xff]', key.decode('latin-1'))]


def subtags(number, scripts):
    """The language, the script and the region that ICU has in a number."""
    code = number & 0xFFFFFF
    language, region = code % 27 ** 3, code // 27 ** 3 % 27 ** 2
    letters = ''.join(chr(96 + part) for part in (language % 27, language // 27 % 27, language // 27 ** 2) if part)
    return '-'.join([letters, scripts[number >> 24 & 0xFF],
                     LIKELY['m49'][region] if region < 27 else chr(64 + region % 27) + chr(64 + region // 27)])


def main():
    scripts = {int(code): name for code, name in re.findall(
        r'USCRIPT_\w+\s*=\s*(\d+),\s*/\* (\w{4}) \*/',
        (ICU / 'source/common/unicode/uscript.h').read_text(encoding='utf-8'))}
    numbers = [int(number) for number in LIKELY['lsrnum']]
    found = {tuple(split(key)): number
             for key, number in paths(bytes.fromhex(''.join(LIKELY['trie']))).items()}
    chunks = {}
    for path, number in sorted(found.items()):
        if number != SKIP_SCRIPT:
            if len(path) == 2 and found.get(path[:1]) == SKIP_SCRIPT:
                path = (path[0], '*', path[1])
            chunks.setdefault(path[0][0], []).append('-'.join(path) + '=' + subtags(numbers[number], scripts))
    (TARGET / 'LikelySubtagData.java').write_text(
        header('com.caoccao.qjs4j.core.intl', 'generate_likely_subtags.py')
        + 'final class LikelySubtagData {\n    private LikelySubtagData() {\n    }\n\n'
        + method('The paths that begin with a letter, with the likely subtags. An asterisk is an empty subtag.',
                 'char letter',
                 [("'%s'" % letter, '\n' + '\n'.join(lines) + '\n') for letter, lines in sorted(chunks.items())],
                 '""', 'paths') + '}\n', encoding='utf-8')
    print(sum(map(len, chunks.values())), 'paths')


main()
