"""The six versions of marks.md. Every word that a model reads is here."""
import world as w
from ask import Use
WHAT = {None: "this part", **dict(music="the music", supper="the supper", games="the games for the children")}
def shared(party):
    return f"""Sedgeholt Mill hires out an old mill for parties. A party can have music, a supper and games for the children.

The rooms:
{chr(10).join(r['text'] for r in w.ROOMS.values())}

The rules:
- One room holds one thing at a time. Two things may run at the same time in two rooms.
- The budget is for music, supper and games together.
- Everything starts on the hour, not before the party begins, and is over when the party ends.

This party: {party['guests']} guests, from {party['opens']}:00 to {party['ends']}:00, budget £{party['budget']}."""
def catalogue(part, items, party): return f"The catalogue for {part}, with the price for this party and the rooms that can take it:\n" + "\n".join(w.line(i, party) for i in items if i["part"] == part)
def hours(party): return list(range(party["opens"], party["ends"]))
def one(part, items, party):
    ids = [i["id"] for i in items if i["part"] == part]
    return dict(type="object", properties=dict(
        asked=dict(type="string", maxLength=160), wanted=dict(type="string", enum=["YES", "NO"]),
        fits=dict(type="array", items=dict(type="string", enum=ids), maxItems=6),
        choice=dict(type="string", enum=ids + ["NONE"]),
        room=dict(type="string", enum=list(w.ROOMS)), start=dict(type="integer", enum=hours(party))), required=["asked", "wanted", "fits", "choice", "room", "start"])
def how(part): return f"""Answer in this order:
- asked: only what the customer asks of {WHAT[part]}, in at most fifteen words. Say who can't eat, hear or climb something, if it matters here. Leave out the other parts.
- wanted: YES if the customer would like {WHAT[part]}. NO if they say that they don't want it, or that they bring it themselves.
- fits: the entries that have everything in "asked". An entry that misses one thing doesn't belong here.
- choice: one of "fits" for which there is a room, an hour and the money; NONE if there is none.
- room and start: a room that can take the entry, and the hour it starts."""
def worker_prompt(part, case, items, all_catalogues=False):
    others = [p for p in w.PARTS if p != part]
    cats = "\n\n".join(catalogue(p, items, case["party"]) for p in (w.PARTS if all_catalogues else [part]))
    return f"""{shared(case['party'])}

You plan {WHAT[part]}, and nothing else. Two colleagues plan {WHAT[others[0]]} and {WHAT[others[1]]} for the same party.

{cats}

{how(part)}"""
def free(sheet, items, party):
    ids, out = w.by_id(items), []
    for room, r in w.ROOMS.items():
        if r["guests"] < party["guests"]: continue
        taken = {h for c in sheet.values() if c[1] == room for h in range(c[2], c[2] + ids[c[0]]["hours"])}
        hs = [h for h in range(party["opens"], min(party["ends"], r["closes"])) if h not in taken]; runs = []
        for h in hs:
            if runs and runs[-1][1] == h: runs[-1][1] = h + 1
            else: runs.append([h, h + 1])
        out.append(f"{room} " + (" and ".join(f"{a}:00 to {b}:00" for a, b in runs) or "never"))
    return "Free: " + "; ".join(out)
def sheet_text(sheet, items, party):
    ids = w.by_id(items)
    rows = [f"- {p}: {ids[c[0]]['name']}, {c[1]}, {c[2]}:00 to {c[2] + ids[c[0]]['hours']}:00, £{w.cost(ids[c[0]], party['guests'])}" for p, c in sheet.items()] or ["- nothing yet"]
    left = party["budget"] - sum(w.cost(ids[c[0]], party["guests"]) for c in sheet.values())
    return "The plan so far:\n" + "\n".join(rows) + f"\n{free(sheet, items, party)}\nLeft of the budget: £{left}"
def read(reply, part, items):
    """-> ('PLANNED', (id, room, start)) | ('NOT_WANTED', '') | ('CANT', wishes) | ('UNREADABLE', '')"""
    if not isinstance(reply, dict) or not {"wanted", "choice", "room", "start"} <= set(reply): return "UNREADABLE", ""
    if reply["wanted"] == "NO": return "NOT_WANTED", ""
    if reply["choice"] == "NONE": return "CANT", "nothing in the catalogue fits: " + reply.get("asked", "")
    return "PLANNED", (reply["choice"], reply["room"], reply["start"])
