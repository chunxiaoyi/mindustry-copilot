# 像人一样在终端里跑：tty.py <命令> <回答1> <回答2>…   看到问句就答
import os,pty,sys,select,time,re
cmd,answers=sys.argv[1],sys.argv[2:]
pid,fd=pty.fork()
if pid==0: os.execvp('docker',['docker','exec','-it','-w','/root',os.environ.get('C','c1'),'bash','-c',cmd])
buf=b'';t=time.time()
while time.time()-t<150:
    r,_,_=select.select([fd],[],[],1)
    if r:
        try: d=os.read(fd,4096)
        except OSError: break
        if not d: break
        sys.stdout.buffer.write(d);sys.stdout.flush();buf+=d
        if re.search('：$'.encode(),buf) and answers and (b'y' in buf[-40:] or '回车'.encode() in buf[-90:]):
            time.sleep(.3);os.write(fd,(answers.pop(0)+'\n').encode());buf=b''
