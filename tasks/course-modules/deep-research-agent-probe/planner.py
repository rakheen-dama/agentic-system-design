"""planner.py <out.jsonl> : one call, before any page is read, proposes the questions. Five decisions of five kinds. Which of the clerk's four subjects are missing is read by hand."""
import json, os, sys, time
from ask import ask, NAME
from reader import form
SYSTEM = """You plan the research for a town council. You write down which questions have to be answered from outside before the council can decide. Others will look for the answers in the web: studies, reports of other towns, newspapers.

Write one question under each heading:
%s
Each question
- asks about one thing only, and in general, not about this town;
- is about something that other towns could have measured or counted, before and after they did the same;
- is asked as "Do ... ?", so that the answer is YES or NO. Only if a number is what the council needs: "By how many percent less ... ?" or "By how many percent more ... ?".
words: two to four single words for what is counted. Every page that answers the question holds at least one of them."""
HEADINGS = dict(money="what it costs or saves from year to year", safety="what gets safer, or more dangerous: accidents, crime, injuries", complaints="what the people who live there would complain about", use="whether people do what is hoped for, or use it more", lasting="how long it lasts, and what has to be repaired", surroundings="health, animals, noise, air, rubbish")
SYSTEM %= "\n".join(f"- {k}: {v}" for k, v in HEADINGS.items())
FORM = form(**{k: form(question=dict(type="string"), words=dict(type="array", maxItems=4, items=dict(type="string"))) for k in HEADINGS})
# what the town asks, and the clerk's own list, written before any model was asked
TOWNS = dict(
 LIGHTS=("Should Hollinmere replace its old street lights with LED lights? We have 2,140 lights, which used 940,000 kWh in 2025; three offers lie between 310 and 345 pounds a light.", ["electricity saved", "crime", "colour of the light, glare, complaints", "how long they last, repairs"]),
 SPEED=("Should we set a limit of 20 miles an hour on all streets of our town? We have 61 km of streets; new signs would cost 48,000 pounds.", ["accidents, injuries", "how much longer journeys take", "whether drivers keep to it", "noise or bad air"]),
 BINS=("Should we empty the household bins every two weeks instead of every week? It would save one lorry and its crew.", ["share that is recycled", "rats, flies, smell", "money saved", "rubbish left in the street"]),
 LIBRARY=("Should our library open on Sundays without staff, with a card at the door? The lock and the cameras cost 27,000 pounds.", ["more visits or loans", "theft or damage", "who stays away or feels unsafe", "running costs"]),
 PITCH=("Should the grass pitch of our sports club be replaced by artificial turf? The offer is 410,000 pounds.", ["injuries", "more hours of play", "upkeep, and how long it lasts", "heat, plastic, environment"]))
if __name__ == "__main__":
    T0 = time.time(); done = {r["town"] for r in map(json.loads, open(sys.argv[1]))} if os.path.exists(sys.argv[1]) else set()
    for town, (asks, clerk) in TOWNS.items():
        if town in done: continue
        if time.time() - T0 > float(os.environ.get("SECONDS_MAX", 120)): sys.exit(3)
        r = ask([dict(role="system", content=SYSTEM), dict(role="user", content=f"The council asks: {asks}")], FORM, 900)
        open(sys.argv[1], "a").write(json.dumps(dict(model=NAME, town=town, clerk=clerk, text=r["text"], use={k: r[k] for k in ("inp", "out", "secs")}), ensure_ascii=False) + "\n")
        print("==", town, clerk, r["inp"], r["out"], r["secs"]); [print("  ", k, "|", x["question"], x["words"]) for k, x in json.loads(r["text"]).items()]
