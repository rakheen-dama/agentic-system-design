"""recorded_rivals.py <out.jsonl> : the saved replies of the versions to compare with, as a file for the Java tests. Each final request is built once more by the probe's own code, with a list of replies instead of a model; its hash is written down, as in recorded.py.
What an agent searched and opened stands in `log`; the calls in between weren't saved word for word."""
import hashlib, json, sys
import agent, alone, tab, versions as v, web
FILES = ["raw/r1-4b.jsonl", "raw/r1-haiku.jsonl", "raw/film1-4b.jsonl", "raw/film2-4b.jsonl", "raw/film3-4b.jsonl"]
NAMES = dict(plain="ONE_AGENT", careful5="CAREFUL_AGENT", rows="ONE_PROMPT", alone="ALONE"); SENT = []
def says(a): return {None: "NOT_KNOWN", "DISAGREE": "THEY_DISAGREE", "UNREADABLE": "NO_USABLE_REPLY"}.get(a, str(a))
def names(log):
    out = {}
    for l in log:
        for i in l.get("hits", []) if isinstance(l, dict) else []:
            if i not in out.values(): out[f"S{len(out) + 1}"] = i
    return out
def request(r):
    """The last request of this run, from what it had opened"""
    def ask(messages, schema=None, n=500, tools=None): SENT.append([*(m["content"] for m in messages), schema, n]); return dict(text=r["text"], inp=0, cached=0, out=0, secs=0, stop=r.get("stop"))
    v.ask = ask; agent.run = lambda *a: dict(text="", names=names(r["log"]), opened=r["opened"], log=r["log"], use={})
    if r["version"] == "alone": ask([dict(content=alone.ROLE + alone.REPORT.split(" End with")[0]), dict(content="\n\n".join(web.show(web.PAGES[i], n) for n, i in names(r["log"]).items() if i in r["opened"]) + "\n\nQuestion: " + alone.Q[r["q"]])], None, 900)
    else: v.V[r["version"]](r["case"], r["q"])
    return hashlib.sha256(json.dumps(SENT.pop(), ensure_ascii=False, separators=(",", ":")).encode()).hexdigest()[:16]
out = open(sys.argv[1], "w"); n = 0
for f in FILES:
    for r in {(r["version"], r.get("case"), r["q"]): r for r in map(json.loads, open(f))}.values():
        if r["version"] not in NAMES: continue
        x = dict(file=f[4:-6], model=r["model"], version=NAMES[r["version"]], case=r.get("case", "ALONE"), q=r["q"], log=r.get("log", []), request=request(r), text=r["text"], use=r["use"]); n += 1
        if r["version"] == "alone": x.update(question=alone.Q[r["q"]], day="2027-03-01", leftOut=True, searches=r["searches"])
        else:
            hide = v.CASES[r["case"]][2]; x.update(question=v.CASES[r["case"]][0][r["q"]], percent=not v.asks(r["case"]), words=v.words(r["case"]), day="2026-10-12" if hide is v.OCT else "2027-03-01", leftOut=hide is not v.ALL)
            for name, g in zip(("model_says", "code_says"), tab.both(dict(r))): x[name] = dict(says=says(g["answer"]), sources=g["count"], grade=g["grade"], **(dict(standings={i: s[0] for i, s in json.loads(g["why"]).items()}, misread=v.not_so(r["case"], g)) if name == "code_says" else {}))
        out.write(json.dumps(x, ensure_ascii=False) + "\n")
print(n, "runs")
