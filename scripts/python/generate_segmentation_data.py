"""Generate the data that text segmentation needs; no runtime library or network dependency.

Usage: python3 scripts/python/generate_segmentation_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE); the dictionaries have licenses of their own (see LICENSE-ICU).

The rules are the state tables that ICU has compiled from the rules of Unicode Standard Annex 29 and CLDR. The Java class
BreakRules reads them, and WordDictionary the words of the languages that have no spaces between them.
"""
from pathlib import Path
import re
import struct
import sys

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = 'com/caoccao/qjs4j/utils/unicode/segmentation'
TARGET = ROOT / 'src/main/resources' / PACKAGE
ICU = Path(sys.argv[1])
RULES = {'char': 'grapheme', 'word': 'word', 'sent': 'sentence', 'sent_el': 'sentence-el'}
DICTIONARIES = {'thaidict': 'thai', 'laodict': 'lao', 'khmerdict': 'khmer', 'burmesedict': 'burmese',
                'cjdict': 'chinese-japanese'}


def items(data):
    """The files in the data file of ICU, by name."""
    base = struct.unpack_from('<H', data)[0]
    count = struct.unpack_from('<I', data, base)[0]
    entries = [struct.unpack_from('<II', data, base + 4 + 8 * index) for index in range(count)] + [(0, len(data) - base)]
    return {data[base + name:data.index(b'\0', base + name)].decode(): data[base + start:base + entries[index + 1][1]]
            for index, (name, start) in enumerate(entries[:-1])}


def categories(trie):
    """Ranges of code points with their categories, from a UCPTrie."""
    signature, options, index_length, data_length, _, _, high_start = struct.unpack_from('<4sHHHHHH', trie)
    assert signature == b'3irT'
    data_length |= (options & 0xF000) << 4
    fast, width = options >> 6 & 3 == 0, {0: 'H', 2: 'B'}[options & 7]
    index = struct.unpack_from('<%dH' % index_length, trie, 16)
    values = struct.unpack_from('<%d%s' % (data_length, width), trie, 16 + 2 * index_length)

    def category(code):
        if code <= (0xFFFF if fast else 0xFFF):
            return values[index[code >> 6] + (code & 63)]
        if code >= high_start << 9:
            return values[data_length - 2]
        block = index[index[(code >> 14) + (1020 if fast else 64)] + (code >> 9 & 31)]
        entry = code >> 4 & 31
        if block & 0x8000:
            block = (block & 0x7FFF) + (entry & ~7) + (entry >> 3)
            entry &= 7
            offset = index[block] << 2 + 2 * entry & 0x30000 | index[block + 1 + entry]
        else:
            offset = index[block + entry]
        return values[offset + (code & 15)]

    ranges = []
    for code in range(0x110000):
        value = category(code)
        if not ranges or ranges[-1][1] != value:
            ranges.append((code, value))
    return ranges


def rules(resource):
    """The state table with the columns accepting, look-ahead, status and the next states by category, the category of
    the first character that a dictionary has, whether the table begins with a category for the start of the text, the
    status values, and the categories of the characters."""
    data = resource[struct.unpack_from('<H', resource)[0]:]
    header = struct.unpack_from('<20I', data)
    assert header[0] == 0xB1A0
    category_count, table_start = header[3], header[4]
    trie_start, trie_length, status_start, status_length = header[8], header[9], header[12], header[13]
    states, row_length, dictionary_start, _, flags = struct.unpack_from('<5I', data, table_start)
    rows = []
    for state in range(states):
        row = struct.unpack_from('<%d%s' % (3 + category_count, 'B' if flags & 4 else 'H'), data,
                                 table_start + 20 + state * row_length)
        rows.append(row)
    statuses = struct.unpack_from('<%di' % (status_length // 4), data, status_start)
    # The largest value of a group is the last one.
    statuses = [statuses[min(start + max(size, 0), len(statuses) - 1)] for start, size in enumerate(statuses)]
    ranges = categories(data[trie_start:trie_start + trie_length])
    return struct.pack('>5H', states, category_count, dictionary_start, flags >> 1 & 1, len(statuses)) \
        + b''.join(struct.pack('>%dH' % len(row), *row) for row in rows) + struct.pack('>%dH' % len(statuses), *statuses) \
        + struct.pack('>I', len(ranges)) + b''.join(struct.pack('>IB', *entry) for entry in ranges)


def dictionary(path):
    """The words in the order of their code units: how many units each shares with the one before, how many it adds, the
    added units, and the costs, for the dictionary that has any. Similar bytes are together, which compresses well."""
    words = {}
    for line in path.read_text(encoding='utf-8-sig').splitlines():
        fields = line.split('#')[0].split()
        if fields:
            words[fields[0].encode('utf-16-be')] = int(fields[1]) if len(fields) > 1 else None
    shared, added, units, previous = bytearray(), bytearray(), bytearray(), b''
    for word in sorted(words):
        same = 0
        while same < min(len(word), len(previous)) and word[same:same + 2] == previous[same:same + 2]:
            same += 2
        shared.append(same // 2)
        added.append((len(word) - same) // 2)
        units += word[same:]
        previous = word
    costs = [words[word] for word in sorted(words)]
    return struct.pack('>I', len(words)) + shared + added + units[0::2] + units[1::2] \
        + (b'' if costs[0] is None else bytes(costs))


def sets():
    """The letters and marks of the languages with dictionaries, for DictionaryBreaker."""
    names = {'Thai': 'THAI', 'Laoo': 'LAO', 'Khmr': 'KHMER', 'Mymr': 'BURMESE'}
    result, block = {}, {}
    for line in (ICU / 'source/data/unidata/ppucd.txt').read_text(encoding='utf-8').splitlines():
        kind, _, rest = line.partition(';')
        if kind not in ('block', 'cp', 'unassigned', 'defaults'):
            continue
        fields = rest.split(';')
        values = dict(field.split('=', 1) for field in fields[1:] if '=' in field)
        first, _, last = fields[0].partition('..')
        if kind == 'block':
            block = values
        values = {**block, **values} if kind == 'cp' else values
        if kind != 'cp' or values.get('lb') != 'SA' or values.get('sc') not in names:
            continue
        for name in ('', '_MARKS') if values['gc'].startswith('M') else ('',):
            ranges = result.setdefault(names[values['sc']] + name, [])
            first_code, last_code = int(first, 16), int(last or first, 16)
            if ranges and ranges[-1][1] == first_code - 1:
                ranges[-1][1] = last_code
            else:
                ranges.append([first_code, last_code])
    return result


TARGET.mkdir(parents=True, exist_ok=True)
FILES = items((ICU / 'common/icudtl.dat').read_bytes())
for name, target in RULES.items():
    (TARGET / (target + '.rules')).write_bytes(rules(FILES['icudt78l/brkitr/' + name + '.brk']))
for name, target in DICTIONARIES.items():
    (TARGET / (target + '.dict')).write_bytes(dictionary(ICU / 'source/data/brkitr/dictionaries' / (name + '.txt')))
for name, ranges in sets().items():
    print(name, ', '.join('0x%04X, 0x%04X' % tuple(entry) for entry in ranges))
