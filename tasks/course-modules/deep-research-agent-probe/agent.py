"""One agent with search and open, the loop that everybody writes: it ends when the model stops calling."""
import re
from ask import ask, HAIKU
from reader import add
from web import PAGES
TOOLS = [dict(name="search", description="Searches the web. Gives the ten best pages: number, title, site, date and the beginning of the text.", parameters=dict(type="object", properties=dict(query=dict(type="string")), required=["query"])),
         dict(name="open_page", description="Gives the whole text of a page.", parameters=dict(type="object", properties=dict(page=dict(type="string", description="the page's number, such as S3")), required=["page"]))]
def run(system, question, find, steps):      # the tool says "ten" also where it gives five: with "five" the careful agent did worse (raw/five-said)
    names, log, opened, use = {}, [], [], {}
    def name(i): return next((n for n, x in names.items() if x == i), None) or names.setdefault(f"S{len(names) + 1}", i) and f"S{len(names)}"
    m = [dict(role="system", content=system), dict(role="user", content="Question: " + question)]
    for step in range(steps + 1):
        last = step == steps or step and r["inp"] > 20000      # our limits: steps, and how much fits
        if last: m.append(dict(role="user", content="You have no more searches. Answer now.")); log.append("our limit")
        r = ask(m, n=500, tools=None if last and not HAIKU else TOOLS); add(use, r)
        if r["stop"] == "garbled": m.append(dict(role="user", content="That tool call could not be read. Try again.")); log.append("garbled"); continue
        if not r["calls"] or last: break
        m.append(dict(role="assistant", content=r["text"], calls=r["calls"]) if HAIKU else r["raw"])
        for c in r["calls"]:
            i = names.get("".join(re.findall(r"S\d+", str(c["args"].get("page", "")))[:1]))      # the 4B also writes "\nS3" and "[S3]"
            if c["name"] == "search":
                hits = find(str(c["args"].get("query", ""))); log.append(dict(search=c["args"].get("query"), hits=hits))
                out = "\n".join(f"[{name(i)}] {PAGES[i]['title']}. {PAGES[i]['site']}, {PAGES[i]['date']}. {PAGES[i]['text'][:110]}..." for i in hits) or "Nothing found."
            elif c["name"] == "open_page" and i: out = f"{PAGES[i]['title']}\n{PAGES[i]['site']}, {PAGES[i]['date']}, by {PAGES[i]['author']}\n{PAGES[i]['text']}"; opened.append(i); log.append(dict(open=i))
            else: out = "There is no such page. Use a number from the search results."; log.append(dict(bad=c))
            m.append(dict(role="tool", content=out, id=c["id"]) if HAIKU else dict(role="tool", content=out, tool_name=c["name"]))
    return dict(text=r["text"], names=names, opened=opened, log=log, use=use, stop=r["stop"])
