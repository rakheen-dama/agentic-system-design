"""The two tools behind the one door, and the same rows as two tables for the rival."""
import sqlite3
from world import *
DELIVERY = 'Each is {"id": 5001, "day": "2027-03-02", "round": "A", "customer": "C-214", "week": 1, "due": "10:30", "minutes_late": -9, "late": False}. "week" is 1 to 4. "minutes_late" is below 0 for an early box, and None if the box never came.'
DEFS = [("list_deliveries", {"first_day": "str", "last_day": "str"}, "list[dict]", "The van's app: all deliveries from first_day to last_day, both YYYY-MM-DD, in the order of the stops. " + DELIVERY),
        ("get_customer", {"customer": "str"}, "dict", 'The customers\' book: one customer, {"id": "C-214", "name": "Ada Quill", "village": "Stile End", "box": "small" | "medium" | "large", "since": "2025-10-04", "note": "free text"}.')]
head = lambda n, args, ret, doc: f'def {n}({", ".join(f"{a}: {t}" for a, t in args.items())}) -> {ret}:\n    """{doc}"""\n'
FUNCTIONS = "".join(head(*d) + f'    return call_tool("{d[0]}", {{{", ".join(f"{chr(34)}{a}{chr(34)}: {a}" for a in d[1])}}})\n\n' for d in DEFS)
SHOWN = "\n".join(head(*d) for d in DEFS)
week = lambda d: (int(d["day"][8:]) - 2) // 7 + 1
def row(d): return dict(id=d["id"], day=d["day"], round=d["round"], customer=d["customer"], week=week(d), due=d["due"], minutes_late=late(d), late=is_late(d))
def day_ok(s):
    try: return dt.date.fromisoformat(s)
    except Exception: return None
class Door:
    """The same for a tool call and for a program's request. A refusal never repeats what it was given."""
    def __init__(s): s.calls, s.read, s.people, s.refused = 0, set(), set(), []
    def call(s, name, a):
        s.calls += 1; a = a if isinstance(a, dict) else {}; r = s.answer(name, a)
        if "refused" in r: s.refused.append(r["refused"])
        return r
    def answer(s, name, a):
        if name == "list_deliveries":
            f, l = day_ok(a.get("first_day")), day_ok(a.get("last_day"))
            if not f or not l: return {"refused": "first_day and last_day must be days, such as 2027-03-02"}
            rows = [d for d in deliveries if f.isoformat() <= d["day"] <= l.isoformat()]; s.read |= {d["id"] for d in rows}
            return {"result": [row(d) for d in rows]}
        if name == "get_customer":
            c = customers.get(a["customer"]) if isinstance(a.get("customer"), str) else None
            if not c: return {"refused": "there is no customer with this id"}
            s.people.add(c["id"]); return {"result": c}
        return {"refused": "there is no such tool"}
TABLES = """deliveries(id, day, round, customer, week, due, minutes_late, late)
    One row for each delivery, in the order of the stops. "id" is a number, "day" a text such as '2027-03-02', "round" 'A' to 'D', "customer" such as 'C-214', "week" 1 to 4, "due" a text such as '10:30'. "minutes_late" is below 0 for an early box, and NULL if the box never came. "late" is 1 or 0.
customers(id, name, village, box, since, note)
    One row for each customer. "id" such as 'C-214', "box" 'small', 'medium' or 'large', "since" a text such as '2025-10-04', "note" free text."""
def query(sql):
    """One read-only statement over a copy of both systems' rows: (table as text, None) or (None, error). At most 40 rows shown, all counted."""
    db = sqlite3.connect(":memory:"); db.execute("create table deliveries(id integer, day, round, customer, week integer, due, minutes_late integer, late integer)"); db.execute("create table customers(id, name, village, box, since, note)")
    db.executemany("insert into deliveries values (:id,:day,:round,:customer,:week,:due,:minutes_late,:late)", map(row, deliveries)); db.executemany("insert into customers values (:id,:name,:village,:box,:since,:note)", customers.values())
    db.commit(); db.execute("pragma query_only=on"); steps = []; db.set_progress_handler(lambda: steps.append(1) or len(steps) > 2000, 10000)
    try:
        cur = db.execute(sql)
        if not cur.description: return None, "only a SELECT is allowed"
        rows = cur.fetchmany(10000)
    except sqlite3.Error as e: return None, str(e)
    except sqlite3.Warning as e: return None, str(e)
    if not rows: return "None: no row matches.", None
    cell = lambda v: "-" if v is None else f"{v:.2f}".rstrip("0").rstrip(".") if isinstance(v, float) else str(v)
    return " | ".join(c[0] for c in cur.description) + "\n" + "\n".join(" | ".join(map(cell, r)) for r in rows[:40]) + f"\n{len(rows)} row{'s' * (len(rows) != 1)}{', the first 40 shown' * (len(rows) > 40)}", None
