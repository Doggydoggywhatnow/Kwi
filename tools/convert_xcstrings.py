#!/usr/bin/env python3
"""
Convert Go Map!! .xcstrings localization catalogs into per-language JSON tables
used by Kwi (app/src/main/assets/l10n/<lang>.json).

Each table maps the English source string to its translation, mirroring how
NSLocalizedString() looks strings up by their English key. Storyboard catalogs
are keyed by object id, so the English text is recovered from the comment.
Plural variations are flattened to their "one"/"other" forms.

Usage: tools/convert_xcstrings.py src app/src/main/assets/l10n
"""
import json, os, re, sys

src_root, out_dir = sys.argv[1], sys.argv[2]

def flatten(loc):
    """Return (other, one) strings for a localization entry."""
    if 'stringUnit' in loc:
        v = loc['stringUnit'].get('value')
        return v, None
    if 'variations' in loc:
        pl = loc['variations'].get('plural') or {}
        other = pl.get('other', {}).get('stringUnit', {}).get('value')
        one = pl.get('one', {}).get('stringUnit', {}).get('value')
        return other, one
    return None, None

def resolve(loc):
    other, one = flatten(loc)
    subs = loc.get('substitutions')
    if subs and other:
        def rep(m):
            name = m.group(1)
            s = subs.get(name)
            if not s:
                return m.group(0)
            o, _ = flatten(s)
            if o is None:
                return m.group(0)
            spec = s.get('formatSpecifier', '@')
            argnum = s.get('argNum')
            o = o.replace('%arg', '%' + spec)
            if argnum:
                o = o.replace('%' + spec, '%%%d$%s' % (argnum, spec))
            return o
        other = re.sub(r'%#@([A-Za-z0-9_]+)@', rep, other)
        one = None
    return other, one

tables = {}
for dirpath, _, files in os.walk(src_root):
    if 'presets' in dirpath:
        continue
    for f in files:
        if not f.endswith('.xcstrings') or f.startswith('InfoPlist'):
            continue
        d = json.load(open(os.path.join(dirpath, f), encoding='utf-8'))
        for key, entry in d['strings'].items():
            english = key
            m = re.match(r'^[A-Za-z0-9]{3}-[A-Za-z0-9]{2}-[A-Za-z0-9]{3}\.(\w+)', key)
            if m:
                prop = m.group(1)
                cm = re.search(r'\b' + re.escape(prop) + r' = "((?:[^"\\]|\\.)*)"', entry.get('comment', ''))
                if not cm:
                    continue
                english = cm.group(1).encode('utf-8').decode('unicode_escape').encode('latin-1').decode('utf-8')
            for lang, loc in entry.get('localizations', {}).items():
                other, one = resolve(loc)
                if other is None:
                    continue
                t = tables.setdefault(lang, {})
                t[english] = other
                if one is not None and one != other:
                    t[english + '\u0000one'] = one

os.makedirs(out_dir, exist_ok=True)
for lang, t in tables.items():
    with open(os.path.join(out_dir, lang + '.json'), 'w', encoding='utf-8') as fp:
        json.dump(t, fp, ensure_ascii=False, sort_keys=True, separators=(',', ':'))
print('languages:', len(tables), 'en entries:', len(tables.get('en', {})))
