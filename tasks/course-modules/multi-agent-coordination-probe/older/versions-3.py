"""The versions of marks.md, second design. Every word that a model reads is here.
All versions use the same agent for a part: it writes down what the customer needs, then picks from what can still be booked, and code sends it back (twice at most) when
its choice breaks its own needs or doesn't fit the slot. What differs is only what happens between the parts."""
import itertools
import world as w
WHAT = dict(music="the music", supper="the supper", games="the games for the children")
YA = dict(type="string", enum=["ANY", "YES"])
NEEDS = dict(
    music=dict(loudness=dict(type="string", enum=["ANY", "LOUD", "NOT_LOUD"]), for_dancing=YA, style=dict(type="string", enum=["ANY", "folk", "classical", "jazz", "pop"])),
    supper=dict(vegan_dishes=YA, no_nuts=YA, no_gluten=YA, hot=YA, at_tables=YA),
    games=dict(youngest=dict(type="integer"), oldest=dict(type="integer"), quiet=YA))
EVERY = dict(no_steps=YA, place=dict(type="string", enum=["ANY", "INDOORS", "OPEN_AIR"]))
EXPLAIN = dict(
    music="loudness, for_dancing, style: what the music must be; ANY if the letter doesn't say",
    supper="vegan_dishes, no_nuts, no_gluten, hot, at_tables: YES if the letter asks for it, else ANY",
    games="youngest, oldest: the children's ages. quiet: YES if the letter asks for it, else ANY")
def hours(party): return list(range(party["opens"], party["ends"]))
def shared(party):
    return f"""Sedgeholt Mill hires out an old mill for parties. A party can have music, a supper and games for the children.

The rooms:
{chr(10).join(r['text'] for r in w.ROOMS.values())}

The rules:
- One room holds one thing at a time. Two things may run at the same time in two rooms.
- The budget is for music, supper and games together.
- Everything starts on the hour, not before the party begins, and is over when the party ends.

This party: {party['guests']} guests, from {party['opens']}:00 to {party['ends']}:00, budget £{party['budget']}."""
def cheapest(part, items, party): return min(w.cost(i, party["guests"]) for i in items if i["part"] == part)
def money_for(part, sheet, closed, items, party):
    """What this part may cost at most: the budget, less what is booked, less the cheapest entry of every part that nobody has planned yet."""
    ids = w.by_id(items); others = [p for p in w.PARTS if p != part]
    return party["budget"] - sum(w.cost(ids[sheet[p][0]], party["guests"]) if p in sheet else 0 if p in closed else cheapest(p, items, party) for p in others)
def free_slots(sheet, items, party, part):
    ids = w.by_id(items); taken = {(c[1], h) for p, c in sheet.items() if p != part for h in range(c[2], c[2] + ids[c[0]]["hours"])}
    return [(r, h) for r, f in w.ROOMS.items() if f["guests"] >= party["guests"] for h in hours(party) if h < f["closes"] and (r, h) not in taken]
def offer(part, sheet, closed, items, party, share=None):
    """What can still be booked for this part: entries that fit the money and some free slot; and the free slots."""
    slots, money = free_slots(sheet, items, party, part), money_for(part, sheet, closed, items, party)
    if share: slots = [s for s in slots if s[0] == share["room"] and share["start"] <= s[1] < share["end"]]; money = min(money, share["money"])
    fits = [i for i in items if i["part"] == part and w.cost(i, party["guests"]) <= money and any(not w.alone(i, r, h, party) and all((r, h + k) in slots for k in range(i["hours"])) for r, h in slots)]
    return fits, slots, money
