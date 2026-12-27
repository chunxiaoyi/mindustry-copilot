"""Local observer inbox. Data only: never execute or extract paths from an archive."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile
import time
import uuid
import zipfile
import zlib

MAX = 64 * 1024 ** 2
NUM = re.compile(r"(?:(协作\d+(?:\.\d+)?|守波\d+(?:\.\d+)?)-)?(\d+)-")
ID = re.compile(r"[a-zA-Z0-9][a-zA-Z0-9_-]{0,95}")
PNG = b"\x89PNG\r\n\x1a\n"


def now():
    return datetime.now(timezone.utc).isoformat()


def digest(data):
    return hashlib.sha256(data).hexdigest()


def encoded(obj):
    return (json.dumps(obj, ensure_ascii=False, sort_keys=True, allow_nan=False) + "\n").encode()


def load(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def record(kind, data, source="program", writer="inbox", key=None):
    return dict(schema_version=1, kind=kind, source=source, writer=writer, data=data,
                recorded_at=now(), record_id=key or kind + "-" + uuid.uuid4().hex)


def publish(path, data, replace=False):
    """Atomic publish within one filesystem. A competing writer cannot replace an original."""
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False, suffix=".part") as tmp:
        name = Path(tmp.name)
        try:
            tmp.write(data)
            tmp.flush()
            os.fsync(tmp.fileno())
        except BaseException:
            tmp.close()
            name.unlink(missing_ok=True)
            raise
    try:
        if replace:
            os.replace(name, path)
        else:
            try:
                os.link(name, path)
            except FileExistsError:
                if path.read_bytes() != data:
                    raise ValueError("immutable record conflict: " + path.name)
    finally:
        name.unlink(missing_ok=True)


def local(base, *parts):
    p = base.joinpath(*parts)
    if not p.resolve().is_relative_to(base.resolve()):
        raise ValueError("outside data directory")
    return p


def key(value):
    if not isinstance(value, str) or not ID.fullmatch(value) or re.fullmatch(
            r"(?i:con|prn|aux|nul|com\d|lpt\d)", value):
        raise ValueError("invalid local ID")
    return value


def read_members(path):
    if path.stat().st_size > MAX:
        raise ValueError("oversize ZIP")
    found = {}
    with zipfile.ZipFile(path) as z:
        if len(z.infolist()) > 12 or sum(i.file_size for i in z.infolist()) > MAX:
            raise ValueError("oversize contents")
        for i in z.infolist():
            if i.is_dir():
                continue
            if "/" in i.filename or "\\" in i.filename or ":" in i.filename:
                raise ValueError("unsafe ZIP path")
            kind = "mark" if i.filename == "mark.json" else Path(i.filename).suffix.lower()[1:]
            if kind not in ("txt", "msav", "png", "mark"):
                continue
            if kind in found:
                raise ValueError("ambiguous archive")
            if kind in ("mark", "txt") and i.file_size > 2**20:
                raise ValueError("oversize metadata")
            found[kind] = z.read(i)
    if not found:
        raise ValueError("no recognized evidence")
    return found


def legacy(path, identity, files):
    name = NUM.match(path.name)
    if not name:
        with zipfile.ZipFile(path) as z:
            names = {m.group(0) for member in z.namelist() if (m := NUM.match(member))}
        if len(names) != 1:
            raise ValueError("unknown or conflicting legacy numbering")
        name = NUM.match(names.pop())
    release = name[1] or path.parent.parent.name.removeprefix("观战-GPT-")
    text = files.get("txt", b"").decode("utf-8-sig").replace("\r\n", "\n")
    note, sep, body = text.partition("\n\n")
    tile = re.search(r"(?m)^pointed at (-?\d+),(-?\d+)", body)
    match = re.search(r" · match ([\w-]+)", body)
    stats = re.search(r" · seed (-?\d+) · version (.*?) · wave (\d+) · tick (\d+)", body)
    data = dict(run_id="legacy-" + identity, mark_id="original", release=release,
                number=int(name[2]), legacy=True, release_inferred=not name[1],
                original_match=match[1] if match else None,
                note=note if sep else None, note_state="missing" if not sep else
                "unrecorded" if note == "(no words)" else "text",
                tick=int(stats[4]) if stats else None,
                tile=[int(tile[1]), int(tile[2])] if tile else None,
                seed=int(stats[1]) if stats else None, build=stats[2] if stats else None,
                wave=int(stats[3]) if stats else None)
    if not NUM.match(path.name):
        data["number_from_member"] = True
    return record("mark", data, "player", "legacy-import", "mark-" + identity)


def validate_mark(m):
    if (m["schema_version"] != 1 or m["kind"] != "mark" or m["source"] != "player"
            or m["writer"] != "observer"):
        raise ValueError("unknown capture format")
    d = m["data"]
    key(d["run_id"])
    if str(uuid.UUID(d["mark_id"])) != d["mark_id"] or m["record_id"] != "mark-" + d["mark_id"]:
        raise ValueError("bad capture token")
    if not (isinstance(d["release"], str) and type(d["number"]) is int and d["number"] > 0
            and type(d["tick"]) is int and isinstance(d["note"], str)
            and d["note_state"] in ("text", "empty", "skipped") and len(d["tile"]) == 2
            and all(type(x) is int for x in d["tile"])):
        raise ValueError("bad mark metadata")


def ingest(root, path, history=False):
    if path.suffix==".json":
        # The observer may exit after acknowledging a sentence but before the ZIP timer fires.
        if not NUM.match(path.name):
            raise ValueError("unexpected capture name")
        files = {}
        for ext,kind in ((".json","mark"),(".txt","txt"),(".msav","msav")):
            raw = local(path.parent, path.with_suffix(ext).name)
            if raw.is_file():
                if raw.stat().st_size > (MAX if kind=="msav" else 2**20):
                    raise ValueError("oversize orphan")
                files[kind] = raw.read_bytes()
        if "mark" not in files:
            raise ValueError("missing orphan identity")
    else:
        files = read_members(path)
    archive = digest(path.read_bytes())
    rel = path.relative_to(root.parent).as_posix()
    if "mark" in files:
        mark = json.loads(files.pop("mark"))
        validate_mark(mark)
    else:
        # Old packages lack reliable match IDs. Different names or bytes remain separate.
        mark = legacy(path, digest(encoded([rel, archive])), files)
    d = mark["data"]
    base = local(root, "marks", key(d["run_id"]), key(d["mark_id"]))
    if (base / "mark.json").exists():
        prior = load(base / "mark.json")
        if prior["data"] != d:
            raise ValueError("conflicting mark identity")
        mark = prior
    else:
        publish(base / "mark.json", encoded(mark))
    origin = local(base, "sources", digest(encoded([rel, archive])) + ".json")
    if not origin.exists():
        publish(origin, encoded(dict(path=rel, sha256=archive, historical=history, added=now())))
    late = None
    if not d.get("legacy") and "png" not in files:
        late = local(path.parent, d["mark_id"] + ".png")
        if late.is_file() and 0 < late.stat().st_size <= MAX:
            files["png"] = late.read_bytes()
    items, missing = [], {}
    for kind in ("txt", "msav", "png"):
        blob = files.get(kind)
        if not blob or (kind == "msav" and d.get("save_failed")):
            missing[kind] = "capture failed" if kind in files else "missing"
            continue
        if kind == "png" and (not blob.startswith(PNG) or not blob.endswith(b"IEND\xaeB\x60\x82")):
            missing[kind] = "incomplete PNG"
            continue
        h = digest(blob)
        item = local(base, "assets", h + "." + kind)
        if not item.exists():
            publish(item, blob)
        items.append(dict(type=kind, path=item.relative_to(root).as_posix(), sha256=h,
                          late=kind == "png" and late is not None, tick=None))
    revisions = sorted(base.glob("evidence-*.json"))
    for old in revisions:
        previous = load(old)["data"]
        if previous["items"] == items and previous["missing"] == missing:
            return late
    ev = record("evidence", dict(run_id=d["run_id"], mark_id=d["mark_id"],
                revision=len(revisions)+1, items=items, missing=missing, refs=[mark["record_id"]]))
    publish(base / ("evidence-%06d.json" % ev["data"]["revision"]), encoded(ev))
    return late


def natural(s):
    return tuple((0, int(p)) if p.isdigit() else (1, p) for p in re.split(r"(\d+)", s))


def watch_status(root,d,sources):
    """A captured mark remains readable even when the original kit or terminal is absent."""
    if "audit" not in d:
        return "legacy_unknown"
    a=d["audit"]
    try:
        if (a["run"]!=d["run_id"] or a["expected"]!=a["sha256"] or a["failed"]
                or not re.fullmatch("[a-f0-9]{64}",a["sha256"])):
            return "identity_conflict"
        instance=str(uuid.UUID(d["instance"]))
        for src in sources:
            kit=local(root.parent,src["path"]).parent.parent
            if not (kit/"watch-plan.json").is_file():
                continue
            manifest=load(kit/"kit.json")
            plan=load(kit/"watch-plan.json")
            job,=[j for j in plan["jobs"] if j["id"]==a["task"]]
            ident=job.get("identity",{})
            expected_flags=",".join(sorted(opt[len("-Dclaudectl."):] for opt in plan["options"]
                                    if opt.startswith("-Dclaudectl.") and opt.split("=",1)[0] not in
                                    ("-Dclaudectl.catalog","-Dclaudectl.localIndustry","-Dclaudectl.localFuel")))
            if (digest((kit/"watch-plan.json").read_bytes())!=manifest["files"]["watch-plan.json"]
                    or manifest["build"]!=d["build"] or manifest["edition"]!=d["release"]
                    or manifest["files"]["claude-control-"+d["build"]+".jar"]!=a["mod"]
                    or manifest["files"]["server-release.jar"]!=a["engine"]
                    or job["digest"]!=a["sha256"] or job["mode"]!=d["game_mode"]
                    or job["seed"]!=d["seed"] or job["win"]!=d["winWave"]
                    or (job["mode"]=="attack")!=a["attackMode"]
                    or expected_flags!=a["flags"] or a["test"]!=job["test"]
                    or digest(encoded(plan["libraries"]))!=a["libraries"]
                    or (ident and (ident["map_id"]!=a["mapId"] or ident["title"].rstrip()!=d["map"].rstrip()))):
                return "identity_conflict"
            for folder in (kit/"运行").glob("*-"+instance):
                receipt=local(kit,folder.relative_to(kit),"config/claude-control/bench/receipts",
                              key(d["run_id"])+".jsonl")
                if not receipt.is_file():
                    continue
                with receipt.open(encoding="utf8") as f:
                    first=json.loads(f.readline())
                    event=next((json.loads(s) for s in f if d["mark_id"] in s),None)
                if (not event or event["event"]!="mark-"+d["mark_id"]
                        or event["tick"]!=d["tick"] or event["wave"]!=d["wave"]
                        or event["seats"]!=d["seats"] or event["winWave"]!=d["winWave"]):
                    return "unverified_mark"
                fields=("run","task","mapId","sha256","flags","libraries","mod","engine","rulesSha")
                if (first["event"]!="start" or first["seed"]!=d["seed"] or first["build"]!=d["build"]
                        or first["automatic"]!=(job["swarm"]=="it")
                        or (not first["automatic"] and first["requested"]!=job["swarm"])
                        or first["winWave"]!=job["win"] or first["title"]!=d["map"]
                        or set(job["plays"].split("+"))-set(first["enabled"].split("+"))
                           and job["plays"] not in ("all","none")
                        or any(first["audit"][k]!=a[k] for k in fields)):
                    return "identity_conflict"
                result=folder/"web/results.jsonl"
                if result.is_file():
                    for line in result.read_text(encoding="utf8").splitlines():
                        row=json.loads(line)
                        if row.get("watchRun")!=d["run_id"]:
                            continue
                        if (not row.get("benchBooth") or row["version"]!=d["build"] or
                                row["seed"]!=d["seed"] or row["audit"]["failed"] or
                                any(row["audit"][k]!=a[k] for k in fields)):
                            return "identity_conflict"
                        return "terminal_linked"
                return "start_linked"
    except (ValueError,TypeError,AttributeError,KeyError,IndexError,OSError):
        return "unverified"
    return "missing_receipt"


def listing(root):
    entries = []
    for path in root.glob("marks/*/*/mark.json"):
        mark = load(local(root, path.relative_to(root)))
        d = mark["data"]
        src = [load(p) for p in sorted(path.parent.glob("sources/*.json"))]
        evidence = [load(p) for p in sorted(path.parent.glob("evidence-*.json"))]
        if not evidence or not src:
            continue
        # An older, incomplete backup must not displace the complete original.
        ev = min(evidence, key=lambda x: (len(x["data"]["missing"]), -x["data"]["revision"]))
        events = [load(p) for p in path.parent.glob("history/*.json")]
        last_change = max((r["recorded_at"] for r in events if r["kind"] == "correction"), default="")
        reviewed = any(r["kind"] == "review" and r["data"]["delivery"] == "shared"
                       and ev["record_id"] in r["data"]["refs"] and r["recorded_at"] > last_change
                       for r in events)
        historical = all(x["historical"] for x in src)
        state = "reviewed" if reviewed else "recheck" if events else "history" if historical else "new"
        entries.append(dict(release=d["release"], number=d["number"], run_id=d["run_id"],
                            identity=watch_status(root,d,src),
                            mark_id=d["mark_id"], mark_ref=mark["record_id"], evidence_ref=ev["record_id"],
                            folder=path.parent.relative_to(root).as_posix(), state=state,
                            missing=list(ev["data"]["missing"]), sources=[s["path"] for s in src]))
    return sorted(entries, key=lambda e:(natural(e["release"]), e["number"], e["run_id"], e["mark_id"]))


def scan(outbox, baseline=False, cache=None):
    root = local(outbox, "测试系统")
    errors = []
    pending = [p for p in outbox.glob("观战-GPT-*/问题/*.json")
               if NUM.match(p.name) and not p.with_suffix(".zip").exists()]
    for path in sorted([*outbox.glob("观战-GPT-*/问题/*.zip"), *pending]):
        try:
            local(outbox, path.relative_to(outbox))
            st = path.stat()
            if path.suffix == ".json" and time.time() - st.st_mtime < 5:
                continue
            snapshot = (st.st_size, st.st_mtime_ns)
            saved = cache.get(path) if cache is not None else None
            if saved and snapshot == saved[0] and (saved[1] is None or not saved[1].exists()):
                continue
            late = ingest(root, path, history=baseline)
            if cache is not None:
                cache[path] = (snapshot, late if late and not late.exists() else None)
        except (OSError, KeyError, IndexError, AttributeError, ValueError, TypeError, zlib.error,
                RuntimeError, EOFError, zipfile.BadZipFile) as e:
            errors.append(dict(path=path.relative_to(outbox).as_posix(), problem=str(e)))
    entries = listing(root)
    summary = dict(entries=entries, errors=errors)
    target = local(root, "inbox", "index.json")
    if not target.exists() or target.read_bytes() != encoded(summary):
        publish(target, encoded(summary), replace=True)
    return summary



def freeze(root, entries):
    if not entries:
        raise ValueError("empty batch")
    batch = record("batch", dict(cutoff=now(), entries=entries))
    batch["data"]["batch_id"] = batch["record_id"]
    publish(local(root, "inbox", batch["record_id"]+".json"), encoded(batch))
    return batch


def evaluate(root, request):
    """Evaluate explicit numeric checks only. A summary row cannot certify a particular battle route."""
    import operator
    ops = {"==": operator.eq, ">=": operator.ge, "<=": operator.le}
    folder = local(root,"cases",key(request["case_id"]))
    check = load(local(folder,key(request["check_id"])+".json"))["data"]
    result = load(local(root,"runs",key(request["run_id"]),"verdict.json"))["data"]
    if request["role"] not in ("baseline","candidate"):
        raise ValueError("unknown role")
    incidents=request.get("covered_incidents",[])
    if (not (request["covered_marks"] or incidents)
            or not set(request["covered_marks"]) <= set(check["marks"])
            or not set(incidents) <= set(check.get("incident_refs",[]))):
        raise ValueError("coverage outside plan")
    if not isinstance(check["conditions"],dict) or not isinstance(check["expected"],dict):
        raise ValueError("human checks require manual review")
    matching = all(k in result["task"] and v == result["task"][k] for k,v in check["conditions"].items())
    measured, passed = {}, []
    for k,(op,threshold) in check["expected"].items():
        actual = result["raw"].get(k)
        if op not in ops or type(threshold) not in (int,float):
            raise ValueError("numeric comparisons only")
        measured[k] = actual
        if type(actual) in (int,float):
            passed.append(ops[op](actual,threshold))
    ok = (matching and check["window"] == "terminal" and result["eligibility"] == "benchmark"
          and passed and len(passed) == len(check["expected"]))
    status = ("pass" if all(passed) else "fail") if ok else "unknown"
    row = record("result",dict(check_id=check["check_id"],run_id=result["run_id"],
        covered_marks=request["covered_marks"],covered_incidents=incidents,observations=measured,status=status,
        refs=[check["check_id"],result["run_id"]],role=request["role"]))
    publish(local(folder,row["record_id"]+".json"),encoded(row))
    return row


def append(root, kind, data):
    """Append local reviews only. No edits to marks, raw measurements or verdicts."""
    if kind in ("review", "correction", "response"):
        base = local(root, "marks", key(data["run_id"]), key(data["mark_id"]))
        m = load(base / "mark.json")
        if kind == "review":
            batch = load(local(root, "inbox", key(data["batch_id"])+".json"))
            if data["delivery"] not in ("draft", "shared", "unknown") or not all(
                    k in data for k in ("observed", "interpretation", "unknowns", "refs")):
                raise ValueError("incomplete review")
            if not any(x["mark_ref"] == m["record_id"] and x["evidence_ref"] in data["refs"]
                       and x["mark_ref"] in data["refs"] for x in batch["data"]["entries"]):
                raise ValueError("mark or evidence not in batch")
        else:
            if not data["text"].strip() or data["target_id"] not in {
                    m["record_id"], *(p.stem for p in base.glob("history/*.json"))}:
                raise ValueError("missing correction target")
        folder = base / "history"
    elif kind in ("case", "check"):
        folder = local(root, "cases", key(data["case_id"]))
        marks = {m["mark_ref"] for m in listing(root)}
        incidents=set(data.get("incident_refs",[]))
        for incident in incidents:
            run=key(incident.removeprefix("incident-"))
            original=load(local(root,"runs",run,"incident.json"))
            if (original["kind"]!="incident" or original["source"]!="program"
                    or original["record_id"]!=incident or original["data"]["run_id"]!=run):
                raise ValueError("unrecognized incident")
        if not (data["marks"] or incidents) or not set(data["marks"]) <= marks:
            raise ValueError("unrecognized mark")
        if kind == "check":
            cases = [load(p)["data"] for p in folder.glob("case-*.json")]
            if not any(set(data["marks"]) <= set(c["marks"]) and
                       incidents <= set(c.get("incident_refs",[])) for c in cases):
                raise ValueError("check not covered by case")
            for field in ("conditions", "window", "expected", "side_effects"):
                if not data[field]:
                    raise ValueError("missing "+field)
        else:
            for field in ("game_history", "review_history", "alternatives", "refs"):
                if field not in data:
                    raise ValueError("missing "+field)
    else:
        raise ValueError("unsupported record type")
    row = record(kind, data, "player" if kind in ("response","correction") else "reviewer", "reviewer")
    if kind == "check":
        data["check_id"] = row["record_id"]
    publish(local(folder, row["record_id"]+".json"), encoded(row))
    return row


def main():
    import sys
    here = Path(__file__).resolve()
    # Packaged next to Watch.java or run from this checkout.
    default = here.parents[3]/"outbox" if here.parent.name == "lab" else here.parent.parent
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("action", choices=["scan","watch","list","batch","append","evaluate"])
    ap.add_argument("--outbox", type=Path, default=default)
    ap.add_argument("--baseline", action="store_true", help="register existing archives as historical")
    ap.add_argument("--release")
    ap.add_argument("--history", action="store_true", help="include historical and shared items")
    args = ap.parse_args()
    out = args.outbox.resolve(strict=True)
    root = local(out, "测试系统")
    if args.action == "evaluate":
        print(json.dumps(evaluate(root,json.load(sys.stdin)),ensure_ascii=False))
        return
    if args.action == "append":
        request = json.load(sys.stdin)
        print(append(root,request["kind"],request["data"])["record_id"])
        return
    if args.action in ("watch","scan"):
        cache, last = {}, None
        while True:
            report = scan(out, args.baseline, cache)
            args.baseline = False
            status = (len(report["entries"]),len(report["errors"]))
            if last != status:
                print("marks=%d errors=%d" % status, flush=True)
                last = status
            if args.action == "scan":
                return
            time.sleep(2)
    rows = [e for e in listing(root) if (args.history or e["state"] in ("new","recheck"))
            and (not args.release or e["release"] == args.release)]
    if args.action == "batch":
        print(freeze(root, rows)["record_id"])
    else:
        for e in rows:
            print(e["release"], e["number"], e["state"], ",".join(e["missing"]) or "ok", e["folder"])


if __name__ == "__main__":
    main()
