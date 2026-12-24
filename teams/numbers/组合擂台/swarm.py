from gen import *
import json
B=4000
sw=lambda am,ex='': ('swarmer',1,f'ammo={am} {ex}'.strip())
cy=lambda am,ex='': ('cyclone',1,f'ammo={am} {ex}'.strip())
b='blast-compound'; W=('wave',3,'coolant=cryofluid')
sets={
 '蜂群爆混':fill(B,[sw(b)]),
 '蜂群爆混 水冷':fill(B,[sw(b,'coolant=water')]),
 '蜂群爆混 冷冻冷却':fill(B,[sw(b,'coolant=cryofluid')]),
 '蜂群爆混+冷冻波浪':fill(B,[sw(b)],[W]),
 '蜂群爆混 冷冻冷却+冷冻波浪':fill(B,[sw(b,'coolant=cryofluid')],[W]),
 '蜂群爆混+冷冻海啸':fill(B,[sw(b)],[('tsunami',1,'coolant=cryofluid')]),
 '蜂群爆混+超速投影':fill(B,[sw(b)],[('overdrive-projector',1,'')]),
 '蜂群爆混 冷冻冷却+冷冻波浪+超速投影':fill(B,[sw(b,'coolant=cryofluid')],[W,('overdrive-projector',1,'')]),
 '蜂群爆混+合金气旋':fill(B,[sw(b),cy('surge-alloy')]),
 '蜂群爆混+合金气旋 都接冷冻':fill(B,[sw(b,'coolant=cryofluid'),cy('surge-alloy','coolant=cryofluid')]),
 '蜂群爆混+塑钢浪涌':fill(B,[sw(b),('ripple',1,'ammo=plastanium')]),
 '蜂群爆混+钍齐射':fill(B,[sw(b),('salvo',1,'ammo=thorium')]),
 '蜂群合金':fill(B,[sw('surge-alloy')]),
 '蜂群合金+冷冻波浪':fill(B,[sw('surge-alloy')],[W]),
 '蜂群硫化物':fill(B,[sw('pyratite')]),
 '合金气旋 冷冻冷却':fill(B,[cy('surge-alloy','coolant=cryofluid')]),
}
E={'堡垒群':['wave 1 fortress 60'],
   '厚甲':['wave 1 scepter 4','wave 1 fortress 8'],
   '空军':['wave 1 flare 90','wave 2 horizon 110','wave 4 zenith 60'],
   '混编':['wave 1 dagger 120','wave 1 mace 50','wave 2 fortress 26','wave 4 horizon 55','wave 6 zenith 24']}
ids={}
for i,(n,p) in enumerate(sets.items()):
    for j,(e,w) in enumerate(E.items()):
        k=f's{i:02d}{j}'; ids[k]=(n,e,round(cost(p)),sum(S[b]**2*c for b,c,_ in p)); scn(k,p,w)
json.dump(ids,open('/tmp/cb/swarm.json','w'),ensure_ascii=False)
print(len(ids)); print([(n,[(x[0],x[1]) for x in p],round(cost(p))) for n,p in sets.items()])
