"""probe.py SET VERSION[,VERSION] [ids...]: asks what isn't in out/ yet, saves each answer as it comes, stops by itself after 150 s (exit 3: go on later)."""
import json, os, sys, time
sys.dont_write_bytecode = True
from versions import V
from questions import SETS
from ask import MODEL
name, vs, ids = sys.argv[1], sys.argv[2].split(","), sys.argv[3:]
os.makedirs("out", exist_ok=True); path = f"out/{MODEL}-{name}{os.environ.get('TAG', '')}.jsonl"; t0 = time.time(); limit = float(os.environ.get("SECONDS_MAX", 150))
done = {(r["v"], r["q"]) for r in map(json.loads, open(path))} if os.path.exists(path) else set()
def same(key, text):
    """Only a hint for the one who tunes, never a grade: are the ids or numbers of the key in the text, and no other ids?"""
    import re
    if "cant" in key: return text.startswith("Can't tell")
    ids_ = set(re.findall(r"C-\d{3}", text)); bx = set(re.findall(r"\b5[0-4]\d\d\b", text)); nums = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", text)]
    return all({"cust": lambda k: ids_ == set(k), "box": lambda k: bx == set(k), "days": lambda k: set(re.findall(r"2027-03-\d\d", text)) == set(k), "num": lambda k: all(any(abs(n - x) < .06 for n in nums) for x in k), "pairs": lambda k: all(any(abs(n - x) < .6 for n in nums) for x in k.values())}[f](k) for f, k in key.items())
for i, kind, q, key in SETS[name]:
    for v in vs:
        if (ids and i not in ids) or (v, i) in done: continue
        if time.time() - t0 > limit: print("time: go on later"); sys.exit(3)
        r = V[v](q); r.update(v=v, q=i, kind=kind, question=q); open(path, "a").write(json.dumps(r) + "\n")
        print(f"{v:7} {i:4} {kind} {'same' if r['end'] == 'answer' and same(key, r['text']) else 'LOOK'} {r['end']} tries={len(r['tries'])} {r['use']}", flush=True)
