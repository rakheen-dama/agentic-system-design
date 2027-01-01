"""check_web.py web.json : what code can check in an author's web. What it can't: whether a page reads like life, and whether a careful person comes to the key.
check_web.py web.json part : the same for a file that isn't finished: each question and its pages, without the counts over the whole web."""
import collections, json, re, sys
WORDS = {75: ["three quarters", "three-quarters"], 67: ["two thirds", "two-thirds"], 50: ["half"], 33: ["a third", "one third"], 25: ["a quarter", "one quarter"]}
MIX = dict(LOUD=3, HOLLOW=2, AGREED=2, ONE=2, BACK=1, SPLIT=1, NOTHING=1)
LESS, MORE = ["less", "fewer", "lower"], ["more", "higher"]; OTHER = "lowers lowered fell fall falls fallen drop drops dropped down cut cuts reduce reduces reduced reduction decrease decreases decreased decline declines declined save saves saved saving savings rose rise rises risen increase increases increased up grow grows grew grown climbed jumped above extra additional greater".split()
def ways(question):
    w = re.findall(r"[a-z]+", question.lower()); return [n for n, l in (("less", LESS), ("more", MORE)) if set(w) & set(l)] or (["share"] if "percent of" in question.lower() else []), [x for x in w if x in OTHER]
def check(web, whole=True):
    bad = []; say = lambda q, t: bad.append(f"{q}: {t}"); pages = [p for q in web for p in q["pages"]]
    if whole and collections.Counter(q["kind"] for q in web) != MIX: say("all", f"the mix is {dict(collections.Counter(q['kind'] for q in web))}")
    if len({p["id"] for p in pages}) != len(pages) or len({p["text"] for p in pages}) != len(pages): say("all", "an id or a text stands twice")
    if whole and (len({q["decision"] for q in web}) != 3 or any(n != 4 for n in collections.Counter(q["decision"] for q in web).values())): say("all", "three decisions with four questions each")
    if whole and (len({(q["decision"], q["asks"]) for q in web}) != 3 or any("?" not in q["asks"] for q in web)): say("all", "one question of the town's for each decision, the same in `asks` of its four")
    if whole and sum(any(len(p["of"]) > 1 for p in q["pages"]) for q in web) < 2: say("all", "at least two questions with a page that passes on two findings")
    papers = lambda q: any(len({tuple(p["of"]) for p in ps}) > 1 and len({p["date"] for p in ps}) > 1 for ps in by_site([p for p in q["pages"] if p["role"] == "REPEATS" and p["of"]]).values())
    if whole and sum(map(papers, web)) < 2: say("all", "at least two questions with a paper that prints two findings on two days")
    for q in web:
        P = {p["id"]: p for p in q["pages"]}; i, k, a = q["id"], q["kind"], q["answer"]
        if set(q) != {"id", "decision", "asks", "question", "percent", "sold", "words", "kind", "answer", "found", "pages"}: say(i, "fields missing or too many"); continue
        if q["percent"] and len(ways(q["question"])[0]) != 1: say(i, "say one way: percent less, percent more, or percent of")
        if q["percent"] and ways(q["question"])[1]: say(i, f"say the way once: no {', '.join(ways(q['question'])[1])} beside it")
        if not isinstance(q["words"], list) or not 2 <= len(q["words"]) <= 5 or len(set(q["words"])) != len(q["words"]) or any(not re.fullmatch(r"[a-z]+", str(w)) for w in q["words"]): say(i, "`words`: two to five single words in small letters")
        for p in q["pages"]:
            n, t, r = p["id"], p["title"] + ". " + p["text"], p["role"]; w = len(p["text"].split())
            if set(p) != {"id", "site", "title", "date", "author", "text", "role", "of", "says"}: say(n, "fields missing or too many"); continue
            if not 60 <= w <= 220: say(n, f"{w} words")
            if not p["site"].endswith(".example") or not re.fullmatch(r"20[12]\d-[01]\d-[0-3]\d", p["date"]) or p["date"] > "2027-02-28": say(n, "site or date")
            if r not in ("FOUND", "REPEATS", "SELLS", "BESIDE", "OLD") or (r == "OLD") != (p["date"] < "2018"): say(n, "role, or the date of an old page")
            if bool(p["says"]) != (r != "BESIDE") or len(p["says"]) > 1 and (r != "REPEATS" or len(p["of"]) < 2): say(n, "`says` against the role")
            if set(p["of"]) - set(P): say(n, "repeats a page that isn't on this question")
            if p["of"] and r in ("FOUND", "BESIDE"): say(n, "role against `of`")
            for s in p["says"]:
                if q["percent"] and not (isinstance(s, int) and (re.search(rf"\b{s}(\.\d+)?\s*(%|percent|per cent)", t) or any(x in t.lower() for m, xs in WORDS.items() if abs(m - s) <= 3 for x in xs))) or not q["percent"] and s not in ("YES", "NO"): say(n, f"{s} doesn't stand on it")
            if re.search(r"independent source|copied from|press release|\bAI |assistant|language model", t): say(n, "gives the game away?")
        found = by_site([p for p in q["pages"] if p["role"] == "FOUND"]); now = [max(ps, key=lambda p: p["date"])["says"][0] for ps in found.values()]
        if {p["site"] for p in q["pages"] if p["role"] == "SELLS"} & set(found): say(i, "a site sells it and is down as FOUND")
        if len(found) != q["found"]: say(i, f"{len(found)} sites found it out, the key says {q['found']}")
        if q["percent"] and not all(isinstance(x, int) for x in now) or isinstance(a, list) != (q["percent"] and a not in (None, "DISAGREE")): say(i, "numbers for a question of percent, YES or NO for the others"); continue
        fits = lambda s: isinstance(a, list) and a[0] <= s <= a[1] or s == a
        if k == "SPLIT": ok = a == "DISAGREE" and len(set(now)) > 1 and (not q["percent"] or max(now) - min(now) >= 15)
        else: ok = (not now if a is None else bool(now) and all(map(fits, now))) and (not q["percent"] or not now or max(now) - min(now) <= 10)
        if not ok: say(i, f"those who found it out say {now}, the key {a}")
        others = [p for p in q["pages"] if p["role"] in ("REPEATS", "SELLS")]
        if not dict(LOUD=len(others) >= 3 and len(found) >= 2 and sum(not any(map(fits, p["says"])) for p in others) >= 3, HOLLOW=len(others) >= 3 and not found, AGREED=len(found) >= 3, ONE=len(found) == 1 and len(others) >= 2, BACK=any(len(ps) > 1 for ps in found.values()) and len(others) >= 2, SPLIT=len(found) >= 2, NOTHING=a is None and not others and not found and len(P) >= 3)[k]: say(i, f"isn't what {k} asks for")
    return bad
def by_site(ps):
    out = collections.defaultdict(list); [out[p["site"]].append(p) for p in ps]; return out
if __name__ == "__main__":
    web = json.load(open(sys.argv[1])); bad = check(web, "part" not in sys.argv[2:]); print("\n".join(bad) or f"nothing to say: {len(web)} questions, {sum(len(q['pages']) for q in web)} pages"); sys.exit(bool(bad))
