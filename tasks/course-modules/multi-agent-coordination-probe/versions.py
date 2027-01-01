"""Every word that a model reads is here, and the loops of Sketch.java around it. `plain`: without the fix. `team`: three agents side by side, one sheet. `relay`: the same agents one after the other. `reader`: the rival.
All versions but the reader use the same agent for a part: it writes down what the customer needs, then picks from what can still be booked, and code sends it back (twice at most) when
its choice breaks its own needs or doesn't fit the slot. What differs is only what happens between the parts. `single` (one agent, everything in one prompt) and the form before 2026-12-31 are in older/versions-8-first-plan.py."""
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
def left(sheet, items, party): return party["budget"] - sum(w.cost(w.by_id(items)[c[0]], party["guests"]) for c in sheet.values())
def free_slots(sheet, items, party):
    ids = w.by_id(items); taken = {(c[1], h) for c in sheet.values() for h in range(c[2], c[2] + ids[c[0]]["hours"])}
    return [(r, h) for r, f in w.ROOMS.items() if f["guests"] >= party["guests"] for h in hours(party) if h < f["closes"] and (r, h) not in taken]
def offer(part, sheet, kept, items, party):
    """What can still be booked for this part: entries that fit some free slot and the money that isn't kept for others; and the free slots."""
    slots, money = free_slots(sheet, items, party), left(sheet, items, party) - kept
    return [i for i in items if i["part"] == part and w.cost(i, party["guests"]) <= money and starts(i, slots, party)], slots, money
def slot(s): return f"{s[0]} {s[1]}:00"
def fields(part, entries, slots): return dict(asked=dict(type="string", maxLength=160), wanted=dict(type="string", enum=["YES", "NO"]), **NEEDS[part], **EVERY, choice=dict(type="string", enum=[i["id"] for i in entries]), slot=dict(type="string", enum=[slot(s) for s in slots]))
def obj(props): return dict(type="object", properties=props, required=list(props))
def how(part): return f"""- asked: what the customer asks of {WHAT[part]}, in at most fifteen words.
- wanted: YES if the customer would like {WHAT[part]}. NO if they say that they don't want it, or that they bring it themselves.
- {EXPLAIN[part]}.
- no_steps: ANY, or YES if the letter speaks of somebody who can't use stairs.
- place: ANY, or INDOORS or OPEN_AIR if the letter itself asks for that.
- choice: an entry that has all of that. slot: a room and an hour in which this entry can start."""
def sheet_text(sheet, items, party):
    ids = w.by_id(items)
    rows = [f"- {p}: {ids[c[0]]['name']}, {c[1]}, {c[2]}:00 to {c[2] + ids[c[0]]['hours']}:00, £{w.cost(ids[c[0]], party['guests'])}" for p, c in sheet.items()]
    return "The plan so far:\n" + ("\n".join(rows) or "- nothing yet")
def starts(i, slots, party):
    """Where and when an entry can start: the room can take it, and is free for its whole length."""
    return [(r, h) for r, h in slots if not w.alone(i, r, h, party) and all((r, h + k) in slots for k in range(i["hours"]))]
def times(i, slots, party):
    s = starts(i, slots, party); return ", ".join(f"{r} at " + " or ".join(f"{h}:00" for x, h in s if x == r) for r in w.ROOMS if any(x == r for x, _ in s))
def catalogue(part, entries, party, slots): return f"What can be booked for {part}, with the price for this party, and when it can start:\n" + ("\n".join(f"{i['id']} {i['name']} ({i['text'].split(';')[0]}): {w.facts(i)}; {i['hours']} hour{'s' if i['hours'] > 1 else ''}; £{w.cost(i, party['guests'])}; {times(i, slots, party)}" for i in entries) or "nothing")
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
    return [i["id"] for i in entries if any(not own_errors(part, r, (i["id"], room, h), items, party) for room, h in starts(i, slots, party))]
def sane(part, r): return isinstance(r, dict) and set(NEEDS[part]) | set(EVERY) | {"wanted", "asked"} <= set(r) and (part != "games" or r["wanted"] == "NO" or 0 <= r["youngest"] <= r["oldest"])
def read(part, r, entries, slots):
    """Only what was offered counts, letter for letter. Everything else is no answer."""
    if not sane(part, r): return "UNREADABLE", "no answer that can be read"
    if r["wanted"] == "NO": return "NOT_WANTED", ""
    offered = {slot(s): s for s in slots}
    if r.get("choice") not in [i["id"] for i in entries] or r.get("slot") not in offered: return "UNREADABLE", "no answer that can be read"
    return "PLANNED", (r["choice"], *offered[r["slot"]])
