import json, sys, collections
def load(f):
    d = {}
    try:
        for r in map(json.loads, open(f)): d[r["v"], r["q"]] = r
    except FileNotFoundError: pass
    return d
def out(r):
    if r["right"]: return "right"
    return "wrong, silent" if r["end"] == "answer" else "no answer (" + r["end"] + ")"
for f in sys.argv[1:]:
    d = load(f); print("##", f)
    for v in ("module", "rival", "plain"):
        for st in "TSFDG":
            rs = [r for (a, q), r in d.items() if a == v and q[0] == st]
            if not rs: continue
            for kinds in (["P", "J"], ["N"], ["Z"], ["W"], list("PJNZW")):
                k = [r for r in rs if r["kind"] in kinds]
                if not k: continue
                c = collections.Counter(out(r) for r in k); n = len(k)
                print(f"{v:7} {st} {''.join(kinds):6} n={n:2} {dict(c)}  calls {sum(r['use']['calls'] for r in k)/n:.1f} in {sum(r['use']['inp'] for r in k)/n:.0f} cached {sum(r['use']['cached'] for r in k)/n:.0f} out {sum(r['use']['out'] for r in k)/n:.0f} s {sum(r['use']['secs'] for r in k)/n:.1f} $ {sum(r['use']['usd'] for r in k)/n:.6f}")
