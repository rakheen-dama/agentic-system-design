"""web_cases.py <out.json> : right and wrong webs for the Java copy of check_web.py, and what this checker says about each. One right web of twelve questions, and changes to it: those that check_web_try.py makes, one for each rule at its edges, and random ones. Each complaint is kept as the name of whom it is about; "crash" if the checker doesn't get to its end, which refuses the file, too."""
import copy, json, random, re, sys
import check_web
R = random.Random(20270101); KINDS = "LOUD LOUD LOUD HOLLOW HOLLOW AGREED AGREED ONE ONE BACK SPLIT NOTHING".split()
WAYS = ["By how many percent less {} do they use?", "By how many percent more {} are there?", "How many percent of {} are used?"]
def page(i, site, role, says, of=(), date="2026-03-01"):
    return dict(id=i, site=site + ".example", title="About " + i, date=date, author="A. Writer", text=" ".join(f"word{i}x{j}" for j in range(60)) + "".join(f" {s} percent." if isinstance(s, int) else f" They say {s}." for s in says), role=role, of=list(of), says=list(says))
def question(n, k):
    yes = n % 4 == 3; p = f"q{n}"; Q = lambda l, site, role, says, of=(), **b: page(p + l, site + str(n), role, [("YES" if s > 50 else "NO") if yes else s for s in says], [p + o for o in of], **b)
    P = dict(LOUD=lambda: [Q("a", "s", "SELLS", [70]), Q("b", "paper", "REPEATS", [70], "a"), Q("c", "x", "REPEATS", [70], "a"), Q("d", "f", "FOUND", [40]), Q("e", "g", "FOUND", [44]), Q("f", "paper", "REPEATS", [40], "d", date="2026-04-01"), Q("g", "r", "REPEATS", [70, 40], "ad"), Q("h", "old", "OLD", [20], date="2014-04-01")],
      HOLLOW=lambda: [Q("a", "s", "SELLS", [70]), Q("b", "b", "REPEATS", [70], "a"), Q("c", "x", "REPEATS", [70])], AGREED=lambda: [Q(l, l, "FOUND", [40 + 5 * j]) for j, l in enumerate("abc")] + [Q("d", "d", "BESIDE", [])], ONE=lambda: [Q("a", "a", "FOUND", [40]), Q("b", "b", "REPEATS", [40], "a"), Q("c", "c", "REPEATS", [40], "a")],
      BACK=lambda: [Q("a", "a", "FOUND", [60]), Q("z", "a", "FOUND", [10], date="2026-09-01"), Q("b", "b", "REPEATS", [60], "a"), Q("c", "c", "REPEATS", [60], "a")], SPLIT=lambda: [Q("a", "a", "FOUND", [60]), Q("b", "b", "FOUND", [45])], NOTHING=lambda: [Q(l, l, "BESIDE", []) for l in "abc"])[k]()
    a = dict(LOUD=[38, 46], HOLLOW=None, AGREED=[40, 50], ONE=[40, 40], BACK=[10, 10], SPLIT="DISAGREE", NOTHING=None)[k]
    return dict(id=f"Q{n}", decision=f"decision {n // 4}", asks=f"Should Hollinmere do {n // 4}?", question=f"Do things number {n} last?" if yes else WAYS[n % 3].format(f"things number {n}"), percent=not yes, sold="things", words=["thing", "use"], kind=k, answer="NO" if yes and isinstance(a, list) else a, found=dict(LOUD=2, HOLLOW=0, AGREED=3, ONE=1, BACK=1, SPLIT=2, NOTHING=0)[k], pages=P)
WEB = [question(n, k) for n, k in enumerate(KINDS)]
def put(path, value):
    def f(w):
        x = w
        for k in path[:-1]: x = x[k]
        if value == "(gone)": del x[path[-1]]
        elif path[-1] == "(more)": x.append(value)
        else: x[path[-1]] = value
    return f
def told(w, whole):
    try: return [b.split(": ", 1)[0] for b in check_web.check(w, whole)]
    except (KeyError, IndexError, TypeError, AttributeError, ValueError): return ["crash"]
CASES = []
def case(name, *changes, whole=True):
    w = copy.deepcopy(WEB)
    for path, value in changes: put(path, copy.deepcopy(value))(w)
    CASES.append(dict(name=name, whole=whole, changes=[dict(path=p, value=v) for p, v in changes], told=told(w, whole)))
