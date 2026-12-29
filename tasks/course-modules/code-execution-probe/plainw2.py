"""The failing side again without the sentence that offers "None." as an answer: is the failure ours?"""
import sys, json
sys.dont_write_bytecode = True
import versions2 as v2
from film import *
A, B = ' Say "None." if there is none.', " If nothing matches, tell her so."
assert A in v2.PLAIN; v2.PLAIN = v2.PLAIN.replace(A, B)
key = dict(box=boxes(lambda d: late(d) > 90))
Q = ["Which boxes came more than an hour and a half late in March?", "Were there any boxes in March that came over ninety minutes late? Which ones?", "Give me the numbers of all boxes in March that were more than 90 minutes late.", "Which boxes in March were late by more than an hour and a half?"]
for i in map(int, sys.argv[1:]):
    r = v2.V["plain"](Q[i]); g = r["end"] == "answer" and grade(key, r["text"], set())
    r.update(v="plain", q=f"R{i}", kind="P", question=Q[i], right=g); open("plainw.jsonl", "a").write(json.dumps(r) + "\n")
    print(i, "RIGHT" if g else "WRONG", r["use"], r["text"][:400].replace("\n", " / "), flush=True)
