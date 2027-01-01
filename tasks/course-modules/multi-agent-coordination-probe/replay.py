"""replay.py saved.jsonl out.jsonl : the one reader's saved replies, through the search of today. No model is asked: its request hasn't changed since (try_versions.py compares it)."""
import json, sys, run, versions as v, world as w
CASES = {c["id"]: c for c in json.load(open("fresh.json"))}
class Saved:
    def __init__(s, row): s.text, s.path, s.row = row["log"][0][1], 0, row
    def ask(s, m, schema, n=500): return json.loads(s.text), s.text, s.row["use"]["secs"]
with open(sys.argv[2], "w") as f:
    for row in map(json.loads, open(sys.argv[1])):
        if row["version"] != "reader": continue
        case, log = CASES[row["case"]], []; out = v.reader(case, w.ITEMS, Saved(row), log); g = run.grade(case, out, w.ITEMS)
        f.write(json.dumps(dict(case=row["case"], version="reader", outcome=g[0], wrong=g[1], out=out, use=row["use"], log=log), ensure_ascii=False) + "\n")
