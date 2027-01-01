"""check_letters.py letters.json : for the author of the exam's letters. Counts every plan for each letter by world.py, and says what is wrong with the file. The module's own test reads the file once more and refuses it for one mistake."""
import collections, json, sys, world as w
FIELDS = dict(music=dict(style="style", loud=bool, dance=bool), supper=dict(vegan=bool, nutfree=bool, glutenfree=bool, hot=bool, seated=bool), games=dict(lo="lo", hi="hi", quiet=bool))
ALL = dict(cost=int, room="room", indoors=bool, stepfree=bool, start=int, end=int); WORDS = dict(style=["folk", "classical", "jazz", "pop"], room=list(w.ROOMS))
def good(part, wish):
    if not (isinstance(wish, list) and len(wish) == 3): return False
    f, op, v = wish; t = {**FIELDS[part], **ALL}.get(f) if isinstance(f, str) else None
    if t in ("lo", "hi"): return op == ("<=" if t == "lo" else ">=") and type(v) is int
    def one(x): return isinstance(x, str) and x in WORDS[t] if isinstance(t, str) else type(x) is t
    return t is not None and (op in ("==", "!=") and one(v) or op in ("<=", ">=") and t is int and one(v) or op == "in" and isinstance(v, list) and v and all(map(one, v)))
def once(pairs):
    """A field that is there twice would hide what the first one said."""
    if len({k for k, _ in pairs}) < len(pairs): sys.exit(f"a field is there twice: {[k for k, _ in pairs]}")
    return dict(pairs)
def texts(x): return isinstance(x, list) and all(isinstance(one, str) for one in x)
letters, bad, read = json.load(open(sys.argv[1]), object_pairs_hook=once), [], []
if not isinstance(letters, list) or not letters: sys.exit("the file is no list of letters")
for i, c in enumerate(letters):
    def no(what): bad.append(f"{c.get('id', i) if isinstance(c, dict) else i}: {what}")
    if not isinstance(c, dict) or set(c) != {"id", "kind", "request", "party", "parts", "wishes", "order"}: no("its fields are not the seven of the sheet"); continue
    if not texts([c["id"], c["kind"], c["request"]]) or not c["id"].strip(): no("id, kind and request are texts"); continue
    p = c["party"]
    if not isinstance(p, dict) or set(p) != {"guests", "opens", "ends", "budget"} or any(type(x) is not int for x in p.values()) or p["guests"] < 1 or p["budget"] < 0 or not 10 <= p["opens"] < p["ends"] <= 23 or p["ends"] - p["opens"] > 10: no("no such party"); continue
    if not 1 <= len(c["request"].strip()) <= 1500: no("its text has no or more than 1,500 characters")
    if not texts(c["parts"]) or not c["parts"] or len(set(c["parts"])) != len(c["parts"]) or not set(c["parts"]) <= set(w.PARTS): no("its parts"); continue
    if not isinstance(c["wishes"], dict) or not all(isinstance(x, list) for x in c["wishes"].values()): no("wishes: for each part a list"); continue
    if not isinstance(c["order"], list) or not all(map(texts, c["order"])): no("order: a list of pairs"); continue
    if not set(c["wishes"]) <= set(c["parts"]): no("a wish for a part that isn't wanted"); continue
    wrong = [x for part, xs in c["wishes"].items() for x in xs if not good(part, x)] + [x for x in c["order"] if len(x) != 2 or x[0] == x[1] or not set(x) <= set(c["parts"])]
    if wrong: no(f"can't be read: {wrong}"); continue
    ages = [[x[2] for x in c["wishes"].get("games", []) if x[0] == f] for f in ("lo", "hi")]
    if "games" in c["parts"] and not (len(ages[0]) == len(ages[1]) == 1 and ages[0][0] <= ages[1][0]): no("the youngest and the oldest child's age: each once, lo and hi"); continue
    read.append(c); n = w.solutions(c); kind = "impossible" if n == 0 else "possible" if len(c["parts"]) == 3 else "fewer"
    if kind != c["kind"]: no(f"it is called {c['kind']}, and by its key it is {kind}")
    print(f"{c['id']:4} {kind:10} {n:8} plans")
ids = [c["id"] for c in read]; bad += ["an id is there twice"] * (len(set(ids)) < len(ids))
kinds = collections.Counter(c["kind"] for c in read); order = sum(bool(c["order"]) for c in read); hour = sum(any(x[0] in ("start", "end") for xs in c["wishes"].values() for x in xs) for c in read)
if dict(kinds) != dict(possible=14, impossible=5, fewer=5): bad.append(f"14 possible, 5 impossible and 5 fewer are wanted, and there are {dict(kinds)}")
if order < 6: bad.append(f"at least 6 letters with an order, and there are {order}")
if hour < 2: bad.append(f"at least 2 letters with an hour, and there are {hour}")
print("\n".join(["", *bad]) if bad else f"\nall good: {len(letters)} letters, {order} with an order, {hour} with an hour"); sys.exit(bool(bad))
