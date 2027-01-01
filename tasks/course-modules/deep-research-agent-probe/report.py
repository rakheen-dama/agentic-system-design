"""report.py <file> <case> <wording> : the report on one question, printed from the module's saved readings. Every line is code's."""
import json, re, sys, textwrap
import reader, tab, versions as v
from web import PAGES
W = 110
def short(s, n): return s if len(s) <= n else s[:n - 4].rsplit(" ", 1)[0] + " ..."
def day(d): return f"{int(d[8:])} {'Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec'.split()[int(d[5:7]) - 1]} {d[:4]}"
def quoted(s, n=400): return '"' + short(re.sub('["“”„]', "'", s), n) + '"'      # a page's own quotation marks would end ours
def lines(text, first="", later=""): return textwrap.wrap(text, W, initial_indent=first, subsequent_indent=later, break_on_hyphens=False)
def site(i): return PAGES[i]["site"].replace(".example", "")
def report(r):
    by = json.loads(r["why"]) if r["why"].startswith("{") else {}; pages = {p["page"]: p for p in r["pages"]}; out = []
    def group(*standings): return [i for i, x in by.items() if x[0] in standings]
    saved = [p["page"] for p in r["pages"]]      # a page's number: in the order in which they were fetched
    for p in r["pages"]:
        for a in p.get("asked", []): saved += [a[0]] if a[0] not in [x["page"] for x in r["pages"]] else []
    def dated(i): return f"{day(PAGES[i]['date'])}, page {saved.index(i) + 1}"
    def line(i, tail=""):
        p = pages[i]; a = "?" if p["answer"] == "OPEN" else p["answer"]; out.append(f"  {a:>3}  {site(i)}, {dated(i)}"); below(quoted(p["says"]))
        if tail: below(tail)
    def below(text): out.extend(lines(text, " " * 7, " " * 8))
    def how(i): return f"how: {quoted(pages[i]['how'])}" if pages[i]["how"] and pages[i]["how"] != pages[i]["says"] else ""
    q = v.CASES[r["case"]]; words = v.words(r["case"])
    out.append(q[0][r["q"]])
    later = [p for p in r["pages"] if isinstance(p["search"], str)]; first = len(r["pages"]) - len(later); n = lambda *o: sum(p["outcome"] in o for p in r["pages"] if p not in later); READ = ("ANSWERS", "NOTHING", "UNREADABLE")
    some = lambda k, one, many: f"{k} {one if k == 1 else many}"; found = sum(p["outcome"] == "ANSWERS" and p["found"] == "THIS_PAGE" and p["sells"] == "NO" for p in r["pages"])
    unread = ", ".join(f"{n(o)} {w}" for o, w in (("NONE_OF_ITS_WORDS", "with none of the words " + ", ".join(words)), ("TOO_OLD", "from before 2018")) if n(o))
    out.append(f"Asked on {v.today(r['case'])}. 2 searches brought {first} pages: {n(*READ)} read." + (f" Unread: {unread}." if unread else ""))
    twins = later + [p for p in r["pages"] if p not in later and p["outcome"] in READ and not reader.holds(words, PAGES[p["page"]])]; read = sum(p["outcome"] in READ for p in twins)
    if found: out.append(f"For {'each of ' if found > 1 else ''}{some(found, 'finding', 'findings')} code looked for an older page with the same words or number, among the unread ones and up to ten more results: {read or 'none'}{' read' if twins else ''}.")
    asked = [(p["page"], *a) for p in r["pages"] for a in p.get("asked", [])]; back = [a for a in asked if a[2] == "TAKEN_BACK"]; lost = sum(a[2] == "UNREADABLE" for a in asked)
    if asked: out.append(f"We asked {some(len(asked), 'newer page', 'newer pages')} of the same sites whether {'it takes' if len(asked) == 1 else 'they take'} a finding back: {some(len(back), 'says', 'say')} so{f', {lost} gave no usable reply' if lost else ''}.")
    elif found: out.append("The same sites have no newer page on it, so nobody was asked whether a finding was taken back.")
    other = group("READ_IT_YOURSELF", "SAID_BEFORE", "COULD_BE_THE_SAME", "NEWER_FINDING", "TAKEN_BACK", "IN_DOUBT"); counts = group("COUNTS"); a = [pages[i]["answer"] for i in counts]; numbers = a and a[0].isdigit()
    near = lambda low: sorted(int(x) for x in a if 0 <= int(x) - low <= 10); most = max((near(int(x)) for x in sorted(a)), key=len) if numbers else []
    says = (f"{len(most)} agree, {most[0]} to {most[-1]} percent" if len(most) > 1 else f"{most[0]} percent") + (f"; {len(a) - len(most)} OTHER" if len(a) > len(most) else "") if numbers else ", ".join(f"{a.count(x)} SAY{'S' if a.count(x) == 1 else ''} {x}" for x in ("YES", "NO") if x in a)
    out = [x for l in out for x in lines(l)]
    out.append(""); out.append(f"INDEPENDENT SOURCES: {len(counts)}. {says}" + (". THEY DISAGREE" if r["answer"] == "DISAGREE" else "") if counts else "INDEPENDENT SOURCES: 0. NOT KNOWN" + (f". {len(other)} SAY{'S' if len(other) == 1 else ''} THAT THEY FOUND IT OUT, BUT DO{'ES' if len(other) == 1 else ''}N'T COUNT (BELOW)" if other else ""))
    for i in counts:
        line(i, how(i))
        if pages[i]["paid"]: below("about who paid: " + quoted(pages[i]["paid"]))
    for title, s in (("FOUND SOMETHING OUT, BUT THE SENTENCE DOESN'T SAY PLAINLY WHICH NUMBER: READ IT YOURSELF", "READ_IT_YOURSELF"), ("TAKEN BACK, OR THE SAME SITE HAS ANOTHER FINDING THAT SPEAKS FOR IT", "TAKEN_BACK NEWER_FINDING"), ("IN DOUBT: THE SAME HOUSE SAYS SOMETHING ELSE SINCE THEN", "IN_DOUBT"), ("FROM A SITE THAT SELLS IT", "SELLS_IT"), ("SAY THAT THEY FOUND IT OUT, BUT SOMEBODY SAID IT BEFORE, WITH THE SAME WORDS OR NUMBER", "SAID_BEFORE"), ("SAY THAT THEY FOUND IT OUT, BUT NOT HOW WE COULD TELL IT FROM WHAT SOMEBODY SAID BEFORE", "COULD_BE_THE_SAME"), ("PASS IT ON", "PASSES_IT_ON"), ("DON'T SAY HOW THEY KNOW", "DOESNT_SAY_HOW")):
        g = group(*s.split())
        if not g: continue
        out.append(title)
        for i in g:
            b = by[i][2] if len(by[i]) > 2 else ""; took = [a for a in back if a[0] == i]
            line(i, f"since {dated(took[0][1])}: {quoted(took[0][3])}" if took and s == "TAKEN_BACK NEWER_FINDING" else f"{'before' if s in ('SAID_BEFORE', 'COULD_BE_THE_SAME') else 'since then'}: {site(b)}, {dated(b)}" if b else how(i) if s in ("PASSES_IT_ON", "READ_IT_YOURSELF") else "")
    for title, o in (("READ, AND NO USABLE REPLY", "UNREADABLE"), ("READ, AND SAY NOTHING ABOUT IT", "NOTHING"), ("FOUND, NOT READ, NONE OF THE WORDS", "NONE_OF_ITS_WORDS"), ("FOUND, NOT READ, TOO OLD", "TOO_OLD")):
        names = [f"{site(p['page'])} {quoted(PAGES[p['page']]['title'], 44)}" for p in r["pages"] if p["outcome"] == o]
        if names: out.extend(lines(f"{title}: {', '.join(names)}", later="  "))
    return "\n".join(out)
if __name__ == "__main__":
    for r in tab.load(sys.argv[1:2]):
        if r["version"] == "module" and r["case"] == sys.argv[2] and str(r["q"]) == sys.argv[3]: print(report(r))
