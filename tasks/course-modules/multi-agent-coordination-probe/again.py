"""again.py out.jsonl [id] : one reader alone, and Tamsin writes again while it reads. `kept`: the plan made from her first letter, as the demo step `stale` books it. `again`: it is refused, and the reader reads both messages. No number on the form changes."""
import json, os, sys, time, world as w, versions as v, run
from ask import Use
SECOND = ["One more thing: my aunt Maud is coming after all. She's coeliac, so nothing with gluten, please.",
          "Sorry, me again. Two of the guests can't have gluten.",
          "PS: please make sure that the food is gluten-free, my brother gets really ill otherwise.",
          "I've just heard from my cousin: she has coeliac disease. Can the supper be without gluten?"]
T0 = time.time(); path = sys.argv[1]; done = {json.loads(l)["case"] for l in open(path)} if os.path.exists(path) else set()
for c, more in zip(json.load(open("film.json")), SECOND):
    if c["id"] in done or len(sys.argv) > 2 and c["id"] != sys.argv[2]: continue
    if time.time() - T0 > float(os.environ.get("SECONDS_MAX", 110)): sys.exit(3)
    then = dict(c, request=f"{c['request']}\n\nThe customer writes again, later: {more}", wishes=dict(c["wishes"], supper=c["wishes"]["supper"] + [["glutenfree", "==", True]]))
    use, log = Use(), []; first = v.reader(c, w.ITEMS, use, log); second = v.reader(then, w.ITEMS, use, log)
    row = dict(case=c["id"], more=more, kept=run.grade(then, first, w.ITEMS), again=run.grade(then, second, w.ITEMS), plan1=first, plan2=second, use=use.d(), log=log)
    with open(path, "a") as f: f.write(json.dumps(row, ensure_ascii=False) + "\n")
    print(c["id"], "| kept:", row["kept"], "| again:", row["again"], use.d()["secs"], flush=True)
