import json,sys,collections
rows=[json.loads(l) for f in sys.argv[1:] for l in open(f)]
by=collections.OrderedDict()
for r in rows: by.setdefault(r['version'],[]).append(r)
for v,rs in by.items():
    n=len(rs); c=collections.Counter(r['outcome'] for r in rs); u=lambda k:sum(r['use'][k] for r in rs)/n
    btw=sum(any(x.startswith('BETWEEN') for x in r['wrong']) for r in rs)
    print(f"{v:9} n={n} right={c['RIGHT']} wrong_silent={c['WRONG_SILENT']} says_no={c['SAYS_NO']} no_reply={c['NO_REPLY']} | between={btw} | calls={u('calls'):.1f} in={u('inp'):.0f} cached={u('cached'):.0f} out={u('out'):.0f} secs={u('secs'):.1f} path={u('path'):.1f} usd={u('usd'):.5f}")
