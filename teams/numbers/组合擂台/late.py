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
sets={
 '钍幽灵':fill(B,[sp('thorium')]),
 '石墨幽灵':fill(B,[sp('graphite')]),
 '硫化物幽灵':fill(B,[sp('pyratite')]),
 '钍幽灵 冷冻冷却':fill(B,[sp('thorium','coolant=cryofluid')]),
 '钍幽灵+大超速':fill(B,[sp('thorium')],[dome]),
 '钍幽灵 冷冻+大超速':fill(B,[sp('thorium','coolant=cryofluid')],[dome]),
 '钍幽灵+冷冻波浪':fill(B,[sp('thorium')],[('wave',5,'coolant=cryofluid')]),
 '熔毁 水冷':fill(B,[('meltdown',1,'coolant=water')]),
 '熔毁 冷冻冷却':fill(B,[('meltdown',1,'coolant=cryofluid')]),
 '熔毁 冷冻+大超速':fill(B,[('meltdown',1,'coolant=cryofluid')],[dome]),
 '合金气旋':fill(B,[cy('surge-alloy')]),
 '合金气旋+水海啸':fill(B,[cy('surge-alloy')],[('tsunami',3,'coolant=water')]),
 '合金气旋+水波浪':fill(B,[cy('surge-alloy')],[('wave',8,'coolant=water')]),
 '合金气旋 冷冻冷却':fill(B,[cy('surge-alloy','coolant=cryofluid')]),
 '合金气旋+大超速':fill(B,[cy('surge-alloy')],[dome]),
 '合金气旋 冷冻+大超速':fill(B,[cy('surge-alloy','coolant=cryofluid')],[dome]),
 '合金气旋+水波浪+大超速':fill(B,[cy('surge-alloy')],[('wave',6,'coolant=water'),dome]),
 '塑钢气旋+大超速':fill(B,[cy('plastanium')],[dome]),
 '钍幽灵+合金气旋':fill(B,[sp('thorium'),cy('surge-alloy')]),
 '钍幽灵+熔毁':fill(B,[sp('thorium'),('meltdown',1,'coolant=cryofluid')]),
 '钍齐射+大超速':fill(B,[('salvo',1,'ammo=thorium')],[dome]),
 '塑钢浪涌+合金气旋':fill(B,[('ripple',1,'ammo=plastanium'),cy('surge-alloy')]),
 '雷光钍+大超速':fill(B,[('fuse',1,'ammo=thorium')],[dome]),
 '蜂群合金+大超速':fill(B,[('swarmer',1,'ammo=surge-alloy')],[dome]),
 '石墨幽灵 冷冻+大超速':fill(B,[sp('graphite','coolant=cryofluid')],[dome]),
 '钍幽灵 冷冻+合金气旋 冷冻+大超速':fill(B,[sp('thorium','coolant=cryofluid'),cy('surge-alloy','coolant=cryofluid')],[dome]),
 '恶兆+合金气旋':fill(B,[cy('surge-alloy')],[('foreshadow',2,'ammo=surge-alloy coolant=cryofluid')]),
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
            k=f'l{i:02d}{j}'
            try: scn(k,p,w)
            except SystemExit as x: print(n,x); break
            ids[k]=(n,e,round(cost(p)),sum(S[b]**2*c for b,c,_ in p))
    json.dump(ids,open('/tmp/cb/late.json','w'),ensure_ascii=False)
    print(len(ids),sorted({(v[0],v[2],v[3]) for v in ids.values()},key=lambda q:q[1])[:30])
