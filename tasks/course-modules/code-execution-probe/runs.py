"""Why does the query fail on "longest run"? The saved answers run again on all 16 days of a month, against the right run and the other reading
(stops whose box never came left out). No model is called. runs.py RESULTS-FOLDER"""
import json, sys
sys.dont_write_bytecode = True
from versions import run_program, query
from world import *
from questions import run
F = sys.argv[1]
saved = {(m, r["v"], r["q"]): r["tries"][-1]["program"] for m in ("haiku", "4b") for f in ("new", "film") for r in map(json.loads, open(f"{F}/{m}-{f}.jsonl")) if (r["q"][0] == "R" or r["q"] == "E10") and r["v"] in ("module", "sql") and r["tries"]}
days = sorted({(d["day"], d["round"]) for d in deliveries})
OK = """WITH b AS (SELECT id, late, ROW_NUMBER() OVER (ORDER BY id) - ROW_NUMBER() OVER (PARTITION BY late ORDER BY id) AS grp FROM deliveries WHERE round = 'B' AND day = '2027-03-10')
SELECT COALESCE(MAX(n), 0) AS run FROM (SELECT COUNT(*) AS n FROM b WHERE late GROUP BY grp) x"""
saved["ours", "sql", "check"] = OK
def number(v, text, key):                                        # the last number of a query's only row, or of a program's last line that isn't an id
    import re
    rows = text.strip().split("\n"); line = rows[1] if v == "sql" and len(rows) > 1 else rows[0]
    n = [int(x) for x in re.findall(r"\d+", line) if int(x) < 100]; return n[-1] if n else 0
for (m, v, q), p in sorted(saved.items()):
    right = other = n = 0
    for day, r in days:
        ds = [d for d in deliveries if d["day"] == day and d["round"] == r]; a, b = run(ds), run([d for d in ds if d["arrived"]])
        t = p.replace("2027-03-10", day).replace("'B'", f"'{r}'").replace('"B"', f'"{r}"')
        out = (query(t)[0] if v == "sql" else run_program(t)["printed"]) or ""; g = number(v, out, a); n += 1; right += g == a; other += g == b
    print(f"{m:6} {v:7} {q:6} right on {right} of {n} days; by the other reading {other}", flush=True)
