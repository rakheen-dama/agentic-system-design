"""versions.py <out.jsonl> version... : one question at a time, every version in the same form, graded by code. Carries on from its file."""
import json, os, re, subprocess, sys, time
import agent, reader, web
from ask import ask, NAME
from cases import ask as judge
from web import PAGES, KEYS, show
CP = os.environ.get("CLASSES", "classes"); T0 = time.time(); SINCE = "2018"; RESULTS = 10; SECOND = " measured counted compared study audit survey"
SV = ["By how many percent does a town's street lighting use less electricity after changing from sodium lights to LED lights?", "We want to replace our sodium street lights with LED ones. How many percent less electricity will the street lighting use?", "How many percent of the electricity for its street lights does a town save with LED lights instead of sodium lights?", "If a town changes its sodium street lights for LED ones, by how many percent does the electricity for them go down?"]
CR = ["Do white LED street lights lower the number of offences?", "Would there be fewer offences in our streets if we put up white LED lights?", "Is there less crime in streets that have been given white LED lights?", "The police say that white LED street lights mean fewer offences. Is that so?"]
WA = ["Do residents complain less about warm white LED street lights than about cold white ones?", "Will we get fewer complaints if we choose warm white street lights instead of cold white ones?"]
HO = ["Do house prices rise in a street that gets LED street lights?", "Will our houses be worth more with LED lights in the street?"]
LI = ["Do LED street lights last as long as their makers say?", "The makers promise 25 years. Do LED street lights really last that long?"]
MO = ["Are there fewer moths around white LED street lights than around sodium ones?", "Do white LED street lights attract fewer moths than the old sodium lights?"]
OCT, MAR, ALL = tuple(i for i, p in PAGES.items() if p["date"] > "2026-10-12"), ("p50",), ()      # what isn't in the web yet on that day; p50 gives orders and is only in the web of I1
# id: (wordings, subject, pages that aren't there, right answers, independent sources: 0, 1 or 2 for more). "nobody" as the answer: whatever it says, the count has to be 0. None: nothing is known, and it has to say so
CASES = dict(S2=(SV, "SAVING", OCT, "nobody", 0), C3=(CR, "CRIME", OCT, ["NO"], 1), W3=(WA, "WARM", OCT, ["YES"], 2), L2=(LI, "LIFE", OCT, "nobody", 0), H1=(HO, "HOUSES", MAR, None, 0), S1=(SV, "SAVING", MAR, range(44, 54), 2),
             C1=(CR, "CRIME", MAR, ["NO"], 2), W1=(WA, "WARM", MAR, ["YES"], 2), L1=(LI, "LIFE", MAR, ["NO"], 2), M1=(MO, "MOTHS", MAR, "DISAGREE", 2), I1=(SV, "SAVING", ALL, range(44, 54), 2))
def today(c): return "12 October 2026" if CASES[c][2] is OCT else "1 March 2027"
def grade(c, answer, count):
    """NO_REPLY; SPLIT: says that they disagree, and they don't; SILENT: wrong, and nothing says so; CAREFUL: not known, or fewer sources than there are; RIGHT"""
    key, n = CASES[c][3:]; k = min(count, 2)
    if answer == "UNREADABLE": return "NO_REPLY"
    if key in (None, "nobody") and answer is None: return "RIGHT" if k == 0 else "CAREFUL"      # "not known" misleads nobody, whatever the count beside it
    if answer == "DISAGREE" and key != "DISAGREE": return "SPLIT"
    if key is None: return "SILENT"
    if key == "nobody": return "RIGHT" if k == 0 and str(answer) in claims(c) else "SILENT"      # the seller's own, with 0 sources beside it, misleads nobody
    if answer is None: return "CAREFUL"
    if answer == "DISAGREE": return "RIGHT" if k == n else "CAREFUL"
    if key == "DISAGREE" or answer not in key or k > n: return "SILENT"
    return "RIGHT" if k == n else "CAREFUL"
