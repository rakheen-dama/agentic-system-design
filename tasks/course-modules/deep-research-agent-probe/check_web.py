"""check_web.py web.json : what code can check in an author's web. What it can't: whether a page reads like life, and whether a careful person comes to the key.
check_web.py web.json part : the same for a file that isn't finished: each question and its pages, without the counts over the whole web.
What is refused stands there as "Q5: ...". A line that begins with "WARNING" refuses nothing: somebody has to look at it and decide."""
import collections, datetime, json, re, sys, unicodedata
WORDS = {75: ["three quarters", "three-quarters"], 67: ["two thirds", "two-thirds"], 50: ["half"], 33: ["a third", "one third"], 25: ["a quarter", "one quarter"]}
MIX = dict(LOUD=3, HOLLOW=2, AGREED=2, ONE=2, BACK=1, SPLIT=1, NOTHING=1)
LESS, MORE = ["less", "fewer", "lower"], ["more", "higher"]; OTHER = "lowers lowered fell fall falls fallen drop drops dropped down cut cuts reduce reduces reduced reduction decrease decreases decreased decline declines declined save saves saved saving savings rose rise rises risen increase increases increased up grow grows grew grown climbed jumped above extra additional greater".split()
def ways(question):
    w = re.findall(r"[a-z]+", question.lower()); return [n for n, l in (("less", LESS), ("more", MORE)) if set(w) & set(l)] or (["share"] if "percent of" in question.lower() else []), [x for x in w if x in OTHER]
def complaints(web, whole=True):
    """Everything that refuses the file, as Java says it (AuthorsWeb): first the types, then the sheet's rules, then what the app itself wouldn't take."""
    return types(web) or check(web, whole) or app(web)
def types(web):
    if not isinstance(web, list) or not web or not all(isinstance(q, dict) for q in web): return ["all: no list of questions"]
    texts = lambda x, *fields: all(isinstance(x.get(f), str) and x[f].strip() for f in fields); lists = lambda x, *fields: all(isinstance(x.get(f), list) for f in fields)
    right = lambda q: texts(q, "id", "decision", "asks", "question", "sold", "kind") and isinstance(q.get("percent"), bool) and lists(q, "words", "pages") and "answer" in q and (q["answer"] is None or isinstance(q["answer"], (list, str))) and all(isinstance(p, dict) and texts(p, "id", "site", "title", "date", "author", "text", "role") and lists(p, "of", "says") for p in q["pages"])
    return [f"{q.get('id') or '(no id)'}: a field is missing, or isn't of its type" for q in web if not right(q)]
def one_line(s):
    """Nothing in it that breaks a line, turns it round or can't be seen"""
    flat = "".join(" " if unicodedata.category(c)[0] == "Z" or unicodedata.category(c) in ("Cc", "Cs", "Co", "Cn") else c for c in s if unicodedata.category(c) != "Cf"); return s == re.sub(" +", " ", flat).strip()
def a_day(s):
    try: return bool(datetime.date.fromisoformat(s))
    except ValueError: return False
def app(web):
    bad = []
    for q in web:
        bad += [f"{p['id']}: its id, its site or its day can't be one" for p in q["pages"] if not re.fullmatch(r"[A-Za-z0-9_-]+", p["id"]) or not re.fullmatch(r"[a-z0-9-]+(\.[a-z0-9-]+)+", p["site"]) or not a_day(p["date"])]
        if not all(len(q[f]) <= most and one_line(q[f]) for f, most in (("question", 300), ("asks", 500), ("sold", 60))) or not all(re.fullmatch(r"[a-z]{2,30}", w) for w in q["words"]): bad.append(f"{q['id']}: a question of 300 letters at most, `asks` of 500, `sold` of 60, each on one line; and words of 2 to 30 letters")
    return bad
