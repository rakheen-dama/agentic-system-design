"""The filmed steps again, in a new order each round, with other questions in between. reps.py round"""
import sys, json, random, time
sys.dont_write_bytecode = True
from versions2 import V
from film import G
from fresh import F
from questions import grade
r0 = int(sys.argv[1]); R = random.Random(r0); K = {q[0]: q for q in G}
steps = [("module", "D1"), ("rival", "D1"), ("rival", "D6"), ("module", "D6")]
R.shuffle(steps)
for v, i in steps:
    if R.random() < .3: V["module"](R.choice(F)[2])
    _, kind, q, key = K[i]; r = V[v](q); g = r["end"] == "answer" and grade(key, r["text"], set(r["credits"]))
    r.update(v=v, q=i, kind=kind, question=q, right=g, round=r0); open("reps.jsonl", "a").write(json.dumps(r) + "\n")
    print(r0, v, i, "RIGHT" if g else "WRONG", r["end"], len(r["tries"]), r["use"], flush=True)
