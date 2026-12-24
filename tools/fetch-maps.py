#!/usr/bin/env python3
"""Players' maps from mindustry-tool.com into build/maps/community, as listed in data/maps/community.tsv. They belong to their authors, so they are not in this repository: use them for tests, don't pass them on.
usage: tools/fetch-maps.py [part of a name]"""
import csv, hashlib, pathlib, sys, urllib.request
root = pathlib.Path(__file__).resolve().parent.parent; out = root/'build/maps/community'; out.mkdir(parents=True, exist_ok=True)
bad = 0
for r in csv.DictReader(open(root/'data/maps/community.tsv', encoding='utf8'), delimiter='\t', quoting=csv.QUOTE_NONE):
    if len(sys.argv) > 1 and sys.argv[1].lower() not in r['file'].lower(): continue
    f = out/r['file']
    if f.exists(): print('have', f.name); continue
    if not r['itemId']: print('no source for', f.name, '(a private rework)'); continue
    try: b = urllib.request.urlopen(urllib.request.Request(f"https://api.mindustry-tool.com/api/v4/maps/{r['itemId']}/data", headers={'User-Agent': 'curl/8'}), timeout=30).read()
    except Exception as e: print('FAIL', f.name, e); bad = 1; continue
    f.write_bytes(b); print('got ', f.name, '' if hashlib.sha256(b).hexdigest() == r['sha256'] else '(newer than the one we measured)')
sys.exit(bad)
