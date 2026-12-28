"""Prepare an isolated local watch server and run a socket-free join/leave check. Does not start a host."""
import argparse
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile

SRC = Path(__file__).resolve().parent
sys.path.insert(0, str(SRC.parent))
from local import ENGINE, ENGINE_SHA, PACK, RUNS, digest, new, read, relative, save, verified, within
import mainline


def prepare(a):
    select = getattr(a,'select',False)
    if a.batch is None and a.mod is None and a.slot is None and not select:
        pin=mainline.resolve()
        a.batch,a.mod,a.slot=pin['batch'],pin['mod'],pin['slot']
    elif any(v is None for v in (a.batch,a.mod,a.slot)):
        raise ValueError('Supply batch, mod and slot together, or omit all three for the selected mainline')
    else:
        pin=mainline.inspect(a.batch,a.mod,a.slot) if select else None
    batch = within(RUNS/a.batch,RUNS)
    package = within(RUNS/a.mod,RUNS)
    build,special = verified(batch)
    meta = read(package/'build.json')['packages']
    if pin and (pin['sha256']!={**meta,'lab.jar':build['packages']['lab.jar']} or
                digest(batch/'build.json')!=pin['evidence']['build.json']):
        raise ValueError('Pinned build has changed')
    seats = build['options']['seats']
    if (not 1<=seats<=28 or build['options']['reserve']!=0 or build['options'].get('floor')
            or not all(1<=p<=65535 for p in (a.port,a.web)) or a.port==a.web):
        raise ValueError('Use a zero-floor development batch with 1..28 seats and distinct valid ports')
    m=next((m for m in build['maps'] if m['slot']==a.slot),None)
    if not m:raise ValueError('Not in development set')
    fixture=within(PACK/m['file'],PACK/'maps')
    if digest(fixture)!=m['sha256'] or digest(ENGINE)!=ENGINE_SHA or meta['server-release.jar']!=ENGINE_SHA:
        raise ValueError('Fixture or engine changed')
    if meta['game.jar']!=build['packages']['game.jar'] or any(
        digest(within(package/key,package))!=meta[key] for key in ('mod.jar','game.jar','gpt-industry.jar')):
        raise ValueError('Package differs from the approved batch')
    with zipfile.ZipFile(package/'gpt-industry.jar') as combined:
        for small in ('game.jar','mod.jar'):
            with zipfile.ZipFile(package/small) as lib:
                if any(lib.read(k)!=combined.read(k) for k in lib.namelist()
                       if k.endswith(('.class','.msch','.tsv'))):
                    raise ValueError('Class or blueprint mismatch')
    dest=new('spectator')
    print(relative(dest),flush=True)
    for sub in ['classes','src','smoke','host','maps']:
        (dest/sub).mkdir()
    for path in sorted(SRC.glob('*.java')):shutil.copyfile(path,dest/'src'/path.name)
    shutil.copyfile(SRC/'live.html',dest/'live.html')
    shutil.copyfile(ENGINE,dest/'server-release.jar')
    shutil.copyfile(package/'gpt-industry.jar',dest/'gpt-industry.jar')
    if digest(dest/'gpt-industry.jar')!=meta['gpt-industry.jar'] or digest(dest/'server-release.jar')!=ENGINE_SHA:
        raise ValueError('Copied package or engine changed')
    # The run supplies the anchor, build and defaults. Switching maps uses only
    # the verified local development list, never the independent holdout.
    rows=[]
    for entry in read(PACK/'development.json')['maps']:
        if entry['holdout']:continue
        number=entry['slot']
        if not isinstance(number,int) or number<=0:raise ValueError('invalid slot')
        path=within(PACK/entry['file'],PACK/'maps')
        copy=dest/'maps'/f'{number}.msav'
        shutil.copyfile(path,copy)
        if digest(copy)!=entry['sha256']:raise ValueError('changed map')
        name=re.sub(r'\[(?:[a-z]*|#[\da-fA-F]+)\]|[\x00-\x1f\ue000-\uf8ff]', '',entry['name'].split(' ',1)[-1]).strip()
        name=name.replace('[','【').replace(']','】')
        rows.append(f"{number}\t{entry['sha256']}\t{int(number in special)}\t{name or entry['id']}")
    (dest/'maps.tsv').write_text('\n'.join(rows),encoding='utf8')
    physics=build['options'].get('physics_seed')
    args=list(map(str,[a.port,a.slot,seats,build['seed'],a.web,meta['game.jar'],physics if physics is not None else -1]))
    cp=os.pathsep.join(['../classes','../server-release.jar','../gpt-industry.jar'])
    common=['-Dfile.encoding=UTF-8','-Dstdout.encoding=UTF-8','-Djava.awt.headless=true','-Djava.net.preferIPv4Stack=true','-Xmx1200m',
            '-classpath',cp,'SpectatorHost']
    subprocess.run(['javac','-encoding','UTF-8','-proc:none','--release','17','-classpath',
        os.pathsep.join(['server-release.jar','gpt-industry.jar']),'-d','classes',*sorted((dest/'src').glob('*.java'))],
        cwd=dest,check=True,timeout=50)
    log=dest/'smoke'/'test.log'
    with log.open('xb') as fp:
        check=subprocess.run(['java',*common,'smoke',*args],cwd=dest/'smoke',stdout=fp,
                             stderr=subprocess.STDOUT,timeout=90)
    trace=log.read_text(encoding='utf8',errors='replace').splitlines()
    for line in trace:
        if line.startswith(('READY','PULSE','PASS','EMPTY','VIEWER')):print(line[:175])
    if check.returncode or not any(t.startswith('PASS ') for t in trace):
        print('\n'.join(trace[-9:]))
        raise ValueError('Viewer smoke check failed')
    save(dest/'launch.json',dict(batch=a.batch,mod=a.mod,sha256=meta,slot=a.slot,port=a.port,
         seats=seats,seed=build['seed'],physics_seed=physics,web=a.web,maps=len(rows),
         map_sha=m['sha256'],args=[*common,'host',*args]))
    if select:
        mainline.replace_after_smoke(pin,dest)
    if pin:
        print('Mainline',meta['game.jar'],meta['gpt-industry.jar'],flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('batch',nargs='?')
    p.add_argument('mod',nargs='?')
    p.add_argument('slot',type=int,nargs='?')
    p.add_argument('--select',action='store_true',help='Select this batch, mod and slot after smoke passes')
    p.add_argument('--port',default=6567,type=int)
    p.add_argument('--web',default=8765,type=int)
    prepare(p.parse_args())
