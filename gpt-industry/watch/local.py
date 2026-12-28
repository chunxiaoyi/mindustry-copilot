"""Resolve local spectator inputs without bundling maps or game binaries."""
import hashlib
import os
import json
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RUNS = Path(os.environ.get('MINDUSTRY_ARCHIVE',ROOT/'outbox/industry')).resolve()
OUT = ROOT / 'outbox/industry-watch'
PACK = Path(os.environ.get('MINDUSTRY_MAP_PACK',ROOT/'private/watch-maps')).resolve()
ENGINE = Path(os.environ.get('MINDUSTRY_SERVER',ROOT/'vendor/server-release.jar')).resolve()
ENGINE_SHA = '426719062d280a3c5cef02a203ea37d708b829873ea8055877932e10a651839d'


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def save(path, obj):
    path.write_text(json.dumps(obj, ensure_ascii=False, allow_nan=False, separators=(',', ':')), encoding='utf8')


def relative(path):
    return path.resolve().relative_to(ROOT).as_posix()


def within(path, *roots):
    p = path.resolve()
    if not any(p.is_relative_to(root.resolve()) for root in roots):
        raise ValueError('outside local archive roots')
    return p


def new(label):
    dest = OUT / (label + '-' + datetime.now().strftime('%Y%m%d-%H%M%S-%f'))
    dest.mkdir(parents=True, exist_ok=False)
    return dest


def verified(folder):
    b = read(folder/'build.json')
    special = read(PACK/'special-maps.json')
    if (b['options']['set'] != 'development' or b['pack'] != special['manifest_sha256']
            or digest(PACK/'development.json') != b['pack']
            or b['packages']['server-release.jar'] != ENGINE_SHA):
        raise ValueError('Only the local v160.9 development collection is supported')
    known = {m['slot']: m for m in read(PACK/'development.json')['maps'] if not m['holdout']}
    if not b['maps'] or any(known.get(m['slot']) != m for m in b['maps']):
        raise ValueError('Map identity or initial state differs from local manifest')
    if len({m['slot'] for m in b['maps']}) != len(b['maps']):
        raise ValueError('Duplicate map')
    return b, set(special['special_reference_slots'])
