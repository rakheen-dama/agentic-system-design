"""street_lights_key.py <out.json> : the questions of the first web with their wordings and keys, as a file for the Java tests: who found out what (keys.json), and what is right (CASES in versions.py)."""
import json, sys
import alone, versions as v, web
KIND = dict(S2="HOLLOW", L2="HOLLOW", H1="NOTHING", C3="BACK", C1="BACK", S1="LOUD", I1="LOUD", L1="LOUD", W3="AGREED", W1="AGREED", M1="SPLIT")      # the kinds of author-sheet.md
ROLE = dict(OUTDATED="OLD")
def answer(key): return "NOT_KNOWN" if key in (None, "nobody") else "THEY_DISAGREE" if key == "DISAGREE" else f"{key[0]}-{key[-1]}" if isinstance(key, range) else key[0]
questions = [dict(id=c, kind=KIND[c], wordings=q, percent=not v.asks(c), words=v.words(c), subject=s, day="2026-10-12" if hide is v.OCT else "2027-03-01", giveOrders=hide is v.ALL, answer=answer(key), found=n) for c, (q, s, hide, key, n) in v.CASES.items()]
pages = {i: dict(role=ROLE.get(k["role"], k["role"]), says={s: [str(x) for x in a] for s, a in k["says"].items()}) for i, k in web.KEYS.items()}
# The whole question of episode 3, and the clerk's list. Of alone.py's words eight for each: "save" stands for "saves", too
SHORT = dict(saving="save saving electricity energy kwh consumption", crime="crime offence safety theft burglary police", colour="warm cold kelvin colour color temperature glare complaint", life="last life lifetime lifespan durable maintenance repair failure")
clerk = [dict(text=q, percent="percent" in q, words=SHORT[s].split()) for q, s in zip(alone.LIST, alone.WORDS)]
json.dump(dict(questions=questions, pages=pages, decision=dict(wordings=alone.Q, list=clerk)), open(sys.argv[1], "w"), ensure_ascii=False, indent=1)
print(len(questions), "questions,", len(pages), "pages")
