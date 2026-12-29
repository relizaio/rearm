#!/usr/bin/env python3
"""normalised/ + list/ -> comparison/. One rule set for every tool.
A list row is EXACT if a report in the same file within 3 lines names that algorithm, GENERAL if it only names its family (SHA-2 for SHA-256).
A report naming no algorithm, or only the hash inside a listed algorithm, does not find the row."""
import sys,os; sys.path.insert(0,os.path.dirname(os.path.abspath(__file__))); sys.dont_write_bytecode=True
import csv
from common import CB,CDXONLY,F,FILTERED,HERE,QRP,SHOW,MATCHED,Scoper,TOOLS,X,compat,component,load_list,load_records,near
from collections import Counter,defaultdict
L=load_list(); P=[r for r in L if r['scope']=='product']; scope=Scoper(L)
CFG=TOOLS+list(FILTERED)+list(CDXONLY)+[MATCHED]; BASE=TOOLS
REC=load_records(CFG)
SITE=lambda r:(r['target'],r['file'],r['line'],r['kind'])
BY=defaultdict(list)
for r in P: BY[(r['target'],r['file'])].append(r)
def ran(t): return ['backend'] if t=='cbomkit300b3' else CB
R={t:{} for t in CFG}
for r in REC: R[r['tool']].setdefault((r['codebase'],r['file'],r['line'],r['algorithm']),r)
def reports(t,cbs): return [k for k in R[t] if k[0] in cbs and scope(k[0],k[1],k[2])=='product']
def judge(k,tol=3,perfile=False):
    "verdict for one report, and the rows it matches"
    hit={}; near_any=inside=False
    for row in BY.get(k[:2],[]):
        if not(perfile or near(row,k[2],tol)): continue
        near_any=True; m=compat(k[3],row)
        if m: hit[row['id']]=m
        elif component(k[3],row['algorithm']): inside=True
    v='nameless' if k[3]=='NO-ALGORITHM' else 'certificate_item' if k[3]=='X509' else 'right' if X in hit.values() else 'right_general' if hit else 'hash_inside_listed' if inside else 'other_algorithm_here' if near_any else 'no_listed_use_here'
    return v,hit
def one_to_one(ks,**kw):
    "each report may satisfy one row only (maximum matching)"
    adj={k:list(judge(k,**kw)[1]) for k in ks}; owner={}
    def go(k,seen):
        for r in adj[k]:
            if r in seen: continue
            seen.add(r)
            if r not in owner or go(owner[r],seen): owner[r]=k; return True
        return False
    return sum(go(k,set()) for k in adj)
def score(t,cbs,**kw):
    ks=reports(t,cbs); how={}; V=Counter(); vd={}
    for k in ks:
        v,h=judge(k,**kw); V[v]+=1; vd[k]=v
        for i,m in h.items():
            if how.get(i)!=X: how[i]=m
    rows=[r for r in P if r['target'] in cbs]; ex=[r for r in rows if how.get(r['id'])==X]; ge=[r for r in rows if how.get(r['id'])==F]
    st=lambda rs:len({SITE(r) for r in rs}); named=sum(V.values())-V['nameless']-V['certificate_item']; right=V['right']+V['right_general']; allright=right+sum(v=='certificate_item' and bool(judge(k,**kw)[1]) for k,v in vd.items())
    return dict(n=len(rows),ex=len(ex),ge=len(ge),any=len(ex)+len(ge),sites=st(rows),fs=st(ex+ge),fsx=st(ex),d=sum(r['kind']=='direct' for r in rows),fd=sum(r['kind']=='direct' for r in ex+ge),fdx=sum(r['kind']=='direct' for r in ex),V=V,named=named,right=right,allright=allright,how=how,vd=vd,ks=ks)
pc=lambda a,b:f'{100*a/b:.0f}%' if b else '-'
def tab(h,rows): return '| '+' | '.join(h)+' |\n|'+'---|'*len(h)+'\n'+''.join('| '+' | '.join(map(str,r))+' |\n' for r in rows)+'\n'
def line(t,s):
    return (SHOW[t],f"{s['fs']} ({pc(s['fs'],s['sites'])})",f"{s['ex']} ({pc(s['ex'],s['n'])})",s['ge'],f"{s['fdx']} + {s['fd']-s['fdx']}",s['any']-s['fd'],f"{s['right']} of {s['named']} ({pc(s['right'],s['named'])})",s['V']['nameless']+s['V']['certificate_item'],f"{s['allright']} of {len(s['ks'])} ({pc(s['allright'],len(s['ks']))})")
