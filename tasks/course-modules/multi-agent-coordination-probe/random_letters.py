"""random_letters.py > <module>/src/hardeningTest/resources/random-letters.json : random keys with every field and every operator of the exam's sheet, each with its kind by world.py, and random plans with their grade by run.py. The exam's grader in Java has to say the same. No model."""
import collections, json, random, sys, world as w
from run import grade
R, LETTERS, PLANS = random.Random(7), 200, 6
OF = dict(music=dict(style=["folk", "classical", "jazz", "pop"], loud=bool, dance=bool), supper=dict(vegan=bool, nutfree=bool, glutenfree=bool, hot=bool, seated=bool), games=dict(quiet=bool))
ALL = dict(cost=int, room=list(w.ROOMS), indoors=bool, stepfree=bool, start=int, end=int); used = collections.Counter()
def wish(part, party):
    f = R.choice([*OF[part], *ALL]); t = {**OF[part], **ALL}[f]
    def one(): return R.choice([True, False]) if t is bool else R.choice(t) if t is not int else R.randint(100, 900) if f == "cost" else R.randint(party["opens"], party["ends"])
    op = R.choice(["==", "!=", "in"] + ["<=", ">="] * 3 * (t is int)); used[f, op] += 1
    return [f, op, sorted({one() for _ in range(3)}) if op == "in" else one()]
def letter(i):
    opens = R.randint(10, 20); party = dict(guests=R.choice([R.randint(5, 45), 45, 46, R.randint(46, 120), 120, 121, 150, 151]), opens=opens, ends=min(23, opens + R.randint(2, 7)), budget=R.randint(3, 40) * 100)
    parts = R.sample(w.PARTS, R.choice([3, 3, 2, 1])); wishes = {p: [wish(p, party) for _ in range(R.choice([0, 1, 1, 2]))] for p in parts}
    if "games" in parts: young = R.randint(3, 12); wishes["games"] += [["lo", "<=", young], ["hi", ">=", min(15, young + R.randint(0, 6))]]
    c = dict(id=f"R{i}", request="random", party=party, parts=parts, wishes=wishes, order=[R.sample(parts, 2)] if len(parts) > 1 and R.random() < .4 else [])
    return {**c, "kind": "impossible" if not w.solutions(c, limit=1) else "possible" if len(parts) == 3 else "fewer"}
def plan(c):
    """Half of them: what is right, with one thing changed. The rest: mostly what suits, sometimes anything at all."""
    party = c["party"]; any_ = {p: [(i["id"], r, t) for i in w.ITEMS if i["part"] == p for r in w.ROOMS for t in range(party["opens"] - 1, party["ends"] + 1)] for p in w.PARTS}
    good = {p: [a for a in any_[p] if not w.alone(w.by_id()[a[0]], a[1], a[2], party) and not w.wish_ok(c, p, a, w.ITEMS)] for p in w.PARTS}
    out = {p: ("NOT_WANTED", None) for p in w.PARTS}
    if c["kind"] != "impossible" and R.random() < .5:
        for _ in range(3000):
            right = {p: R.choice(good[p]) for p in c["parts"]}
            if not w.together(right, party, w.ITEMS) and w.order_ok(c, right, w.ITEMS): break
        else: return plan(c)
        out.update({p: ("PLANNED", a) for p, a in right.items()}); p = R.choice(c["parts"]); i, r, t = right[p]
        out[p] = ("PLANNED", R.choice([(R.choice(any_[p])[0], r, t), (i, R.choice(list(w.ROOMS)), t), (i, R.choice(list(w.ROOMS)), t), (i, r, R.choice(any_[p])[2])]))
    else:
        for p in w.PARTS:
            state = R.choices(["PLANNED", "CANT", "NOT_WANTED", "UNREADABLE"], [12, 2, 1, .3] if p in c["parts"] else [1, 2, 12, .3])[0]
            out[p] = (state, R.choice(good[p] if good[p] and R.random() < .85 else any_[p]) if state == "PLANNED" else None)
    between = w.together({p: a[1] for p, a in out.items() if a[1]}, party, w.ITEMS)
    outcome, wrong = grade(c, out, w.ITEMS); only = [n for n in REASONS if n in wrong[0]][0] if len(wrong) == 1 and outcome == "WRONG_SILENT" else None
    return only, dict(end={p: [s, *(a or [])] for p, (s, a) in out.items()}, grade=outcome, broken=bool(between))
REASONS = ["would run", "closes at", "holds", "needs a socket", "can't be in YARD", "can't be in", "are both in", "together they cost", "order", "wasn't wanted", "left out", "wish: "]
letters = [letter(i) for i in range(LETTERS)]; grades = []; alone = collections.Counter()
for c in letters:  # each reason has to decide some grades all by itself: of 40 plans those with the rarest, and as many at random
    pool = [plan(c) for _ in range(40)]; R.shuffle(pool); mine = sorted((x for x in pool if x[0]), key=lambda x: alone[x[0]])[:PLANS // 2]
    mine += [x for x in pool if not any(x is one for one in mine)][:PLANS - len(mine)]
    alone.update(x[0] for x in mine if x[0]); grades.append([x[1] for x in mine])
assert min(alone[n] for n in REASONS) >= 5, alone
print("[\n" + ",\n".join(json.dumps(dict(letter=c, plans=g), separators=(",", ":")) for c, g in zip(letters, grades)) + "\n]")
print(len(used), "pairs of field and operator;", collections.Counter(c["kind"] for c in letters), collections.Counter(g["grade"] for gs in grades for g in gs), sum(g["broken"] for gs in grades for g in gs), "broken; wrong for one reason only:", dict(alone), file=sys.stderr)