def problems(part, c, sheet, case, items):
    out = w.alone(w.by_id(items)[c[0]], c[1], c[2], case["party"])
    rest = {p: v for p, v in sheet.items() if p != part}
    return out + [t for t in w.together({**rest, part: c}, case["party"], items)]
def start_order(case): k = int(case["id"][1:]) % 3; return w.PARTS[k:] + w.PARTS[:k]   # who comes back first differs from case to case
def side_by_side(case, items, use, log, all_catalogues=False):
    first, longest = {}, 0
    for part in w.PARTS:
        m = [dict(role="system", content=worker_prompt(part, case, items, all_catalogues)), dict(role="user", content=f"The customer writes: {case['request']}")]
        r, text, secs = use.ask(m, one(part, items, case["party"])); longest = max(longest, secs)
        log.append([part, text]); first[part] = (read(r, part, items), m + [dict(role="assistant", content=text)])
    use.path += longest
    return first
def plain(case, items, use, log, all_catalogues=False):
    first = side_by_side(case, items, use, log, all_catalogues)
    return {p: first[p][0] for p in w.PARTS}
def write(part, answer, m, sheet, case, items, use, log, tries):
    """Tries to write one part into the sheet; a refusal goes back to the agent."""
    while True:
        if answer[0] != "PLANNED": return answer
        bad = problems(part, answer[1], sheet, case, items)
        if not bad: sheet[part] = answer[1]; return answer
        log.append([part, "REFUSED: " + "; ".join(bad)])
        if tries == 0: return "CANT", "refused too often: " + "; ".join(bad)
        tries -= 1
        m.append(dict(role="user", content=f"Your plan was not written down:\n" + "\n".join("- " + b for b in bad) + f"\n\n{sheet_text(sheet, items, case['party'])}\n\nPlan {WHAT[part]} again. The rest of the plan stays as it is."))
        r, text, secs = use.ask(m, one(part, items, case["party"])); use.path += secs
        log.append([part, text]); answer = read(r, part, items); m.append(dict(role="assistant", content=text))
def retry(case, items, use, log):
    first, sheet, out = side_by_side(case, items, use, log), {}, {}
    for p in start_order(case): out[p] = write(p, *first[p], sheet, case, items, use, log, 2)
    return out
def turns(case, items, use, log):
    sheet, out = {}, {}
    for part in ["supper", "music", "games"]:
        m = [dict(role="system", content=worker_prompt(part, case, items)), dict(role="user", content=f"The customer writes: {case['request']}\n\n{sheet_text(sheet, items, case['party'])}")]
        r, text, secs = use.ask(m, one(part, items, case["party"])); use.path += secs
        log.append([part, text]); out[part] = write(part, read(r, part, items), m + [dict(role="assistant", content=text)], sheet, case, items, use, log, 2)
    return out
