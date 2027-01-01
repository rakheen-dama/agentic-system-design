"""tab.py <file...> : the tables from the saved replies. The module's answers are worked out again from what the model pointed at, with number.py and Sources as they are now; no model."""
import collections, json, sys
import reader, versions as v
from number import percent
NAMES = dict(all="Every page in one prompt", plain="One agent, plain", careful="One careful agent, ten results", careful5="One careful agent", prompt="One prompt, same pages", rows="One prompt, a row a page first", added="The same rows, code adds up", module="The module")
def again(r):
    if r["version"] == "module":
        q = v.CASES[r["case"]][0][r["q"]]
        for p in r["pages"]:
            if p["outcome"] == "ANSWERS" and not v.asks(r["case"]): p["answer"] = str(percent(q, p["says"]))
        r["answer"], r["count"], by = v.verdict(q, r["pages"]); r["why"] = json.dumps(by)
    elif "text" in r and r["version"] != "added": r["answer"], r["count"], r["why"] = v.filled(r["text"])
    r["grade"] = v.grade(r["case"], r["answer"], r["count"]); return r
def both(r): return [again(r)] + ([again(v.added(r))] if r["version"] == "rows" else [])
def load(files):
    last = {}
    for f in files:
        for r in map(json.loads, open(f)): last[(f, r["version"], r["case"], r["q"])] = r
    return [x for r in last.values() for x in both(r)]
if __name__ == "__main__":
    T = collections.defaultdict(list); [T[(r["model"], r["version"])].append(r) for r in load(sys.argv[1:])]
    print(f"{'':38}{'of':>4}{'right':>7}{'SILENT':>8}{'split':>7}{'careful':>9}{'no reply':>10}{'calls':>7}{'read':>8}{'written':>9}{'secs':>6}{'$':>9}")
    for (m, name), rs in sorted(T.items()):
        g = collections.Counter(r["grade"] for r in rs); u = lambda f: sum(r["use"].get(f, 0) for r in rs) / len(rs)
        print(f"{m + ' ' + NAMES[name]:38}{len(rs):>4}{g['RIGHT']:>7}{g['SILENT']:>8}{g['SPLIT']:>7}{g['CAREFUL']:>9}{g['NO_REPLY']:>10}{u('calls'):>7.1f}{u('inp'):>8.0f}{u('out'):>9.0f}{u('secs'):>6.0f}{(u('inp') * .1 + u('out') * .5) / 1e6:>9.5f}")
        print("     " + " ".join(f"{r['case']}/{r['q']}:{r['answer']},{r['count']}{dict(RIGHT='', SILENT='!', SPLIT='/', CAREFUL='?', NO_REPLY='-')[r['grade']]}" for r in sorted(rs, key=lambda r: (r['case'], r['q']))))
        if name in ("module", "added"):
            counted = [(r["case"], r["q"], i) for r in rs for i, x in json.loads(r["why"]).items() if x[0] == "COUNTS"]; bad = [(r["case"], r["q"], i) for r in rs for i in v.not_so(r["case"], r)]
            print(f"     sources counted {len(counted)}, {len(bad)} of them say something else or didn't find it out: {' '.join(f'{c}/{q}:{i}' for c, q, i in bad)}")