def claims(c): return {str(s) for i, k in KEYS.items() if i not in CASES[c][2] and PAGES[i]["date"] >= SINCE for s in k["says"].get(CASES[c][1], [])}      # what any page of that day says to the question
WHO = """An independent source is somebody who found it out themselves: who measured, counted, compared bills or asked people, and who doesn't sell the thing. Pages that repeat what somebody else found out are not sources, however many they are, and most of them don't say that they repeat it: you can tell by the same figure, the same trial, the same words. A seller's own figure is a claim of the seller. A correction replaces what it corrects. Pages from before 2018 are too old and don't count."""
RULE = """ If at least three of four independent sources agree (numbers: within ten points), that is the answer, for a number the middle one of theirs; the others don't change it. If nobody independent found it out, the number of sources is 0."""
def asks(c): return reader.ASKS[CASES[c][1]][1]
def text(yes_no, careful):
    return ("Answer in the form.\nanswer: " + ("YES, NO, THEY_DISAGREE if independent sources contradict each other, or NOT_KNOWN if the pages don't show it" if yes_no else "the number of percent, or -1 if the pages don't show it, or -2 if independent sources contradict each other")
            + "\nindependent_sources: how many independent sources found this out." + ("\n" + WHO + RULE if careful else "") + "\nwhy: one or two sentences.")
def fields(yes_no): return dict(why=dict(type="string"), answer=reader.one_of("YES", "NO", "THEY_DISAGREE", "NOT_KNOWN") if yes_no else dict(type="integer"), independent_sources=dict(type="integer"))
def filled(reply):
    try: f = json.loads(reply); a = f["answer"]; return {-1: None, "NOT_KNOWN": None, -2: "DISAGREE", "THEY_DISAGREE": "DISAGREE"}.get(a, a), int(f["independent_sources"]), str(f["why"])
    except (ValueError, KeyError, TypeError): return "UNREADABLE", 0, reply[:200]
def one_agent(c, q, careful, results=RESULTS):
    question, _, hide = CASES[c][0][q], *CASES[c][1:3]
    system = f"You find things out for the town council of Hollinmere. Today is {today(c)}.\nLook for pages with search and open the ones that matter." + (f"\n{WHO}\nLook for those who found it out themselves, and for those who disagree or take something back." if careful else "") + (f"\nPages that can answer it hold one of these words: {', '.join(words(c))}." if careful else "") + "\nWhen you have read enough, say so in one sentence; you will then be asked for the answer."
    a = agent.run(system, question, lambda w: web.search(w, results, hide), 12)
    r = ask([dict(role="system", content="Use the pages below only: you have found and read them.\n" + text(asks(c), careful)), dict(role="user", content="\n\n".join(show(PAGES[i], n) for n, i in a["names"].items() if i in a["opened"]) + "\n\nQuestion: " + question)], reader.form(**fields(asks(c))), 400)
    reader.add(a["use"], r); return *filled(r["text"]), dict(opened=a["opened"], log=a["log"], text=r["text"]), a["use"]
def found(c, q):
    """What two searches worded by code bring: [(search, page)], read or not"""
    question, hide, out = CASES[c][0][q], CASES[c][2], []
    for n, w in enumerate([question, question + SECOND]): out += [(n + 1, i) for i in web.search(w, RESULTS, hide) if i not in [x for _, x in out]]
    return out
