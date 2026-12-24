cd /home/user/w/pkg && rm -f mindustry-server.zip && python3 - <<'P'
import zipfile,os
z=zipfile.ZipFile('mindustry-server.zip','w',zipfile.ZIP_DEFLATED)
for r,d,f in os.walk('mindustry-server'):
    for x in sorted(f):
        if x=='server-release.jar': continue
        p=os.path.join(r,x); z.write(p)
print(*z.namelist(),sep='\n')
P
