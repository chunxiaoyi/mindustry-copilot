"""Witness policy. All information comes from the observation. One action per response."""
import sys,json
def act(s):
    cx,cy=s["core"][:2]; bag=s["carried"]
    ore=set(map(tuple,s["ore"]))
    sites=[(x,y) for x,y in ore if {(x+1,y),(x,y+1),(x+1,y+1)}<=ore]
    if not sites:return "wait"
    x,y=min(sites)
    # Pick the side that leaves a straight feed pointed toward the middle.
    dx=1 if x<cx else -1
    rot=0 if dx>0 else 2
    start=x+2 if dx>0 else x-1
    target=start+3*dx
    plan=[("mechanical-drill",x,y,0),("duo",target,y,0)]
    plan.extend(("conveyor",start+dx*i,y,rot) for i in range(3))
    stands={(a,b):(name,r,ammo) for name,a,b,r,ammo in s["buildings"]}
    if s["queued"]:return "wait"
    for name,a,b,r in plan:
        if (a,b) in stands and stands[a,b][0]==name:continue
        if s["core"][2]<s["costs"][name]:
            if bag:return f"put {cx} {cy}"
            spare=[p for p in sorted(ore) if p not in {(x,y),(x+1,y),(x,y+1),(x+1,y+1)}]
            mx,my=min(spare,key=lambda p:(p[0]-cx)**2+(p[1]-cy)**2)
            return f"mine {mx} {my}"
        return f"build {name} {a} {b} {r}"
    if s["core"][2]<15:
        if bag:return f"put {cx} {cy}"
        for a,b in sorted(ore):
            if abs(a-cx)<=2:return f"mine {a} {b}"
    return "stop"
if __name__=="__main__":
    for line in sys.stdin:
        print(act(json.loads(line)),flush=True)