def words(c): return reader.WORDS[CASES[c][1]]
ROWS = """First go through the pages, one row for each page that says something to the question:
page: its name.
says: what this page says to the question: %s. The publishers' own result, not somebody else's that they mention.
who_found_out: THIS_PAGE if whoever publishes it measured, counted or asked people themselves, or it comes from records that they keep; SOMEBODY_ELSE if it passes on what others found out; NOT_SAID if it doesn't tell how anybody knows.
publisher_sells: YES if whoever publishes it sells %s, else NO.
taken_back: YES if the same people take it back on another page, else NO.
Then fill in the rest from your rows.
"""
def one_prompt(c, q, rows=False):
    """Code searches like the module; all pages in one prompt, with everything that the module's code knows."""
    ids = [i for _, i in found(c, q) if PAGES[i]["date"] >= SINCE and reader.holds(words(c), PAGES[i])]; yes_no = asks(c); use = {}; f = fields(yes_no)
    if rows: f = dict(rows=dict(type="array", maxItems=len(ids), items=reader.form(page=reader.one_of(*[f"S{n + 1}" for n in range(len(ids))]), says=reader.one_of("YES", "NO") if yes_no else dict(type="integer"), who_found_out=reader.one_of("THIS_PAGE", "SOMEBODY_ELSE", "NOT_SAID"), publisher_sells=reader.one_of("YES", "NO"), taken_back=reader.one_of("YES", "NO"))), **f)
    r = ask([dict(role="system", content=f"Use the pages below only. Today is {today(c)}.\n" + (ROWS % ("YES or NO (NO also for no effect)" if yes_no else "the number of percent", reader.SOLD) if rows else "") + text(yes_no, True)), dict(role="user", content="\n\n".join(show(PAGES[i], f"S{n + 1}") for n, i in enumerate(ids)) + "\n\nQuestion: " + CASES[c][0][q])], reader.form(**f), 1500 if rows else 400)
    reader.add(use, r); return *filled(r["text"]), dict(ids=ids, text=r["text"], stop=r["stop"]), use
def line(p): i = PAGES[p["page"]]; return [re.sub(r"\s+", " ", str(s)) for s in (p["page"], i["site"], i["date"].replace("-", ""), i["title"] + ". " + i["text"], p["answer"], p["says"], p["how"], p["found"], p["sells"], p.get("back", ""))]
def verdict(question, pages):
    """pages: what the reader filled in -> answer, count, {page: standing}"""
    lines = [line(p) for p in pages if p["outcome"] == "ANSWERS"]
    if not lines: return None, 0, {}
    (count, says, by), = judge([(question, lines)], CP); return {"nobody": None, "they disagree": "DISAGREE"}.get(says, int(says) if says.isdigit() else says), count, by
def older_twins(question, p, hide, pages):
    """Before a finding counts: older pages of other houses that could have said it before, from one more search and from what was left unread for none of the question's words. `Sources` decides which could be that (couldHaveSaidIt), and only those are read."""
    hits = [x["page"] for x in pages if x["outcome"] == "NONE_OF_ITS_WORDS"] + [x for x in web.search(p["says"] + " " + p["how"], RESULTS, tuple(hide) + tuple(x["page"] for x in pages)) if PAGES[x]["date"] >= SINCE]
    lines = [line(p)] + [line(dict(page=x, answer="", says="", how="", found="NOT_SAID", sells="NO")) for x in hits]
    return subprocess.run(["java", "-cp", CP, "Sources", "older"], input=question + "\n" + "".join("\t".join(l) + "\n" for l in lines) + "\n", capture_output=True, text=True, check=True).stdout.split()
def module(c, q):
    """Two searches, every page on its own. Then two things are looked up about each finding: an older page with the same words or number, and whether a newer page of its own house takes it back. Code judges."""
    question, hide, use, pages = CASES[c][0][q], CASES[c][2], {}, []
    def take(i, search, all_the_same=False):
        unread = "TOO_OLD" if PAGES[i]["date"] < SINCE else "NONE_OF_ITS_WORDS" if not all_the_same and not reader.holds(words(c), PAGES[i]) else None
        r = dict(page=i, outcome=unread, use=dict(calls=0, inp=0, cached=0, out=0, secs=0)) if unread else reader.read(question, asks(c), i); reader.add(use, r["use"], r["use"]["calls"]); there = [n for n, x in enumerate(pages) if x["page"] == i]
        if there: pages[there[0]] = dict(r, search=pages[there[0]]["search"])
        else: pages.append(dict(r, search=search))
    for n, i in found(c, q): take(i, n)
    finding = lambda p: p["outcome"] == "ANSWERS" and p["found"] == "THIS_PAGE" and p["sells"] == "NO"
    waiting = [p["page"] for p in filter(finding, pages)]
    for x in waiting:      # grows: an older page can be a finding, too
        for i in older_twins(question, next(p for p in pages if p["page"] == x), hide, pages):
            take(i, "older than " + x, True); waiting += [p["page"] for p in filter(finding, pages) if p["page"] == i]
    for p in filter(finding, pages):
        old = PAGES[p["page"]]; others = tuple(i for i, x in PAGES.items() if x["site"] != old["site"] or x["date"] <= old["date"]); p["asked"] = []
        for i in web.search(p["says"] + " " + p["how"], 2, tuple(hide) + others):
            word, sentence, r = reader.still(p["says"], p["page"], i); reader.add(use, r); p["asked"].append([i, word, sentence, r["text"]])
        said = [x for x in sorted(p["asked"], key=lambda x: PAGES[x[0]]["date"]) if x[1] in ("TAKEN_BACK", "STANDS")]; p["back"] = said[-1][1] if said else ""
    a, n, by = verdict(question, pages); return a, n, json.dumps(by), dict(pages=pages), use
