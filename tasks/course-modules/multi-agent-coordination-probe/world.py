"""Sedgeholt Mill (invented) hires out an old mill for parties. Three catalogues, three rooms, and the rules that code can check.
Every entry is prose for the model and typed facts for the code. `solutions` lists every plan that keeps rules and wishes."""
import itertools
ROOMS = {  # guests, power, indoors, step-free, closes
 "MILL_FLOOR": dict(guests=120, power=True, indoors=True, stepfree=True, closes=23, text="MILL_FLOOR: indoors, up to 120 guests, sockets, no steps."),
 "LOFT": dict(guests=45, power=True, indoors=True, stepfree=False, closes=23, text="LOFT: indoors, up to 45 guests, sockets, only by a steep stair."),
 "YARD": dict(guests=150, power=False, indoors=False, stepfree=True, closes=21, text="YARD: open air, up to 150 guests, no sockets, no steps. Closes at 21:00."),
}
def m(id, name, fee, hours, power, loud, dance, style, text): return dict(id=id, part="music", name=name, fee=fee, head=0, hours=hours, power=power, place="either", loud=loud, dance=dance, style=style, text=text)
def s(id, name, head, hours, place, vegan, nutfree, glutenfree, hot, seated, text): return dict(id=id, part="supper", name=name, fee=0, head=head, hours=hours, power=False, place=place, vegan=vegan, nutfree=nutfree, glutenfree=glutenfree, hot=hot, seated=seated, text=text)
def g(id, name, fee, hours, place, lo, hi, power, quiet, text): return dict(id=id, part="games", name=name, fee=fee, head=0, hours=hours, power=power, place=place, lo=lo, hi=hi, quiet=quiet, text=text)
ITEMS = [
 m("M1", "The Tin Larks", 480, 2, True, True, True, "folk", "ceilidh band with a caller, loud, everybody dances"),
 m("M2", "Dora Finch", 180, 1, False, False, False, "classical", "solo harp, quiet, nothing to dance to"),
 m("M3", "Blue Kettle Trio", 420, 2, True, False, False, "jazz", "soft jazz with piano, quiet, for listening"),
 m("M4", "Night Bus", 650, 2, True, True, True, "pop", "five-piece party band, loud, chart songs to dance to"),
 m("M5", "Two Left Boots", 260, 2, False, False, True, "folk", "fiddle and squeezebox, not loud, simple country dances"),
 m("M6", "DJ Marrow", 300, 2, True, True, True, "pop", "disco with lights, loud, for dancing"),
 m("M7", "The Quarter Strings", 390, 1, False, False, False, "classical", "string quartet, quiet, for listening"),
 m("M8", "Brass Tacks", 520, 1, False, True, True, "jazz", "eight-piece street brass, loud, New Orleans tunes to dance to"),
 m("M9", "Ivo and Pearl", 220, 1, False, False, False, "folk", "two voices and a guitar, quiet, for listening"),
 m("M10", "Velvet Hour", 560, 2, True, False, True, "jazz", "swing singer with band, not loud, slow dances"),
 m("M11", "Kitchen Table Choir", 150, 1, False, False, False, "folk", "twelve singers, quiet, for listening"),
 m("M12", "Marimba Street", 340, 2, False, True, True, "folk", "marimbas and drums, loud, for dancing"),
 s("S1", "Hob and Ladle", 14, 2, "either", True, True, False, True, True, "three hot stews at the table, one vegan, no nuts, bread has gluten"),
 s("S2", "The Smoke Cart", 11, 2, "YARD", False, True, True, True, False, "barbecue eaten standing, meat only, no nuts, no gluten; the grill must be in the open air"),
 s("S3", "Fold and Crumb", 9, 1, "either", True, False, False, False, False, "cold pies and salads eaten standing, vegan ones too; the pesto has nuts, the pastry gluten"),
 s("S4", "Saffron Lane", 19, 2, "INDOORS", True, True, True, True, True, "hot curries at the table, half of them vegan, no nuts, no gluten; needs a room indoors"),
 s("S5", "Long Table Suppers", 27, 2, "INDOORS", True, True, True, True, True, "three hot courses at the table, vegan menu too, no nuts, no gluten; needs a room indoors"),
 s("S6", "Pizza from the Van", 10, 1, "YARD", True, True, False, True, False, "hot pizza eaten standing, vegan ones too, no nuts, has gluten; the van stays in the open air"),
 s("S7", "Cheese and Quince", 12, 1, "either", False, False, True, False, False, "cold boards of cheese and ham eaten standing, nothing vegan, has nuts, no gluten"),
 s("S8", "Rice Boat", 13, 1, "either", True, False, True, True, False, "hot rice bowls eaten standing, vegan ones too, peanut sauce, no gluten"),
 s("S9", "Garden Gate", 16, 1, "either", True, True, True, False, True, "cold platters at the table, all vegan, no nuts, no gluten"),
 s("S10", "Roast and Co", 22, 2, "INDOORS", False, True, False, True, True, "carved hot roast at the table, nothing vegan, no nuts, gravy has gluten; needs a room indoors"),
 g("G1", "Owl and Mouse", 160, 1, "INDOORS", 3, 7, False, True, "puppet theatre for ages 3 to 7, quiet; needs a room indoors"),
 g("G2", "Lantern Workshop", 210, 2, "either", 5, 12, False, True, "making paper lanterns, ages 5 to 12, quiet"),
 g("G3", "Bounce Barn", 240, 2, "INDOORS", 4, 11, True, False, "bouncy castle, ages 4 to 11, noisy, needs a socket and a room indoors"),
 g("G4", "Trail of the Miller's Cat", 120, 1, "YARD", 6, 12, False, True, "treasure trail in the open air, ages 6 to 12, quiet"),
 g("G5", "Circus Hour", 280, 1, "either", 7, 15, False, False, "juggling and plate spinning to try, ages 7 to 15, noisy"),
 g("G6", "Mr Pockets", 190, 1, "either", 4, 10, False, True, "magician at close quarters, ages 4 to 10, quiet"),
 g("G7", "Robot Bench", 330, 2, "INDOORS", 9, 15, True, True, "building small robots, ages 9 to 15, quiet, needs sockets and a room indoors"),
 g("G8", "Giant Games", 90, 2, "YARD", 5, 15, False, False, "skittles and hoops on the grass, ages 5 to 15, noisy, open air only"),
 g("G9", "Story Corner", 80, 1, "either", 3, 9, False, True, "a storyteller, ages 3 to 9, quiet"),
 g("G10", "Shadow Screen", 150, 1, "INDOORS", 6, 14, True, True, "making shadow plays, ages 6 to 14, quiet, needs a socket and a room indoors"),
]
PARTS = ["music", "supper", "games"]
def by_id(items=ITEMS): return {i["id"]: i for i in items}
def cost(i, guests): return i["fee"] + i["head"] * guests
def facts(i):
    if i["part"] == "music": return f"{i['style']}, {'loud' if i['loud'] else 'not loud'}, {'for dancing' if i['dance'] else 'for listening'}"
    if i["part"] == "supper": return f"{'hot' if i['hot'] else 'cold'}, {'sitting at tables' if i['seated'] else 'standing'}, {'has vegan dishes' if i['vegan'] else 'nothing vegan'}, {'no nuts' if i['nutfree'] else 'has nuts'}, {'no gluten' if i['glutenfree'] else 'has gluten'}"
    return f"ages {i['lo']} to {i['hi']}, {'quiet' if i['quiet'] else 'noisy'}"