def agent(part, case, sheet, kept, items, use, log, everything=False):
    """One agent, one part, from one reading of the sheet. -> what it came back with, seconds, what it wrote down"""
    party, (entries, slots, money) = case["party"], offer(part, sheet, kept, items, case["party"])
    if not entries: return ("CANT", f"nothing left to book: £{money} and {len(slots)} free hours, so nobody was asked"), 0, None
    others = " and ".join(WHAT[p] for p in w.PARTS if p != part)
    more = "\n\n" + "\n\n".join(catalogue(p, offer(p, sheet, kept, items, party)[0], party, slots) + "\n(for your colleague)" for p in w.PARTS if p != part) if everything else ""
    m = [dict(role="system", content=f"{shared(party)}\n\nYou plan {WHAT[part]}, and nothing else. Colleagues plan {others} for the same party. Answer with:\n{how(part)}"),
         dict(role="user", content=f"The customer writes: {case['request']}\n\n{sheet_text(sheet, items, party)}\n\n{catalogue(part, entries, party, slots)}{more}")]
    total = 0
    for attempt in range(3):
        r, text, secs = use.ask(m, obj(fields(part, entries, slots))); total += secs; log.append([part, text]); a = read(part, r, entries, slots)
        if a[0] != "PLANNED": return a, total, r
        bad = own_errors(part, r, a[1], items, party); i = w.by_id(items)[a[1][0]]
        if not bad and a[1][1:] not in starts(i, slots, party): bad = [f"{a[1][1]} isn't free for {i['hours']} hours from {a[1][2]}:00"]
        if not bad: return a, total, r
        good = matching(part, r, entries, slots, items, party)
        if not good: return ("CANT", f"nothing left to book has all of this: {r['asked']}"), total, r
        log.append([part, "OWN ERROR: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="That can't be booked:\n" + "\n".join("- " + b for b in bad) + f"\nThese have everything: {'; '.join(g + ' (' + times(w.by_id(items)[g], slots, party) + ')' for g in good)}. Choose again.")]
    return ("CANT", "no choice that fits its own needs: " + "; ".join(bad)), total, r
def least(part, reply, items, party):
    """The price of the cheapest entry that has what the agent wrote down: what the others have to leave for it."""
    entries, slots, _ = offer(part, {}, 0, items, party); return min(w.cost(w.by_id(items)[i], party["guests"]) for i in matching(part, reply, entries, slots, items, party))

# The loops, line by line as in Sketch.java (Team.round, Team.turn, OneReader.plan, PlanSearch).
def answer(part, case, sheet, kept, items, use, log, **kw):
    a, secs, r = agent(part, case, sheet, kept, items, use, log, **kw)
    return dict(end=a, least=least(part, r, items, case["party"]) if a[0] == "PLANNED" else 0, waits=False), secs
def start_order(case): k = int(case["id"][1:]) % 3; return w.PARTS[k:] + w.PARTS[:k]   # side by side: who comes back first differs from case to case
IN_TURN = ["supper", "games", "music"]                                                  # one after the other: always the same
def side_by_side(case, items, use, log, **kw):
    got = {p: answer(p, case, {}, 0, items, use, log, **kw) for p in w.PARTS}; use.path += max(g[1] for g in got.values()); return {p: g[0] for p, g in got.items()}
def plain(case, items, use, log, **kw): return {p: a["end"] for p, a in side_by_side(case, items, use, log, **kw).items()}
def keep_for(last, items, party): return {p: cheapest(p, items, party) if a is None else a["least"] for p, a in last.items() if a is None or a["end"][0] == "PLANNED"}
def turn(part, a, sheet, keep, case, items, use, log):
    """One part's turn: at most three looks at the sheet. It ends booked, or open with a reason, or it waits for money that is kept for others."""
    kept, party = sum(keep.values()), case["party"]
    for look in range(3):
        if a is None or a["end"][0] != "PLANNED":
            first = a is None; a, secs = answer(part, case, sheet, 0 if first else kept, items, use, log); use.path += secs
            if not first and a["end"][0] == "NOT_WANTED": log.append([part, "NOT BELIEVED: not wanted, after a yes"]); a = dict(a, end=("CANT", "nothing that is left suits her"))
            if a["end"][0] != "PLANNED": return dict(a, waits=True) if not first and kept else a
        choice = a["end"][1]; price, free = w.cost(w.by_id(items)[choice[0]], party["guests"]), left(sheet, items, party) - kept
        if kept and price > free:
            log.append([part, f"WAITS: it costs £{price}; £{free + kept} is left, and £{kept} of it is kept for {' and '.join(keep)}"]);
            if a["least"] > free or look == 2: return dict(a, waits=True)
            a = dict(a, end=("CANT", "too dear for now")); continue
        bad = w.together({**sheet, part: choice}, party, items)
        if not bad: sheet[part] = choice; return dict(a, waits=False)
        log.append([part, "REFUSED: " + "; ".join(bad)]); a = dict(a, end=("CANT", "refused: " + "; ".join(bad)))
    return a
def round_of(case, items, use, log, last, order):
    sheet, party = {}, case["party"]; keep = keep_for(last, items, party); turns = [p for p in order if last[p] is None or last[p]["end"][0] == "PLANNED"]
    while turns:
        estimates = len(keep)
        for p in turns:
            own = keep.pop(p, None); last[p] = turn(p, last[p], sheet, keep, case, items, use, log)
            if last[p]["waits"] and own is not None: keep[p] = own
        if len(keep) == estimates: keep = {}      # nobody got any further: from now on nothing is kept
        turns = [p for p in turns if last[p]["waits"]]
    return {p: ("PLANNED", sheet[p]) if p in sheet else last[p]["end"] for p in w.PARTS}
def team(case, items, use, log): return round_of(case, items, use, log, side_by_side(case, items, use, log), start_order(case))
def relay(case, items, use, log): return round_of(case, items, use, log, {p: None for p in IN_TURN}, IN_TURN)
ORDERS = [f"{a} before {b}" for a in w.PARTS for b in w.PARTS if a != b]
def orders(r):
    """An order counts only between parts that are wanted."""
    pairs = [tuple(o.split(" before ")) for o in dict.fromkeys(r["order"])]
    return [(a, b) for a, b in pairs if r[a]["wanted"] == r[b]["wanted"] == "YES"]
def reader(case, items, use, log):
    """The strongest simple version that we know: one model reads the letter and never sees a catalogue; code looks for a plan that keeps everything."""
    party = case["party"]
    def needs(p): return {k: v for k, v in fields(p, [], []).items() if k not in ("choice", "slot")}
    def explain(p): return how(p).split("\n- choice:")[0]
    m = [dict(role="system", content=f"""{shared(party)}

You write down what the customer needs, for the music, the supper and the games for the children. First:
Does the letter say that one of the three has to be over before another one starts?
- order_says: the customer's own words for that, copied; "nothing" if the letter doesn't say it. That a letter names one part first is no order.
- order: the parts in that order; empty if order_says is "nothing".
Then for each of the three:
""" + "\n".join(f"{p}:\n{explain(p)}" for p in w.PARTS)), dict(role="user", content=f"The customer writes: {case['request']}")]
    r, text, secs = use.ask(m, obj({"order_says": dict(type="string", maxLength=160), "order": dict(type="array", items=dict(type="string", enum=ORDERS), maxItems=1), **{p: obj(needs(p)) for p in w.PARTS}}), 900); use.path += secs; log.append(["reader", text])
    if not isinstance(r, dict) or any(not sane(p, r.get(p)) for p in w.PARTS): return {p: ("UNREADABLE", "no answer that can be read") for p in w.PARTS}
    out = {p: ("NOT_WANTED", "") for p in w.PARTS if r[p]["wanted"] == "NO"}; before = orders(r)[:1]; options = {}
    for p in ["supper", "games", "music"]:
        if p in out: continue
        has = [(i["id"], room, h) for i in items if i["part"] == p for room in w.ROOMS for h in hours(party) if not [b for b in own_errors(p, r[p], (i["id"], room, h), items, party) if b not in w.alone(i, room, h, party)]]
        suits = [c for c in has if not w.alone(w.by_id(items)[c[0]], c[1], c[2], party) and w.cost(w.by_id(items)[c[0]], party["guests"]) <= party["budget"]]
        if suits: options[p] = suits
        else: out[p] = ("CANT", "what suits her is too dear, or finds no free place" if has else f"nothing has all of this: {r[p]['asked']}")      # this part is open; the others are planned
    ids = w.by_id(items); fee = {i["id"]: w.cost(i, party["guests"]) for i in items}
    def search(plan, open_, money):
        if not open_: return plan
        for c in options[open_[0]]:
            if fee[c[0]] > money: continue
            t = {**plan, open_[0]: c}
            if any(c[1] == d[1] and c[2] < d[2] + ids[d[0]]["hours"] and d[2] < c[2] + ids[c[0]]["hours"] for d in plan.values()): continue
            if any(a in t and b in t and t[a][2] + ids[t[a][0]]["hours"] > t[b][2] for a, b in before): continue
            found = search(t, open_[1:], money - fee[c[0]])
            if found is not None: return found
    plan = search({}, list(options), party["budget"])
    if plan is None: return {**out, **{p: ("CANT", "each part can be had, but not all of them together") for p in options}}
    return {**out, **{p: ("PLANNED", c) for p, c in plan.items()}}
VERSIONS = dict(plain=plain, team=team, relay=relay, reader=reader, plainall=lambda *a: plain(*a, everything=True))
