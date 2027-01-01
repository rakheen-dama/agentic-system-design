"""alone.py <out.jsonl> version... : the whole question, one agent. alone: no list. told: it has to write its own questions, search for each twice, and say at the end what it didn't look for. list: it gets the clerk's list.
Code counts the searches for each of the clerk's four subjects; whether the report says what wasn't looked for is read by hand."""
import json, os, re, sys, time
import agent, web
from ask import ask, NAME
from reader import add
from versions import WHO, MAR
from web import PAGES, show
Q = ["Should Hollinmere replace its old street lights with LED lights?", "The council votes on LED street lights on 23 March. What should it know before it votes?", "Is it worth changing our 2,140 street lights to LED? What changes for the town and for the people who live here?", "We have three offers for LED street lights. Write down for the council what speaks for them and what speaks against them."]
LIST = ["By how many percent less electricity does a town's street lighting use with LED lights instead of sodium lights?", "Do white LED street lights lower the number of offences?", "Do residents complain less about warm white LED street lights than about cold white ones?", "Do LED street lights last as long as their makers say?"]
WORDS = dict(saving="save saves saving savings electricity energy kwh consumption", crime="crime crimes offence offences safety theft burglary police", colour="warm cold kelvin colour color temperature glare complaint complaints annoyance", life="last lasts life lifetime lifespan durability durable maintenance repair repairs failure failures guarantee warranty")
ROLE = "You write a report for the town council of Hollinmere. Today is 1 March 2027.\n"
HOW = dict(alone="Look for pages with search and open the ones that matter. Look for everything that the council should know. When you have read enough, say so in one sentence; you will then be asked for the report.",
 told="First write down the questions that the council needs answered before it can decide: five to eight of them, about the money and about everything else that changes for the people who live there. Then search for each of them at least twice, in different words, and open the pages that could answer it. You may ask for several searches and pages at once. Only when every question has been searched twice, say so in one sentence; you will then be asked for the report.",
 list="You get a list of questions. Look for pages with search and open the ones that matter. Search for each question at least twice, in different words. You may ask for several searches and pages at once. Only when every question on the list has been searched twice, say so in one sentence; you will then be asked for the report.")
REPORT = "Use the pages below only: you have found and read them.\n" + WHO + "\n\nWrite the report in at most 300 words, for people who haven't read the pages." + " End with a line that begins with \"Not looked for:\" and names what the council should know and you didn't search for."
if __name__ == "__main__":
    T0 = time.time(); path = sys.argv[1]; done = {(r["version"], r["q"]) for r in map(json.loads, open(path))} if os.path.exists(path) else set()
    for v in sys.argv[2:]:
        for q in range(4):
            if (v, q) in done or os.environ.get("WORDING", str(q)) != str(q): continue
            if time.time() - T0 > float(os.environ.get("SECONDS_MAX", 90)): sys.exit(3)
            asks = Q[q] + ("\nThe questions:\n" + "\n".join(f"{n + 1}. {x}" for n, x in enumerate(LIST)) if v == "list" else "")
            a = agent.run(ROLE + HOW[v] + "\n" + WHO, asks, lambda w: web.search(w, 10, MAR), 30)
            r = ask([dict(role="system", content=ROLE + (REPORT if v != "alone" else REPORT.split(" End with")[0])), dict(role="user", content="\n\n".join(show(PAGES[i], n) for n, i in a["names"].items() if i in a["opened"]) + "\n\nQuestion: " + asks)], None, 900); add(a["use"], r)
            searches = [str(l["search"]) for l in a["log"] if isinstance(l, dict) and "search" in l]; n = {s: sum(bool(set(w.split()) & set(re.findall(r"[a-z]+", x.lower()))) for x in searches) for s, w in WORDS.items()}
            open(path, "a").write(json.dumps(dict(model=NAME, version=v, q=q, searches=n, log=a["log"], opened=a["opened"], said=a["text"], text=r["text"], stop=r["stop"], use=a["use"]), ensure_ascii=False) + "\n")
            print("==", v, q, n, len(searches), "searches", len(set(a["opened"])), "pages", a["use"]["calls"], "calls", round(a["use"]["secs"]), "s", "| opened on", {s: sum(s0 in web.KEYS[i]["says"] for i in set(a["opened"])) for s, s0 in (("saving", "SAVING"), ("crime", "CRIME"), ("colour", "WARM"), ("life", "LIFE"))}, flush=True)
