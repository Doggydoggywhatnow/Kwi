#!/usr/bin/env python3
"""Transliterate Go Map!!'s generated iD Theme.swift into Kotlin (ThemeMatch.kt)."""
import re, sys
src = open(sys.argv[1]).read()
start = src.index('let r = RenderInfo(')
end = src.index('return r', start)
body = src[start:end]
lines = body.split('\n')
out = []
cond = None
for line in lines:
    s = line.strip()
    if cond is not None:
        if s == '{':
            out.append('        if (' + cond + ') {')
            cond = None
        elif s.endswith(' {'):
            out.append('        if (' + cond + ' ' + s[:-2] + ') {')
            cond = None
        else:
            cond += ' ' + s
        continue
    if s.startswith('if '):
        rest = s[3:]
        if rest.endswith(' {'):
            out.append('        if (' + rest[:-2] + ') {')
        else:
            cond = rest
        continue
    out.append('    ' + line.replace('\t', '    '))
text = '\n'.join(out)
text = re.sub(r'DynamicColor\(red: ([\d.]+), green: ([\d.]+), blue: ([\d.]+), alpha: ([\d.]+)\)', r'DynamicColor(\1, \2, \3, \4)', text)
text = re.sub(r'= \.(butt|round|square)\b', r'= LineCap.\1', text)
def arr(m):
    nums = [n.strip() for n in m.group(1).split(',')]
    nums = [n if '.' in n else n + '.0' for n in nums]
    return '= listOf(' + ', '.join(nums) + ')'
text = re.sub(r'= \[([\d., ]+)\]', arr, text)
text = re.sub(r'\bnil\b', 'null', text)
text = text.replace('let r = RenderInfo(key: primary ?? "", value: primaryValue)', 'val r = RenderInfo(key = primary ?: "", value = primaryValue)')
header = '''// Generated from src/Shared/EditorLayer/iD/Theme.swift by tools/convert_theme.py.
// Copyright (c) 2017, iD Contributors (ISC license)

package app.kwi.editor

@Suppress("KotlinConstantConditions", "SENSELESS_COMPARISON")
internal object ThemeMatch {
    private fun has(tags: Map<String, String>, key: String): Boolean {
        val value = tags[key]
        return value != null && value != "no"
    }

    fun match(primary: String?, primaryValue: String?, status: String?, surface: String?, tags: Map<String, String>): RenderInfo {
'''
footer = '''        return r
    }
}
'''
open(sys.argv[2], 'w').write(header + text.rstrip() + '\n' + footer)
