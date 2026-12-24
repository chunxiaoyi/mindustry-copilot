from gen import *
B=4000
cy=lambda am,ex='': ('cyclone',1,f'ammo={am} {ex}'.strip())
sets={
 '气旋玻璃':fill(B,[cy('metaglass')]),
 '气旋塑钢':fill(B,[cy('plastanium')]),
 '气旋爆混':fill(B,[cy('blast-compound')]),
 '气旋合金':fill(B,[cy('surge-alloy')]),
 '合金气旋+水海啸':fill(B,[cy('surge-alloy')],[('tsunami',1,'coolant=water')]),
 '合金气旋+水波浪':fill(B,[cy('surge-alloy')],[('wave',3,'coolant=water')]),
 '爆混气旋+冷冻波浪':fill(B,[cy('blast-compound')],[('wave',3,'coolant=cryofluid')]),
 '塑钢气旋+冷冻波浪':fill(B,[cy('plastanium')],[('wave',3,'coolant=cryofluid')]),
 '合金气旋+冷冻波浪':fill(B,[cy('surge-alloy')],[('wave',3,'coolant=cryofluid')]),
 '合金气旋 水冷':fill(B,[cy('surge-alloy','coolant=water')]),
 '合金气旋 冷冻冷却':fill(B,[cy('surge-alloy','coolant=cryofluid')]),
 '合金气旋+超速投影':fill(B,[cy('surge-alloy')],[('overdrive-projector',1,'')]),
 '浪涌石墨':fill(B,[('ripple',1,'ammo=graphite')]),
 '浪涌塑钢':fill(B,[('ripple',1,'ammo=plastanium')]),
 '浪涌爆混+冷冻波浪':fill(B,[('ripple',1,'ammo=blast-compound')],[('wave',3,'coolant=cryofluid')]),
 '齐射石墨':fill(B,[('salvo',1,'ammo=graphite')]),
 '齐射钍':fill(B,[('salvo',1,'ammo=thorium')]),
 '齐射硅':fill(B,[('salvo',1,'ammo=silicon')]),
 '齐射硫化物+石油波浪':fill(B,[('salvo',1,'ammo=pyratite')],[('wave',3,'coolant=oil')]),
 '蜂群爆混':fill(B,[('swarmer',1,'ammo=blast-compound')]),
 '蜂群爆混+冷冻波浪':fill(B,[('swarmer',1,'ammo=blast-compound')],[('wave',3,'coolant=cryofluid')]),
 '蜂群合金+水波浪':fill(B,[('swarmer',1,'ammo=surge-alloy')],[('wave',3,'coolant=water')]),
 '雷光钍':fill(B,[('fuse',1,'ammo=thorium')]),
 '蓝瑟':fill(B,[('lancer',1,'')]),
 '电弧+水波浪':fill(B,[('arc',1,'')],[('wave',6,'coolant=water')]),
 '电弧':fill(B,[('arc',1,'')]),
 '钍幽灵+钍齐射':fill(B,[('salvo',1,'ammo=thorium')],[('spectre',1,'ammo=thorium')]),
 '合金气旋+塑钢浪涌':fill(B,[cy('surge-alloy'),('ripple',1,'ammo=plastanium')]),
 '玻璃气旋+石墨浪涌':fill(B,[cy('metaglass'),('ripple',1,'ammo=graphite')]),
 '钍齐射+石墨浪涌':fill(B,[('salvo',1,'ammo=thorium'),('ripple',1,'ammo=graphite')]),
}
import json
E={'小兵海':['wave 1 dagger 160','wave 1 mace 64','wave 3 crawler 120'],
   '堡垒群':['wave 1 fortress 34'],
   '厚甲':['wave 1 scepter 4','wave 1 fortress 8'],
   '空军':['wave 1 flare 60','wave 2 horizon 70','wave 4 zenith 40'],
   '混编':['wave 1 dagger 70','wave 1 mace 28','wave 2 fortress 14','wave 4 horizon 32','wave 6 zenith 14']}
if __name__=='__main__':
    ids={}
    for i,(n,p) in enumerate(sets.items()):
        for j,(e,w) in enumerate(E.items()):
            k=f'm{i:02d}{j}'; ids[k]=(n,e,round(cost(p)),sum(S[b]**2*c for b,c,_ in p)); scn(k,p,w)
    json.dump(ids,open('/tmp/cb/mid.json','w'),ensure_ascii=False)
    print(len(ids),sorted({v[2] for v in ids.values()}))
