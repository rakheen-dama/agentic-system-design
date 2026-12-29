"""Other wordings of the questions that might be filmed, and other questions in between."""
import sys, json, random
sys.dont_write_bytecode = True
from versions2 import V
from fresh import *
A = dict(cust=who(lambda b: all(d["arrived"] and late(d) <= -5 for d in b)))
B = dict(num=[len(who(lambda b: sum(map(is_late, b)) == 1))])
E = dict(cust=who(lambda b: b[0]["arrived"] and not is_late(b[0]) and all(map(is_late, b[1:]))))
Q = [("H1", "Which customers got every box at least five minutes early?", A), ("H2", "Who always got their box five minutes early or more?", A), ("H3", "Whose boxes all came at least five minutes before they were due?", A),
     ("H4", "Which customers had all four boxes five or more minutes early?", A), ("I1", "How many customers had exactly one late box?", B), ("I2", "How many customers had just one late box all month?", B), ("I3", "How many customers got a late box once, and only once?", B)]
r0 = int(sys.argv[2]); R = random.Random(r0); qs = Q[:]; R.shuffle(qs)
for i, q, key in qs:
    if len(sys.argv) > 3 and i not in sys.argv[3:]: continue
    r = V[sys.argv[1]](q); g = r["end"] == "answer" and grade(key, r["text"], set())
    r.update(v=sys.argv[1], q=i, kind="N", question=q, right=g, round=r0); open("word.jsonl", "a").write(json.dumps(r) + "\n")
    print(r0, sys.argv[1], i, "RIGHT" if g else "WRONG", r["end"], len(r["tries"]), r["use"], flush=True)