def single(case, items, use, log):
    cats = "\n\n".join(catalogue(p, items, case["party"]) for p in w.PARTS)
    m = [dict(role="system", content=f"{shared(case['party'])}\n\nYou plan the music, the supper and the games for the children.\n\n{cats}\n\nFor each of the three:\n{how(None)}"), dict(role="user", content=f"The customer writes: {case['request']}")]
    schema = dict(type="object", properties={p: one(p, items, case["party"]) for p in w.PARTS}, required=w.PARTS)
    for attempt in range(3):
        r, text, secs = use.ask(m, schema, 900); use.path += secs; log.append(["single", text])
        out = {p: read((r or {}).get(p), p, items) for p in w.PARTS}
        plan = {p: a[1] for p, a in out.items() if a[0] == "PLANNED"}
        bad = [b for p, c in plan.items() for b in w.alone(w.by_id(items)[c[0]], c[1], c[2], case["party"])] + w.together(plan, case["party"], items)
        if not bad: return out
        log.append(["single", "REFUSED: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="Your plan was not written down:\n" + "\n".join("- " + b for b in bad) + "\n\nPlan the whole party again.")]
    return {p: ("CANT", "refused too often: " + "; ".join(bad)) for p in w.PARTS}
def agree(case, items, use, log):
    party = case["party"]; H = hours(party)
    def prices(p): c = [w.cost(i, party["guests"]) for i in items if i["part"] == p]; return min(c), max(c)
    share = dict(type="object", properties=dict(needs=dict(type="string", description="what the customer asks that bears on room, hours or money, in a few words"), wanted=dict(type="boolean"), room=dict(type="string", enum=list(w.ROOMS)), start=dict(type="integer", enum=H), end=dict(type="integer", enum=[h + 1 for h in H]), money=dict(type="integer")), required=["needs", "wanted", "room", "start", "end", "money"])
    m = [dict(role="system", content=f"""{shared(party)}

Three colleagues will plan the music, the supper and the games. Before they start, you divide the rooms, the hours and the money, so that nobody gets in anybody's way.
What the parts cost for {party['guests']} guests: """ + ", ".join(f"{p} £{prices(p)[0]} to £{prices(p)[1]}" for p in w.PARTS) + """. Each lasts one or two hours.

Give each part a room, a window of hours of its own (two hours where you can) and an amount of money. The three amounts together may not be more than the budget. wanted is false for a part that the customer doesn't want or brings along."""), dict(role="user", content=f"The customer writes: {case['request']}")]
    for attempt in range(3):
        r, text, secs = use.ask(m, dict(type="object", properties={p: share for p in w.PARTS}, required=w.PARTS)); use.path += secs; log.append(["divide", text])
        d = {p: s for p, s in (r or {}).items() if s["wanted"]}; bad = []
        for p, s in d.items():
            if s["end"] <= s["start"]: bad.append(f"{p}: the window ends before it starts")
            if s["end"] > w.ROOMS[s["room"]]["closes"]: bad.append(f"{p}: {s['room']} closes at {w.ROOMS[s['room']]['closes']}:00")
            if party["guests"] > w.ROOMS[s["room"]]["guests"]: bad.append(f"{p}: {s['room']} holds {w.ROOMS[s['room']]['guests']} guests")
            if s["money"] < prices(p)[0]: bad.append(f"{p}: nothing costs less than £{prices(p)[0]}")
        import itertools
        for (p, a), (q, b) in itertools.combinations(d.items(), 2):
            if a["room"] == b["room"] and a["start"] < b["end"] and b["start"] < a["end"]: bad.append(f"{p} and {q} have {a['room']} at the same time")
        if sum(s["money"] for s in d.values()) > party["budget"]: bad.append(f"the amounts add up to £{sum(s['money'] for s in d.values())}, and the budget is £{party['budget']}")
        if not bad: break
        log.append(["divide", "REFUSED: " + "; ".join(bad)])
        m += [dict(role="assistant", content=text), dict(role="user", content="This can't be used:\n" + "\n".join("- " + b for b in bad) + "\n\nDivide it again.")]
    else: return {p: ("CANT", "no division: " + "; ".join(bad)) for p in w.PARTS}
    out, longest = {p: ("NOT_WANTED", "") for p in w.PARTS if p not in d}, 0
    for part, s in d.items():
        mine = f"Agreed with your colleagues: {WHAT[part]} has {s['room']} from {s['start']}:00 to {s['end']}:00, and at most £{s['money']}."
        m = [dict(role="system", content=worker_prompt(part, case, items)), dict(role="user", content=f"The customer writes: {case['request']}\n\n{mine}")]; path = 0
        for attempt in range(3):
            r, text, secs = use.ask(m, one(part, items, party)); path += secs; log.append([part, text]); a = read(r, part, items)
            if a[0] != "PLANNED": break
            i, c = w.by_id(items)[a[1][0]], a[1]; bad = w.alone(i, c[1], c[2], party)
            if c[1] != s["room"] or c[2] < s["start"] or c[2] + i["hours"] > s["end"]: bad.append(f"{i['name']} in {c[1]} from {c[2]}:00 to {c[2] + i['hours']}:00 is outside what was agreed")
            if w.cost(i, party["guests"]) > s["money"]: bad.append(f"{i['name']} costs £{w.cost(i, party['guests'])}, and £{s['money']} was agreed")
            if not bad: break
            a = ("CANT", "refused too often: " + "; ".join(bad)); log.append([part, "REFUSED: " + "; ".join(bad)])
            m += [dict(role="assistant", content=text), dict(role="user", content="Your plan was not written down:\n" + "\n".join("- " + b for b in bad) + f"\n\n{mine}\n\nPlan {WHAT[part]} again.")]
        out[part] = a; longest = max(longest, path)
    use.path += longest
    return out
VERSIONS = dict(plain=plain, retry=retry, turns=turns, single=single, agree=agree, plainall=lambda *a: plain(*a, all_catalogues=True))
