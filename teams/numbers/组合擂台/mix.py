from gen import *
import json
B=4000
sw=lambda am,ex='': ('swarmer',1,f'ammo={am} {ex}'.strip())
cy=lambda am,ex='': ('cyclone',1,f'ammo={am} {ex}'.strip())
b='blast-compound'; W=('wave',3,'coolant=cryofluid')
T=('tsunami',1,'coolant=water'); cr='coolant=cryofluid'
sets={
 '合金气旋 冷冻冷却':fill(B,[cy('surge-alloy',cr)]),
 '合金气旋 冷冻冷却+水海啸':fill(B,[cy('surge-alloy',cr)],[T]),
 '合金气旋 冷冻冷却+水波浪':fill(B,[cy('surge-alloy',cr)],[('wave',3,'coolant=water')]),
 '合金气旋+水海啸':fill(B,[cy('surge-alloy')],[T]),
 '合金气旋':fill(B,[cy('surge-alloy')]),
}
E={'小兵海':['wave 1 dagger 260','wave 1 mace 110','wave 3 crawler 200'],'堡垒群':['wave 1 fortress 60'],
   '厚甲':['wave 1 scepter 4','wave 1 fortress 8'],
   '空军':['wave 1 flare 90','wave 2 horizon 110','wave 4 zenith 60'],
   '混编':['wave 1 dagger 120','wave 1 mace 50','wave 2 fortress 26','wave 4 horizon 55','wave 6 zenith 24']}
ids={}
for i,(n,p) in enumerate(sets.items()):
    for j,(e,w) in enumerate(E.items()):
        k=f'x{i:02d}{j}'; ids[k]=(n,e,round(cost(p)),sum(S[b]**2*c for b,c,_ in p)); scn(k,p,w)
json.dump(ids,open('/tmp/cb/mix.json','w'),ensure_ascii=False)
print(len(ids)); print([(n,[(x[0],x[1]) for x in p],round(cost(p))) for n,p in sets.items()])
