#!/usr/bin/env python3
"""Recognises blueprints of the "Mindustry 蓝图档案馆" that you exported yourself, and gives them the names our notes use (A001 …).
The archive asks not to be re-uploaded in bulk without its team's consent, so this repository only has the index.
usage: tools/import-archive.py <folder or zip with .msch>…   → private/archive/ (ignored by git)"""
import csv, hashlib, pathlib, sys, zipfile
root = pathlib.Path(__file__).resolve().parent.parent; out = root/'private/archive'; out.mkdir(parents=True, exist_ok=True)
idx = {r['sha256']: r['file'] for r in csv.DictReader(open(root/'data/blueprints/archive-index.tsv', encoding='utf8'), delimiter='\t', quoting=csv.QUOTE_NONE)}
got = set(); other = 0
def take(b):
    global other
    n = idx.get(hashlib.sha256(b).hexdigest())
    if n: (out/n).write_bytes(b); got.add(n)
    else: other += 1
if len(sys.argv) < 2: sys.exit(__doc__)
for a in map(pathlib.Path, sys.argv[1:]):
    if a.suffix == '.zip':
        z = zipfile.ZipFile(a); [take(z.read(n)) for n in z.namelist() if n.endswith('.msch')]
    else: [take(f.read_bytes()) for f in a.rglob('*.msch')]
print(f'{len(got)} of {len(idx)} recognised, {other} unknown files left alone')
