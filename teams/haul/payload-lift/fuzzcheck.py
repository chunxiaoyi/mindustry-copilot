import json
base={30:2066,80:1275,150:848}; bad=0;n=0;w=9
for l in open('/tmp/work/payload/out/fuzz.jsonl'):
    j=json.loads(l); c=dict(x.split('=',1) for x in j['case'].split() if '=' in x); d=int(c['d']); n+=1
    r=j['rate']/base[d]; w=min(w,r)
    if r<0.9 or j['boxesLeft']!=3: bad+=1; print(round(r,2),d,'pads',c['fpads'],'boxes',j['boxesLeft'],j['events'][:300],j['perMin'])
print(n,'runs',bad,'bad, worst last-8-minutes rate / undisturbed rate =',round(w,2))
