"""Only the first call: the order between parts, for every case of a file."""
import json, sys, world as w, versions as v
from ask import Use
for c in json.load(open(sys.argv[1])):
    log = []; before = v.order_of(c, Use(), log); r = json.loads(log[0][1])
    print(c["id"], "OK " if [list(x) for x in before] == c.get("order", []) else "BAD", before, "key", c.get("order", []), "|", r["order_says"], flush=True)