def rooms_for(i, party): return [r for r in ROOMS if any(not alone(i, r, t, party) for t in range(party["opens"], party["ends"]))]
def line(i, party):
    """One entry as every version reads it: code has already looked which rooms can take it with this many guests."""
    rooms = rooms_for(i, party)
    return f"{i['id']} {i['name']} ({i['text'].split(';')[0]}): {facts(i)}; {i['hours']} hour{'s' if i['hours'] > 1 else ''}; £{cost(i, party['guests'])}; " + (f"in {' or '.join(rooms)}" if rooms else "in no room")
def alone(i, room, start, party):
    """What is wrong with one placement by itself, in words. party: guests, opens, ends, budget."""
    r, end, out = ROOMS[room], start + i["hours"], []
    if start < party["opens"] or end > party["ends"]: out.append(f"{i['name']} would run from {start}:00 to {end}:00, and the party is from {party['opens']}:00 to {party['ends']}:00")
    if end > r["closes"]: out.append(f"{room} closes at {r['closes']}:00, and {i['name']} would end at {end}:00")
    if party["guests"] > r["guests"]: out.append(f"{room} holds {r['guests']} guests, and {party['guests']} are coming")
    if i["power"] and not r["power"]: out.append(f"{i['name']} needs a socket, and {room} has none")
    if i["place"] == "INDOORS" and not r["indoors"] or i["place"] == "YARD" and room != "YARD": out.append(f"{i['name']} can't be in {room}")
    return out
def together(plan, party, items):
    """plan: part -> (id, room, start). What is wrong between parts: one room at one time, one budget."""
    out, ids = [], by_id(items)
    for (p, a), (q, b) in itertools.combinations(plan.items(), 2):
        ia, ib = ids[a[0]], ids[b[0]]
        if a[1] == b[1] and a[2] < b[2] + ib["hours"] and b[2] < a[2] + ia["hours"]:
            out.append(f"{ia['name']} ({p}) and {ib['name']} ({q}) are both in {a[1]}: {a[2]}:00 to {a[2] + ia['hours']}:00 and {b[2]}:00 to {b[2] + ib['hours']}:00")
    total = sum(cost(ids[v[0]], party["guests"]) for v in plan.values())
    if total > party["budget"]: out.append(f"together they cost £{total}, and the budget is £{party['budget']}")
    return out
def wish_ok(case, part, choice, items):
    """case['wishes'][part]: a list of (field, operator, value) over the item, the room, the start and the end."""
    i = by_id(items)[choice[0]]; r = ROOMS[choice[1]]
    facts = {**i, "room": choice[1], "indoors": r["indoors"], "stepfree": r["stepfree"], "start": choice[2], "end": choice[2] + i["hours"], "cost": cost(i, case["party"]["guests"])}
    ops = {"==": lambda a, b: a == b, "!=": lambda a, b: a != b, "<=": lambda a, b: a <= b, ">=": lambda a, b: a >= b, "in": lambda a, b: a in b}
    return [w for w in case["wishes"].get(part, []) if not ops[w[1]](facts[w[0]], w[2])]
def solutions(case, items=ITEMS, limit=10**9):
    party, opts = case["party"], []
    for p in case["parts"]:
        opts.append([(p, (i["id"], r, t)) for i in items if i["part"] == p for r in ROOMS for t in range(party["opens"], party["ends"])
                     if not alone(i, r, t, party) and not wish_ok(case, p, (i["id"], r, t), items)])
    n = 0
    for combo in itertools.product(*opts):
        if not together(dict(combo), party, items) and order_ok(case, dict(combo), items):
            n += 1
            if n >= limit: break
    return n
def order_ok(case, plan, items):
    """case['order']: pairs (a, b): a has ended before b starts."""
    ids = by_id(items)
    return all(plan[a][2] + ids[plan[a][0]]["hours"] <= plan[b][2] for a, b in case.get("order", []) if a in plan and b in plan)