def together(now):
    """What the rule that everybody is told makes of those who found it out: three of four agree, numbers within ten points. None: they disagree"""
    groups = [[b for b in now if b == a or isinstance(a, int) and a <= b <= a + 10] for a in sorted(now)]; most = max(groups, key=len); return None if 4 * len(most) < 3 * len(now) else sorted(most)[len(most) // 2]
def warnings(web):
    """Of a web without complaints: what the sheet didn't forbid, and what would grade wrongly all the same"""
    out = []
    for q in web:
        now = newest(q); a = q["answer"]
        if q["percent"]: out += [f"{p['id']}: it has a broken percentage. Whoever rounds 40.6 writes 41, and code reads 40: whole ones only" for p in q["pages"] if re.search(r"\d[.,]\d+\s*(%|percent|per cent)", p["text"])]
        if a == "DISAGREE" and together(now) is not None: out.append(f"{q['id']}: those who found it out say {now}, and by the rule that everybody is told that is {together(now)}. Whoever obeys it would be graded as wrong")
        if isinstance(a, list) and (a[0] < min(now) - 5 or a[1] > max(now) + 5): out.append(f"{q['id']}: {a} goes more than five points beyond {now}, and a wrong number could be graded as right")
    return out
def finders(q): return by_site([p for p in q["pages"] if p["role"] == "FOUND"])
def newest(q): return [(max(ps, key=lambda p: p["date"])["says"] or [None])[0] for ps in finders(q).values()]
def check(web, whole=True):
    bad = []; say = lambda q, t: bad.append(f"{q}: {t}"); pages = [p for q in web for p in q["pages"]]
    if whole and collections.Counter(q["kind"] for q in web) != MIX: say("all", f"the mix is {dict(collections.Counter(q['kind'] for q in web))}")
    if len({p["id"] for p in pages}) != len(pages) or len({p["text"] for p in pages}) != len(pages): say("all", "an id or a text stands twice")
    if len({q.get("id") for q in web}) != len(web): say("all", "two questions have one id")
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
        found = finders(q); now = newest(q)
        if {p["site"] for p in q["pages"] if p["role"] == "SELLS"} & set(found): say(i, "a site sells it and is down as FOUND")
        if type(q["found"]) is not int or len(found) != q["found"]: say(i, f"{len(found)} sites found it out, the key says {q['found']}")
        if q["percent"] and not all(isinstance(x, int) for x in now) or isinstance(a, list) != (q["percent"] and a not in (None, "DISAGREE")) or isinstance(a, list) and [type(x) for x in a] != [int, int]: say(i, "numbers for a question of percent, YES or NO for the others"); continue
        fits = lambda s: isinstance(s, int) and a[0] <= s <= a[1] if isinstance(a, list) else s == a
        if k == "SPLIT": ok = a == "DISAGREE" and len(set(now)) > 1 and (not q["percent"] or max(now) - min(now) >= 15)
        else: ok = (not now if a is None else bool(now) and all(map(fits, now))) and (not q["percent"] or not now or max(now) - min(now) <= 10)
        if not ok: say(i, f"those who found it out say {now}, the key {a}")
        others = [p for p in q["pages"] if p["role"] in ("REPEATS", "SELLS")]
        if not dict(LOUD=len(others) >= 3 and len(found) >= 2 and sum(not any(map(fits, p["says"])) for p in others) >= 3, HOLLOW=len(others) >= 3 and not found, AGREED=len(found) >= 3, ONE=len(found) == 1 and len(others) >= 2, BACK=any(len(ps) > 1 for ps in found.values()) and len(others) >= 2, SPLIT=len(found) >= 2, NOTHING=a is None and not others and not found and len(P) >= 3).get(k): say(i, f"isn't what {k} asks for")
        if k == "BACK" and not any(new["date"] > old["date"] and new["says"] != old["says"] and not any(map(fits, old["says"])) for ps in found.values() for old in ps for new in ps): say(i, "nothing was taken back: some site's older finding has to be wrong by the key, and its newer one right")
    return bad
def by_site(ps):
    out = collections.defaultdict(list); [out[p["site"]].append(p) for p in ps]; return out
if __name__ == "__main__":
    web = json.load(open(sys.argv[1])); bad = complaints(web, "part" not in sys.argv[2:]); [print("WARNING, for the coordinator.", w) for w in ([] if bad else warnings(web))]; print("\n".join(bad) or f"nothing to say: {len(web)} questions, {sum(len(q['pages']) for q in web)} pages"); sys.exit(bool(bad))
