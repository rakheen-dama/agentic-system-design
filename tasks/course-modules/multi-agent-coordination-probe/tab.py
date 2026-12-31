"""tab.py file... : the counts of each version in saved runs, graded again by run.py's grade from the saved plan and the letter's key. `was`: how many were right by the grade that was saved with it. again.py and change.py print themselves."""
import collections, glob, json, sys, run, world as w
KEYS = {c["id"]: c for f in glob.glob("*.json") for c in json.load(open(f)) if "parts" in c}
by = collections.OrderedDict()
for f in sys.argv[1:]:
    for r in map(json.loads, open(f)): by.setdefault((r["version"], f), []).append(r)
for (v, f), rs in by.items():
    g = [run.grade(KEYS[r["case"]], r["out"], run.items_for(f)) for r in rs]; n = len(rs); c = collections.Counter(x[0] for x in g); u = lambda k: sum(r["use"][k] for r in rs) / n
    between = sum(any(x.startswith("BETWEEN") for x in y[1]) for y in g)
    print(f"{v:9} n={n} right={c['RIGHT']} wrong_silent={c['WRONG_SILENT']} says_no={c['SAYS_NO']} no_reply={c['NO_REPLY']} (was {sum(r['outcome'] == 'RIGHT' for r in rs)}) | between={between} | calls={u('calls'):.1f} in={u('inp'):.0f} cached={u('cached'):.0f} out={u('out'):.0f} secs={u('secs'):.1f} path={u('path'):.1f} usd={u('usd'):.5f} | {f}")
