# probe.py: what a client sees of every building against what the server has (needs the debug jar with `plant probe`)
import re,subprocess,statistics as st,collections,sys
D='/root/w/r2-live/live/'
js='js var s="";Groups.build.each(cons(b=>{if(b.team==Vars.state.rules.defaultTeam&&b.tile.x>400&&b.tile.x<500&&b.tile.y>270&&b.tile.y<350)s+=b.tile.x+","+b.tile.y+" "+b.block.name+" "+b.efficiency+" "+(b.items==null?0:b.items.total())+" "+(b.liquids==null?0:b.liquids.currentAmount())+" "+(b.power==null?0:b.power.status)+" "+(b.link===undefined||b.block.name.indexOf("bridge")<0?b.rotation:b.link)+"|"}));"PROBE "+s'
def parse(t):
    t=re.sub(r'\x1b\[[0-9;]*m','',t); t=t[t.rindex('PROBE ')+6:].strip()
    return {(a[0],a[1]):list(map(float,a[2:7])) for a in (x.split() for x in t.split('|') if x.strip()) if len(a)==7}
diff=collections.defaultdict(lambda:[[] for _ in range(5)]); mean=collections.defaultdict(lambda:[[] for _ in range(5)]); only=[0,0]
for k in range(int(sys.argv[1]) if len(sys.argv)>1 else 8):
    p=subprocess.Popen([D+'m'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True)
    s=subprocess.run([D+'server','cmd',js],env={'N':'1','PATH':'/usr/bin:/bin:/usr/local/bin'},capture_output=True,text=True).stdout
    c=p.communicate('plant probe\n')[0]
    s,c=parse(s),parse(c); only[0]+=len(s.keys()-c.keys()); only[1]+=len(c.keys()-s.keys())
    for q in s.keys()&c.keys():
        for i in range(5): diff[q[1]][i].append(abs(s[q][i]-c[q][i])); mean[q[1]][i].append(s[q][i])
print('only on server',only[0],'only on client',only[1]); print('block | mean on server and mean difference of: efficiency, items, liquid, power, link/rotation')
for b in sorted(diff): print(b,len(diff[b][0]),*[f'{st.mean(mean[b][i]):.2f}/{st.mean(diff[b][i]):.2f}' for i in range(4)],'wrong links',sum(x>0 for x in diff[b][4]))
