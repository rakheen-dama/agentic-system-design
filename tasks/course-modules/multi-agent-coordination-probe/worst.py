"""worst.py [hours] : the slowest search that the form and the needs can ask for. Goes through every combination of needs, for a few sizes of party, with the budget one pound under the cheapest plan,
and counts the combinations that have to be looked at. No plan exists then, so none is found early. The first line is the party in Checks.java (worst)."""
import itertools, sys
import world as w
H=(10,10+int(sys.argv[1]) if len(sys.argv)>1 else 20); rows=[]
def places(i,party,steps,place):
    n=0
    for r,f in w.ROOMS.items():
        if steps and not f['stepfree']: continue
        if place=='INDOORS' and not f['indoors'] or place=='OPEN_AIR' and f['indoors']: continue
        n+=sum(not w.alone(i,r,h,party) for h in range(*H))
    return n
from collections import Counter
for guests in (1,2,5,10,20,30,45):
    party=dict(guests=guests,opens=H[0],ends=H[1],budget=10**6); P={i['id']:places(i,party,False,'ANY') for i in w.ITEMS}; C={i['id']:w.cost(i,guests) for i in w.ITEMS}
    M={}
    for l in ('ANY','LOUD','NOT'):
        for d in (0,1):
            for s in ('ANY','folk','classical','jazz','pop'):
                k=tuple(i['id'] for i in w.ITEMS if i['part']=='music' and (l=='ANY' or i['loud']==(l=='LOUD')) and (not d or i['dance']) and s in('ANY',i['style']))
                if k: M[k]=(l,d,s)
    S={}
    for fl in itertools.product((0,1),repeat=5):
        k=tuple(i['id'] for i in w.ITEMS if i['part']=='supper' and all(i[n] or not x for n,x in zip(('vegan','nutfree','glutenfree','hot','seated'),fl)))
        if k: S[k]=fl
    G={}
    for lo in range(3,16):
        for hi in range(lo,16):
            for q in (0,1):
                k=tuple(i['id'] for i in w.ITEMS if i['part']=='games' and i['lo']<=lo and i['hi']>=hi and (i['quiet'] or not q))
                if k: G[k]=(lo,hi,q)
    # the search goes supper, games, music
    for g,gn in G.items():
        for s,sn in S.items():
            for m,mn in M.items():
                B=min(C[x] for x in m)+min(C[x] for x in s)+min(C[x] for x in g)-1
                # each also has to be possible by itself
                nm=sum(P[x] for x in m if C[x]<=B); pairs=sum(P[a]*P[b] for a in s for b in g if C[a]+C[b]<=B)
                rows.append((pairs*nm,guests,B,mn,sn,gn))
rows.sort(reverse=True)
for r in rows[:12]: print(r)