def slot(s): return f"{s[0]} {s[1]}:00"
def fields(part, entries, slots): return dict(asked=dict(type="string", maxLength=160), wanted=dict(type="string", enum=["YES", "NO"]), **NEEDS[part], **EVERY, choice=dict(type="string", enum=[i["id"] for i in entries]), slot=dict(type="string", enum=[slot(s) for s in slots]))
def obj(props): return dict(type="object", properties=props, required=list(props))
def how(part): return f"""- asked: what the customer asks of {WHAT[part]}, in at most fifteen words.
- wanted: YES if the customer would like {WHAT[part]}. NO if they say that they don't want it, or that they bring it themselves.
- {EXPLAIN[part]}.
- no_steps: ANY, or YES if the letter speaks of somebody who can't use stairs.
- place: ANY, or INDOORS or OPEN_AIR if the letter itself asks for that.
- choice: an entry that has all of that. slot: the room and the hour in which it starts."""
def sheet_text(sheet, closed, items, party):
    ids = w.by_id(items)
    rows = [f"- {p}: {ids[c[0]]['name']}, {c[1]}, {c[2]}:00 to {c[2] + ids[c[0]]['hours']}:00, £{w.cost(ids[c[0]], party['guests'])}" for p, c in sheet.items()] + [f"- {p}: not wanted" for p in closed]
    return "The plan so far:\n" + ("\n".join(rows) or "- nothing yet")
def catalogue(part, entries, party): return f"What can be booked for {part}, with the price for this party:\n" + ("\n".join(w.line(i, party) for i in entries) or "nothing")
def own_errors(part, r, c, items, party):
    """What is wrong with a choice by itself: against the slot, and against the needs that the agent wrote down."""
    i, room, out = w.by_id(items)[c[0]], w.ROOMS[c[1]], w.alone(w.by_id(items)[c[0]], c[1], c[2], party)
    def miss(cond, text):
        if cond: out.append(f"{i['name']} {text}")
    if part == "music": miss(r["loudness"] == "LOUD" and not i["loud"], "isn't loud"); miss(r["loudness"] == "NOT_LOUD" and i["loud"], "is loud"); miss(r["for_dancing"] == "YES" and not i["dance"], "isn't for dancing"); miss(r["style"] not in ("ANY", i["style"]), f"isn't {r['style']}")
    if part == "supper":
        for f, k, t in (("vegan_dishes", "vegan", "has nothing vegan"), ("no_nuts", "nutfree", "has nuts"), ("no_gluten", "glutenfree", "has gluten"), ("hot", "hot", "is cold"), ("at_tables", "seated", "is eaten standing")): miss(r[f] == "YES" and not i[k], t)
    if part == "games": miss(r["youngest"] < i["lo"] or r["oldest"] > i["hi"], f"is for ages {i['lo']} to {i['hi']}, and the children are {r['youngest']} to {r['oldest']}"); miss(r["quiet"] == "YES" and not i["quiet"], "is noisy")
    if r["no_steps"] == "YES" and not room["stepfree"]: out.append(f"{c[1]} has steps")
    if r["place"] == "INDOORS" and not room["indoors"] or r["place"] == "OPEN_AIR" and room["indoors"]: out.append(f"{c[1]} isn't {r['place']}")
    return out
def matching(part, r, entries, slots, items, party):
    """Code looks whether anything on offer has what the agent wrote down: the agent never has to say "none"."""
    return [i["id"] for i in entries if any(not own_errors(part, r, (i["id"], room, h), items, party) and all((room, h + k) in slots for k in range(i["hours"])) for room, h in slots)]
def read(r, slots):
    if not isinstance(r, dict) or not {"wanted", "choice", "slot"} <= set(r): return "UNREADABLE", ""
    if r["wanted"] == "NO": return "NOT_WANTED", ""
    room, h = r["slot"].split(); return "PLANNED", (r["choice"], room, int(h[:-3]))
