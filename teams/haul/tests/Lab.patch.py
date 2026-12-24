import re,sys
p=sys.argv[1]
s=open(p).read()
s=s.replace("static void run(String[] args) throws Exception{ Cases.run(Integer.parseInt(args[0])); }","static void run(String[] args) throws Exception{ if(args[0].equals(\"halt\")) HaltProbe.all(); else Cases.run(Integer.parseInt(args[0])); }")
open(p,'w').write(s)
