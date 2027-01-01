"""requests.py out.json : what the probe's runs sent and where they ended, for the module's test: its Java has to send the same words and to come to the same plan.
Saved replies go through versions.py once more; no model is asked. Of each request a hash, of the filmed letter's first ones the whole text."""
import hashlib, json, run as probe, sys, versions as v, world as w
RUNS = ["film-3", "fewer-3", "fresh-3", "fresh-3-reader", "haiku-3/fresh", "haiku-3/reader"]
CASES = {c["id"]: c for f in ("film", "fewer", "fresh") for c in json.load(open(f + ".json"))}
NOT_REPLIES = ("OWN ERROR: ", "REFUSED: ", "WAITS: ", "NOT BELIEVED: ")
def whole(messages, schema): return json.dumps(dict(messages=[[m["role"], m["content"]] for m in messages], schema=schema), ensure_ascii=False, separators=(",", ":"))
class Saved:
    def __init__(s, log): s.left = [[p, t] for p, t in log if not t.startswith(NOT_REPLIES)]; s.path = 0; s.calls = []; s.who = None
    def ask(s, messages, schema, n=500):
        who = next((p for p in w.PARTS if f"You plan {v.WHAT[p]}," in messages[0]["content"]), "reader")
        at = next(i for i, (p, _) in enumerate(s.left) if p == who); text = s.left.pop(at)[1]; t = whole(messages, schema)
        s.calls.append(dict(who=who, hash=hashlib.sha256(t.encode()).hexdigest()[:16], reply=text, whole=t))
        try: return json.loads(text), text, 0
        except ValueError: return None, text, 0
plans = []; shown = {}
for run in RUNS:
    for row in map(json.loads, open(f"raw/{run}.jsonl")):
        case, saved = CASES[row["case"]], Saved(row["log"]); out = v.VERSIONS[row["version"]](case, w.ITEMS, saved, [])
        assert not saved.left and json.loads(json.dumps(out)) == row["out"], (run, row["case"], row["version"])
        if row["case"] == "F1" and row["version"] == "team": shown = {c["who"]: c["whole"] for c in reversed(saved.calls)}
        if row["case"] == "E1" and row["version"] == "reader": shown["reader"] = saved.calls[0]["whole"]
        plans.append(dict(run=run, case=row["case"], version=dict(team="TEAM", relay="IN_TURN", reader="ONE_READER")[row["version"]], letter=case["request"], party=case["party"],
                          comeBack=v.start_order(case) if row["version"] == "team" else [], calls=[{k: c[k] for k in ("who", "hash", "reply")} for c in saved.calls],
                          grade=probe.grade(case, out, w.ITEMS)[0], end={p: [a[0], *(a[1] if a[0] == "PLANNED" else [])] for p, a in out.items()}))
letters = [dict(id=c["id"], kind=c["kind"], request=c["request"], party=c["party"], parts=c["parts"], wishes=c["wishes"], order=c.get("order", []), plans=w.solutions(c)) for c in CASES.values()]
json.dump(dict(whole=shown, plans=plans, letters=letters), open(sys.argv[1], "w"), ensure_ascii=False, separators=(",", ":"))
print(len(plans), "plans,", sum(len(p["calls"]) for p in plans), "requests,", len(letters), "letters")
