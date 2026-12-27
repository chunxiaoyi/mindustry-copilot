"""Shared, local-only task selection, identity and staging for bench and watch."""
import csv
import io
import json
import os
import re
import sys
import zipfile
from pathlib import Path
from feedback import digest, encoded, key, load, local

FLAGS = dict.fromkeys("investmentA deliveryB batteryC supplyD firstSupply factoryAccess industrialWindow partialSupply siliconStart reconstructorDuty".split(), True)
FLAGS.update(noWorks=False, noHub=False, unitPlanning=False)
LIBS = ("localIndustry", "localFuel", "catalog")


def settings(path=None):
    props = {}
    if path:
        path = Path(path).resolve(strict=True)
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            if not line.strip() or line.lstrip().startswith(("#", "!")):
                continue
            name, value = (p.strip() for p in line.split("=", 1))
            if name in LIBS and value:
                props[name] = str((path.parent/value).resolve(strict=True))
            elif name in FLAGS or name == "trace":
                if value.lower() not in ("true","false"):
                    raise ValueError("bad boolean in "+name)
                props[name] = value.lower()=="true"
            elif name not in LIBS:
                raise ValueError("unknown setting "+name)
    return props


def library_hashes(props):
    result = {}
    for name in LIBS:
        if not props.get(name):
            continue
        folder = Path(props[name])
        if not folder.is_dir():
            raise ValueError("missing local library "+name)
        files = [(p.relative_to(folder).as_posix(),digest(p.read_bytes()))
                 for p in sorted(folder.rglob("*")) if p.is_file()]
        result[name] = digest(encoded(files))
    return result


def switches(t, props):
    plays = t["plays"].split("+")
    values = {**FLAGS, **{k:v for k,v in props.items() if k in FLAGS}, **t.get("flags",{})}
    values.update(localPlanning=True,processorPower="power" in plays)
    for name in ("batteryTrace","industryTrace","strategyTrace"):
        values[name] = props.get("trace",False)
    return values


def options(t, props, libs, mod_sha, server_sha):
    flags = switches(t,props)
    return (["-Dclaudectl."+k+"="+str(v).lower() for k,v in flags.items()]
            + ["-Dclaudectl."+k+"="+props.get(k,"") for k in LIBS]
            + ["-Daudit.flags="+",".join(sorted(flags)), "-Daudit.libraries="+digest(encoded(libs)),
               "-Daudit.mod="+mod_sha, "-Daudit.engine="+server_sha])