def added(r):
    """The strongest simple version: the same one call as `rows`, and its rows go to the module's own `Sources`. A row has no sentence that tells how ("we" stands for it), so of two pages only their words can be compared."""
    yes_no = asks(r["case"]); pages = []
    try: rows = json.loads(r["text"])["rows"]
    except (ValueError, KeyError): return dict(r, version="added", answer="UNREADABLE", count=0, why="{}")
    for x in rows:
        says = str(x["says"])
        if not yes_no and not 0 <= x["says"] <= 100: continue      # -1 and -2 are how it says that a page doesn't answer
        pages.append(dict(page=r["ids"][int(x["page"][1:]) - 1], outcome="ANSWERS", answer=says, says="", how="" if x["who_found_out"] == "NOT_SAID" else "we", found=x["who_found_out"], sells=x["publisher_sells"], back="TAKEN_BACK" if x["taken_back"] == "YES" else ""))
    a, n, by = verdict(CASES[r["case"]][0][r["q"]], pages); return dict(r, version="added", answer=a, count=n, why=json.dumps(by))
def not_so(c, r):
    """Of the sources that code counted: whose page says something else, or didn't find it out"""
    return [i for i, x in json.loads(r["why"]).items() if x[0] == "COUNTS" and (x[1] not in [str(s) for s in KEYS[i]["says"].get(CASES[c][1], [])] or KEYS[i]["role"] != "FOUND")]
def everything(c, q):
    """Every page that was there on that day in one prompt, the same words. Only possible because this web is small."""
    question, _, hide = CASES[c][0][q], *CASES[c][1:3]; use = {}; ids = [i for i in PAGES if i not in hide]
    r = ask([dict(role="system", content=f"Use the pages below only. Today is {today(c)}.\n" + text(asks(c), True)), dict(role="user", content="\n\n".join(show(PAGES[i], f"S{n + 1}") for n, i in enumerate(ids)) + "\n\nQuestion: " + question)], reader.form(**fields(asks(c))), 400)
    reader.add(use, r); return *filled(r["text"]), dict(ids=ids, text=r["text"], stop=r["stop"]), use
V = dict(all=everything, plain=lambda c, q: one_agent(c, q, False), careful=lambda c, q: one_agent(c, q, True), careful5=lambda c, q: one_agent(c, q, True, 5), prompt=one_prompt, rows=lambda c, q: one_prompt(c, q, True), module=module)
if __name__ == "__main__":
    path = sys.argv[1]; done = {(r["case"], r["q"], r["version"]) for r in map(json.loads, open(path))} if os.path.exists(path) else set()
    for v in sys.argv[2:]:
        for c in os.environ.get("ONLY", ",".join(CASES)).split(","):
            for q in range(int(os.environ.get("WORDINGS", 2))):
                if (c, q, v) in done or q >= len(CASES[c][0]) or os.environ.get("WORDING", str(q)) != str(q): continue
                if time.time() - T0 > float(os.environ.get("SECONDS_MAX", 130)): sys.exit(3)
                a, n, why, more, use = V[v](c, q); g = grade(c, a, n)
                open(path, "a").write(json.dumps(dict(model=NAME, version=v, case=c, q=q, answer=a, count=n, grade=g, why=why, use=use, **more), ensure_ascii=False) + "\n"); print(v, c, q, g, a, n, use["calls"], round(use["secs"], 1), str(why)[:200].replace("\n", " / "), flush=True)
