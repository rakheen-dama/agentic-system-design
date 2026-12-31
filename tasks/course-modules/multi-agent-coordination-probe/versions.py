"""The final design (fifth). Every word that a model reads is here. Each entry says when it can start, where; no first call for the order.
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
def money_for(part, sheet, wanted, items, party):
    """What this part may cost at most: the budget, less what is booked, less what every other wanted part needs at least that isn't planned yet.
    wanted: part -> the price of its cheapest entry; once its agent has written down what the customer needs, of the cheapest one that has all of that."""
    ids = w.by_id(items); others = [p for p in w.PARTS if p != part]
    return party["budget"] - sum(w.cost(ids[sheet[p][0]], party["guests"]) if p in sheet else (wanted or {}).get(p, 0) for p in others)
def window(part, sheet, before, items, party, wanted=None):
    """The hours that the agreed order leaves for this part; a partner that isn't planned yet needs one hour at least."""
    ids, lo, hi = w.by_id(items), party["opens"], party["ends"]
    for a, b in before:
        if wanted is not None and not {a, b} <= set(wanted) | set(sheet): continue      # one of the two isn't wanted
        if part == b: lo = max(lo, sheet[a][2] + ids[sheet[a][0]]["hours"] if a in sheet else party["opens"] + 1)
        if part == a: hi = min(hi, sheet[b][2] if b in sheet else party["ends"] - 1)
    return lo, hi
def free_slots(sheet, agreed, items, party, part):
    ids = w.by_id(items); taken = {(c[1], h) for p, c in sheet.items() if p != part for h in range(c[2], c[2] + ids[c[0]]["hours"])}; lo, hi = window(part, sheet, agreed["before"], items, party, agreed["wanted"])
    return [(r, h) for r, f in w.ROOMS.items() if f["guests"] >= party["guests"] for h in hours(party) if h < f["closes"] and lo <= h < hi and (r, h) not in taken]
def offer(part, sheet, agreed, items, party):
    """What can still be booked for this part: entries that fit the money and some free slot; and the free slots."""
    slots, money = free_slots(sheet, agreed, items, party, part), money_for(part, sheet, agreed.get("held", agreed["wanted"]), items, party)
    fits = [i for i in items if i["part"] == part and w.cost(i, party["guests"]) <= money and any(not w.alone(i, r, h, party) and all((r, h + k) in slots for k in range(i["hours"])) for r, h in slots)]
    return fits, slots, money
NOTHING = dict(wanted=None, before=[])      # the versions without an agreement
def slot(s): return f"{s[0]} {s[1]}:00"
def fields(part, entries, slots): return dict(asked=dict(type="string", maxLength=160), wanted=dict(type="string", enum=["YES", "NO"]), **NEEDS[part], **EVERY, choice=dict(type="string", enum=[i["id"] for i in entries]), slot=dict(type="string", enum=[slot(s) for s in slots]))
def obj(props): return dict(type="object", properties=props, required=list(props))
def how(part): return f"""- asked: what the customer asks of {WHAT[part]}, in at most fifteen words.
- wanted: YES if the customer would like {WHAT[part]}. NO if they say that they don't want it, or that they bring it themselves.
- {EXPLAIN[part]}.
- no_steps: ANY, or YES if the letter speaks of somebody who can't use stairs.
- place: ANY, or INDOORS or OPEN_AIR if the letter itself asks for that.
- choice: an entry that has all of that. slot: a room and an hour in which this entry can start."""
def sheet_text(sheet, agreed, items, party):
    ids = w.by_id(items)
    rows = [f"- {p}: {ids[c[0]]['name']}, {c[1]}, {c[2]}:00 to {c[2] + ids[c[0]]['hours']}:00, £{w.cost(ids[c[0]], party['guests'])}" for p, c in sheet.items()] + [f"- {p}: not wanted" for p in w.PARTS if agreed["wanted"] is not None and p not in agreed["wanted"]] + [f"- agreed: {a} is over before {b} starts" for a, b in agreed["before"]]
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
def read(r, slots):
    if not isinstance(r, dict) or not {"wanted", "choice", "slot"} <= set(r): return "UNREADABLE", ""
    if r["wanted"] == "NO": return "NOT_WANTED", ""
    room, h = r["slot"].split(); return "PLANNED", (r["choice"], room, int(h[:-3]))
