import json,sys
for l in sys.stdin:
    if not l.startswith('{"case"'): print(l.rstrip()[:300]); continue
    j=json.loads(l); e=j.get('events','')
    print(f"{j['case'][5:95]:90s} rate={j['rate']:5d} first={j['first']:5.1f} blk={j['blocks']} bs={j.get('buildSec')} pw={j['power']} box={j['boxesLeft']} u={j['units']}"+(f" hungry={j['hungryPct']}%" if 'hungryPct' in j else '')+(f"\n     {e}\n     perMin={j['perMin']}" if e else ''))
