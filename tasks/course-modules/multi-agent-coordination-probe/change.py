"""change.py out.jsonl : the letter is read, the agents answer, the customer writes again. `kept`: the old answers go on the sheet. `again`: they are refused, and everybody reads both messages."""
import json, os, sys, time, world as w
os.environ["DESIGN"] = "versions"
import versions as v, run
from ask import Use
T0 = time.time(); path = sys.argv[1]; done = {json.loads(l)["case"] for l in open(path)} if os.path.exists(path) else set()
for c in json.load(open("changes.json")):
    if c["id"] in done: continue
    if time.time() - T0 > float(os.environ.get("SECONDS_MAX", 110)): sys.exit(3)
    use, log = Use(), []; first = v.sheet(c["first"], w.ITEMS, use, log); a = run.grade(c["first"], first, w.ITEMS, True)
    kept = run.grade(c["then"], first, w.ITEMS, True)
    use2, log2 = Use(), []; second = v.sheet(c["then"], w.ITEMS, use2, log2, {p: a[1] for p, a in first.items() if a[0] == "PLANNED"}); stay = sum(second[p] == first[p] for p in w.PARTS); again = run.grade(c["then"], second, w.ITEMS, True)
    with open(path, "a") as f: f.write(json.dumps(dict(case=c["id"], version="change", first=a, kept=kept, again=again, stay=stay, plan1=first, plan2=second, use=use.d(), use2=use2.d(), log=log + [["---", "the customer writes again"]] + log2), ensure_ascii=False) + "\n")
    print(c["id"], "| first:", a, "| kept:", kept, "| again:", again, "stay", stay, use2.d()["calls"], use2.d()["secs"], flush=True)