def agent(part, case, sheet, agreed, items, use, log, everything=False):
    """One agent, one part, from one reading of the sheet. -> (answer, seconds)"""
    party, (entries, slots, money) = case["party"], offer(part, sheet, agreed, items, case["party"])
    if not entries: return ("CANT", f"nothing left to book: £{money} and {len(slots)} free hours"), 0, None
    others = " and ".join(WHAT[p] for p in w.PARTS if p != part)
    more = "\n\n" + "\n\n".join(catalogue(p, offer(p, sheet, agreed, items, party)[0], party, slots) + "\n(for your colleague)" for p in w.PARTS if p != part) if everything else ""
    m = [dict(role="system", content=f"{shared(party)}\n\nYou plan {WHAT[part]}, and nothing else. Colleagues plan {others} for the same party. Answer with:\n{how(part)}"),
         dict(role="user", content=f"The customer writes: {case['request']}\n\n{sheet_text(sheet, agreed, items, party)}\n\n{catalogue(part, entries, party, slots)}{more}")]
    total = 0
    for attempt in range(3):
        r, text, secs = use.ask(m, obj(fields(part, entries, slots))); total += secs; log.append([part, text]); a = read(r, slots)
        if a[0] != "PLANNED": return a, total, r
        bad = own_errors(part, r, a[1], items, party); i = w.by_id(items)[a[1][0]]
        if not bad and a[1][1:] not in starts(i, slots, party): bad = [f"{a[1][1]} isn't free for {i['hours']} hours from {a[1][2]}:00"]
        if not bad: return a, total, r
        good = matching(part, r, entries, slots, items, party)
        if not good: return ("CANT", f"nothing left to book has all of this: {r['asked']}"), total, r
        log.append([part, "OWN ERROR: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="That can't be booked:\n" + "\n".join("- " + b for b in bad) + f"\nThese have everything: {'; '.join(g + ' (' + times(w.by_id(items)[g], slots, party) + ')' for g in good)}. Choose again.")]
    return ("CANT", "no choice that fits its own needs: " + "; ".join(bad)), total, r
def between(part, c, sheet, agreed, items, party):
    """The check at the write: this part against what stands on the sheet now."""
    rest, i = {p: v for p, v in sheet.items() if p != part}, w.by_id(items)[c[0]]; out = w.together({**rest, part: c}, party, items)
    lo, hi = window(part, sheet, agreed["before"], items, party, agreed["wanted"]); m, price = money_for(part, sheet, agreed.get("held", agreed["wanted"]), items, party), w.cost(i, party["guests"])
    if c[2] < lo or c[2] + i["hours"] > hi: out.append(f"{part} must be between {lo}:00 and {hi}:00: " + ", ".join(f"{a} is over before {b} starts" for a, b in agreed["before"] if part in (a, b)))
    return out or ([f"it costs £{price}, and £{m} is left for it: " + ", ".join(f"{p} needs at least £{x}" for p, x in agreed.get("held", agreed["wanted"]).items() if x and p != part and p not in sheet)] if price > m else [])
def start_order(case): k = int(case["id"][1:]) % 3; return w.PARTS[k:] + w.PARTS[:k]   # who comes back first differs from case to case
def side_by_side(case, items, use, log, agreed=NOTHING, **kw):
    parts = w.PARTS if agreed["wanted"] is None else list(agreed["wanted"])
    got = {p: agent(p, case, {}, agreed, items, use, log, **kw) for p in parts}; use.path += max([g[1] for g in got.values()] or [0])
    return {**{p: ("NOT_WANTED", "") for p in w.PARTS}, **{p: g[0] for p, g in got.items()}}, {p: g[2] for p, g in got.items()}
def plain(case, items, use, log, **kw): return side_by_side(case, items, use, log, **kw)[0]
def least(part, reply, agreed, items, party):
    """The price of the cheapest entry that has what the agent wrote down: what the others have to leave for it."""
    entries, slots, _ = offer(part, {}, dict(agreed, wanted=None), items, party); good = matching(part, reply, entries, slots, items, party) if reply else []
    return min([w.cost(w.by_id(items)[i], party["guests"]) for i in good] or [cheapest(part, items, party)])
def held(hold, first, replies, agreed, items, party):
    """What is held back for each wanted part that isn't booked yet: design 5's rule, the cheapest entry, or nothing."""
    wanted = [p for p in w.PARTS if first[p][0] != "NOT_WANTED"]
    least_ = {p: least(p, replies.get(p), agreed, items, party) for p in wanted}
    return least_ if sum(least_.values()) <= party["budget"] else {p: cheapest(p, items, party) for p in wanted}
def book(part, first, sheet, agreed, case, items, use, log, n=1):
    """One part, until it stands on the sheet: a refused agent reads the sheet again, three readings in all."""
    a, party = first, case["party"]
    if a is None: a, secs, _ = agent(part, case, sheet, agreed, items, use, log); use.path += secs
    while a[0] == "PLANNED":
        bad = between(part, a[1], sheet, agreed, items, party)
        if not bad: sheet[part] = a[1]; return a
        log.append([part, "REFUSED: " + "; ".join(bad)])
        if n == 3: return "CANT", "refused three times: " + "; ".join(bad)
        n += 1; a, secs, _ = agent(part, case, sheet, agreed, items, use, log); use.path += secs
    return a
def side(hold):
    def run(case, items, use, log, old=None):
        first, replies = side_by_side(case, items, use, log); sheet = {}; agreed = NOTHING if hold == "none" else dict(NOTHING, wanted=held(hold, first, replies, NOTHING, items, case["party"]))
        return {**first, **{p: book(p, first[p], sheet, agreed, case, items, use, log) for p in start_order(case)}}
    return run
def cheapest_held(case, items, use, log, old=None):
    """Nobody waits for the others' first answers: each is written as it comes back. Until a part is booked, or its agent has said that it isn't wanted, the price of its cheapest entry is left for it."""
    first, _ = side_by_side(case, items, use, log); out, sheet, again, party = dict(first), {}, [], case["party"]; held = {p: cheapest(p, items, party) for p in w.PARTS}
    for part in start_order(case):
        if first[part][0] == "NOT_WANTED": held.pop(part)
        if first[part][0] != "PLANNED": continue
        bad = between(part, first[part][1], sheet, dict(NOTHING, held=held), items, party)
        if bad: log.append([part, "REFUSED: " + "; ".join(bad)]); again.append(part)
        else: sheet[part] = first[part][1]
    for part in again: out[part] = book(part, None, sheet, dict(NOTHING, held=held), case, items, use, log, 2)
    return out
def relay(case, items, use, log, old=None):
    """The same agents one after the other, through the same door: each reads what the ones before it have booked."""
    sheet, out, party = {}, {}, case["party"]; held = {p: cheapest(p, items, party) for p in w.PARTS}
    for part in start_order(case):
        a, secs, _ = agent(part, case, sheet, NOTHING, items, use, log); use.path += secs
        if a[0] == "NOT_WANTED": held.pop(part)
        out[part] = book(part, a, sheet, dict(NOTHING, held=held), case, items, use, log)
    return out
def merge(answers, agreed, case, items, use, log, old={}):
    """Writes the parts in the order in which they came back; a refused one reads the sheet again. Three readings at most."""
    (first, replies), sheet, party = answers, {}, case["party"]; out = dict(first)
    agreed = dict(agreed, wanted={p: least(p, replies.get(p), agreed, items, party) for p in w.PARTS if first[p][0] != "NOT_WANTED"})
    if sum(agreed["wanted"].values()) > party["budget"]:      # what they all wrote down doesn't fit together, and somebody may have written down too much: hold back the cheapest entry of each part only
        agreed["wanted"] = {p: cheapest(p, items, party) for p in agreed["wanted"]}; log.append(["sheet", "the needs together are over the budget"])
    for part in start_order(case):
        a, n = first[part], 1
        if part in old and a[0] != "NOT_WANTED" and replies.get(part) and not own_errors(part, replies[part], old[part], items, party) and not between(part, old[part], sheet, agreed, items, party):
            a = out[part] = ("PLANNED", old[part]); log.append([part, "KEPT: the booking from before still has everything"])
        while a[0] == "PLANNED":
            bad = between(part, a[1], sheet, agreed, items, party)
            if not bad: sheet[part] = a[1]; break
            log.append([part, "REFUSED: " + "; ".join(bad)])
            if n == 3: a = ("CANT", "refused three times: " + "; ".join(bad)); break
            n += 1; a, secs, _ = agent(part, case, sheet, agreed, items, use, log); use.path += secs
        out[part] = a
    return out
def sheet(case, items, use, log, old={}): return merge(side_by_side(case, items, use, log), NOTHING, case, items, use, log, old)
ORDERS = [f"{a} before {b}" for a in w.PARTS for b in w.PARTS if a != b]
def orders(r):
    """An order counts only between parts that are wanted."""
    pairs = [tuple(o.split(" before ")) for o in dict.fromkeys(r["order"])]
    return [(a, b) for a, b in pairs if r[a]["wanted"] == r[b]["wanted"] == "YES"]
def order_of(case, use, log):
    """One small call before anybody starts, for the one thing that belongs to no part alone: has one part to be over before another one starts?"""
    m = [dict(role="system", content="""You read a customer's letter to Sedgeholt Mill, which plans parties. A party can have music, a supper (the meal, the food) and games (the activity or entertainment for the children).

Does the letter say that one of the three has to be over before another one starts?
- order_says: the customer's own words for that, copied; "nothing" if the letter doesn't say it. That a letter names one part first is no order.
- order: the parts in that order; empty if order_says is "nothing"."""), dict(role="user", content=f"The customer writes: {case['request']}")]
    r, text, secs = use.ask(m, obj({"order_says": dict(type="string", maxLength=160), "order": dict(type="array", items=dict(type="string", enum=ORDERS), maxItems=1)})); use.path += secs; log.append(["order", text])
    return [tuple(o.split(" before ")) for o in r["order"]] if r else []
def board(case, items, use, log, old={}):
    agreed = dict(wanted=None, before=order_of(case, use, log))
    return merge(side_by_side(case, items, use, log, agreed), agreed, case, items, use, log, old)
def turns(case, items, use, log):
    before, sheet, out, party = [], {}, {}, case["party"]
    for part in ["supper", "music", "games"]:
        left = {p: cheapest(p, items, party) for p in w.PARTS if p not in out}
        if sum(left.values()) + sum(w.cost(w.by_id(items)[c[0]], party["guests"]) for c in sheet.values()) > party["budget"]: left = None     # somebody brings a part along, or it can't be done: ask first
        a, secs, _ = agent(part, case, sheet, dict(wanted=left, before=before), items, use, log); use.path += secs; out[part] = a
        if a[0] == "PLANNED":
            bad = between(part, a[1], sheet, dict(wanted={}, before=before), items, party)
            if bad: out[part] = ("CANT", "; ".join(bad)); log.append([part, "REFUSED: " + "; ".join(bad)])
            else: sheet[part] = a[1]
    return out
def single(case, items, use, log):
    party = case["party"]; offers = {p: offer(p, {}, NOTHING, items, party) for p in w.PARTS}
    if any(not offers[p][0] for p in w.PARTS): return {p: ("PLANNED", None) if offers[p][0] else ("CANT", "nothing to book for the money") for p in w.PARTS}
    m = [dict(role="system", content=f"""{shared(party)}

You plan the music, the supper and the games for the children. First:
Does the letter say that one of the three has to be over before another one starts?
- order_says: the customer's own words for that, copied; "nothing" if the letter doesn't say it. That a letter names one part first is no order.
- order: the parts in that order; empty if order_says is "nothing".
Then for each of the three:
""" + "\n".join(f"{p}:\n{how(p)}" for p in w.PARTS)),
         dict(role="user", content=f"The customer writes: {case['request']}\n\n" + "\n\n".join(catalogue(p, offers[p][0], party, offers[p][1]) for p in w.PARTS))]
    schema = obj({"order_says": dict(type="string", maxLength=160), "order": dict(type="array", items=dict(type="string", enum=ORDERS), maxItems=1), **{p: obj(fields(p, offers[p][0], offers[p][1])) for p in w.PARTS}})
    for attempt in range(3):
        r, text, secs = use.ask(m, schema, 900); use.path += secs; log.append(["single", text])
        out = {p: read((r or {}).get(p), None) for p in w.PARTS}; plan = {p: a[1] for p, a in out.items() if a[0] == "PLANNED"}; ids = w.by_id(items)
        bad = [b for p, c in plan.items() for b in own_errors(p, r[p], c, items, party)] + w.together(plan, party, items)
        bad += [f"{a} must be over before {b} starts" for a, b in (orders(r) if r else []) if a in plan and b in plan and plan[a][2] + ids[plan[a][0]]["hours"] > plan[b][2]]
        if not bad: return out
        none = [p for p, c in plan.items() if not matching(p, r[p], offers[p][0], offers[p][1], items, party)]
        if none: return {**out, **{p: ("CANT", f"nothing has all of this: {r[p]['asked']}") for p in none}}
        log.append(["single", "REFUSED: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="That can't be booked:\n" + "\n".join("- " + b for b in bad) + "\nThese have everything that you wrote down: " + "; ".join(f"{p}: {', '.join(matching(p, r[p], offers[p][0], offers[p][1], items, party))}" for p in plan) + ".\nPlan the whole party again.")]
    return {p: ("CANT", "refused three times: " + "; ".join(bad)) for p in w.PARTS}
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
    out = {p: ("NOT_WANTED", "") for p in w.PARTS}; parts = [p for p in ["supper", "music", "games"] if r[p]["wanted"] == "YES"]; before = orders(r); options = {}
    for p in parts:
        options[p] = [(i["id"], room, h) for i in items if i["part"] == p for room in w.ROOMS for h in hours(party) if not own_errors(p, r[p], (i["id"], room, h), items, party)]
        if not options[p]: out[p] = ("CANT", f"nothing has all of this: {r[p]['asked']}")
    if any(not o for o in options.values()): return out
    ids = w.by_id(items); fee = {i["id"]: w.cost(i, party["guests"]) for i in items}
    def search(plan, left, money):
        if not left: return plan
        for c in options[left[0]]:
            if fee[c[0]] > money: continue
            t = {**plan, left[0]: c}
            if any(c[1] == d[1] and c[2] < d[2] + ids[d[0]]["hours"] and d[2] < c[2] + ids[c[0]]["hours"] for d in plan.values()): continue
            if any(a in t and b in t and t[a][2] + ids[t[a][0]]["hours"] > t[b][2] for a, b in before): continue
            found = search(t, left[1:], money - fee[c[0]])
            if found: return found
    plan = search({}, parts, party["budget"])
    if not plan: return {**out, **{p: ("CANT", "no plan keeps all of it") for p in parts}}
    return {**out, **{p: ("PLANNED", c) for p, c in plan.items()}}
VERSIONS = dict(none=side('none'), cheapest=cheapest_held, relay=relay, plain=plain, sheet=sheet, board=board, turns=turns, single=single, reader=reader, plainall=lambda *a: plain(*a, everything=True))
