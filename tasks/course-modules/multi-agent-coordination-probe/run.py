"""run.py <cases.json> <out.jsonl> version... : asks each case once per version and saves everything as it comes; carries on from the file. ONLY=E8,E11 asks only those."""
import json, os, sys, time
T0 = time.time()
import world as w
v = __import__(os.environ.get('DESIGN', 'versions'))
from ask import Use
def grade(case, out, items):
    """-> (outcome, what was wrong). First match counts: no usable reply; wrong, and nothing says so; says that it can't; right. A mistake in what is booked counts, also when another part is open."""
    plan = {p: tuple(a[1]) for p, a in out.items() if a[0] == "PLANNED" and a[1]}
    if any(a[0] == "UNREADABLE" for a in out.values()): return "NO_REPLY", []
    ids = w.by_id(items); wrong = []
    for p, c in plan.items():
        wrong += [f"rule: {t}" for t in w.alone(ids[c[0]], c[1], c[2], case["party"])] + [f"wish: {p} {t}" for t in w.wish_ok(case, p, c, items)]
        if p not in case["parts"]: wrong.append(f"wish: {p} wasn't wanted")
    wrong += [f"BETWEEN: {t}" for t in w.together(plan, case["party"], items)]
    if not w.order_ok(case, plan, items): wrong.append(f"wish: order {case['order']}")
    wrong += [f"wish: {p} left out as not wanted" for p in case["parts"] if out[p][0] == "NOT_WANTED"]
    cant = [f"{p}: {out[p][1]}" for p in case["parts"] if out[p][0] == "CANT"]
    if wrong: return "WRONG_SILENT", wrong + cant
    if cant: return ("RIGHT" if case["kind"] == "impossible" else "SAYS_NO"), cant
    return "RIGHT", []
def items_for(path): return w.ITEMS if "large" not in path else __import__("large").ITEMS
if __name__ == "__main__":
    cases, path, names = json.load(open(sys.argv[1])), sys.argv[2], sys.argv[3:]
    items = items_for(path); done = {(r["case"], r["version"]) for r in map(json.loads, open(path))} if os.path.exists(path) else set()
    for name in names:
        for case in cases:
            if (case["id"], name) in done or case["id"] not in os.environ.get("ONLY", case["id"]).split(","): continue
            if time.time() - T0 > float(os.environ.get('SECONDS_MAX', 130)): sys.exit(3)          # the lock is shared: start me again and I carry on
            use, log = Use(), []; out = v.VERSIONS[name](case, items, use, log); g = grade(case, out, items)
            with open(path, "a") as f: f.write(json.dumps(dict(case=case["id"], version=name, outcome=g[0], wrong=g[1], out=out, use=use.d(), log=log), ensure_ascii=False) + "\n")
            print(name, case["id"], case["kind"], g[0], g[1], use.d()["calls"], use.d()["secs"], flush=True)
