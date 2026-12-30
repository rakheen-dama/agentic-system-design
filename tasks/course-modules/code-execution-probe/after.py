"""After the scoring run, on 4B, and never counted in it: two rules of the door and the reply that the run suggested. Do they turn E13, E15 and three
new questions into "can't tell"? (1) days of which the van's app has nothing are refused, not empty; (2) a "Fields:" line that says "no field" is a "can't tell"."""
import json, re, sys
sys.dont_write_bytecode = True
import versions as v, door
old = door.Door.answer
def answer(s, name, a):
    r = old(s, name, a)
    if name == "list_deliveries" and r.get("result") == []: return {"refused": "the van's app has no deliveries for these days, only for 2 to 26 March 2027"}
    return r
door.Door.answer = answer
Q = ["Were more boxes late in March than in February?", "How many boxes were late in the first week of April?", "Which customers got their box later in January than in March?", "Which boxes arrived damaged in March?", "Which boxes were stolen from the doorstep?"]
for q in Q:
    r = v.V["module"](q); no = [t["program"].split("\n")[0] for t in r["tries"] if re.search(r"^# *Fields:.*no field", t["program"], re.M)]
    open("out/4b-after.jsonl", "a").write(json.dumps(dict(r, question=q)) + "\n")
    print("==", q, "|", r["end"], "|", [t["error"] for t in r["tries"]], "| no field:", no, "|", r["text"][:200].replace("\n", " / "), flush=True)