def agent(part, case, sheet, closed, items, use, log, share=None, note="", everything=False):
    """One agent, one part, from one reading of the sheet. -> (answer, seconds)"""
    party, (entries, slots, money) = case["party"], offer(part, sheet, closed, items, case["party"], share)
    if not entries: return ("CANT", f"nothing left to book: £{money} and {len(slots)} free hours"), 0
    others = " and ".join(WHAT[p] for p in w.PARTS if p != part)
    more = "\n\n" + "\n\n".join(catalogue(p, offer(p, sheet, closed, items, party)[0], party) + "\n(for your colleague)" for p in w.PARTS if p != part) if everything else ""
    m = [dict(role="system", content=f"{shared(party)}\n\nYou plan {WHAT[part]}, and nothing else. Colleagues plan {others} for the same party. Answer with:\n{how(part)}"),
         dict(role="user", content=f"The customer writes: {case['request']}\n\n{sheet_text(sheet, closed, items, party)}\n\nFree: {', '.join(slot(s) for s in slots)}\n\n{catalogue(part, entries, party)}{more}{note}")]
    total = 0
    for attempt in range(3):
        r, text, secs = use.ask(m, obj(fields(part, entries, slots))); total += secs; log.append([part, text]); a = read(r, slots)
        if a[0] != "PLANNED": return a, total
        bad = own_errors(part, r, a[1], items, party)
        if not bad: return a, total
        good = matching(part, r, entries, slots, items, party)
        if not good: return ("CANT", f"nothing left to book has all of this: {r['asked']}"), total
        log.append([part, "OWN ERROR: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="That can't be booked:\n" + "\n".join("- " + b for b in bad) + "\nChoose again.")]
    return ("CANT", "no choice that fits its own needs: " + "; ".join(bad)), total
def between(part, c, sheet, closed, items, party):
    """The check at the write: this part against what stands on the sheet now."""
    rest = {p: v for p, v in sheet.items() if p != part}; out = w.together({**rest, part: c}, party, items); m = money_for(part, sheet, closed, items, party); price = w.cost(w.by_id(items)[c[0]], party["guests"])
    return out or ([f"it costs £{price}, and £{m} is left for it"] if price > m else [])
def start_order(case): k = int(case["id"][1:]) % 3; return w.PARTS[k:] + w.PARTS[:k]   # who comes back first differs from case to case
def side_by_side(case, items, use, log, **kw):
    got = {p: agent(p, case, {}, [], items, use, log, **kw) for p in w.PARTS}; use.path += max(s for _, s in got.values())
    return {p: a for p, (a, _) in got.items()}
def plain(case, items, use, log, **kw): return side_by_side(case, items, use, log, **kw)
def merge(first, case, items, use, log, sheet=None):
    sheet, closed, out, party = {}, [p for p in w.PARTS if first[p][0] == "NOT_WANTED"], dict(first), case["party"]
    for part in start_order(case):
        a, n = first[part], 1
        while a[0] == "PLANNED":
            bad = between(part, a[1], sheet, closed, items, party)
            if not bad: sheet[part] = a[1]; break
            log.append([part, "REFUSED: " + "; ".join(bad)])
            if n == 3: a = ("CANT", "refused three times: " + "; ".join(bad)); break
            n += 1; a, secs = agent(part, case, sheet, closed, items, use, log); use.path += secs
        out[part] = a
    return out
def retry(case, items, use, log): return merge(side_by_side(case, items, use, log), case, items, use, log)
def turns(case, items, use, log):
    sheet, closed, out = {}, [], {}
    for part in ["supper", "music", "games"]:
        a, secs = agent(part, case, sheet, closed, items, use, log); use.path += secs; out[part] = a
        if a[0] == "PLANNED": sheet[part] = a[1]
        if a[0] == "NOT_WANTED": closed.append(part)
    return out
def single(case, items, use, log):
    party = case["party"]; offers = {p: offer(p, {}, [], items, party) for p in w.PARTS}
    if any(not offers[p][0] for p in w.PARTS): return {p: ("PLANNED", None) if offers[p][0] else ("CANT", "nothing to book for the money") for p in w.PARTS}
    m = [dict(role="system", content=f"{shared(party)}\n\nYou plan the music, the supper and the games for the children. Answer for each of the three:\n" + "\n".join(f"{p}:\n{how(p)}" for p in w.PARTS)),
         dict(role="user", content=f"The customer writes: {case['request']}\n\nFree: {', '.join(slot(s) for s in offers['music'][1])}\n\n" + "\n\n".join(catalogue(p, offers[p][0], party) for p in w.PARTS))]
    for attempt in range(3):
        r, text, secs = use.ask(m, obj({p: obj(fields(p, offers[p][0], offers[p][1])) for p in w.PARTS}), 900); use.path += secs; log.append(["single", text])
        out = {p: read((r or {}).get(p), None) for p in w.PARTS}; plan = {p: a[1] for p, a in out.items() if a[0] == "PLANNED"}
        bad = [b for p, c in plan.items() for b in own_errors(p, r[p], c, items, party)] + w.together(plan, party, items)
        if not bad: return out
        none = [p for p, c in plan.items() if not matching(p, r[p], offers[p][0], offers[p][1], items, party)]
        if none: return {**out, **{p: ("CANT", f"nothing has all of this: {r[p]['asked']}") for p in none}}
        log.append(["single", "REFUSED: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="That can't be booked:\n" + "\n".join("- " + b for b in bad) + "\nPlan the whole party again.")]
    return {p: ("CANT", "refused three times: " + "; ".join(bad)) for p in w.PARTS}
def agree(case, items, use, log):
    party = case["party"]; H = hours(party); rooms = [r for r, f in w.ROOMS.items() if f["guests"] >= party["guests"]]
    price = {p: (cheapest(p, items, party), max(w.cost(i, party["guests"]) for i in items if i["part"] == p)) for p in w.PARTS}
    share = obj(dict(needs=dict(type="string", maxLength=120), wanted=dict(type="string", enum=["YES", "NO"]), room=dict(type="string", enum=rooms), start=dict(type="integer", enum=H), end=dict(type="integer", enum=[h + 1 for h in H]), money=dict(type="integer")))
    m = [dict(role="system", content=f"""{shared(party)}

Three colleagues will plan the music, the supper and the games. Before they start, you divide the rooms, the hours and the money, so that nobody gets in anybody's way.
What the parts cost for {party['guests']} guests: """ + ", ".join(f"{p} £{a} to £{b}" for p, (a, b) in price.items()) + """. Each lasts one or two hours.

For each part: needs (what the letter says about its room, hours or money), wanted (NO if the customer doesn't want it or brings it), a room, a window of hours, and money. The three amounts together may not be more than the budget."""), dict(role="user", content=f"The customer writes: {case['request']}")]
    for attempt in range(3):
        r, text, secs = use.ask(m, obj({p: share for p in w.PARTS})); use.path += secs; log.append(["divide", text]); d = {p: s for p, s in (r or {}).items() if s["wanted"] == "YES"}; bad = []
        for p, s in d.items():
            if s["end"] <= s["start"]: bad.append(f"{p}: the window ends before it starts")
            if s["end"] > w.ROOMS[s["room"]]["closes"]: bad.append(f"{p}: {s['room']} closes at {w.ROOMS[s['room']]['closes']}:00")
            if s["money"] < price[p][0]: bad.append(f"{p}: nothing costs less than £{price[p][0]}")
        for (p, a), (q, b) in itertools.combinations(d.items(), 2):
            if a["room"] == b["room"] and a["start"] < b["end"] and b["start"] < a["end"]: bad.append(f"{p} and {q} have {a['room']} at the same time")
        total = sum(s["money"] for s in d.values())
        if total > party["budget"]: bad.append(f"the amounts add up to £{total}, and the budget is £{party['budget']}")
        if not bad: break
        log.append(["divide", "REFUSED: " + "; ".join(bad)]); m += [dict(role="assistant", content=text), dict(role="user", content="This can't be used:\n" + "\n".join("- " + b for b in bad) + "\nDivide it again.")]
    else: return {p: ("CANT", "no division: " + "; ".join(bad)) for p in w.PARTS}
    closed = [p for p in w.PARTS if p not in d]; got = {p: agent(p, case, {}, closed, items, use, log, share=s) for p, s in d.items()}; use.path += max([s for _, s in got.values()] or [0])
    return {**{p: ("NOT_WANTED", "") for p in closed}, **{p: a for p, (a, _) in got.items()}}
VERSIONS = dict(plain=plain, retry=retry, turns=turns, single=single, agree=agree, plainall=lambda *a: plain(*a, everything=True))
