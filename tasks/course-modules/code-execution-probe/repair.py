"""Mark 4: the first probe's saved programs that stopped, each sent back with the old error text (the exception's message) and the new one (kind, our
hint, the program's own line). Counts how many run after it, and how many of those hold what the key holds. repair.py FILES..."""
import json, os, sys, time
sys.dont_write_bytecode = True
from versions import *
from questions import SETS
from hint import same
K, seen, cases = {q[2]: q for q in SETS["seen"]}, set(), []
for f in sys.argv[1:]:
    for r in map(json.loads, open(f)):
        for t in r["tries"] if r["v"] == "module" else []:
            if t["kind"] == "failed" and r["question"] in K and (r["question"], t["program"]) not in seen:
                seen.add((r["question"], t["program"])); cases.append((r["question"], t["program"], t["error"]))
path = "out/4b-repair.jsonl"; done = {(r["n"], r["text"]) for r in map(json.loads, open(path))} if os.path.exists(path) else set(); t0 = time.time()
print(len(cases), 'stops', flush=True)                                     # MAX: the first 26
for n, (q, p, old) in enumerate(cases[:26]):
    res = run_program(p)
    if not res["error"]: continue                                            # runs with today's functions
    for text, why in (("new2", res["error"]),):
        if (n, text) in done: continue
        if time.time() - t0 > 150: print("time: go on later"); sys.exit(3)
        u = Use(); r = u.ask([dict(role="system", content=MODULE), dict(role="user", content="Ines: " + q), dict(role="assistant", content=f"{F}python\n{p}\n{F}"), dict(role="user", content=f"The program stopped: {why}\nInes saw nothing of it. Write the whole program again, corrected, in one {F}python block.")], n=900)
        new = block(r["message"]["content"]); t = run_program(new) if new else dict(error="no program", printed="")
        open(path, "a").write(json.dumps(dict(n=n, text=text, question=q, why=why, before=p, after=new, error=t["error"], printed=t["printed"], runs=not t["error"], same=not t["error"] and same(K[q][3], t["printed"]))) + "\n")
        print(n, text, "RUNS" if not t["error"] else "stops", "same" if not t["error"] and same(K[q][3], t["printed"]) else "", "|", why[:110].replace("\n", " / "), flush=True)
