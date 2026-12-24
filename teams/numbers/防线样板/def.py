import glob,collections
f=glob.glob('base-buildings.tsv')[0]
B=[l.rstrip('\n').split('\t') for l in open(f) if not l.startswith('#')]
B=[(b[0],int(b[1]),int(b[2])) for b in B]
T={'spectre':('幽',4),'ripple':('涌',3),'meltdown':('熔',4),'cyclone':('旋',3),'tsunami':('啸',3),'wave':('波',2),'lancer':('蓝',2),'scatter':('散',2)}
t=[b for b in B if b[0] in T]
for b in sorted(t,key=lambda b:(b[1]//40,b[2])): print(b,end=' ')
print(); print([b for b in B if 'core' in b[0]]); 
W=[b for b in B if 'wall' in b[0]]; print('walls',W)
print('fix',[b for b in B if b[0] in('mender','mend-projector','repair-turret','overdrive-projector','overdrive-dome','force-projector')])
