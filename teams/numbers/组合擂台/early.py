from gen import *
import json
B=900
sets={
 '双管铜':fill(B,[('duo',1,'ammo=copper')]),
 '双管石墨':fill(B,[('duo',1,'ammo=graphite')]),
 '双管硅':fill(B,[('duo',1,'ammo=silicon')]),
 '冰雹石墨':fill(B,[('hail',1,'ammo=graphite')]),
 '双管+冰雹 石墨':fill(B,[('duo',1,'ammo=graphite'),('hail',1,'ammo=graphite')]),
 '蓝瑟':fill(B,[('lancer',1,'')]),
 '蓝瑟+双管石墨':fill(B,[('lancer',1,''),('duo',1,'ammo=graphite')]),
 '电弧':fill(B,[('arc',1,'')]),
 '电弧+水波浪':fill(B,[('arc',1,'')],[('wave',1,'coolant=water')]),
 '电弧+两座水波浪':fill(B,[('arc',1,'')],[('wave',2,'coolant=water')]),
 '齐射石墨':fill(B,[('salvo',1,'ammo=graphite')]),
 '齐射钍':fill(B,[('salvo',1,'ammo=thorium')]),
 '焦炭喷火':fill(B,[('scorch',1,'ammo=coal')]),
 '浪涌石墨':fill(B,[('ripple',1,'ammo=graphite')]),
 '气旋玻璃':fill(B,[('cyclone',1,'ammo=metaglass')]),
 '双管石墨+冷冻波浪':fill(B,[('duo',1,'ammo=graphite')],[('wave',1,'coolant=cryofluid')]),
 '分裂玻璃+双管石墨':fill(B,[('scatter',1,'ammo=metaglass'),('duo',1,'ammo=graphite')]),
 '分裂玻璃+冰雹石墨':fill(B,[('scatter',1,'ammo=metaglass'),('hail',1,'ammo=graphite')]),
}
E={'尖刀':['wave 1 dagger 40'],'战锤':['wave 1 mace 14'],'堡垒':['wave 1 fortress 6'],'空军':['wave 1 flare 20','wave 2 horizon 14'],
   '混编':['wave 1 dagger 20','wave 1 mace 6','wave 2 crawler 15','wave 3 flare 8','wave 4 horizon 6']}
if __name__=='__main__':
    ids={}
    for i,(n,p) in enumerate(sets.items()):
        for j,(e,w) in enumerate(E.items()):
            k=f'e{i:02d}{j}'; scn(k,p,w); ids[k]=(n,e,round(cost(p)),sum(S[b]**2*c for b,c,_ in p))
    json.dump(ids,open('/tmp/cb/early.json','w'),ensure_ascii=False); print(len(ids),sorted({v[2] for v in ids.values()}))
