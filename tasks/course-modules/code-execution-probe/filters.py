"""One tool with ten filters over the same rows: the first probe's rival, with its table's columns put right (they count all deliveries of a row)."""
from door import *
S_ = dict(type="string")
PROPS = dict(first_day=dict(type="string", description="YYYY-MM-DD"), last_day=dict(type="string", description="YYYY-MM-DD"), round=dict(type="string", enum=list("ABCD")), customer=dict(type="string", description="such as C-214"), village=S_, box=dict(type="string", enum=["small", "medium", "large"]),
    late_by_more_than=dict(type="integer", minimum=0, description="minutes: 0 for every late box, 30 for more than half an hour late"), never_came=dict(type="boolean", description="true: only boxes that never came"),
    customer_since=dict(type="string", description="only customers who joined on this day or later, YYYY-MM-DD"), note_contains=dict(type="string", description="only customers whose note holds this word"),
    count_by=dict(type="string", enum=["round", "day", "week", "customer", "village", "box"]), min_late_boxes=dict(type="integer", description="with count_by: only rows with at least so many late boxes"))
FILTER_TOOL = dict(type="function", function=dict(name="find_deliveries", description="Finds the deliveries that match all the filters you give; leave out the others. Shows at most 40, the latest boxes first, each with its minutes late and the customer's name, village, size of box and note, and always says how many match. With count_by it shows a table instead, one row for each value and a total: deliveries that match, then of all deliveries of that row: boxes that came, never came, late, percent late, average and longest delay.",
    parameters=dict(type="object", properties=PROPS, required=[])))
def filter_handle(door, name, a):
    if name != "find_deliveries": return "refused: there is no such tool"
    if [k for k in a if k not in PROPS]: return "refused: there is no such filter"
    a = {k: v for k, v in a.items() if v is not None and v != "" and v is not False}
    for k in ("first_day", "last_day", "customer_since"):
        if k in a and not day_ok(a[k]): return f"refused: {k} must be YYYY-MM-DD"
    try: mn = int(a["late_by_more_than"]) if "late_by_more_than" in a else None
    except ValueError: return "refused: late_by_more_than must be a number"
    if mn is not None and mn < 0: return "refused: late_by_more_than must be 0 or more"
    every = []
    for d in deliveries:
        c = customers[d["customer"]]
        if a.get("first_day", "") <= d["day"] <= a.get("last_day", "9") and all(d[k] == a[k] for k in ("round", "customer") if k in a) and all(c[k].lower() == str(a[k]).lower() for k in ("village", "box") if k in a) \
           and c["since"] >= a.get("customer_since", "") and str(a.get("note_contains", "")).lower() in c["note"].lower(): every.append(d)
    hit = lambda d: (not a.get("never_came") or d["arrived"] is None) and (mn is None or (d["arrived"] and late(d) > mn))
    rows = [d for d in every if hit(d)]
    if "count_by" in a:
        k = a["count_by"]; g = {}
        for d in every:
            c = customers[d["customer"]]; g.setdefault(f'{c["id"]} {c["name"]}' if k == "customer" else c[k] if k in ("village", "box") else week(d) if k == "week" else d.get(k), []).append(d)
        def line(key, ds):
            l = [late(d) for d in ds if is_late(d)]; came = sum(1 for d in ds if d["arrived"]); n = sum(map(bool, map(hit, ds)))
            return n, len(l), f"{key} | {n} | {came} | {len(ds)-came} | {len(l)} | {100*len(l)/came if came else 0:.1f}% | {sum(l)/len(l) if l else 0:.1f} | {max(l, default=0)}"
        t = [x for x in sorted((line(key, ds) for key, ds in g.items()), key=lambda x: (-x[0], -x[1])) if x[0] and x[1] >= int(a.get("min_late_boxes", 0))]
        return f"{len(t)} rows{', the first 40 shown' if len(t) > 40 else ''}, and a total\n{k} | match | came | never came | late | percent late | average delay of the late ones | longest delay\n" + "\n".join(x[2] for x in t[:40]) + "\n" + line("total", every)[2]
    rows.sort(key=lambda d: -(late(d) if d["arrived"] else 999))
    return f"{len(rows)} deliveries match{', the 40 latest shown' if len(rows) > 40 else ''}\nid | day | round | due | minutes late | customer | village | box | note\n" + "\n".join(f'{d["id"]} | {d["day"]} | {d["round"]} | {d["due"]} | {late(d) if d["arrived"] else "never came"} | {d["customer"]} {customers[d["customer"]]["name"]} | {customers[d["customer"]]["village"]} | {customers[d["customer"]]["box"]} | {customers[d["customer"]]["note"]}' for d in rows[:40])
