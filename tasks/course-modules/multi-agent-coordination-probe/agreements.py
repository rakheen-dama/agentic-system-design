"""Only the first call of `agree`, for every case of a file."""
import json, sys, world as w, versions as v
from ask import Use
for c in json.load(open(sys.argv[1])):
    log = []; a = v.agreement(c, w.ITEMS, Use(), log); r = json.loads(log[0][1])
    print(c["id"], "wanted", list(a["wanted"]) == c["parts"], "order", a["before"], "key", c.get("order", []), "|", r["order_says"], "|", r["order"], flush=True)
