from gen import *
import json
A=180
def fill(_,mains,fixed=()):
    left=A-sum(S[b]**2*n for b,n,a in fixed); r=list(fixed); tw=sum(w for _,w,_ in mains)
    for b,w,a in mains: r.append((b,max(1,round(left*w/tw/S[b]**2)),a))
    return r
B=0
cy=lambda am,ex='': ('cyclone',1,f'ammo={am} {ex}'.strip())
sp=lambda am,ex='': ('spectre',1,f'ammo={am} {ex}'.strip())
dome=('overdrive-dome',1,'items=phase-fabric+silicon')
sw=lambda am,ex='': ('swarmer',1,f'ammo={am} {ex}'.strip())
b='blast-compound'
sets={
 '蜂群爆混':fill(B,[sw(b)]),
 '蜂群爆混 冷冻冷却':fill(B,[sw(b,'coolant=cryofluid')]),
 '蜂群爆混 冷冻+大超速':fill(B,[sw(b,'coolant=cryofluid')],[dome]),
 '蜂群爆混+合金气旋 冷冻+大超速':fill(B,[sw(b,'coolant=cryofluid'),cy('surge-alloy','coolant=cryofluid')],[dome]),
 '钍幽灵+蜂群爆混 冷冻+大超速':fill(B,[sp('thorium','coolant=cryofluid'),sw(b,'coolant=cryofluid')],[dome]),
}
E={'堡垒海':['wave 1 fortress 130'],
   'T4':['wave 1 scepter 6'],
   'T5':['wave 1 reign 3'],
   '高级空军':['wave 1 zenith 45','wave 2 antumbra 4','wave 2 eclipse 1'],
   '混编':['wave 1 fortress 40','wave 1 scepter 3','wave 2 reign 1','wave 4 zenith 20','wave 4 antumbra 2']}
if __name__=='__main__':
    ids={}
    for i,(n,p) in enumerate(sets.items()):
        for j,(e,w) in enumerate(E.items()):
            k=f'k{i:02d}{j}'
            try: scn(k,p,w)
            except SystemExit as x: print(n,x); break
            ids[k]=(n,e,round(cost(p)),sum(S[b]**2*c for b,c,_ in p))
    json.dump(ids,open('/tmp/cb/late2.json','w'),ensure_ascii=False)
    print(len(ids),sorted({(v[0],v[2],v[3]) for v in ids.values()},key=lambda q:q[1])[:30])