def read_plan(plan, catalog=None, only=None, holdout=False, watch=False):
    """A ZIP is data only. Never import scripts, extract it or use catalog-provided paths."""
    plan = Path(plan)
    if not catalog and plan.parent.name=="plans" and (plan.parent.parent/"maps.csv").is_file():
        catalog=plan.parent.parent
    if not catalog:
        raw=select(load(plan),only)
        if any("identity" in t for t in raw):
            raise ValueError("identity must come from a catalog")
        return raw, {}
    path = Path(catalog).resolve(strict=True)
    def data(name):
        if path.is_dir():
            return local(path,name).read_bytes()
        with zipfile.ZipFile(path) as z:
            if z.namelist().count(name)!=1:
                raise ValueError("missing/duplicate "+name)
            return z.read(name)
    def obj(name):
        return json.loads(data(name).decode("utf-8-sig"))
    def rows(name):
        return list(csv.DictReader(io.StringIO(data(name).decode("utf-8-sig"))))
    if plan.is_file():
        raw = load(plan)
        group = plan.stem
    else:
        num = int(plan.name.split("-")[0])
        if path.is_dir():
            names = [p.relative_to(path).as_posix() for p in (path/"plans").glob("*.json")]
        else:
            with zipfile.ZipFile(path) as z:
                names = z.namelist()
        name, = [n for n in names if re.fullmatch(f"plans/{num:02d}-[a-z-]+.json",n)]
        raw, group = obj(name), Path(name).stem
    rows_m = rows("maps.csv")
    maps = {r["ID"]:r for r in rows_m}
    if len(maps)!=len(rows_m) or len({v["SHA256"] for v in rows_m})!=len(maps):
        raise ValueError("ambiguous map identities")
    campaigns = {r["ID"]:r for r in rows("campaign.csv")}
    public, private = obj("community.json"),obj("user_maps.json")
    external = {}
    for i,d in [*public.items(),*private.items()]:
        alias = "cm"+d["sha256"][:16]
        if (d["filename"]!=alias+".msav" or d["sha256"]!=maps[i]["SHA256"]
                or alias in external or i in campaigns):
            raise ValueError("conflicting external identity")
        external[alias] = i
    tasks = select(raw,only)
    # The same static batch may occur in several seat variants. Key by content, then
    # attach each unique batch to each selected task exactly once.
    schedules={}
    for wave in rows("waves.csv"):
        if wave["计划"]!=group:
            continue
        schedule=schedules.setdefault((wave["地图ID"],int(wave["winWave"])),{})
        n=int(wave["出击批次"])
        if schedule.setdefault(n,wave)!=wave:
            raise ValueError("conflicting static wave entries")
    for t in tasks:
        if "identity" in t:
            raise ValueError("identity must come from a catalog")
        i = key(t["file"] if "file" in t else external[t["map"]])
        r=maps[i]
        if "留出" in r["组"] and (not holdout or watch):
            raise ValueError("holdout excluded from watch and ordinary batches")
        if i in campaigns:
            a=campaigns[i]
            source = "engine"
            attack = a["攻基地"]=="true"
            if (a["来源"]!=r["来源"] or t["map"].replace("_"," ")!=a["图名"]
                or r["来源"] not in ("maps/serpulo/"+i+".msav","maps/serpulo/hidden/"+i+".msav")):
                raise ValueError("campaign identity mismatch")
        else:
            source="private" if i in private else "community"
            attack = r["建议winWave或目标"]=="攻基地"
            if "file" in t or t["map"] not in external:
                raise ValueError("ambiguous external map")
        mode = "attack" if attack else "survival"
        if t.get("mode","survival")!=mode:
            raise ValueError("wrong map mode: "+i)
        if (attack or i.startswith("C") or "cheat" in r["检验问题"].lower()) and t.get("test") is not True:
            raise ValueError("diagnostic task must be test=true")
        if not re.fullmatch("[0-9a-f]{64}",r["SHA256"]):
            raise ValueError("invalid map hash")
        schedule=schedules.get((i,t.get("win")), {})
        if schedule and set(schedule)!=set(range(1,t["win"])):
            raise ValueError("incomplete static wave schedule")
        wave_plan=dict(batch_slots=len(schedule),populated=sum(bool(w["该批单位类型"]) for w in schedule.values()),
                       sha256=digest(encoded(schedule))) if schedule else None
        t["identity"]=dict(map_id=i, source=source, sha256=r["SHA256"], title=r["图名"],
            group=group, category=r["组"],author=r["作者"],width=int(r["宽"]),height=int(r["高"]),
            wave_plan=wave_plan,
            mode=mode, holdout="留出" in r["组"], allied=int(r["我核"]), enemies=int(r["敌核"]),
            capture=int(campaigns[i]["战役captureWave"]) if i in campaigns else None,
            original_win=int(r["覆盖前胜利波"]), member=r["来源"] if i in campaigns else None)
    return tasks,dict(catalog=str(path), catalog_sha=digest(encoded(rows_m)))


def select(tasks,only):
    if only:
        missing=set(only)-{t["id"] for t in tasks}
        if missing:
            raise ValueError("unknown tasks "+str(missing))
        tasks=[t for t in tasks if t["id"] in only]
    if not tasks or len({key(t["id"]).casefold() for t in tasks})!=len(tasks):
        raise ValueError("nonempty plan with unique task IDs required")
    return tasks


def material(t, server, sources):
    """Read and verify once per staging operation. Do not publish external maps in watch kits."""
    identity=t.get("identity",{})
    source=identity.get("source","engine")
    if source=="engine":
        with zipfile.ZipFile(server) as z:
            if t.get("file"):
                member=identity.get("member") or "maps/serpulo/"+key(t["file"])+".msav"
            else:
                def norm(s): return re.sub(r"\W|_","",s.lower())
                member,=[s for s in z.namelist() if s.startswith("maps/default/") and
                         s.endswith(".msav") and norm(Path(s).stem)==norm(t["map"])]
            data=z.read(member)
    else:
        alias="cm"+identity["sha256"][:16]
        if alias!=t["map"]:
            raise ValueError("incorrect alias")
        filename=alias+".msav"
        if source=="private" and Path(sources["catalog"]).is_file():
            with zipfile.ZipFile(sources["catalog"]) as z:
                data=z.read("msav/"+filename)
        else:
            folder=sources.get("maps") or (Path(sources["catalog"]).parent/"msav" if
                Path(sources["catalog"]).is_file() else Path(sources["catalog"])/"msav")
            data=local(Path(folder),filename).read_bytes()
    if identity and digest(data)!=identity["sha256"]:
        raise ValueError("map checksum mismatch: "+identity["map_id"])
    return data


