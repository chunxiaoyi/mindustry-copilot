"""One disposable, non-listening v160.9 engine process per task. See docs/design/testing-handoff.md."""
import argparse
from collections import Counter
from functools import lru_cache
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
import uuid
import zipfile
from concurrent.futures import ThreadPoolExecutor
import scenario
from feedback import digest, encoded, key, load, local, publish, record

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
DEFAULT = REPO.parent / "outbox/测试系统"
FAULTS = {"", "lead-kick", "lead-removed", "helper-kick", "helper-removed", "helper-team",
          "helper-kick-finish", "helper-shrink", "helper-death", "helper-crash"}
RETRY = {"process_crash", "watchdog", "no_handshake", "interrupted"}
RESULTS = dict(win="WIN", loss="LOSS", time="TIMEOUT", stop="STOPPED", error="INCOMPLETE")


def sha(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for buf in iter(lambda: f.read(1024**2), b""):
            h.update(buf)
    return h.hexdigest()


def verdict(row, task, issues=()):
    """Record raw outcome separately from eligibility. Never infer good health from missing data."""
    reasons = list(issues)
    if not row:
        # No terminal row means no evidence about clocks, team, movement or the scenario.
        return dict(outcome="NOT_STARTED" if "no_handshake" in reasons else "INCOMPLETE",
                    eligibility="invalid", reasons=reasons or ["missing_terminal"], rule_version=3)
    outcome = RESULTS.get(row.get("result"), "INCOMPLETE")
    if row.get("note", "").startswith("did not start"):
        outcome = "NOT_STARTED"
    if outcome in ("INCOMPLETE", "NOT_STARTED", "STOPPED"):
        reasons.append("not_completed")
    if not row.get("pilotConnected") or row.get("errors"):
        reasons.append("seat_or_runtime_error")
    if row.get("touched") or (row.get("swarmChanged") and task["inject"] != "helper-shrink"):
        reasons.append("intervention")
    if not row.get("localActions") or not row.get("simulationClock"):
        reasons.append("incorrect_clock")
    if row.get("pilotFlown", 0) <= 0:
        reasons.append("unproven_movement")
    if row.get("note") == "the machine is too slow for it":
        reasons.append("wall_timeout")
    history = row.get("seatHistory", [])
    if not history or not all(isinstance(s,dict) and {"seat","exit","start","end","flown","lives"} <= s.keys()
                              for s in history):
        reasons.append("no_seat_history")
    elif any(s["exit"] not in ("shrink", "capacity", "end") for s in history):
        reasons.append("seat_loss")
    elif (not any(s["seat"] == 1 and s["exit"] == "end" for s in history)
          or len({s["seat"] for s in history}) < row.get("swarmPeak", 1)):
        reasons.append("incomplete_roster")
    rounds = dict(re.findall(r"([\w-]+)=(\d+)",row.get("moduleRounds","")))
    if not row.get("autoActive") or not row.get("enabled") or not any(int(n)>0 for n in rounds.values()):
        reasons.append("inactive")
    elif "solo" in row["enabled"].split("+") and not int(rounds.get("solo",0)):
        reasons.append("solo_not_run")
    if task["plays"] not in ("all", "none") and set(task["plays"].split("+")) - set(row.get("enabled","").split("+")):
        reasons.append("inactive_modules")
    if (row.get("seed") != task["seed"] or row.get("map") != task["map"].replace("_"," ")
            or row.get("winWave") != task["win"] or row.get("infiniteResources") is not False
            or row.get("localPlanning") is not True or not {"errors","touched","swarmChanged","benchBooth"} <= row.keys()
            or row.get("plays") != task["plays"] or row.get("mode") != task["mode"]
            or bool(row.get("swarmAuto")) != (task["swarm"] == "it")
            or (task["swarm"] != "it" and row.get("copilots") != task["swarm"])):
        reasons.append("scenario_mismatch")
    if (task["swarm"] != "it" and not row.get("capacityLimited")
            and row.get("swarmPeak",0)!=task["swarm"]):
        reasons.append("unmet_seat_request")
    if reasons:
        group = "invalid"
    elif row.get("capacityLimited") or any(s["exit"] == "capacity" for s in history):
        group = "diagnostic"
    elif task["inject"] or task.get("test") or "skip" in task["plays"].split("+"):
        group = "diagnostic"
    elif row.get("benchBooth") or row.get("visited") is not False:
        group = "observation"
    elif outcome == "TIMEOUT":
        group = "timeout"
    else:
        group = "benchmark"
    return dict(outcome=outcome, eligibility=group, reasons=reasons, rule_version=3)


def task_spec(raw):
    task = dict(minutes=70, win=30, plays="solo", swarm=1, clock="fast", inject="", test=False, mode="survival", flags={})
    if set(raw) - task.keys() - {"map","seed","id","file","identity"}:
        raise ValueError("unknown task parameters")
    task.update(raw)
    key(task["id"])
    if not isinstance(task["flags"],dict) or any(k not in scenario.FLAGS or type(v)!=bool for k,v in task["flags"].items()):
        raise ValueError("unknown or invalid gameplay switch")
    if task["mode"]=="attack":
        if (task.get("identity",{}).get("mode")!="attack" or task["win"]!=0 or not task["test"]):
            raise ValueError("attack requires a catalog match, test=true and win=0")
    elif task["mode"]!="survival" or task["win"]==0:
        raise ValueError("unsupported mode or threshold")
    if re.fullmatch(r"cm[0-9a-f]{16}",task["map"]) and "identity" not in task:
        raise ValueError("external alias requires catalog")
    if task.get("file"):
        key(task["file"])
    if (not re.fullmatch(r"[\w.-]+",task["map"]) or not re.fullmatch(r"[\w+-]+",task["plays"])
            or task["clock"] not in ("fast","normal") or task["inject"] not in FAULTS
            or (task["swarm"] != "it" and not (type(task["swarm"]) is int and 0 < task["swarm"] < 2**31))
            or type(task["test"]) is not bool
            or any(type(task[k]) != int or not (0 if k=="win" else 1) <= task[k] < 2**31 for k in ("seed","win","minutes"))):
        raise ValueError("invalid benchmark definition")
    return task


def runtime(server, mod, root):
    server, mod = server.resolve(strict=True), mod.resolve(strict=True)
    with zipfile.ZipFile(server) as z:
        if b"build=160.9" not in z.read("version.properties").splitlines():
            raise ValueError("requires v160.9")
    with zipfile.ZipFile(mod) as z:
        version = z.read("build.txt").decode().strip()
        if not {"claudectl/SeatAudit.class","claudectl/MatchAudit.class"} <= set(z.namelist()):
            raise ValueError("matching mod with seat and map receipts required")
    home = local(root,"sessions", uuid.uuid4().hex)
    home.mkdir(parents=True)
    # Freeze the exact binaries once per batch, even during a parallel rebuild.
    for src,dst in ((server,"server.jar"),(mod,"mod.jar")):
        shutil.copyfile(src,home/dst)
    server,mod=home/"server.jar",home/"mod.jar"
    cp = os.pathsep.join(map(str,[home,server,mod]))
    sources = [HERE/"OfflineServer.java",*[REPO/"server/测试"/(f+".java") for f in
               ("DepotCheck","BenchSeatCheck","LabProbe","BoothTraceCheck")]]
    subprocess.run(["javac","--release","17","-encoding","UTF-8","-cp",cp,"-d",home,*sources],
                   check=True, cwd=home, timeout=90)
    return dict(home=str(home), version=version, engine="160.9", server_sha=sha(server),
                mod_sha=sha(mod), launcher_sha=sha(sources[0]), probe_sha=sha(sources[3]))


@lru_cache
def engine_binary():
    # Oracle javapath on Windows may be a stub which spawns the actual JVM.
    # Owning just the stub leaves a game running after terminate().
    settings = subprocess.run(["java","-XshowSettings:properties","-version"], capture_output=True,
                              check=True, timeout=20)
    raw = settings.stderr + settings.stdout
    line = next(s for s in raw.splitlines() if s.strip().startswith(b"java.home = "))
    exe = Path(os.fsdecode(line.split(b" = ",1)[1].strip()))/"bin"/("java.exe" if os.name=="nt" else "java")
    return str(exe.resolve(strict=True))


def java(home, clock, opts, cls, preflight=False):
    cp = [home,home/"server.jar"]
    if preflight:
        cp.append(home/"mod.jar")
    return [engine_binary(),"--enable-native-access=ALL-UNNAMED","-Xmx1100m","-Dfile.encoding=UTF-8",
            "-Dclaudectl.fast=true","-Dlab.fast="+str(clock=="fast").lower(), *opts,
            "-cp",os.pathsep.join(map(str,cp)),cls]


def probe(rt, clock):
    home = Path(rt["home"])
    receipt = {}
    for name in ("BenchSeatCheck","LabProbe"):
        tmp=home/(clock+"-"+name)
        tmp.mkdir()
        args=java(home,clock,["-Djava.io.tmpdir="+str(tmp)],"claudectl."+name, True)
        with (tmp/"log.txt").open("wb") as log:
            proc = subprocess.run([*args,clock],cwd=tmp,stdout=log,stderr=subprocess.STDOUT,timeout=70)
        text=(tmp/"log.txt").read_text(encoding="utf8",errors="replace")
        if proc.returncode or "Checks passed" not in text:
            raise RuntimeError("preflight failed: "+str(tmp/"log.txt"))
        if name == "LabProbe":
            line = next(s for s in text.splitlines() if s.startswith("LAB_PROBE "))
            _,mode,tick,cost,sent,ammo,seats = line.split(" ",6)
            receipt = dict(clock=mode,tick=int(tick),cost=int(cost),sent=int(sent),ammo=int(ammo),
                           seats=json.loads(seats))
            if clock!=mode or min(int(cost),int(sent),int(ammo),receipt["seats"][0]["flown"]) <= 0:
                raise RuntimeError("unverified remote delivery")
    publish(home/(clock+"-probe.json"),encoded(receipt))
    return receipt


def launch(rt, task, folder, token, watchdog, sources, props, libs):
    home = Path(rt["home"])
    bench = folder/"config/claude-control/bench"
    bench.mkdir(parents=True)
    (folder/"config/mods").mkdir()
    shutil.copyfile(home/"mod.jar",folder/"config/mods/claude-control.jar")
    scenario.stage(folder,home/"server.jar",[task],sources)
    switches = ["-Dlab.token="+token, "-Djava.io.tmpdir="+str(folder), "-Dlab.inject="+task["inject"],
                "-Dlab.parent="+str(os.getpid()),
                *scenario.options(task,props,libs,rt["mod_sha"],rt["server_sha"])]
    args = java(home,task["clock"],switches,"OfflineServer")
    results=folder/"web/results.jsonl"
    log=folder/"console.log"
    start=time.monotonic()
    status, row, ready = [], {}, False
    with log.open("wb") as out:
        child=subprocess.Popen(args,cwd=folder,stdin=subprocess.PIPE,stdout=out,stderr=subprocess.STDOUT)
        try:
            while True:
                elapsed=time.monotonic()-start
                if results.is_file() and results.stat().st_size:
                    try:
                        row=json.loads(results.read_text(encoding="utf8").splitlines()[0])
                        break
                    except (IndexError, json.JSONDecodeError):
                        if elapsed>=watchdog:
                            status.append("bad_result")
                            break
                if child.poll() is not None:
                    status.append("process_crash")
                    break
                if elapsed>=watchdog:
                    status.append("watchdog")
                    break
                time.sleep(.2)
        finally:
            if child.poll() is None:
                child.terminate()
            try:
                child.wait(timeout=12)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()
            child.stdin.close()
    text=log.read_text(encoding="utf8", errors="replace")
    ready = "LAB_READY "+token+" " in text and "LAB_OFFLINE "+token in text
    if not ready:
        status.append("no_handshake")
    if row and "identity" in task and not any(
            s.rstrip().endswith("LAB_READY "+token+" "+task["identity"]["title"].rstrip())
            for s in text.splitlines()):
        status.append("unverified_map_title")
    if "LAB_PID "+str(child.pid)+"\n" not in text:
        status.append("unverified_process")
    if task["inject"] and "LAB_INJECT "+task["inject"] not in text:
        status.append("fault_not_exercised")
    if row and row.get("version")!=rt["version"]:
        status.append("build_mismatch")
    if row:
        status.extend(scenario.check_receipt(folder,task,token,row,props,libs,rt))
    clocks=[s.split()[1:] for s in text.splitlines() if s.startswith("LAB_CLOCK ")]
    return row, status, clocks, round(time.monotonic()-start,3)



def run_batch(args):
    root=args.out.resolve()
    raw,sources=scenario.read_plan(args.plan,args.catalog,args.only,args.allow_holdout)
    if args.maps:
        sources["maps"]=str(args.maps.resolve(strict=True))
    jobs=[task_spec(t) for t in raw]
    props=scenario.settings(args.settings)
    libs=scenario.library_hashes(props)
    for job in jobs:
        data=scenario.material(job,args.server,sources)
        job["digest"]=digest(data)

    if not jobs or len({j["id"].casefold() for j in jobs}) != len(jobs):
        raise ValueError("nonempty plan with unique task IDs required")
    if args.workers<1 or args.retries not in (0,1,2) or args.watchdog < 5:
        raise ValueError("check concurrency, retry cap and real-time limit")
    batch = local(root,"batches",key(args.batch))
    batch.mkdir(parents=True,exist_ok=True)
    plan = dict(jobs=jobs,libraries=libs,settings={k:v for k,v in props.items() if k not in scenario.LIBS},
                catalog_sha=sources.get("catalog_sha"),scenario=sha(HERE/"scenario.py"),engine_sha=sha(args.server),mod_sha=sha(args.mod),workers=args.workers,
                watchdog=args.watchdog,retries=args.retries,launcher=sha(HERE/"OfflineServer.java"),
                probe=sha(REPO/"server/测试/LabProbe.java"),seat_check=sha(REPO/"server/测试/BenchSeatCheck.java"),
                runner=sha(Path(__file__)), jvm=sha(Path(engine_binary())))
    publish(batch/"plan.json",encoded(plan))
    import contextlib
    with contextlib.ExitStack() as stack:
        lock=stack.enter_context((batch/"run.lock").open("a+b"))
        lock.seek(0)
        if os.name=="nt":
            import msvcrt
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(lock, fcntl.LOCK_EX|fcntl.LOCK_NB)
        if (batch/"report.json").is_file():
            print("previously completed",load(batch/"report.json")["counts"])
            return
        rt=runtime(args.server,args.mod,root)
        if (rt["server_sha"],rt["mod_sha"]) != (plan["engine_sha"],plan["mod_sha"]):
            raise RuntimeError("build changed during setup")
        gates={clock:probe(rt,clock) for clock in sorted({j["clock"] for j in jobs})}
        print("probe",gates,flush=True)

        def one(task):
            name=task["id"]
            map_digest=task["digest"]
            previous=[]
            for i in range(1,args.retries+2):
                token=digest(encoded([args.batch, name, i]))[:28]
                home=local(root,"runs",token)
                home.mkdir(parents=True,exist_ok=True)
                result=home/"verdict.json"
                if not result.exists():
                    manifest=home/"run.json"
                    if manifest.exists():
                        row,issues,clocks,seconds={},["interrupted"],[],None
                    else:
                        data=dict(run_id=token,task_id=name,batch_id=args.batch,attempt=i,build=rt["version"],
                                  map_digest=map_digest,engine=rt["engine"],seed=task["seed"],mode=task["mode"],
                                  flags=scenario.switches(task,props),libraries=libs,
                                  rules=dict(win=task["win"],minutes=task["minutes"]),switches=task["plays"],
                                  requested_seats=task["swarm"],
                                  task=task,environment=rt,probe=gates[task["clock"]],workers=args.workers)
                        publish(manifest,encoded(record("run",data)))
                        try:
                            row,issues,clocks,seconds=launch(rt,task,home,token,args.watchdog,sources,props,libs)
                        except (OSError,KeyError,ValueError,subprocess.SubprocessError) as exc:
                            row,issues,clocks,seconds={},["launcher_error"],[],None
                            publish(home/"failure.txt",str(exc).encode())
                    if row and not map_digest:
                        issues.append("unknown_map_identity")
                    v=verdict(row,task,issues)
                    if "no_handshake" in issues and not row:
                        v["outcome"]="NOT_STARTED"
                    v.update(run_id=token,task_id=name,attempt=i,raw=row,clocks=clocks,elapsed=seconds,
                             task=task,map_digest=map_digest,workers=args.workers,mod_sha=rt["mod_sha"])
                    publish(result,encoded(record("verdict",v)))
                    incident(home,v)
                v=load(result)["data"]
                previous.append(v)
                print(name,i,v["outcome"],v["eligibility"],v["reasons"],flush=True)
                if task["inject"] or not RETRY.intersection(v["reasons"]):
                    break
            return previous
        with ThreadPoolExecutor(args.workers) as pool:
            attempts=list(pool.map(one,jobs))
        report=summarize(attempts)
        publish(batch/"report.json",encoded(report),replace=True)
        print(report["counts"],flush=True)


def incident(home,v):
    # Machine observations have their own origin and never stand in for a player mark.
    if not v["reasons"] and v["outcome"] not in ("TIMEOUT","LOSS"):
        return
    data=dict(run_id=v["run_id"],task_id=v["task_id"],outcome=v["outcome"],
              reasons=v["reasons"],map_digest=v["map_digest"],eligibility=v["eligibility"])
    publish(home/"incident.json",encoded(record("incident",data,writer="runner",key="incident-"+v["run_id"])))


def summarize(groups):
    allrows=[v for group in groups for v in group]
    results=[group[-1] for group in groups]
    valid=[r for r in results if r["eligibility"]=="benchmark"]
    wins=sum(r["outcome"]=="WIN" for r in valid)
    counts=dict(tasks=len(groups),attempts=len(allrows),retries=len(allrows)-len(groups),
                valid=len(valid),wins=wins,losses=len(valid)-wins,
                win_rate=wins/len(valid) if valid else None,
                plan_win_rate=wins/len(groups) if groups else None,
                by_group=dict(Counter(r["eligibility"] for r in results)),
                exceptions=dict(Counter(r for v in allrows for r in v["reasons"])))
    strata={}
    for r in results:
        t=r.get("task",{})
        ident=t.get("identity",{})
        name="/".join(map(str,[ident.get("group","legacy"),t.get("mode","survival"),t.get("win","unknown"),
                      t.get("swarm",1),"test" if t.get("test") else "ordinary",
                      "multi" if ident.get("allied",1)>1 else "single"]))
        rows=strata.setdefault(name,Counter())
        rows["tasks"]+=1
        rows[r["eligibility"]]+=1
        if r["eligibility"]=="benchmark":
            rows[r["outcome"]]+=1
        if r["outcome"]=="TIMEOUT":
            rows["timeouts"]+=1
    counts["outcomes"]=dict(Counter(r["outcome"] for r in results))
    counts["attempt_outcomes"]=dict(Counter(r["outcome"] for r in allrows))
    if len(strata)>1 or not valid:
        counts["win_rate"]=counts["plan_win_rate"]=None
    return dict(counts=counts,strata=strata,attempts=allrows)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server",type=Path,required=True)
    p.add_argument("--mod",type=Path,required=True)
    p.add_argument("--batch",required=True)
    p.add_argument("--plan",type=Path,required=True)
    p.add_argument("--catalog",type=Path,help="trusted local map kit ZIP or directory")
    p.add_argument("--maps",type=Path,default=os.environ.get("COPILOT_MAPS"))
    p.add_argument("--settings",type=Path,help="same local properties as watch")
    p.add_argument("--only",nargs="+",help="selected task IDs")
    p.add_argument("--allow-holdout",action="store_true",help="frozen offline evaluation only")
    p.add_argument("--out",type=Path,default=DEFAULT)
    p.add_argument("--workers",type=int,default=1)
    p.add_argument("--retries",type=int,default=0)
    p.add_argument("--watchdog",type=int,default=6000)
    run_batch(p.parse_args())
