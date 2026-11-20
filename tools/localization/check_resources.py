#!/usr/bin/env python3
"""Проверка покрытия строк и форматов; не оценивает качество перевода."""
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

root = Path(__file__).resolve().parents[2] / 'app/src/main/res'
paths = {'default': root / 'values/strings.xml', 'tg': root / 'values-tg/strings.xml', 'ru': root / 'values-ru/strings.xml'}

def load(path):
    root = ET.parse(path).getroot()
    entries = [e for e in root if e.tag == 'string']
    names = [e.attrib['name'] for e in entries]
    duplicates = [name for name, n in Counter(names).items() if n > 1]
    if duplicates:
        raise ValueError(f'{path}: duplicate: {duplicates}')
    return {e.attrib['name']: ''.join(e.itertext()) for e in entries}

resources = {lang: load(path) for lang, path in paths.items()}
base = resources['default']
# Android format specifiers: compare positions and conversion types, not words.
pat = re.compile(r'%(?!%)(?:(\d+)\$)?[-#+ 0,(<]*\d*(?:\.\d+)?([a-zA-Z])')
errors = []
for lang in ('tg', 'ru'):
    other = resources[lang]
    for key in sorted(base.keys() - other.keys()): errors.append(f'{lang}: missing {key}')
    for key in sorted(other.keys() - base.keys()): errors.append(f'{lang}: extra {key}')
    for key in sorted(base.keys() & other.keys()):
        a, b = Counter(pat.findall(base[key])), Counter(pat.findall(other[key]))
        if a != b: errors.append(f'{lang}: placeholders {key}: {a} != {b}')
print(f"resources: default={len(base)}, tg={len(resources['tg'])}, ru={len(resources['ru'])}")
if errors:
    print('\n'.join(errors)); sys.exit(1)
print('OK: keys and format placeholders match; translation quality not validated')
