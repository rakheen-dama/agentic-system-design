"""split.py cases.json out.jsonl version... : who reads the catalogues, if code doesn't know what an entry is like? `one`: one call with all of them; `three`: one call for each part. Both list what fits; code plans.
SIZE=large takes 40 entries a part instead of 10 to 12."""
import importlib.util, json, os, sys, time, world as w, run
_s = importlib.util.spec_from_file_location('v7', 'older/versions-7-money.py'); v = importlib.util.module_from_spec(_s); _s.loader.exec_module(v)      # has the call for the order, which versions.py has no more
from ask import Use
T0, items = time.time(), __import__("large").ITEMS if os.environ.get("SIZE") == "large" else w.ITEMS
def form(p): return v.obj({**{k: x for k, x in v.fields(p, [], []).items() if k not in ("choice", "slot")}, "fits": dict(type="array", items=dict(type="string", enum=[i["id"] for i in items if i["part"] == p]), maxItems=12)})
def how(p): return v.how(p).split("\n- choice:")[0] + "\n- fits: every entry that has all of that, twelve at most. Leave out an entry that misses one thing."
def lines(p, party): return f"The catalogue for {p}:\n" + "\n".join(w.line(i, party) for i in items if i["part"] == p)
def plan(replies, before, case):
    """The same search as `reader`, over the entries that a model said fit; code knows price, length and rooms, and nothing else."""
    party, ids, out = case["party"], w.by_id(items), {p: ("NOT_WANTED", "") for p in w.PARTS}; parts = [p for p in ["supper", "music", "games"] if replies[p]["wanted"] == "YES"]; opts = {}
    for p in parts:
        r = replies[p]; rooms = [x for x, f in w.ROOMS.items() if not (r["no_steps"] == "YES" and not f["stepfree"]) and not (r["place"] == "INDOORS" and not f["indoors"]) and not (r["place"] == "OPEN_AIR" and f["indoors"])]
        opts[p] = [(i, x, h) for i in r["fits"] for x in rooms for h in v.hours(party) if not w.alone(ids[i], x, h, party)]
        if not opts[p]: return {**out, **{q: ("CANT", f"{p}: nothing fits") for q in parts}}
    def search(t, left):
        if not left: return t
        for c in opts[left[0]]:
            u = {**t, left[0]: c}
            if w.together(u, party, items) or any(a in u and b in u and u[a][2] + ids[u[a][0]]["hours"] > u[b][2] for a, b in before): continue
            f = search(u, left[1:])
            if f: return f
    found = search({}, parts)
    return {**out, **({p: ("PLANNED", c) for p, c in found.items()} if found else {p: ("CANT", "no plan") for p in parts})}
def answer(name, case, use, log):
    party, user = case["party"], f"The customer writes: {case['request']}"; before = v.order_of(case, use, log)
    if name == "one":
        m = [dict(role="system", content=f"{v.shared(party)}\n\nYou look for what fits the customer, for the music, the supper and the games. Answer for each of the three with:\n" + "\n".join(f"{p}:\n{how(p)}" for p in w.PARTS)), dict(role="user", content=user + "\n\n" + "\n\n".join(lines(p, party) for p in w.PARTS))]
        r, text, secs = use.ask(m, v.obj({p: form(p) for p in w.PARTS}), 1200); use.path += secs; log.append(["one", text])
    else:
        r, longest = {}, 0
        for p in w.PARTS:
            m = [dict(role="system", content=f"{v.shared(party)}\n\nYou look for what fits the customer, for {v.WHAT[p]}, and nothing else. Answer with:\n{how(p)}"), dict(role="user", content=user + "\n\n" + lines(p, party))]
            r[p], text, secs = use.ask(m, form(p), 500); longest = max(longest, secs); log.append([p, text])
        use.path += longest
    if not r or any(not isinstance(r.get(p), dict) or "fits" not in r[p] for p in w.PARTS): return {p: ("UNREADABLE", "") for p in w.PARTS}, None
    wrong = {p: [len(r[p]["fits"]), sum(1 for i in dict.fromkeys(r[p]["fits"]) if any(x[0] not in ("room", "indoors", "stepfree", "start", "end", "cost") for x in w.wish_ok(case, p, (i, "MILL_FLOOR", party["opens"]), items)))] for p in case["parts"]}
    return plan(r, before, case), wrong
if __name__ == "__main__":
    cases, path = json.load(open(sys.argv[1])), sys.argv[2]; done = {(r["case"], r["version"]) for r in map(json.loads, open(path))} if os.path.exists(path) else set()
    for name in sys.argv[3:]:
        for case in cases:
            if (case["id"], name) in done: continue
            if time.time() - T0 > float(os.environ.get("SECONDS_MAX", 130)): sys.exit(3)
            use, log = Use(), []; out, listed = answer(name, case, use, log); g = run.grade(case, out, items, True)
            with open(path, "a") as f: f.write(json.dumps(dict(case=case["id"], version=name, outcome=g[0], wrong=g[1], listed_and_wrong=listed, out=out, use=use.d(), log=log), ensure_ascii=False) + "\n")
            print(name, case["id"], case["kind"], g[0], g[1], listed, use.d()["secs"], flush=True)
