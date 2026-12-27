"""Generate the collation data of CLDR 48; no runtime library or network dependency.

Usage: python3 scripts/python/generate_collation_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

The root collation comes from FractionalUCA.txt. The rules of the languages are applied to it here, in the way of ICU's
CollationBuilder, so that the engine only reads weights. Like V8, Han characters are in the order of their code points
unless a language orders them, and the collations big5han, gb2312 and, for Chinese, unihan are left out.

Between two root weights there is room for the weights that a language adds: 65,535 primary weights, 127 secondary ones,
or 2,047 after the common one because Korean adds so many, and 255 tertiary ones. The upper two of the 16 bits of a
tertiary weight are for the case: 0 for lower, 1 for mixed and 2 for upper case.
Run spotlessApply afterwards.
"""
from bisect import bisect_left, insort
import re

from icu_resources import DATA, ROOT, chain, constant, dependencies, header, load

TARGET = ROOT / 'src/main/java/com/caoccao/qjs4j/core/intl/collation'
DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-'
COMMON, BEFORE, CASE = 0x0500, 0x0100, 0xC000
PRIMARY, SECONDARY, TERTIARY, QUATERNARY, IDENTICAL = range(5)
UNASSIGNED = 'unassigned'
KINDS = {'dictionary': 'dict', 'phonebook': 'phonebk', 'traditional': 'trad'}
LEFT_OUT = {('zh', 'unihan')}


# Characters

NFD, COMBINING, NUMBERS = {}, {}, []
for line in (DATA / 'unidata/UnicodeData.txt').read_text().splitlines():
    code, name, category, combining, _, decomposition, _, digit = line.split(';')[:8]
    code = int(code, 16)
    if combining != '0':
        COMBINING[code] = int(combining)
    if decomposition and not decomposition.startswith('<'):
        NFD[code] = [int(part, 16) for part in decomposition.split()]
    if category == 'Nd' and digit == '0':
        NUMBERS.append(code)


