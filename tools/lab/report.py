"""Read-only analysis. Outcome and admission to a paired comparison are independent."""
import argparse
from pathlib import Path
from feedback import load


def acceptance(report):
    trials={v["task_id"]:v for v in report["attempts"]}
    def check(condition, name):
        if not condition:
            raise ValueError("acceptance failed: "+name)
    check(len(trials)==12 and len(report["attempts"])==12,"job accounting")
    for name in ("lead-kick","lead-removed","helper-kick","helper-removed","helper-team","helper-kick-finish"):
        row=trials[name]
        wanted=1 if name.startswith("lead") else 2
        reason="kicked" if "kick" in name else name.split("-")[1]
        check(row["eligibility"]=="invalid" and "seat_loss" in row["reasons"]
              and any(s["seat"]==wanted and s["exit"]==reason for s in row["raw"]["seatHistory"]),name)
    check(trials["helper-crash"]["reasons"]==["process_crash"],"crash attribution")
    check(any(s["seat"]==2 and s["exit"]=="shrink" for s in
              trials["helper-shrink"]["raw"]["seatHistory"]),"shrink")
    check(any(s["seat"]==2 and s["lives"]>=2 for s in
              trials["helper-death"]["raw"]["seatHistory"]),"respawn")
    for name in ("helper-shrink","helper-death","standard","paced"):
        check(trials[name]["eligibility"]=="diagnostic" and not trials[name]["reasons"],name)
    check(trials["paced"]["outcome"]=="TIMEOUT","simulated deadline")
    check(trials["normal-waves"]["eligibility"]=="benchmark" and
          trials["normal-waves"]["outcome"] in ("WIN","LOSS"),"full match")
    check(report["counts"]["valid"]==1,"diagnostic rows excluded")


def pair(a,b):
    def final(report):
        return {v["task_id"]:v for v in report["attempts"]}
    left,right=final(a),final(b)
    for name in sorted(left.keys()|right.keys()):
        x,y=left.get(name),right.get(name)
        if not x or not y:
            yield name,"missing task"
        elif x["eligibility"]!="benchmark" or y["eligibility"]!="benchmark":
            yield name,"outside benchmark"
        elif (not all(k in x and k in y and x[k]==y[k] for k in ("rule_version","task","map_digest","workers"))
              or x["raw"].get("enabled")!=y["raw"].get("enabled")
              or any(x["raw"].get("audit",{}).get(k)!=y["raw"].get("audit",{}).get(k)
                     for k in ("flags","libraries","engine","rulesSha","attackMode","test"))):
            yield name,"different conditions"
        else:
            fields=("result","wave","lost","built","ms99")
            yield name," ".join(f"{f}={x['raw'].get(f)}->{y['raw'].get(f)}" for f in fields)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("batch",type=Path)
    p.add_argument("--acceptance",action="store_true")
    p.add_argument("--compare",type=Path)
    opts=p.parse_args()
    r=load(opts.batch/"report.json")
    if opts.acceptance:
        acceptance(r)
        print("12 acceptance scenarios passed")
    print(r["counts"])
    for t in r["attempts"]:
        print(t["task_id"],t["attempt"],t["run_id"],t["outcome"],t["eligibility"],t["raw"].get("wave"),t["reasons"])
    if opts.compare:
        left,right=load(opts.batch/"plan.json"),load(opts.compare/"plan.json")
        if any(left.get(k)!=right.get(k) for k in set(left)|set(right) if k not in ("mod_sha","jobs")):
            p.error("different runner, engine, preflight, JVM or batch conditions")
        for name,comparison in pair(r,load(opts.compare/"report.json")):
            print(name,comparison)
