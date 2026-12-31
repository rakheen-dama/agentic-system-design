"""try_versions.py : versions.py without a model. A stand-in answers by the schema: right needs, a random choice; now and then prose, or "not wanted" after a refusal. Then what a plan has to be, whatever was answered.
Also: the first request of every version is word for word the one of older/versions-8-first-plan.py, but for the one new value of for_dancing."""
import importlib.util, json, random, sys
sys.dont_write_bytecode = True
import run, versions as v, world as w
s = importlib.util.spec_from_file_location("old", "older/versions-8-first-plan.py"); old = importlib.util.module_from_spec(s); s.loader.exec_module(old)
class Use:
    def __init__(s, f): s.f, s.path, s.seen = f, 0, []
    def ask(s, m, schema, n=500): s.seen.append((m, schema)); r = s.f(m, schema); return r, json.dumps(r), 0
base = dict(asked="x", no_steps="ANY", place="ANY")
FREE = dict(music=dict(loudness="ANY", for_dancing="ANY", style="ANY"), supper=dict(vegan_dishes="ANY", no_nuts="ANY", no_gluten="ANY", hot="ANY", at_tables="ANY"), games=dict(youngest=5, oldest=9, quiet="ANY"))
def needs(q, p, wanted): return dict(base, **{k: (q.choice(["ANY", "ANY", x["enum"][-1]]) if "enum" in x else FREE[p][k]) for k, x in v.NEEDS[p].items()}, wanted="YES" if p in wanted else "NO")
def part_of(schema): return next((p for p in w.PARTS if set(v.NEEDS[p]) <= set(schema["properties"])), None)
bad, calls, waits, notbelieved = [], 0, 0, 0
for seed in range(1500):
    q = random.Random(seed); party = dict(guests=q.choice([20, 40, 60, 100]), opens=17, ends=q.choice([19, 20, 22]), budget=q.randrange(300, 2600)); wanted = [p for p in w.PARTS if q.random() < .8]; want = {p: needs(q, p, wanted) for p in w.PARTS}
    case = dict(id=f"X{seed}", party=party, request="LETTER", parts=wanted, wishes={}, order=[], kind="possible"); yes, odd = set(), set()
    def one(m, schema):
        p = part_of(schema)
        if p is None: return dict(order_says="nothing", order=[], **{x: {k: y for k, y in want[x].items()} for x in w.PARTS})
        if q.random() < .03: odd.add(p); return None
        if p in yes and len(m) == 2 and q.random() < .1: odd.add(p); return dict(want[p], wanted="NO", choice="", slot="")
        yes.add(p); ch = schema["properties"]["choice"]["enum"]; sl = schema["properties"]["slot"]["enum"]
        for _ in range(60):
            r = dict(want[p], choice=q.choice(ch), slot=q.choice(sl)); room, h = r["slot"].split()
            if not v.own_errors(p, r, (r["choice"], room, int(h[:-3])), w.ITEMS, party): break
        return r
    for name in ("team", "relay", "reader", "plain"):
        yes.clear(); odd.clear(); use, log = Use(one), []; out = v.VERSIONS[name](case, w.ITEMS, use, log); plan = {p: a[1] for p, a in out.items() if a[0] == "PLANNED"}; calls += len(use.seen); waits += sum("WAITS" in t for _, t in log); notbelieved += sum("NOT BELIEVED" in t for _, t in log)
        if name == "plain": continue
        if w.together(plan, party, w.ITEMS) or any(w.alone(w.by_id()[c[0]], c[1], c[2], party) for c in plan.values()): bad.append((seed, name, "a rule is broken"))
        if any(out[p][0] == "NOT_WANTED" for p in wanted) or any(out[p][0] != "NOT_WANTED" and "nothing left to book:" not in out[p][1] for p in w.PARTS if p not in wanted and p not in odd): bad.append((seed, name, "wanted or not", out))
        for p in wanted:
            if out[p][0] == "PLANNED" or p in odd or name == "reader": continue
            fits = [(i["id"], x, h) for i in w.ITEMS if i["part"] == p for x in w.ROOMS for h in range(17, party["ends"]) if not v.own_errors(p, want[p], (i["id"], x, h), w.ITEMS, party) and not w.together({**plan, p: (i["id"], x, h)}, party, w.ITEMS)]
            if fits and "no choice that fits" not in out[p][1]: bad.append((seed, name, p, "open, though something fits", out, fits[:2]))
        if name == "reader" and any(out[p][0] == "CANT" for p in wanted): 
            could = [p for p in wanted if any(not v.own_errors(p, want[p], (i["id"], x, h), w.ITEMS, party) and w.cost(i, party["guests"]) <= party["budget"] for i in w.ITEMS if i["part"] == p for x in w.ROOMS for h in range(17, party["ends"]))]
            if 0 < sum(p in plan for p in could) < len(could): bad.append((seed, name, "half a plan", out))
print("1500 random parties x 4 versions,", calls, "requests,", waits, "waits for money,", notbelieved, "times 'not wanted' not believed; wrong:", bad[:5] or "nothing")
new, before = ". for_dancing is NO if they want to listen and not to dance", 0
for c in json.load(open("fresh.json")):
    for name in ("plain", "reader"):
        seen = []
        for mod in (old, v):
            use = Use(lambda m, schema: dict(order_says="nothing", order=[], **{x: dict(want[x], wanted="NO") for x in w.PARTS}) if part_of(schema) is None else dict(want[part_of(schema)], wanted="NO", choice="", slot="")); mod.VERSIONS[name](c, w.ITEMS, use, []); seen.append(json.dumps(use.seen).replace(new, "").replace('"for_dancing": {"type": "string", "enum": ["ANY", "YES", "NO"]}', '"for_dancing": {"type": "string", "enum": ["ANY", "YES"]}'))
        before += seen[0] != seen[1]
print("first requests that differ in anything but for_dancing:", before)
sys.exit(bool(bad or before))
