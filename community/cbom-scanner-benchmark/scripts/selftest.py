#!/usr/bin/env python3
"""The list's own CBOMs, scored like a tool, must find every row exactly. Exit code 1 if not."""
import sys,os; sys.path.insert(0,os.path.dirname(os.path.abspath(__file__))); sys.dont_write_bytecode=True
import collections,json
import score as s
from common import CB,HERE,X,norm
bad=[];unread=0;n=0
for cb in CB:
    seen=set(); ks=[]; un=collections.Counter()
    for c in json.load(open(f'{HERE}/list/{cb}.cbom.cdx.json'))['components']:
        for o in c['evidence']['occurrences']:
            nm=c['name']
            try: a=norm('X509-CERT' if nm.startswith('CA certificates') else nm)[0]
            except KeyError: un[nm]+=1; continue
            ks.append((cb,o['location'],o.get('line') or 0,a))
    how={}; unread+=sum(un.values())
    for k in ks:
        for i,m in s.judge(k)[1].items():
            if how.get(i)!=X: how[i]=m
    rows=[r for r in s.P if r['target']==cb]; n+=len(rows); miss=[r for r in rows if how.get(r['id'])!=X]; bad+=miss
    print(cb,len(rows)-len(miss),'of',len(rows),'unread names',dict(un),[(r['kind'],r['algorithm'],r['file'],r['line']) for r in miss])
print('total',n-len(bad),'of',n)
sys.exit(1 if bad or unread else 0)