def head(s): return ['Tool',f"Places found (of {s['sites']})",f"Uses named exactly (of {s['n']})",'Uses named by family only',f"Direct calls, exact + family (of {s['d']})",f"All other uses (of {s['n']-s['d']})",'Right, of reports that name an algorithm','Reports naming no algorithm','Right, of all product reports']
if __name__=='__main__':
    o=[]
    def sec(t,x): o.append(f'## {t}\n\n{x}')
    B={t:score(t,['backend']) for t in CFG}; sec('Table 1. Backend (Java), product code, all tools on the same 1482 files',tab(head(B['cdxgen13120']),[line(t,B[t]) for t in sorted(BASE+[MATCHED],key=lambda t:(-B[t]['fs'],-B[t]['ex']))]))
    A={t:score(t,CB) for t in CFG if t!='cbomkit300b3'}; al=[t for t in BASE if t in A]
    sec('Table 2. All three codebases, product code, tools that read Java, TypeScript and Go',tab(head(A['cdxgen13120']),[line(t,A[t]) for t in sorted(al+[MATCHED],key=lambda t:(-A[t]['fs'],-A[t]['ex']))]))
    def qn(cbs):
        rs=[r for r in P if r['target'] in cbs and QRP.search(r['algorithm'])]; h=score('qrp0620',cbs)['how']; return f"qrp-mcp says it does not report SHA-2, SHA-3, HMAC, symmetric ciphers or key derivation. Of the {len(rs)} uses it does cover it finds {sum(r['id'] in h for r in rs)}."
    o.append('Notes: '+qn(['backend'])+' (backend) '+qn(CB)+' (all three)\noqs-scanner runs CryptoScan inside, and dep-scan runs cdxgen inside: these pairs are not independent results.\n')
    sec('Table 3. The same cleanup for every cdxgen-based tool: Go items that are only an identifier removed (named config, not a tool default)',tab(head(A['cdxgen13120']),[line(t,A[t]) for x in FILTERED.values() for t in (x,x+'-filter')]))
    lab={'backend':'Java','rebom-backend':'TypeScript','rearm-cli':'Go'}; S={(t,c):score(t,[c]) for t in BASE for c in ran(t)}
    na={'rebom-backend':'not supported','rearm-cli':'not tested (licence)'}
    f=lambda t,c:(f"{S[(t,c)]['fdx']} + {S[(t,c)]['fd']-S[(t,c)]['fdx']}" if (t,c) in S else na[c])
    sec('Table 4. Direct calls per language, exact + family',tab(['Tool']+[f"{lab[c]} (of {S[('cdxgen13120',c)]['d']})" for c in CB],[(SHOW[t],)+tuple(f(t,c) for c in CB) for t in BASE]))
    g=lambda t,c:(f"{S[(t,c)]['right']} of {S[(t,c)]['named']} ({pc(S[(t,c)]['right'],S[(t,c)]['named'])})" if (t,c) in S else na[c])
    sec('Table 5. Right, of reports that name an algorithm, per language',tab(['Tool']+[lab[c] for c in CB],[(SHOW[t],)+tuple(g(t,c) for c in CB) for t in BASE]))
    vs=['right','right_general','hash_inside_listed','other_algorithm_here','no_listed_use_here','nameless','certificate_item']
    sec('Table 6. What every product report was (CBOMkit: backend only)',tab(['Tool']+[v.replace('_',' ') for v in vs]+['all'],[(SHOW[t],)+tuple(s['V'][v] for v in vs)+(len(s['ks']),) for t in BASE for s in [A.get(t) or B[t]]]))
    var=[('base',{}),('same line only',dict(tol=0)),('10 lines',dict(tol=10)),('same file',dict(perfile=True))]
    for nm,cbs,ts in(('all three codebases',CB,al+list(CDXONLY)),('backend',['backend'],BASE)):
        rows=[]
        for t in ts:
            c=[]
            for _,kw in var:
                s=score(t,cbs,**kw); c.append(f"{s['ex']}+{s['ge']} / {pc(s['right'],s['named'])}")
            rows.append((SHOW[t],*c,one_to_one(reports(t,cbs))))
        sec(f'Table {7 if len(cbs)>1 else 8}. How much the choices matter, {nm}: exact + family / right reports',tab(['Tool']+[v[0] for v in var]+['one report counts for one use only'],rows))
    U=set().union(*[set(s['how']) for t,s in list(A.items())+[('c',B['cbomkit300b3'])] if t in BASE or t=='c']); UX={i for t,s in list(A.items())+[('c',B['cbomkit300b3'])] if t in BASE or t=='c' for i,m in s['how'].items() if m==X}
    dr={r['id'] for r in P if r['kind']=='direct'}; sec('All tools together',f"{len(U)} of {len(P)} uses ({len(UX)} named exactly); {len(U&dr)} of {len(dr)} direct calls; {len(U-dr)} of {len(P)-len(dr)} others.\n")
    open(f'{HERE}/comparison/tables.md','w').write('\n'.join(o)); print('\n'.join(o))
    with open(f'{HERE}/comparison/matches.csv','w',newline='') as fh:
        w=csv.writer(fh,lineterminator='\n'); w.writerow(['row','codebase','kind','algorithm','file','line','place']+[SHOW[t] for t in BASE])
        for r in P: w.writerow([r['id'],r['target'],r['kind'],r['algorithm'],r['file'],r['line'],'|'.join(map(str,SITE(r)[1:3]))]+[({X:'exact',F:'family'}.get((A.get(t) or B[t])['how'].get(r['id']),'missed') if r['target'] in ran(t) else na[r['target']]) for t in BASE])
    with open(f'{HERE}/comparison/reports.csv','w',newline='') as fh:
        w=csv.writer(fh,lineterminator='\n'); w.writerow(['tool','codebase','file','line','name_reported','canonical','scope','verdict','list_rows'])
        for t in BASE:
            for k in sorted(R[t],key=lambda k:(k[0],k[1],k[2],k[3])):
                sc=scope(k[0],k[1],k[2]); v,h=judge(k) if sc=='product' else ('not scored',{}); nm=R[t][k]['algorithm_as_named']
                w.writerow([SHOW[t],*k[:3],nm if k[3]!='NO-ALGORITHM' else '<no algorithm>',k[3],sc,v,' '.join(h)])