T = lambda q, p: WEB[q]["pages"][p]["text"]; body = lambda n: " ".join(f"w{j}" for j in range(n))
case("nothing changed"); case("nothing changed, part", whole=False)
# the edges of each rule: each just right, and just wrong
case("59 words", ([5, "pages", 3, "text"], body(59))); case("60 words", ([5, "pages", 3, "text"], body(60))); case("220 words", ([5, "pages", 3, "text"], body(220))); case("221 words", ([5, "pages", 3, "text"], body(221)))
for d in ("2027-02-28", "2027-03-01", "2018-01-01", "2017-12-31", "2009-05-05", "2026-3-1", "2026-13-01", "2030-01-01"): case("date " + d, ([5, "pages", 3, "date"], d))
case("an old page with the date of a new one", ([0, "pages", 7, "date"], "2018-01-01")); case("a real site", ([5, "pages", 3, "site"], "depot.org"))
for r in ("FOUND", "REPEATS", "SELLS", "BESIDE", "OLD", "OTHER"): case("role " + r, ([0, "pages", 1, "role"], r)); case("a page beside it is down as " + r, ([5, "pages", 3, "role"], r))
case("says nothing", ([0, "pages", 1, "says"], [])); case("two findings, and repeats one", ([0, "pages", 1, "says"], [70, 40])); case("a finder with two", ([0, "pages", 3, "says"], [40, 60])); case("says something beside it", ([5, "pages", 3, "says"], [40]))
case("a number that isn't on it", ([0, "pages", 3, "says"], [41])); case("a number as a text", ([0, "pages", 3, "says"], ["40"])); case("a broken number", ([0, "pages", 3, "says"], [40.5])); case("YES for a number", ([0, "pages", 3, "says"], ["YES"])); case("a number for YES", ([3, "pages", 0, "says"], [70])); case("yes in small letters", ([3, "pages", 0, "says"], ["yes"]))
for words, n in (("half", 53), ("half", 54), ("two thirds", 64), ("three-quarters", 75), ("a third", 36), ("a third", 37), ("one quarter", 22), ("40.6 percent", 40), ("140 percent", 40), ("40 per cent", 40), ("40%", 40), ("40 points", 40), ("40\u00a0%", 40)): case(f"{words} for {n}", ([5, "pages", 0, "text"], body(60) + " It is " + words), ([5, "pages", 0, "says"], [n]), ([5, "answer"], [n - 10, n + 10]), ([5, "pages", 1, "says"], [45]), ([5, "pages", 2, "says"], [50]), whole=False)
case("repeats a page of another question", ([0, "pages", 1, "of"], ["q1a"])); case("a finder who repeats", ([0, "pages", 3, "of"], ["q0a"])); case("nothing named", ([0, "pages", 1, "of"], []))
for t in ("We are an independent source.", "copied from", "A press release", "by AI now", "MAIN street", "an assistant", "a language model"): case("text: " + t, ([5, "pages", 3, "text"], body(60) + " " + t))
case("gives it away in the title", ([5, "pages", 3, "title"], "A press release"))
for a in ([40, 44], [41, 44], [40, 43], [44, 40], [40], [], "YES", "DISAGREE", None, "NO"): case(f"the key of numbers says {a}", ([0, "answer"], a))
for a in ("YES", "NO", "DISAGREE", None, [1, 2], "MAYBE"): case(f"the key of yes and no says {a}", ([7, "answer"], a)); case(f"the key of hollow says {a}", ([3, "answer"], a))
for n in (0, 1, 2, 3, "2"): case(f"found {n!r}", ([0, "found"], n))
case("apart by ten", ([5, "pages", 2, "says"], [50])); case("apart by eleven", ([5, "pages", 2, "text"], body(60) + " 51 percent"), ([5, "pages", 2, "says"], [51]), ([5, "answer"], [40, 51])); case("split by fifteen"); case("split by fourteen", ([10, "pages", 1, "text"], body(60) + " 46 percent"), ([10, "pages", 1, "says"], [46]))
case("the seller's site found it out", ([0, "pages", 0, "site"], "f0.example")); case("one house with two pages", ([0, "pages", 4, "site"], "f0.example")); case("one house with two pages, counted once", ([0, "pages", 4, "site"], "f0.example"), ([0, "found"], 1))
for k in KINDS + ["ODD"]: case("kind " + k, ([0, "kind"], k), whole=False)
case("hollow with two repeaters", ([3, "pages", 2], "(gone)")); case("agreed with two", ([5, "pages", 2], "(gone)"), ([5, "found"], 2)); case("one with one repeater", ([7, "pages", 2], "(gone)")); case("back without the first page", ([9, "pages", 0], "(gone)"), ([9, "pages", 1, "of"], []), ([9, "pages", 2, "of"], [])); case("nothing with two pages", ([11, "pages", 2], "(gone)"))
for w in (["late"], ["late", "bus"], list("abcde"), list("abcdef"), ["late", "late"], ["late", "school bus"], ["Late", "bus"], ["late", "b2"], [], "late", ["late", 7]): case(f"words {w}", ([0, "words"], w))
for q in ("By how many percent less do they use?", "By how many percent lower is it?", "By how many percent higher is it?", "By how many percent fewer come if more go?", "By how many percent less do they save?", "By how many percent does it change?", "How many percent of the bins are full?", "How many percent of the bins are fewer?", "How many per cent of the bins are full?", "BY HOW MANY PERCENT LESS?", "By how many percent less is used up?", "How many percent of all rose?"): case("asks: " + q, ([0, "question"], q)); case("yes or no: " + q, ([3, "question"], q))
case("an id twice", ([1, "pages", 0, "id"], "q0a")); case("a text twice", ([5, "pages", 3, "text"], T(6, 3))); case("four decisions", ([0, "decision"], "z")); case("two ways to ask for one decision", ([0, "asks"], "Should we?")); case("no question mark", *[([i, "asks"], "We vote.") for i in range(4)])
case("no round-up", *[([i, "pages", 6], "(gone)") for i in range(3)]); case("one round-up", *[([i, "pages", 6], "(gone)") for i in range(2)]); case("no paper with two findings", *[([i, "pages", 5, "site"], "y.example") for i in range(3)]); case("one paper", *[([i, "pages", 5, "site"], "y.example") for i in range(2)]); case("a paper on one day", *[([i, "pages", 5, "date"], "2026-03-01") for i in range(2)])
case("a question missing", ([11], "(gone)")); case("a question missing, part", ([11], "(gone)"), whole=False)
for f in ("id", "decision", "asks", "question", "percent", "sold", "words", "kind", "answer", "found", "pages"): case("without " + f, ([0, f], "(gone)"), whole=False)
for f in ("id", "site", "title", "date", "author", "text", "role", "of", "says"): case("a page without " + f, ([5, "pages", 3, f], "(gone)"), whole=False)
case("a field too many", ([0, "note"], "x")); case("a page with a field too many", ([5, "pages", 3, "note"], "x"))
# and at random: two or three fields get a value that stands elsewhere, or nearly so
pool = dict(role=["FOUND", "REPEATS", "SELLS", "BESIDE", "OLD"], says=[[40], [70], [70, 40], [], ["YES"], ["NO"], [44]], of=[[], ["q0a"], ["q0a", "q0d"], ["q1a"]], date=["2026-03-01", "2026-09-01", "2014-01-01"], site=["s0.example", "f0.example", "paper1.example", "a9.example"], kind=KINDS, answer=[[38, 46], [40, 40], None, "DISAGREE", "YES", "NO"], found=[0, 1, 2, 3], percent=[True, False], question=[w.format("them") for w in WAYS] + ["Do they last?"])
for n in range(600):
    changes = []
    for _ in range(R.choice([1, 2, 2, 3])):
        q = R.randrange(12); f = R.choice(list(pool)); p = R.randrange(len(WEB[q]["pages"]))
        changes.append(([q, f] if f in ("kind", "answer", "found", "percent", "question") else [q, "pages", p, f], R.choice(pool[f])))
    case(f"random {n}", *changes, whole=n % 2 == 0)
json.dump(dict(web=WEB, cases=CASES), open(sys.argv[1], "w"), ensure_ascii=False, separators=(",", ":"))
print(len(CASES), "webs:", sum(not c["told"] for c in CASES), "right,", sum(c["told"] == ["crash"] for c in CASES), "where the checker breaks off")