def stage(folder,server,tasks,sources,first=0):
    bench=folder/"config/claude-control/bench"
    bench.mkdir(parents=True,exist_ok=True)
    lines=[]
    for t in tasks:
        data=material(t,server,sources)
        if digest(data)!=t.get("digest",digest(data)):
            raise ValueError("map changed before launch")
        ident=t.get("identity",{})
        if t.get("file") or ident.get("source") in ("private","community"):
            path=local(folder,"config/maps",t.get("file",t["map"])+".msav")
            path.parent.mkdir(parents=True,exist_ok=True)
            if path.exists():
                if path.read_bytes()!=data: raise ValueError("map conflict")
            else:
                path.write_bytes(data)
        lines.append("map {map} {mode} {minutes} {plays} win={win} swarm={swarm} seed={seed} task={id}".format(**t)
            +" sha="+digest(data)+" mapid="+ident.get("map_id",t.get("file",t["id"]))
            +" source="+ident.get("source","engine")+" test="+str(t["test"]).lower())
    (bench/"list.txt").write_text("\n".join(lines)+"\n",encoding="utf8")
    (bench/"state").write_text(f"round={tasks[first]['seed']-1000}\nnext={first}\n"+
                               ("on=true\n" if not sources.get("watch") else ""),encoding="utf8")


def check_receipt(folder,t,token,row,props,libs,rt):
    problems=[]
    a=row.get("audit",{})
    identity=t.get("identity",{})
    expected=t["digest"]
    if (a.get("sha256")!=expected or a.get("expected")!=expected
            or a.get("run")!=token or a.get("task")!=t["id"]
            or a.get("mapId")!=identity.get("map_id",t.get("file",t["id"]))
            or a.get("source")!=identity.get("source","engine")):
        problems.append("unknown_map_identity")
    if a.get("mod")!=rt["mod_sha"] or a.get("engine")!=rt["server_sha"]:
        problems.append("binary_mismatch")
    flags=",".join(k+"="+str(v).lower() for k,v in sorted(switches(t,props).items()))
    if a.get("flags")!=flags or a.get("libraries")!=digest(encoded(libs)) or library_hashes(props)!=libs:
        problems.append("configuration_mismatch")
    if (a.get("attackMode")!=(t["mode"]=="attack") or a.get("winWave")!=t["win"]
            or a.get("test")!=t["test"] or not a.get("rulesSha")
            or (not t["test"] and (a.get("cheat") or a.get("infinite")))):
        problems.append("rule_mismatch")
    if row.get("result") in ("win","loss") and (a.get("winner",-1)<0 or
            (a.get("winner")==a.get("team"))!=(row["result"]=="win")):
        problems.append("unverified_terminal")
    log=folder/"config/claude-control/bench/receipts"/(token+".jsonl")
    try:
        records=[json.loads(s) for s in log.read_text(encoding="utf8").splitlines()]
        first,last=records[0],records[-1]
        if (first["event"]!="start" or last["event"]!="end" or last["audit"]!=a or a["failed"]
                or first["run_id"]!=token or first["seed"]!=t["seed"] or first["build"]!=rt["version"]
                or first["winWave"]!=t["win"] or first["attackMode"]!=(t["mode"]=="attack")
                or first["audit"]["sha256"]!=expected):
            problems.append("invalid_receipt")
        if identity and (first["title"].rstrip()!=identity["title"].rstrip()
                or any(a[k]!=identity[k] for k in ("width","height"))
                or len(first["cores"])!=identity["allied"] or first["enemyCores"]!=identity["enemies"]):
            problems.append("map_metadata_mismatch")
        if not t["test"] and any(r["winWave"]!=t["win"] or r["attackMode"] or r["cheat"] or r["infinite"]
                                  for r in records):
            problems.append("rule_drift")
    except (OSError,IndexError,ValueError,KeyError,TypeError):
        problems.append("missing_receipt")
    return problems


def prepare(home,folder):
    manifest=load(home/"kit.json")
    for name,h in manifest["files"].items():
        if digest(local(home,name).read_bytes())!=h:
            raise ValueError("watch kit changed: "+name)
    plan=load(home/"watch-plan.json")
    if library_hashes(plan["props"])!=plan["libraries"]:
        raise ValueError("local libraries changed since kit creation")
    stage(folder,home/"server-release.jar",plan["jobs"],plan["sources"],plan["first"])
    (folder/"jvm.txt").write_text("\n".join(plan["options"])+"\n",encoding="utf8")


if __name__=="__main__":
    prepare(Path(__file__).resolve().parent,Path(sys.argv[1]).resolve(strict=True))
