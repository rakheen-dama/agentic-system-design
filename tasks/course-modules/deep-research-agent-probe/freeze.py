"""freeze.py : writes frozen/, one file for each prompt with its form, and prints the hash that the plan names. freeze.py check: are they still what the code sends?
Nothing is copied by hand: the probe's own code runs against a model that is a list of replies, with names in braces where a page, a question or a day would stand, and every request is written down as it was sent."""
import hashlib, json, os, sys
import agent, alone, planner, reader, versions as v, web
HERE = os.path.dirname(os.path.abspath(__file__)); DIR = os.path.join(HERE, "frozen")
PAGE = dict(id="x", site="{site}", date="{date}", author="{author}", title="{title}", text="{sentence}")
SENT = []; REPLIES = []
def model(messages, schema=None, n=500, tools=None):
    SENT.append(dict(messages=[dict(m) for m in messages], form=schema, n=n, tools=tools)); r = REPLIES.pop(0); calls = [dict(name=k, args=a, id="1") for k, a in r] if isinstance(r, list) else []
    return dict(text="" if calls else r, calls=calls, raw=dict(role="assistant", content="", tool_calls=[dict(function=dict(name=c["name"], arguments=c["args"])) for c in calls]), inp=0, cached=0, out=0, secs=0, stop="garbled" if r == "GARBLED" else "stop")
for m in (agent, alone, planner, reader, v): m.ask = model
reader.SOLD = "{sold}"; web.PAGES["x"] = PAGE; web.KEYS["x"] = dict(role="BESIDE", says={}); web.search = lambda q, k=10, hide=(): ["x"]
def sent(replies, run): SENT.clear(); REPLIES[:] = replies; run(); return [dict(s) for s in SENT]
def request(title, r, day="12 October 2026", last=0):
    """One request in words: its messages (of a conversation only the last ones), its tools, its form, its limit."""
    out = [f"######## {title}", f"at most {r['n']} tokens"]
    for m in r["messages"][-last:]: out += [f"---- {m['role']}", m["content"] or "(calls " + ", ".join(f"{c['function']['name']} {json.dumps(c['function']['arguments'])}" for c in m.get("tool_calls", [])) + ")"]
    if r["tools"] and not last: out += ["---- tools", json.dumps(r["tools"], indent=1, ensure_ascii=False)]
    if r["form"]: out += ["---- form", json.dumps(r["form"], indent=1, ensure_ascii=False)]
    return "\n".join(out).replace(day, "{day}")
def case(yes_no): v.CASES["X"] = (["{question}"], "X", v.OCT, None, 0); reader.ASKS["X"] = ("{question}", yes_no); reader.WORDS["X"] = ["{word}", "title"]
NOTE = "temperature 0, thinking off. Text in braces is filled in. A page stands here with one sentence; its real number of sentences is the form's maximum.\n\n"
def files():
    out = {}; how = json.dumps(dict(who_found_out="THIS_PAGE", how_sentences=[2], publisher_sells="NO")); page = {"x": PAGE}
    SYSTEM, FORM = planner.SYSTEM, planner.FORM
    out["1-proposer.txt"] = request("The proposer", dict(messages=[dict(role="system", content=SYSTEM), dict(role="user", content="The council asks: {asks}")], n=900, tools=None, form=FORM))
    yes = sent(['{"in_short": "x", "answer": "YES", "answer_sentence": 2}', how], lambda: reader.read("{question}", True, "x", page, "{sold}")); num = sent(['{"in_short": "x", "answer_sentence": 2}', how], lambda: reader.read("{question}", False, "x", page, "{sold}"))
    out["2-reader-what.txt"] = request("For a question of yes or no", yes[0]) + "\n\n" + request("For a question of percent", num[0]); assert yes[1] == num[1]
    out["3-reader-how.txt"] = request("Who found it out, and how", yes[1])
    out["4-reader-still.txt"] = request("A newer page of the same site", sent(['{"takes_back": "STANDS", "sentence": 2}'], lambda: reader.still("{sentence of the older page}", "x", "x", page))[0]).replace("On {date} they", "On {date of the older page} they")
    talk = [[("search", dict(query="{query}"))], [("open_page", dict(page="S1"))], [("open_page", dict(page="S9"))], "GARBLED", "{one sentence}"]
    for name, careful, k in (("5-careful-agent.txt", True, 5), ("7-plain-agent.txt", False, 10)):
        parts = []
        for yes_no in (True, False):
            case(yes_no); s = sent(talk + ["{}"], lambda: v.one_agent("X", 0, careful, k))
            if yes_no: parts += [request(f"The conversation: it begins with this ({'five' if k == 5 else 'ten'} results a search, at most 12 steps)", s[0]), request("What the tools answer, a page that isn't there and a call that can't be read among it", s[4], last=7)]
            parts.append(request(f"The answer, for a question of {'yes or no' if yes_no else 'percent'}: a request of its own with the pages that it opened", s[-1]))
        parts.append("######## When the steps are used up, or the conversation is longer than 20,000 tokens\n---- user\nYou have no more searches. Answer now."); out[name] = "\n\n".join(parts)
    parts = []
    for yes_no in (True, False): case(yes_no); parts.append(request(f"For a question of {'yes or no' if yes_no else 'percent'}", sent(["{}"], lambda: v.one_prompt("X", 0, True))[0]))
    out["6-one-prompt-rows.txt"] = "\n\n".join(parts)
    begin = alone.ROLE + alone.HOW["alone"] + "\n" + v.WHO; report = alone.ROLE + alone.REPORT.split(" End with")[0]
    out["8-agent-alone.txt"] = "\n\n".join([request("The whole question, no list: it begins with this (ten results a search, at most 30 steps; tools and their answers as in 7-plain-agent.txt)", dict(messages=[dict(role="system", content=begin), dict(role="user", content="Question: {asks}")], n=500, tools=agent.TOOLS, form=None), "1 March 2027"),
        request("The report: a request of its own with the pages that it opened", dict(messages=[dict(role="system", content=report), dict(role="user", content=web.show(PAGE, "S1") + "\n\nQuestion: {asks}")], n=900, tools=None, form=None), "1 March 2027")])
    return {k: NOTE + x + "\n" for k, x in sorted(out.items())}
if __name__ == "__main__":
    F = files()
    if sys.argv[1:] == ["check"]:
        off = [k for k, x in F.items() if not os.path.exists(f"{DIR}/{k}") or open(f"{DIR}/{k}").read() != x] + [k for k in os.listdir(DIR) if k not in F]
        if off: sys.exit(f"not what the code sends: {off}")
    else: os.makedirs(DIR, exist_ok=True); [open(f"{DIR}/{k}", "w").write(x) for k, x in F.items()]
    print(hashlib.sha256("".join(F.values()).encode()).hexdigest(), " (cat frozen/*.txt | shasum -a 256)")
