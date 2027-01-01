"""recorded.py <out.json> : the module's saved replies as a file for the Java tests. The probe's own code runs once more, with the saved replies instead of a model; what it sends, finds and prints is written down. So Java is compared with this code and not with an older run of it.
A request is named by the first 16 digits of the SHA-256 over [system, user, form, limit] as JSON: if Java sends one letter less, there is no reply for it."""
import hashlib, json, sys
import reader, report, tab, versions as v, web
FILES = ["raw/r1-4b.jsonl", "raw/film1-4b.jsonl", "raw/film2-4b.jsonl", "raw/r1-haiku.jsonl"]
SHOWN = {reader.shown(p): i for i, p in web.PAGES.items()}
def two(text):
    """A page's replies were saved one after the other: where does the second begin?"""
    try: n = json.JSONDecoder().raw_decode(text)[1]; return [text[:n], text[n:].strip()]
    except ValueError: return [text.strip(), ""]
def replay(r):
    saved = {p["page"]: two(p["text"]) for p in r["pages"] if p.get("text")}; again = {(p["page"], a[0]): a[3] for p in r["pages"] for a in p.get("asked", [])}; sent = {}
    def ask(messages, schema, n):
        system, user = (m["content"] for m in messages); shown, rest = user.split("\n\n", 1) if user.split("\n\n")[0] in SHOWN else (None, None); i = SHOWN[shown]
        if system == reader.STILL: text = [t for (o, new), t in again.items() if new == i and rest.startswith(f"On {web.PAGES[o]['date']} they")][0]
        else: text = saved[i][system.startswith(reader.HOW[:80])]
        sent[hashlib.sha256(json.dumps([system, user, schema, n], ensure_ascii=False, separators=(",", ":")).encode()).hexdigest()[:16]] = text
        return dict(text=text, inp=0, cached=0, out=0, secs=0, stop="stop")
    reader.ask = ask; a, n, why, more, use = v.module(r["case"], r["q"]); by = json.loads(why); pages = more["pages"]
    now = dict(case=r["case"], q=r["q"], answer=a, count=n, why=why, pages=pages); third = list(dict.fromkeys(p["page"] for p in pages if isinstance(p["search"], int) and p["outcome"] == "ANSWERS" and p["found"] == "THIS_PAGE" and p["sells"] == "NO"))
    rows = [dict(page=p["page"], search=p["search"] if isinstance(p["search"], int) else 3 + third.index(p["search"].split()[-1]), outcome="NOTHING_ABOUT_IT" if p["outcome"] == "NOTHING" else p["outcome"], **(dict(answer=p["answer"], says=p["says"], how=p["how"], paid=p["paid"], found=p["found"], sells=p["sells"], standing=by[p["page"]][0], because=(by[p["page"]] + [""])[2] if len(by[p["page"]]) > 2 else "", asked=[x[:3] for x in p.get("asked", [])]) if p["outcome"] == "ANSWERS" else {})) for p in pages]
    return dict(model=r["model"], case=r["case"], q=r["q"], question=v.CASES[r["case"]][0][r["q"]], percent=not v.asks(r["case"]), words=v.words(r["case"]), day="2026-10-12" if v.CASES[r["case"]][2] is v.OCT else "2027-03-01", leftOut=v.CASES[r["case"]][2] is not v.ALL, calls=use["calls"], answer={None: "NOT_KNOWN", "DISAGREE": "THEY_DISAGREE"}.get(a, str(a)), sources=n, rows=rows, report=report.report(now), replies=sent)
if __name__ == "__main__":
    out = []
    for f in FILES:
        last = {(r["version"], r["case"], r["q"]): r for r in map(json.loads, open(f))}
        for r in last.values():
            if r["version"] != "module": continue
            got = replay(r); was = tab.again(dict(r)); out.append(dict(file=f[4:-6], **got))
            if (was["answer"], was["count"]) != ({"NOT_KNOWN": None, "THEY_DISAGREE": "DISAGREE"}.get(got["answer"], int(got["answer"]) if got["answer"].isdigit() else got["answer"]), got["sources"]): print("another answer than the saved run:", f, r["case"], r["q"], was["answer"], was["count"], "now", got["answer"], got["sources"])
    open(sys.argv[1], "w").write("[" + ",\n".join(json.dumps(x, ensure_ascii=False) for x in out) + "]\n"); print(len(out), "runs,", sum(len(x["replies"]) for x in out), "replies")
