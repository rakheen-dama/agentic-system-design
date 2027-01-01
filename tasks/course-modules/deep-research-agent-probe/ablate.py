"""ablate.py <file...> : the module's saved readings, judged in other ways. No model. What does each part bring, and what would a part more bring?"""
import collections, json, re, sys
import tab, versions as v, web
from web import PAGES
TELLS = re.compile(r"\b(we|our|us|i|my|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|twenty|hundred)\b|\d", re.I)
def runs(t, n=8): w = re.findall(r"\w+", t.lower()); return {" ".join(w[i:i + n]) for i in range(len(w) - n + 1)}
def near_copies(pages):
    out = []
    for p in pages:
        if not any(runs(PAGES[p["page"]]["text"]) & runs(PAGES[q["page"]]["text"]) for q in out): out.append(p)
    return out
def count(r, pages, sites=False):
    """pages as sources, without the rule: answer and count"""
    a = [p["answer"] for p in pages if p["outcome"] == "ANSWERS"]
    if not a: return None, 0
    n = lambda x, y: x == y or x.isdigit() and y.isdigit() and 0 <= int(y) - int(x) <= 10
    best = max(sorted(a), key=lambda x: sum(n(x, y) for y in a)); most = sorted(y for y in a if n(best, y))
    if best == "OPEN": return None, len(a)
    return ((int(most[len(most) // 2]) if best.isdigit() else best) if 4 * len(most) >= 3 * len(a) else "DISAGREE"), len(a)
def five(r):
    q, hide, out = v.CASES[r["case"]][0][r["q"]], v.CASES[r["case"]][2], []
    for w in (q, q + v.SECOND): out += [i for i in web.search(w, 5, hide) if i not in out]
    return out
def rule(r, pages): return v.verdict(v.CASES[r["case"]][0][r["q"]], pages)[:2]
WAYS = {"every page is a source": lambda r, P: count(r, P), "near-copies removed first": lambda r, P: count(r, near_copies([p for p in P if p["outcome"] == "ANSWERS"])),
 "only who says it found it out, and doesn't sell it": lambda r, P: count(r, [p for p in P if p["outcome"] == "ANSWERS" and p["found"] == "THIS_PAGE" and p["sells"] == "NO"]),
 "the rule, without asking its own house": lambda r, P: rule(r, [dict(p, back="") for p in P]), "THE RULE": rule,
 "and `how` has to hold a number or a \"we\"": lambda r, P: rule(r, [dict(p, how=p["how"] if TELLS.search(p["how"]) else "") if p["outcome"] == "ANSWERS" else p for p in P]),
 "and five results a search instead of ten": lambda r, P: rule(r, [p for p in P if p["page"] in five(r)])}
if __name__ == "__main__":
    rows = [r for r in tab.load(sys.argv[1:]) if r["version"] == "module"]
    for name, way in WAYS.items():
        g = collections.Counter(); note = []
        for r in rows:
            a, n = way(r, r["pages"]); x = v.grade(r["case"], a, n); g[x] += 1
            if x != r["grade"] and "RULE" not in name and ("and " in name): note.append(f"{r['case']}/{r['q']} {r['grade']} -> {x}")
        print(f"{name:54} of {len(rows)}: right {g['RIGHT']:2}, silently wrong {g['SILENT']:2}, split {g['SPLIT']}, too careful {g['CAREFUL']:2}   {'; '.join(note)}")
