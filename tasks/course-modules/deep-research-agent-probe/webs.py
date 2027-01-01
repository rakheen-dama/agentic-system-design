"""webs.py <classes> [webs] : random webs against the core rule. Each page is planted: the judge knows who found out what, and uses none of the rule's links (no words in common, no numbers). No model."""
import collections, random, sys
from cases import ask
def words(rng, n): return " ".join("".join(rng.choice("bcdfghklmnprstvz") + rng.choice("aeiou") for _ in range(3)) for _ in range(n))
def web(rng, several, careless, twice, early):
    """-> rows as a reader fills them in, and the answers of those who found it out (the newest of each house)"""
    number = rng.random() < .5; main = rng.choice(["YES", "NO"]); find, rows = [], []
    say = lambda a: f"{words(rng, 9)} {a} percent." if number else words(rng, 9) + "."
    for h in range(rng.randint(0, 4) + rng.randint(0, 1)):
        sells = h == 4 or rng.random() < .15
        for again in range(2 if not sells and rng.random() < twice else 1):
            a = str(rng.randint(70, 76) if sells else rng.randint(41, 51)) if number else "YES" if sells else main if rng.random() < .75 else "NO" if main == "YES" else "YES"
            n = rng.randrange(1001, 9999, 2); find.append(dict(house=f"house{h}", sells=sells, a=a, day=rng.randint(0, 40) + 50 * again, n=n, text=[words(rng, 5) + ".", say(a), f"We counted {n} {words(rng, 9)}."], who="own"))
    pages = list(find)
    for k in range(rng.randint(0, 6) if find else 0):
        f = rng.choice(find); how = rng.choice(["word for word", "the number", "bare"])
        text = [words(rng, 6) + ".", f["text"][1] if how == "word for word" else say(f["a"]), f["text"][2] if how == "word for word" and rng.random() < .5 else f"{f['n']} {words(rng, 5)}." if how == "the number" else words(rng, 6) + "."]
        pages.append(dict(f, house=f"paper{rng.randint(0, 2)}" if several else f"paper{k}", sells=False, day=max(0, f["day"] + rng.randint(1, 9) * (-1 if rng.random() < early else 1)), text=text, who="copy"))
    if several and len(find) > 1:
        two = rng.sample(find, 2); pages.append(dict(two[0], house="roundup", sells=False, day=99, text=[words(rng, 6) + "."] + [t for f in two for t in f["text"][1:]], who="copy"))
    for k, p in enumerate(pages):
        found = "THIS_PAGE" if p["who"] == "own" else rng.choice(["SOMEBODY_ELSE", "NOT_SAID"]); sells = p["sells"]
        if rng.random() < careless: found = "NOT_SAID" if p["who"] == "own" else "THIS_PAGE"
        if rng.random() < careless / 3: sells = not sells
        rows.append([f"p{k}", p["house"], str(20260101 + p["day"]), " ".join(p["text"]), p["a"], p["text"][1], p["text"][2] if found != "NOT_SAID" else "", found, "YES" if sells else "NO", ""])
    newest = {}
    for f in find:
        if not f["sells"]: newest[f["house"]] = max(newest.get(f["house"], f), f, key=lambda x: x["day"])
    rng.shuffle(rows); return rows, [f["a"] for f in newest.values()]
def together(a):      # the right answer in plain words: nobody; at least three of four the same (numbers: within ten points); else they disagree
    if not a: return "nobody"
    if a[0].isdigit(): return "NUMBER" if 4 * max(sum(0 <= int(y) - int(x) <= 10 for y in a) for x in a) >= 3 * len(a) else "they disagree"
    top, n = collections.Counter(a).most_common(1)[0]; return top if 4 * n >= 3 * len(a) else "they disagree"
KINDS = {"each copy on a site of its own, a perfect reader": (False, 0, 0, 0), "papers that print several findings and a round-up, a perfect reader": (True, 0, .3, 0), "the same, one reading in ten wrong": (True, .1, .3, 0), "the same, one in four wrong, a fifth of the copies dated earlier": (True, .25, .3, .2)}
def run(cp, n, seed=11, kinds=KINDS):
    out = []
    for name, kind in kinds.items():
        rng = random.Random(seed); W = []
        while len(W) < n:
            rows, truth = web(rng, *kind)
            if rows: W.append((rows, truth))
        T = collections.Counter(); got = ask([("q", r) for r, _ in W], cp)
        for (_, truth), (count, says, _) in zip(W, got):
            t = together(truth); says = "NUMBER" if says.isdigit() else says; c, k = min(count, 2), min(len(truth), 2)
            T["exact"] += count == len(truth); T["right" if says == t and c == k else "silent" if c > k or says not in ("nobody", "they disagree") and says != t else "careful"] += 1
        out.append((name, T, got, W))
    return out
if __name__ == "__main__":
    n = int(sys.argv[2]) if len(sys.argv) > 2 else 4000
    for name, T, got, W in run(sys.argv[1], n):
        print(f"{name}: right {T['right'] / n:.1%}, silently wrong {T['silent'] / n:.1%}, too careful {T['careful'] / n:.1%}; the exact count in {T['exact']} of {n}")
    rng = random.Random(5); mixed = []; more = []; days = []
    for rows, _ in W:
        for r in rows: r[2] = str(20260101 + rng.randint(0, 2))
        days.append(("q", rows)); m = rows[:]; rng.shuffle(m); mixed.append(("q", m))
        more.append(("q", m + [["new", "newpaper", "20261231", rows[0][3], rows[0][4], rows[0][5], rows[0][6], "SOMEBODY_ELSE", "NO", ""]]))
    a, b, c = (ask(x, sys.argv[1]) for x in (days, mixed, more))
    print(f"pages of three days in another order: {sum(x[:2] != y[:2] or x[2] != y[2] for x, y in zip(a, b))} of {n} webs change; one more repeater changes {sum(x[:2] != y[:2] for x, y in zip(b, c))}; an answer without a standing: {sum(len(x[2]) != len(r) for x, (_, r) in zip(a, days))}")
