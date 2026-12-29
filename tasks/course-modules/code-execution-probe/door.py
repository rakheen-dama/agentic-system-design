"""The two tools behind the one door, and the same rows as two tables for the rival."""
import base64, os, re, subprocess, tempfile
from world import *
DELIVERY = 'Each is {"id": 5001, "day": "2027-03-02", "round": "A", "customer": "C-214", "week": 1, "due": "10:30", "minutes_late": -9, "late": False}. "week" is 1 to 4. "minutes_late" is 25 for a box that came 25 minutes late, -9 for one that came 9 minutes early, and None if the box never came.'
DEFS = [("list_deliveries", {"first_day": "str", "last_day": "str"}, "list[dict]", "The van's app: all deliveries from first_day to last_day, both YYYY-MM-DD, in the order of the stops. " + DELIVERY),
        ("get_customer", {"customer": "str"}, "dict", 'The customers\' book: one customer, {"id": "C-214", "name": "Ada Quill", "village": "Stile End", "box": "small" | "medium" | "large", "since": "2025-10-04", "note": "free text, such as an allergy"}.')]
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
            if not f or not l: return {"refused": "first_day and last_day must be YYYY-MM-DD, such as 2027-03-02"}
            rows = [d for d in deliveries if f.isoformat() <= d["day"] <= l.isoformat()]; s.read |= {d["id"] for d in rows}
            return {"result": [row(d) for d in rows]}
        if name == "get_customer":
            if not re.fullmatch(r"C-\d{3}", str(a.get("customer"))): return {"refused": "customer must be an id such as C-214"}
            c = customers.get(a["customer"])
            if not c: return {"refused": "there is no customer with this id"}
            s.people.add(c["id"]); return {"result": c}
        return {"refused": "there is no such tool"}
TABLES = """deliveries(id int, day date, round varchar, customer varchar, week int, due time, minutes_late int, late boolean)
    One row for each delivery; ordered by id they are in the order of the stops. "round" is 'A' to 'D', "customer" an id such as 'C-214', "week" 1 to 4. "minutes_late" is 25 for a box that came 25 minutes late, -9 for one that came 9 minutes early, and NULL if the box never came.
customers(id varchar, name varchar, village varchar, box varchar, since date, note varchar)
    One row for each customer. "id" is such as 'C-214', "box" 'small', 'medium' or 'large', "since" the day on which they joined, "note" free text, such as an allergy."""
DB = []
def query(sql):
    """One read-only SELECT over a copy of both systems' rows, in H2: (table as text, None) or (None, error). At most 40 rows shown, all counted."""
    if not DB:
        q = lambda v: "null" if v is None else str(v) if isinstance(v, (bool, int)) else "'" + v.replace("'", "''") + "'"
        path = tempfile.mkdtemp() + "/rows.sql"
        open(path, "w").write("create table customers(id varchar primary key, name varchar, village varchar, box varchar, since date, note varchar);\ncreate table deliveries(id int primary key, day date, round varchar, customer varchar references customers, week int, due time, minutes_late int, late boolean);\n"
            + "".join(f"insert into {t} values ({', '.join(map(q, r.values()))});\n" for t, rs in (("customers", customers.values()), ("deliveries", map(row, deliveries))) for r in rs))
        DB.append(subprocess.Popen(["java", "-cp", os.environ.get("H2_JAR", "h2.jar"), "H2Query.java", path], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True))
    DB[0].stdin.write(base64.b64encode(sql.encode()).decode() + "\n"); DB[0].stdin.flush()
    kind, text = base64.b64decode(DB[0].stdout.readline()).decode().split("\n", 1)
    return (text, None) if kind == "ok" else (None, text)
