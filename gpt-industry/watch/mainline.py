"""Local selection for future spectator sessions. Never scan builds by date."""
import json
import os
import re
from tempfile import NamedTemporaryFile
from local import RUNS, ENGINE_SHA, digest, read, verified, within

LATEST = RUNS / 'releases/latest.json'


def inspect(batch, mod, slot):
    for name, prefix in ((batch, 'library'), (mod, 'mod')):
        if not isinstance(name, str) or not re.fullmatch(prefix+r'-\d{8}-\d{6}-\d{6}', name):
            raise ValueError('Expected an archived development batch and mod')
    trial, package = (within(RUNS / name, RUNS) for name in (batch, mod))
    build, _ = verified(trial)
    opts = build['options']
    files = read(package/'build.json')['packages']
    game = files['game.jar']
    if (files['server-release.jar'] != ENGINE_SHA or build['packages']['game.jar'] != game or
            opts.get('consume') or opts.get('floor') or opts['reserve'] or
            not 1 <= (opts.get('seats') or 0) <= 28):
        raise ValueError('Mainline watch requires matching builds and a zero-floor crew test')
    fixture = next((m for m in build['maps'] if m['slot']==slot), None)
    if not fixture:
        raise ValueError('Missing test map')
    for folder, hashes, names in [(trial,build['packages'],('game.jar','lab.jar')),
                                  (package,files,('game.jar','mod.jar','gpt-industry.jar'))]:
        for name in names:
            if digest(within(folder/name,folder)) != hashes[name]:
                raise ValueError('Build mismatch '+name)
    results = read(trial/'summary.json')
    for mode in ('swarm','swarmBase'):
        result = read(within(trial/f'{slot}-{mode}/result.json',trial))
        matching = [r for r in results if r['slot']==slot and r['mode']==mode]
        if (matching != [result] or result['valid'] is not True or
                result['MAP']['sha']!=fixture['sha256'] or result['SWARM']['seats']!=opts['seats'] or
                result['RESULT']['ticks']!=60*opts['seconds'] or result['RESULT']['enemies']):
            raise ValueError('Missing or incomplete mainline result '+mode)
    return dict(schema=1, batch=batch, mod=mod, slot=slot, seats=opts['seats'],
                seed=build['seed'], physics_seed=opts.get('physics_seed'), seconds=opts['seconds'],
                map_sha=fixture['sha256'], sha256={**files, 'lab.jar':build['packages']['lab.jar']},
                evidence={name:digest(trial/name) for name in ('build.json','summary.json')})


def resolve(path=LATEST):
    selected = read(path)
    checked = inspect(selected['batch'],selected['mod'],selected['slot'])
    if checked != selected:
        raise ValueError('Mainline manifest differs from the verified local archives')
    return checked


def replace_after_smoke(selected, dest, path=LATEST):
    launch=read(dest/'launch.json')
    if (any(launch[k]!=selected[k] for k in ('batch','mod','slot','seats','seed','physics_seed','map_sha')) or
            launch['sha256']!={k:v for k,v in selected['sha256'].items() if k!='lab.jar'} or
            digest(dest/'gpt-industry.jar')!=selected['sha256']['gpt-industry.jar'] or
            not any(line.startswith('PASS ') for line in (dest/'smoke/test.log').read_text(
                encoding='utf8',errors='replace').splitlines())):
        raise ValueError('Selection does not match a successful spectator check')
    if selected != inspect(selected['batch'],selected['mod'],selected['slot']):
        raise ValueError('Archive changed during selection')
    path.parent.mkdir(parents=True,exist_ok=True)
    with NamedTemporaryFile('w',dir=path.parent,encoding='utf8',delete=False) as f:
        json.dump(selected,f,ensure_ascii=False,indent=2)
        f.write('\n')
        f.flush()
        os.fsync(f.fileno())
    os.replace(f.name,path)
