"""Generate the directions of the scripts in CLDR 48; no runtime library or network dependency.

Usage: python3 scripts/python/generate_script_data.py <directory of ICU>
Source: the ICU 78 sources that V8 uses, whose revision is in icu/README.md, such as ../google/v8/third_party/icu
Data license: Unicode-3.0 (see LICENSE-UNICODE).

ICU has the script metadata of CLDR in its source code. Scripts that are not in Unicode are not there.
Run spotlessApply afterwards.
"""
import re

from icu_resources import ICU, TARGET, header, quote

# Characters of several scripts, characters that take the script of the ones before them, and those without a script.
UNKNOWN = {'Zinh', 'Zyyy', 'Zzzz'}
# Forms of a script with a code of their own, which Unicode does not tell from the script.
FORMS = {'Aran': 'Arab', 'Cyrs': 'Cyrl', 'Geok': 'Geor', 'Hrkt': 'Hira', 'Latf': 'Latn', 'Latg': 'Latn', 'Syre': 'Syrc',
         'Syrj': 'Syrc', 'Syrn': 'Syrc'}


def main():
    source = (ICU / 'source/common/uscript_props.cpp').read_text(encoding='utf-8')
    scripts = {script: 'RTL' in properties.split(' | ') for properties, script in re.findall(
        r'^    (0x[^,/]*),  // (\w{4})$', source.partition('SCRIPT_PROPS[] = {')[2], re.M)}
    assert UNKNOWN < scripts.keys() and not FORMS.keys() & scripts.keys()
    scripts.update({form: scripts[script] for form, script in FORMS.items()})

    def constant(comment, name, direction):
        return '    /** ' + comment + ' */\n    static final String ' + name + ' = ' + quote(' '.join(
            sorted(script for script in scripts.keys() - UNKNOWN if scripts[script] == direction))) + ';\n'

    (TARGET / 'ScriptData.java').write_text(
        header('com.caoccao.qjs4j.core.intl', 'generate_script_data.py') + 'final class ScriptData {\n'
        + constant('The scripts whose lines begin on the left.', 'LEFT_TO_RIGHT', False)
        + constant('The scripts whose lines begin on the right.', 'RIGHT_TO_LEFT', True)
        + '\n    private ScriptData() {\n    }\n}\n', encoding='utf-8')
    print(len(scripts) - len(UNKNOWN), 'scripts,', sum(scripts.values()), 'from right to left')


main()
