import json,os,subprocess,sys,time,shutil
from concurrent.futures import ThreadPoolExecutor
HERE=os.path.dirname(os.path.abspath(__file__))
WORK=os.environ.get('ARENA','/tmp/arena')            # 每场一个文件夹，别放共享文件夹里
JAR=os.environ.get('SERVER_JAR',WORK+'/server.jar')   # v160.9 的 server-release.jar
MAP=os.environ.get('MAP',WORK+'/littoralShipyard.msav')
MAPNAME=os.environ.get('MAPNAME','Littoral_Shipyard') # 服务器里 maps all 显示的名字，不是文件名
def one(s,wall=100):
    d=f"{WORK}/runs/{s['name']}"; shutil.rmtree(d,ignore_errors=True)
    os.makedirs(d+'/config/mods/lab/scripts'); os.makedirs(d+'/config/maps')
    shutil.copy(MAP,d+'/config/maps/')
    json.dump({"name":"lab","displayName":"lab","author":"t","version":"1","minGameVersion":"154"},open(d+'/config/mods/lab/mod.json','w'))
    shutil.copy(os.environ.get('SCRIPT',HERE+'/打基地.js'),d+'/config/mods/lab/scripts/main.js'); json.dump(s,open(d+'/config/scn.json','w'))
    port=7000+abs(hash(s['name']))%2000
    p=subprocess.Popen(['java','-Xmx1500m','-jar',JAR,f'config port {port}'],cwd=d,stdin=subprocess.PIPE,stdout=open(d+'/log','w'),stderr=subprocess.STDOUT)
    t=time.time(); time.sleep(7); p.stdin.write(f'host {MAPNAME} attack\n'.encode()); p.stdin.flush()
    while p.poll() is None and time.time()-t<wall: time.sleep(1)
    if p.poll() is None: p.kill()
    out=[l.split('LAB ')[1].strip().replace('\x1b[0m','') for l in open(d+'/log',errors='replace') if 'LAB ' in l]
    err=[l for l in open(d+'/log',errors='replace') if 'Exception' in l or 'rror' in l][:3]
    return s['name'],round(time.time()-t),out,err
if __name__=='__main__':
    sc=json.load(open(sys.argv[1])); full=len(sys.argv)>2
    with ThreadPoolExecutor(4) as ex:
        for n,w,o,e in ex.map(one,sc):
            sys.stdout.flush()
            print(f'== {n} wall={w}s'); print('\n'.join(o if full else o[:1]+o[-3:])); 
            if e: print('  ERR',*e)