def decompose(code):
    if 0xAC00 <= code < 0xAC00 + 11172:
        code -= 0xAC00
        return [0x1100 + code // 588, 0x1161 + code % 588 // 28] + ([0x11A7 + code % 28] if code % 28 else [])
    return [part for piece in NFD[code] for part in decompose(piece)] if code in NFD else [code]


def nfd(text):
    """The canonical decomposition of a text as code points, with the version of Unicode that the weights are for."""
    result = [part for char in text for part in decompose(ord(char))]
    for index in range(1, len(result)):
        while index and 0 < COMBINING.get(result[index], 0) < COMBINING.get(result[index - 1], 0):
            result[index - 1], result[index] = result[index], result[index - 1]
            index -= 1
    return tuple(result)


# The root collation. A collation element is a list of primary, secondary and tertiary weight as in ICU, but a primary
# weight is a pair of the number of the root weight and the place after it.

def read_root():
    """The collation elements by the code points before and in a text, the order of Han characters and the groups."""
    entries, han, scripts = [], [], []
    for line in (DATA / 'unidata/FractionalUCA.txt').read_text(encoding='utf-8').splitlines():
        if line.startswith('[Unified_Ideograph '):
            for part in line[19:-1].split():
                first, _, last = part.partition('..')
                han.append((int(first, 16), int(last or first, 16)))
        found = re.match(r'([0-9A-F |]+);\s*((?:\[[^]]*])+)(?:\s*#\s*(.*))?', line)
        if found:
            before, _, text = found[1].rpartition('|')
            elements = [[part.strip() for part in (element + ',,').split(',')[:3]]
                        for element in re.findall(r'\[([^]]*)]', found[2])]
            text = tuple(int(part, 16) for part in text.split())
            if text[0] == 0xFDD1 or text[0] == 0xFDD0 and 'REORDER_RESERVED' in (found[3] or ''):
                scripts.append((elements[0][0], text[1], found[3]))
            if text == (0xFDD0, 0x34):
                numeric = elements[0][0]
            # The rules refer to the start of a group as U+FDD1 and a character of it. Weights after U+FDD0 are not for texts.
            if text[0] == 0xFDD0:
                BOUNDARIES.append(elements[0])
            elif text != (0xFDD1, 0xFDD0):
                entries.append((tuple(int(part, 16) for part in before.split()), text, elements))
    return entries, han, scripts, numeric


BOUNDARIES = []
ENTRIES, HAN_RANGES, SCRIPTS, NUMERIC = read_root()


def fraction(weight):
    return bytes(int(part, 16) for part in weight.split())


# The numbers of the primary weights: 0 is for ignorable characters, 1 for U+FFFE, which is before everything else.
used = {fraction(element[0]) for element in BOUNDARIES + [element for entry in ENTRIES for element in entry[2]]
        if not element[0].startswith('U+')}
used.discard(b'')
low = sorted(weight for weight in used if weight[0] < 0xE0)
HAN_COUNT = sum(last - first + 1 for first, last in HAN_RANGES)
PRIMARIES = {weight: index + 1 for index, weight in enumerate(low)}
HAN_PRIMARY = len(low) + 1
UNASSIGNED_PRIMARY = HAN_PRIMARY + (HAN_COUNT + 0xFFFF >> 16)
TRAILING_PRIMARY = UNASSIGNED_PRIMARY + 0x11
PRIMARIES.update((weight, TRAILING_PRIMARY + index)
                 for index, weight in enumerate(sorted(weight for weight in used if weight[0] >= 0xE5)))
assert max(PRIMARIES.values()) <= 0xFFFF and PRIMARIES[b'\2'] == 1


def is_han(code):
    return any(first <= code <= last for first, last in HAN_RANGES)


def han_order(code):
    order = 0
    for first, last in HAN_RANGES:
        if first <= code <= last:
            return order + code - first
        order += last - first + 1
    raise ValueError(code)


def implicit(code):
    order = (HAN_PRIMARY << 16) + han_order(code) if is_han(code) else (UNASSIGNED_PRIMARY << 16) + code
    return [divmod(order, 0x10000), COMMON, COMMON]


def weight16(text):
    return int.from_bytes(fraction(text).ljust(2, b'\0'), 'big') if text else 0


def root_element(element):
    primary, secondary, tertiary = element
    if primary.startswith('U+'):
        return [implicit(int(primary[2:], 16))[0], weight16(secondary) or COMMON, weight16(tertiary) or COMMON]
    return [(PRIMARIES[fraction(primary)], 0) if primary else (0, 0), weight16(secondary), weight16(tertiary)]


ROOT_MAP = {}
for before, text, elements in ENTRIES:
    if any(nfd(chr(code)) != (code,) for code in text):
        # Texts are decomposed before they are compared.
        continue
    ROOT_MAP.setdefault(text[0], {})[before, text[1:]] = [element for element in map(root_element, elements)
                                                          if element != [(0, 0), 0, 0]]
for code, contexts in ROOT_MAP.items():
    contexts.setdefault(((), ()), [implicit(code)])
ROOT_ELEMENTS = {}
for primary, secondary, tertiary in [root_element(element) for element in BOUNDARIES] \
        + [element for contexts in ROOT_MAP.values() for elements in contexts.values() for element in elements]:
    ROOT_ELEMENTS.setdefault(primary[0], set()).add((secondary, tertiary & ~CASE))
ROOT_ELEMENTS = {primary: sorted(weights) for primary, weights in ROOT_ELEMENTS.items()}
SECONDARY_ELEMENTS = [weights for weights in ROOT_ELEMENTS[0] if weights[0]]
TERTIARY_ELEMENT = max(tertiary for secondary, tertiary in ROOT_ELEMENTS[0] if not secondary)
VARIABLE_TOP = max(index for weight, index in PRIMARIES.items() if weight[0] <= 0x0B)
FIRST_HAN = next(PRIMARIES[fraction(primary)] for primary, sample, _ in SCRIPTS if sample == 0x5B57)
# The gaps below the first secondary and the first tertiary element, where the weights of an ignorable begin.
SECONDARY_GAP, TERTIARY_GAP = 0x8000, 0x3C00
SECONDARIES = sorted({secondary for weights in ROOT_ELEMENTS.values() for secondary, _ in weights}
                     | {BEFORE, SECONDARY_GAP} - {0})
TERTIARIES = sorted({tertiary for weights in ROOT_ELEMENTS.values() for _, tertiary in weights}
                    | {BEFORE, TERTIARY_GAP} - {0})
SECONDARIES = {weight: (index + 1) * 128 + (1920 if weight > COMMON else 0)
               for index, weight in enumerate(weight for weight in SECONDARIES if weight)}
TERTIARIES = {weight: (index + 1) * 256 for index, weight in enumerate(weight for weight in TERTIARIES if weight)}
assert max(SECONDARIES.values()) < 0xFF80 and max(TERTIARIES.values()) < 0x3F00


# The rules of the languages

class Node:
    """A place in the order: a root weight, or one that the rules add. The first of a list is a root primary weight."""

    def __init__(self, strength, weight=None):
        self.strength, self.weight, self.tailored = strength, weight, weight is None
        self.previous = self.next = self.element = None
        self.before = set()


class Added:
    """A collation element with a place in the order whose weights are not known yet."""

    def __init__(self, node, strength, case=0):
        self.node, self.strength, self.case = node, strength, case


def strength_of(element):
    if isinstance(element, Added):
        return element.strength
    primary, secondary, tertiary = element
    return PRIMARY if primary[0] else SECONDARY if secondary else TERTIARY if tertiary else IDENTICAL


class Builder:
    """Applies rules to the root collation, as CollationBuilder of ICU does."""

    def __init__(self):
        self.map, self.lists, self.order, self.settings, self.elements = {}, {}, [], {}, []

    def contexts(self, code):
        return self.map[code] if code in self.map else ROOT_MAP.get(code, {})

    def own_contexts(self, code):
        if code not in self.map:
            self.map[code] = dict(ROOT_MAP.get(code) or {((), ()): [implicit(code)]})
        return self.map[code]

    def find(self, before, text):
        """The collation elements of a decomposed text after another one."""
        return elements_of(self.contexts, before, text)

    # The order

    def primary_node(self, primary):
        if primary not in self.lists:
            self.lists[primary] = Node(PRIMARY, primary)
            insort(self.order, primary)
        return self.lists[primary]

    @staticmethod
    def insert(node, previous, following):
        node.previous, node.next, previous.next = previous, following, node
        if following:
            following.previous = node
        return node

    @staticmethod
    def common(node, strength):
        """The node with the common weight of a level, which only exists if there is one before it."""
        if node.strength >= strength or strength not in node.before:
            return node
        node = node.next
        while node.tailored or node.strength > strength or node.weight < COMMON:
            node = node.next
        return node

    def weak_node(self, node, weight, level):
        if weight == COMMON:
            return self.common(node, level)
        if weight and weight < COMMON and level not in node.before:
            common = Node(level, COMMON)
            if level == SECONDARY and TERTIARY in node.before:
                node.before.remove(TERTIARY)
                common.before.add(TERTIARY)
            node.before.add(level)
            following = node.next
            below = self.insert(Node(level, weight), node, following)
            self.insert(common, below, following)
            return below
        following = node.next
        while following:
            if following.strength < level:
                break
            if following.strength == level and not following.tailored:
                if following.weight == weight:
                    return following
                if following.weight > weight:
                    break
            node, following = following, following.next
        return self.insert(Node(level, weight), node, following)

    def root_node(self, element, strength):
        node = self.primary_node(element[0])
        if strength >= SECONDARY:
            node = self.weak_node(node, element[1], SECONDARY)
            if strength >= TERTIARY:
                node = self.weak_node(node, element[2] & ~CASE, TERTIARY)
        return node

    def node(self, strength):
        """The node of the last collation element that is not weaker, without the weaker ones after it."""
        while self.elements and strength_of(self.elements[-1]) > strength:
            self.elements.pop()
        if not self.elements:
            self.elements = [[(0, 0), 0, 0]]
        last = self.elements[-1]
        return last.node if isinstance(last, Added) else self.root_node(last, strength)

    def special(self, position):
        """The collation element of a position such as [last regular]."""
        if position in ('first tertiary ignorable', 'last tertiary ignorable'):
            return [(0, 0), 0, 0]
        first, strength, boundary = position.startswith('first'), PRIMARY, False
        name = position.split(' ', 1)[1]
        if name == 'primary ignorable':
            strength = SECONDARY
            if first:
                node = self.root_node([(0, 0), 0, 0], SECONDARY).next
                while node and node.strength > SECONDARY:
                    node = node.next
                if node and node.strength == SECONDARY and node.tailored:
                    return Added(node.next.next if TERTIARY in node.before else node, SECONDARY)
            element = [(0, 0), *SECONDARY_ELEMENTS[0 if first else -1]]
        elif position == 'last secondary ignorable':
            element, strength = [(0, 0), 0, TERTIARY_ELEMENT], TERTIARY
        elif name == 'variable':
            element = [(2 if first else VARIABLE_TOP, 0), COMMON, COMMON]
            boundary = first
        elif name == 'regular':
            element = [(VARIABLE_TOP + 1 if first else FIRST_HAN, 0), COMMON, COMMON]
            boundary = first
        elif position == 'first implicit':
            element = implicit(0x4E00)
        else:
            raise ValueError(position)
        node = self.root_node(element, strength)
        if first:
            if not node.before and boundary:
                # The first weight of a group stands for no character.
                if node.next:
                    node = node.next
                    element = Added(node, strength)
                else:
                    element = [(element[0][0] + 1, 0), COMMON, COMMON]
                    node = self.root_node(element, PRIMARY)
            if node.before:
                for level in (SECONDARY, TERTIARY):
                    if level in node.before:
                        node = node.next.next
                element = Added(node, strength)
        else:
            while node.next and node.next.strength >= strength:
                node = node.next
            if node.tailored:
                element = Added(node, strength)
        return element

    @staticmethod
    def weight_before(node, level):
        """The root weight before that of a node, or the lowest one if the node is not for root weights."""
        tertiary = node.weight if node.strength == TERTIARY else COMMON
        while node.strength > SECONDARY:
            node = node.previous
        if node.tailored:
            return BEFORE
        secondary = node.weight if node.strength == SECONDARY else COMMON
        while node.strength > PRIMARY:
            node = node.previous
        if node.tailored:
            return BEFORE
        weights = ROOT_ELEMENTS.get(node.weight[0], [(COMMON, COMMON)])
        if level == SECONDARY:
            below = [weight for weight, _ in weights if weight < secondary]
            return max(below, default=BEFORE if node.weight[0] else 0) if secondary <= COMMON or not node.weight[0] \
                else max(below + [COMMON])
        below = [weight for second, weight in weights if second == secondary and weight < tertiary]
        return max(below + ([COMMON] if tertiary > COMMON and node.weight[0] else []),
                   default=BEFORE if secondary else 0)

    def reset(self, strength, position, special):
        self.elements = [self.special(position)] if special else self.find((), nfd(position))
        if strength == IDENTICAL:
            return
        node = self.node(strength)
        while node.strength > strength:
            node = node.previous
        if node.strength == strength and node.tailored:
            node = node.previous
        elif strength == PRIMARY:
            primary = node.weight
            assert primary[0] > 2 and primary[1] == 0
            node = self.primary_node((primary[0] - 1, 0))
            while node.next:
                node = node.next
        else:
            node = self.common(node, SECONDARY)
            if strength >= TERTIARY:
                node = self.common(node, TERTIARY)
            weight = self.weight_before(node, strength)
            if node.strength == strength:
                previous = first = node.previous
                while previous.strength >= strength and (previous.strength > strength or previous.tailored):
                    previous = previous.previous
                if (COMMON if previous.strength < strength else previous.weight) == weight:
                    node = first
                else:
                    node = self.insert(Node(strength, weight), first, node)
            else:
                node = self.weak_node(node, weight, strength)
            strength = strength_of(self.elements[-1])
        self.elements[-1] = Added(node, strength)

    def set_case(self, text):
        """The case of what the rules order, which is that of the characters in the root collation."""
        primaries = sum(1 for element in self.elements if strength_of(element) == PRIMARY)
        cases = [element[2] & CASE for element in elements_of(lambda code: ROOT_MAP.get(code, {}), (), text)
                 if element[0][0]] if primaries else []
        if len(cases) > primaries:
            rest = cases[primaries - 1:]
            cases[primaries - 1:] = [rest[0] if len(set(rest)) == 1 else 0x4000]
        cases += [0] * (primaries - len(cases))
        for index, element in enumerate(self.elements):
            strength = strength_of(element)
            case = cases.pop(0) if strength == PRIMARY else 0x8000 if strength == TERTIARY else 0
            if isinstance(element, Added):
                self.elements[index] = Added(element.node, element.strength, case)
            else:
                self.elements[index] = [element[0], element[1], element[2] & ~CASE | case]

    def relation(self, strength, before, text, extension):
        before, text = nfd(before), nfd(text)
        if strength == QUATERNARY:
            # V8 never compares more than the tertiary level.
            strength = IDENTICAL
        if strength != IDENTICAL:
            node = self.node(strength)
            last = self.elements[-1]
            for level in (SECONDARY, TERTIARY):
                if strength >= level:
                    node = self.common(node, level)
            while node.next and node.next.strength > strength:
                node = node.next
            node = self.insert(Node(strength), node, node.next)
            self.elements[-1] = Added(node, min(strength, strength_of(last)))
        self.set_case(text)
        self.own_contexts(text[0])[before, text[1:]] = \
            self.elements + (self.find((), nfd(extension)) if extension else [])

    def suppress(self, characters):
        for code in characters:
            if any(key != ((), ()) for key in self.contexts(code)):
                self.map[code] = {((), ()): self.contexts(code)[(), ()]}

    def weights(self):
        """Give every node its weights."""
        for number in self.order:
            node = self.lists[number]
            primary = node.weight
            secondary = tertiary = (COMMON if primary[0] else 0, 0)
            while node.next:
                node = node.next
                if node.strength == PRIMARY:
                    primary = primary[0], primary[1] + 1
                    secondary = tertiary = COMMON, 0
                elif node.strength == SECONDARY:
                    secondary = (secondary[0] or SECONDARY_GAP, secondary[1] + 1) if node.tailored \
                        else (node.weight, 0)
                    tertiary = COMMON if secondary[0] else 0, 0
                else:
                    tertiary = (tertiary[0] or TERTIARY_GAP, tertiary[1] + 1) if node.tailored else (node.weight, 0)
                node.element = primary, secondary, tertiary

    def result(self):
        """The contexts of the characters that the rules change, with weights as the engine compares them."""
        self.weights()
        return {code: {key: [final(element) for element in elements] for key, elements in contexts.items()}
                for code, contexts in self.map.items()}


def final(element):
    if isinstance(element, Added):
        primary, secondary, tertiary = element.node.element
        case = element.case
        # A place may be found by a stronger element than the one it is for.
        if element.strength > PRIMARY:
            assert primary == (0, 0), element.strength
    else:
        primary, secondary, tertiary = element[0], (element[1], 0), (element[2] & ~CASE, 0)
        case = element[2] & CASE
    assert primary[1] < 65536 and secondary[1] < (2048 if secondary[0] == COMMON else 128) and tertiary[1] < 256
    return ((primary[0] << 16) + primary[1],
            SECONDARIES[secondary[0]] + secondary[1] if secondary[0] else 0,
            TERTIARIES[tertiary[0]] + tertiary[1] + case if tertiary[0] else 0)


def elements_of(contexts_of, before, text):
    """The collation elements of a decomposed text: the longest match with the longest text before it, which marks that
    are not blocked may continue."""
    text, result, start = list(text), [], 0
    while start < len(text):
        contexts = contexts_of(text[start])
        if not contexts:
            result.append(implicit(text[start]))
            start += 1
            continue
        preceding = tuple(before) + tuple(text[:start])
        prefix = max((key[0] for key in contexts if not key[0] or preceding[-len(key[0]):] == key[0]), key=len)
        while (prefix, ()) not in contexts and prefix:
            prefix = prefix[1:]
        suffixes = {key[1] for key in contexts if key[0] == prefix}
        end = max(start + 1 + len(suffix) for suffix in suffixes
                  if tuple(text[start + 1:start + 1 + len(suffix)]) == suffix)
        suffix = tuple(text[start + 1:end])
        index, blocked = end, 0
        while index < len(text) and COMBINING.get(text[index]):
            combining = COMBINING[text[index]]
            if blocked < combining and suffix + (text[index],) in suffixes and (blocked or index == end):
                suffix += text.pop(index),
            else:
                blocked = combining
                index += 1
        result += contexts[prefix, suffix]
        start = end
    return result


class Rules:
    """Reads the rules of a collation, whose syntax is in part 5 of LDML."""
    SPACE = ' \t\n\r\u0085\u200e\u200f\u2028\u2029'

    def __init__(self, builder, locale, kind):
        self.builder, self.text, self.position = builder, rules(locale, kind), 0
        self.parse()

    def skip(self):
        while self.position < len(self.text) and self.text[self.position] in self.SPACE:
            self.position += 1
        if self.text.startswith('#', self.position):
            self.position = (self.text + '\n').index('\n', self.position)
            self.skip()

    def string(self):
        self.skip()
        result = ''
        while self.position < len(self.text):
            char = self.text[self.position]
            if char == "'":
                end = self.position + 1
                if self.text.startswith("'", end):
                    result += "'"
                    end += 1
                else:
                    while self.text[end] != "'" or self.text.startswith("''", end):
                        end += self.text.startswith("''", end)
                        result += self.text[end]
                        end += 1
                    end += 1
                self.position = end
            elif char == '\\':
                result += self.text[self.position + 1]
                self.position += 2
            elif char in self.SPACE or char < '\x7f' and not char.isalnum():
                break
            else:
                result += char
                self.position += 1
        self.skip()
        return result

    def bracket(self):
        depth, start = 0, self.position
        while True:
            depth += {'[': 1, ']': -1}.get(self.text[self.position], 0)
            self.position += 1
            if not depth:
                return self.text[start + 1:self.position - 1]

    def parse(self):
        self.skip()
        while self.position < len(self.text):
            if self.text[self.position] == '[':
                self.setting(self.bracket())
            else:
                assert self.text[self.position] == '&', self.text[self.position:self.position + 40]
                self.position += 1
                self.chain()
            self.skip()

    def setting(self, text):
        name, _, value = text.partition(' ')
        if name == 'import':
            parts = re.fullmatch(r'([a-z]+)(?:-u-co-(.+))?', value)
            Rules(self.builder, 'root' if parts[1] == 'und' else parts[1], parts[2] or 'standard')
        elif name == 'suppressContractions':
            self.builder.suppress(character_set(value))
        elif name in ('reorder', 'backwards', 'caseFirst', 'alternate'):
            self.builder.settings[name] = value
        else:
            assert name in ('normalization', 'optimize') or text == 'strength 3', text

    def chain(self):
        self.skip()
        strength, special = IDENTICAL, False
        if self.text.startswith('[before ', self.position):
            strength = int(self.bracket()[-1]) - 1
            self.skip()
        if self.text.startswith('[', self.position):
            position, special = self.bracket(), True
        else:
            position = self.string()
        self.builder.reset(strength, position, special)
        self.skip()
        while operator := re.compile(r'(<{1,4}|=)(\*?)').match(self.text, self.position):
            self.position = operator.end()
            strength = IDENTICAL if operator[1] == '=' else len(operator[1]) - 1
            text = self.string()
            if operator[2]:
                characters = list(text)
                while self.text.startswith('-', self.position):
                    self.position += 1
                    text = self.string()
                    characters += map(chr, range(ord(characters[-1]) + 1, ord(text[0]) + 1))
                    characters += text[1:]
                for char in characters:
                    self.builder.relation(strength, '', char, '')
            else:
                before = extension = ''
                if self.text.startswith('|', self.position):
                    self.position += 1
                    before, text = text, self.string()
                if self.text.startswith('/', self.position):
                    self.position += 1
                    extension = self.string()
                self.builder.relation(strength, before, text, extension)


def character_set(text):
    result = set()
    for first, last in re.findall(r'(\\u[0-9A-F]{4}|[^\s\\-])(?:-(\\u[0-9A-F]{4}|[^\s\\-]))?', text.strip('[]')):
        first, last = (int(part[2:], 16) if part.startswith('\\') else ord(part) for part in (first, last or first))
        result.update(range(first, last + 1))
    return result


def types(locale):
    return load('coll', locale).get('collations') or {}


def rules(locale, kind):
    kind = {value: key for key, value in KINDS.items()}.get(kind, kind)
    for name in chain('coll', locale):
        if kind in types(name):
            text = types(name)[kind].get('Sequence', '')
            return (''.join(text) if isinstance(text, list) else text).replace('\\\\', '\\')
    raise KeyError(locale, kind)


def groups():
    """The groups of characters that can be reordered: the names of their scripts, and the first primary weight."""
    names = {'space': 'space', 'punctuation': 'punct', 'symbol': 'symbol', 'currency': 'currency', 'digit': 'digit'}
    codes = {}
    for line in (DATA / 'unidata/ppucd.txt').read_text(encoding='utf-8').splitlines():
        found = re.match(r'(block|cp);([0-9A-F]+)(?:\.\.([0-9A-F]+))?;.*?(?:;sc=(\w+))', line)
        if found:
            codes[int(found[2], 16), int(found[3] or found[2], 16), found[1]] = found[4]
    result = []
    for primary, sample, comment in SCRIPTS:
        label = (comment or '').split(' first primary')[0].lower()
        script = names.get(label)
        if primary == 'E4':
            script = UNASSIGNED
        elif script is None and 'reserved' not in label:
            script = next((name for (first, last, kind), name in codes.items()
                           if kind == 'cp' and first <= sample <= last), None) \
                or next((name for (first, last, kind), name in codes.items() if first <= sample <= last), '?')
        result.append((script or '-', UNASSIGNED_PRIMARY if primary == 'E4' else PRIMARIES[fraction(primary)]))
    return result


# Output

def number(value):
    """A number in digits of five bits, the lowest first; the sixth bit says that another one follows."""
    text = ''
    while value > 31:
        text += DIGITS[value & 31 | 32]
        value >>= 5
    return text + DIGITS[value]


def signed(value):
    return number(value << 1 if value >= 0 else -value << 1 | 1)


def encode(contexts):
    """Characters in their order, and then the texts that have contexts or several collation elements.

    Characters begin with the number of times that the next step applies to consecutive ones. The step is 0 for the
    weights of the character before, 1 for another tertiary weight, 2 for another secondary and tertiary weight and 3 for
    another primary weight with the common other ones, which is followed by the difference where that is not 1.
    """
    common = SECONDARIES[COMMON], TERTIARIES[COMMON]
    single = sorted((elements[0], code) for code, texts in contexts.items() for key, elements in texts.items()
                    if key == ((), ()) and len(elements) == 1 and len(texts) == 1)
    steps, last, previous = [], (0, *common), -1
    for weights, code in single:
        if weights == last:
            step = '0'
        elif weights[:2] == last[:2]:
            step = '1' + number(weights[2])
        elif weights[0] == last[0]:
            step = '2' + number(weights[1]) + number(weights[2])
        else:
            step = '3' + number(weights[0] - last[0])
            if weights[1:] != common:
                steps.append([0, step, 0])
                step = '2' + number(weights[1]) + number(weights[2])
        if steps and steps[-1][1] == step and code == previous + 1 and steps[-1][0]:
            steps[-1][0] += 1
        else:
            steps.append([1, step, code - previous])
        last, previous = weights, code
    text = []
    for count, step, difference in steps:
        text.append(number(count << 2 | int(step[0])) + step[1:] + (signed(difference) if count else ''))
    text.append(number(0))
    previous, primary = 0, 0
    for code, texts in sorted(contexts.items()):
        if len(texts) == 1 and len(next(iter(texts.values()))) == 1 and ((), ()) in texts:
            continue
        for (before, after), elements in sorted(texts.items()):
            line = number(len(before) + 1) + signed(code - previous) + number(len(after)) + number(len(elements))
            line += ''.join(number(part) for part in before + after)
            for weights in elements:
                line += signed(weights[0] - primary) + number(weights[1]) + number(weights[2])
                primary = weights[0]
            text.append(line)
            previous = code
    text.append(number(0))
    return ''.join(text)


def canonical():
    """The canonical combining classes, and the canonical decompositions of single characters."""
    runs = []
    for code, combining in sorted(COMBINING.items()):
        if runs and runs[-1][0] + runs[-1][1] == code and runs[-1][2] == combining:
            runs[-1][1] += 1
        else:
            runs.append([code, 1, combining])
    text, previous = '', 0
    for code, count, combining in runs:
        text += number(code - previous) + number(count) + number(combining)
        previous = code + count
    text += number(0) + number(0)
    previous = 0
    for code in sorted(NFD):
        parts = decompose(code)
        text += number(code - previous) + number(len(parts)) + ''.join(signed(part - code) for part in parts)
        previous = code
    return text + number(0) + number(0)


def split(text):
    """The parts of a text, because a class cannot have a string of more than 65,535 bytes."""
    return [text[start:start + 60000] for start in range(0, len(text), 60000)]


def lines(name, comment, text):
    return constant(comment, name, split(text))


def collations():
    """The locales with their collations, as the name of a type and the index of its data, and the data."""
    data, names, own = [], [], {}
    excluded = {'big5han', 'gb2312'}
    deps = dependencies('coll')
    for path in sorted((DATA / 'coll').glob('*.txt')):
        locale = path.stem
        if locale.count('__') or locale.endswith('_') or locale.endswith('POSIX') or '%%ALIAS' in load('coll', locale):
            continue
        fields = []
        for kind, table in sorted(types(locale).items()):
            if kind == 'default':
                fields.append('default=' + table)
            elif not kind.startswith('private') and (locale, kind) not in LEFT_OUT and kind not in excluded:
                builder = Builder()
                Rules(builder, locale, kind)
                settings = ' '.join(key + ':' + value.replace(' ', ',')
                                    for key, value in sorted(builder.settings.items()))
                text = settings, encode(builder.result())
                if text not in own:
                    own[text] = len(data)
                    data.append(text)
                fields.append(KINDS.get(kind, kind) + '=' + str(own[text]))
        if fields:
            names.append('\t'.join([locale] + fields))
    parents = {**deps['aliases'], **deps['parents']}
    return names, data, [child + ' ' + parent for child, parent in sorted(parents.items())]


def group_lines():
    return [name + ' ' + str(primary) for name, primary in groups()]


def main():
    TARGET.mkdir(exist_ok=True)
    names, data, parents = collations()
    root = encode({code: {key: [final(element) for element in elements] for key, elements in contexts.items()}
                   for code, contexts in ROOT_MAP.items()})
    head = header('com.caoccao.qjs4j.core.intl.collation', 'generate_collation_data.py')
    content = head + 'final class CollationData {\n' + '\n'.join([
        lines('CANONICAL', 'The canonical combining classes and decompositions; see {@link CanonicalOrder}.',
              canonical()),
        '    /** The collation elements that the rules of languages change, by the index in {@link #LOCALES}. */\n'
        '    static final String[][] COLLATIONS = {\n' + ',\n'.join(
            '            {' + ', '.join('"' + part + '"' for part in [settings] + split(text)) + '}'
            for settings, text in data) + '};\n',
        '    /** The secondary weight that most characters have. */\n'
        '    static final int COMMON_SECONDARY = 0x%X;\n' % SECONDARIES[COMMON],
        '    /** The tertiary weight that most characters have. */\n'
        '    static final int COMMON_TERTIARY = 0x%X;\n' % TERTIARIES[COMMON],
        constant('The groups of characters that can be reordered, with their first primary weight.', 'GROUPS',
                 group_lines()),
        '    /** The ranges of Han characters, in their order. */\n    static final int[] HAN = {'
        + ', '.join('0x%X, 0x%X' % pair for pair in HAN_RANGES) + '};\n',
        '    /** The primary weight of the first Han character. */\n'
        '    static final int HAN_PRIMARY = 0x%X;\n' % (HAN_PRIMARY << 16),
        constant('The locales with their default collation, and the index of the data of each collation.', 'LOCALES',
                 names),
        '    /** The code points of the digits zero. */\n    static final int[] NUMBERS = {'
        + ', '.join('0x%X' % code for code in NUMBERS) + '};\n',
        '    /** The primary weight of numbers. */\n'
        '    static final int NUMERIC_PRIMARY = 0x%X;\n' % (PRIMARIES[fraction(NUMERIC)] << 16),
        constant('The locales that inherit from one that their name does not begin with.', 'PARENTS', parents),
        lines('ROOT', 'The collation elements of the root collation; see {@link CollationTable}.', root),
        '    /** The primary weight of the first code point without a character. */\n'
        '    static final int UNASSIGNED_PRIMARY = 0x%X;\n' % (UNASSIGNED_PRIMARY << 16),
        '    /** The last primary weight of spaces and punctuation. */\n'
        '    static final int VARIABLE_TOP = 0x%X;\n' % (VARIABLE_TOP << 16 | 0xFFFF),
    ]) + '\n    private CollationData() {\n    }\n}\n'
    (TARGET / 'CollationData.java').write_text(content, encoding='utf-8')
    print('root', len(root), 'collations', len(data), 'text', sum(len(text) for _, text in data))


if __name__ == '__main__':
    main()
