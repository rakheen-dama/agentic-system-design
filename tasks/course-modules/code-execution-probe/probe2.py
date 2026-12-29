"""probe.py version T|S [ids...]: runs, grades, appends to out.jsonl. Stops by itself after 170 s."""
import sys, json, time
sys.dont_write_bytecode = True
import versions2 as versions
from versions2 import V
from fresh import F
from film import G
from questions import T, S, grade
v, st, ids = sys.argv[1], sys.argv[2], sys.argv[3:]
OUT = "out2-haiku.jsonl" if __import__("os").environ.get("PROBE_MODEL") == "haiku" else "out2.jsonl"
tag = v; t0 = time.time()
done = {(r["v"], r["q"]) for r in map(json.loads, open(OUT))} if __import__("os").path.exists(OUT) else set()
for i, kind, q, key in dict(T=T, S=S, F=F, G=G)[st]:
    if (ids and i not in ids) or ((v, i) in done and "again" not in ids): continue
    if time.time() - t0 > 140: print("time, go on later"); break
    r = V[v](q); g = r["end"] == "answer" and grade(key, r["text"], set(r["credits"]))
    r.update(v=v, q=i, kind=kind, question=q, right=g); open(OUT, "a").write(json.dumps(r) + "\n")
    print(f"{v} {i} {kind} {'RIGHT' if g else 'WRONG'} {r['end']} tries={len(r['tries'])} {r['use']}", flush=True)
