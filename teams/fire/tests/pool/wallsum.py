import re,glob,sys
R=[]
for f in glob.glob('/home/user/w/pool/logs/%s/*.txt'%sys.argv[1]):
    t=open(f,encoding='utf8',errors='replace').read()
    m=re.search(r'^(\S+)\tbuildings (\d+)\t(.*?)\tasked (\d+) up (\d+) wet (\d+) dry (\d+)\tshare of stock (\d+)% ?(\S*)\tnew turrets per minute ([\d,-]+)\terrors (\d+)',t,re.M)
    if not m: print('no line',f, t[-200:].replace('\n',' ')); continue
    R.append((m.group(1),int(m.group(2)),m.group(3),*map(int,m.group(4,5,6,7,8)),m.group(9),m.group(10),int(m.group(11)),len(re.findall('CHECK',t))))
print(len(R),'maps, errors',sum(r[10] for r in R),'CHECK lines',sum(r[11] for r in R))
A=[r for r in R if r[3]>0]
print('maps with any order',len(A),'of',sum(1 for r in R if 'places' in r[2]),'maps with places full of fuel; quiet although nothing burns:',sum(1 for r in R if 'nothing here' in r[2]))
print('asked',sum(r[3] for r in A),'stand',sum(r[4] for r in A),'water after 20 s',sum(r[5] for r in A),'dry',sum(r[6] for r in A))
s=sorted(r[7] for r in A); print('share of the scarcest item: median',s[len(s)//2],'90%',s[len(s)*9//10],'max',s[-1])
n=sorted(r[3] for r in A); print('orders in 3 min per map: median',n[len(n)//2],'max',n[-1])
for r in sorted(A,key=lambda r:-r[7])[:6]: print('  most expensive',r[0],r[3],'orders',r[7],'%',r[8],r[9])
for r in A:
    if r[6]: print('  dry',r[0],r[6],'of',r[4])
pl=sum(int(re.match(r'(\d+) places',r[2]).group(1)) for r in R if re.match(r'(\d+) places',r[2])); bare=sum(int(m.group(1)) for r in R for m in [re.search(r', (\d+) not in reach',r[2])] if m)
print('places',pl,'still bare after 3 min',bare)
