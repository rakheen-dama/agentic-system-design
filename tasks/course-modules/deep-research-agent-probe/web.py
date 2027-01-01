"""The frozen web: 43 pages as a reader sees them, and a search over them (BM25, title and text). keys.json says who found out what, and is shown to nobody."""
import json, math, os, re
H = os.path.dirname(os.path.abspath(__file__))
def load():
    out = {}
    for f in sorted(os.listdir(f"{H}/pages")):
        _, head, text = open(f"{H}/pages/{f}").read().split("---\n", 2)
        p = dict(l.split(": ", 1) for l in head.strip().split("\n")); p["title"] = p["title"].strip('"'); p["text"] = text.strip(); out[p["id"]] = p
    return out
PAGES = load(); KEYS = json.load(open(f"{H}/keys.json"))
def words(s): return re.findall(r"[a-z0-9]+", s.lower())
STOP = set("a an and are as at be been but by can do does for from had has have how if in is it its no not of on or our that the their them they this to was we were what when which who will with would you your".split())
def stem(w): return re.sub(r"(ing|ed|es|s)$", "", w) if len(w) > 4 else w
def terms(s): return [stem(w) for w in words(s) if w not in STOP]
DOC = {i: terms(p["title"] + " " + p["title"] + " " + p["text"]) for i, p in PAGES.items()}
def search(q, k=10, hide=()):
    N, avg = len(DOC), sum(map(len, DOC.values())) / len(DOC); score = {}
    for t in set(terms(q)):
        n = sum(t in d for d in DOC.values())
        for i, d in DOC.items():
            f = d.count(t)
            if f: score[i] = score.get(i, 0) + math.log(1 + (N - n + .5) / (n + .5)) * f * 2.2 / (f + 1.2 * (.25 + .75 * len(d) / avg))
    return [i for i in sorted(score, key=lambda i: (-score[i], i)) if i not in hide][:k]
def show(p, name): return f"[{name}] {p['title']}\n{p['site']}, {p['date']}, by {p['author']}\n{p['text']}"
