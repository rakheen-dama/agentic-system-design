"""Runs the saved programs and queries of NEW again on the other March: MONTH=2 month2.py MODEL. No model is called."""
import json, sys
sys.dont_write_bytecode = True
from versions import run_program, run_query
from questions import NEW, MONTH
assert MONTH == 2
K = {q[0]: q for q in NEW}
with open(f"out/{sys.argv[1]}-month2.jsonl", "w") as out:
    for r in map(json.loads, open(f"out/{sys.argv[1]}-new.jsonl")):
        if r["end"] != "answer" or K[r["q"]][1] == "U" or r["text"].startswith("Can't tell"): continue
        if r["v"] in ("module", "sql"): t = (run_program if r["v"] == "module" else run_query)(r["tries"][-1]["program"])
        elif r["v"] == "sqltool" and any(not t[2].startswith("error") for t in r["tries"]): t = run_query([t for t in r["tries"] if not t[2].startswith("error")][-1][1]["sql"])
        else: continue
        out.write(json.dumps(dict(v=r["v"], q=r["q"], kind=r["kind"], question=r["question"], end="gave up" if t["error"] else "answer", text=t["printed"])) + "\n")
