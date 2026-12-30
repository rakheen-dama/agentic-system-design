"""Five versions of the same assistant. MODULE: a program in the container. SQL: one query, its rows printed by code. SQLTOOL: the same query as a
tool, and the model writes the answer. FILTER: one tool with ten filters. PLAIN: the two tools as they are."""
import json, re, sys
sys.dont_write_bytecode = True
from ask import Use
from door import *
from box import run as run_box
F = "```"
FACTS = """You work for Ines, who runs the office of Pennybrook Veg Boxes. Today is Wednesday 31 March 2027. The van drives four rounds: A on Tuesdays, B on Wednesdays, C on Thursdays, D on Fridays. Every customer gets one box a week, on the same round. March had four weeks: 2 to 5, 9 to 12, 16 to 19 and 23 to 26 March.
A box is late if it came after it was due, by 1 minute or more. A box that never came isn't late. "Which boxes" asks for the ids of deliveries. Look at the whole month, unless Ines names a day, a week or a round.
"""
CANT = """First check that {what} hold what the question asks about. If they don't, reply with one line that starts with "Can't tell:" and names what is missing. Don't put something else in its place."""
CANT_EXAMPLE = """Ines: Which boxes had the wrong vegetables in them?
Can't tell: nothing here says what was in a box.
"""
FIELDS = """The first line is a comment "Fields:" that names, for each thing the question asks about, the field that holds it, or the number that Ines gives. If a thing has neither, the next line starts with "Can't tell:" and names what is missing, and there is no {what}. Don't put another field in its place."""
FIELDS_EXAMPLE = """Which boxes had the wrong vegetables in them?
{mark} Fields: wrong vegetables = no field
Can't tell: nothing here says what was in a box.
"""
MODULE = FACTS + """
Answer Ines by writing one short Python program that finds the answer and prints it. Ines reads what it prints, and nothing else. These functions are there already:

""" + SHOWN + """
Rules:
- """ + FIELDS.format(what="program") + """
- The second line is a comment that says in plain words what the program counts or lists. Write no other comments.
- Write plain statements from top to bottom, 5 to 20 lines. No functions of your own.
- Call list_deliveries once, for the whole month, and pick days and weeks by "day" and "week".
- "late" already says whether a box counts as late. Leave out rows where "minutes_late" is None before you compare or add, unless Ines asks about boxes that never came.
- If the question is about customers over several weeks, first collect each customer's rows in a dict, then decide customer by customer.
- Print one line for each customer or box that counts, with its id, a customer also with the name, and the value that decided. Print "None." if there is none. Never print all records.
- Only the standard library. No files, no network.

Example 1. Ines: Which large boxes came late to Hob's Lea?
```python
# Fields: large = box, late = late, Hob's Lea = village
# Lists the late deliveries to customers in Hob's Lea who have a large box.
found = 0
for d in list_deliveries("2027-03-02", "2027-03-26"):
    c = get_customer(d["customer"])
    if d["late"] and c["village"] == "Hob's Lea" and c["box"] == "large":
        found += 1
        print(d["id"], d["day"], c["id"], c["name"], d["minutes_late"], "minutes late")
print(found, "boxes." if found else "None.")
```

Example 2. Ines: Which customers with a large box got it more than 10 minutes late at least twice?
```python
# Fields: large = box, more than 10 minutes late = minutes_late
# Lists the customers with a large box who have two or more deliveries that were over 10 minutes late.
rows = {}
for d in list_deliveries("2027-03-02", "2027-03-26"):
    rows.setdefault(d["customer"], []).append(d)
found = 0
for customer, ds in rows.items():
    late = [d for d in ds if d["late"] and d["minutes_late"] > 10]
    c = get_customer(customer)
    if len(late) >= 2 and c["box"] == "large":
        found += 1
        print(c["id"], c["name"], len(late), "times")
print(found, "customers." if found else "None.")
```

Example 3. Ines: """ + FIELDS_EXAMPLE.format(mark="#") + """
Reply with the program in one ```python block, or with the "Can't tell:" line, and nothing else."""
SQL = FACTS + """
Answer Ines by writing one SELECT statement for PostgreSQL that finds the answer. Ines reads the rows that it returns, and nothing else. These tables are there:

""" + TABLES + """

Rules:
- """ + FIELDS.format(what="query") + """
- The second line is a comment that says in plain words what the query counts or lists. Write no other comments.
- One statement. WITH and window functions are allowed.
- "late" already says whether a box counts as late. Leave out rows where "minutes_late" is NULL before you compare or add, unless Ines asks about boxes that never came.
- If the question is about customers over several weeks, group by customer and look at each week with COUNT(*) FILTER (WHERE d.week = 2 AND d.late), or join a customer's weeks.
- Return one row for each customer or box that counts, with its id, a customer also with the name, and the value that decided. Never return all records.

Example 1. Ines: Which large boxes came late to Hob's Lea?
```sql
-- Fields: large = box, late = late, Hob's Lea = village
-- Lists the late deliveries to customers in Hob's Lea who have a large box.
SELECT d.id, d.day, c.id AS customer, c.name, d.minutes_late
FROM deliveries d JOIN customers c ON c.id = d.customer
WHERE d.late AND c.village = 'Hob''s Lea' AND c.box = 'large';
```

Example 2. Ines: Which customers with a large box got it more than 10 minutes late at least twice?
```sql
-- Fields: large = box, more than 10 minutes late = minutes_late
-- Lists the customers with a large box who have two or more deliveries that were over 10 minutes late.
SELECT c.id, c.name, COUNT(*) AS times_late
FROM deliveries d JOIN customers c ON c.id = d.customer
WHERE d.minutes_late > 10 AND c.box = 'large'
GROUP BY c.id, c.name
HAVING COUNT(*) >= 2;
```

Example 3. Ines: """ + FIELDS_EXAMPLE.format(mark="--") + """
Reply with the query in one ```sql block, or with the "Can't tell:" line, and nothing else."""
a, b = SQL.index("Answer Ines"), SQL.index("These tables")
ANSWER = "When you know the answer, give it in a short sentence, then one line for each customer or box that counts, with its id and the value that decided. If nothing matches, tell her so. "
SQLTOOL = SQL[:a] + "Answer Ines with the help of the tool query. It runs one SELECT statement for PostgreSQL and returns at most 40 rows, and says how many there are. Let the query count, add and compare for you. " + SQL[b:SQL.index("- Return one row")].replace("- The second line is a comment that says in plain words what the query counts or lists. Write no other comments.\n", "").replace("- " + FIELDS.format(what="query") + "\n", "") + "\n" + re.sub(r"-- Fields:.*\n", "", SQL[SQL.index("Example 1"):SQL.index("Example 3")]) + ANSWER + CANT.format(what="the tables") + " For example, " + CANT_EXAMPLE
FILTER = FACTS + "\nAnswer Ines with the help of the tool. Let it filter and count for you: give it every filter that the question names, and never count or add up rows yourself if count_by can do it. Check that the filters you gave say the same as the question.\n" + ANSWER + CANT.format(what="the tool's answers") + " For example, " + CANT_EXAMPLE
PLAIN = FACTS + "\nAnswer Ines with the help of the tools. " + ANSWER + CANT.format(what="the tools' answers") + " For example, " + CANT_EXAMPLE
KINDS = {"NameError": "there is no such name", "UnboundLocalError": "the name has no value yet", "KeyError": "there is no such key; the number 1 and the text '1' are two keys", "IndexError": "the list is shorter than that", "AttributeError": "this kind of value has no such attribute",
         "TypeError": "the kinds of the values don't fit together, such as a number where text is needed, or None", "ValueError": "a value can't be used here", "ZeroDivisionError": "it divided by zero", "StatisticsError": "there were no values",
         "SyntaxError": "this isn't Python", "IndentationError": "the indentation is wrong", "ImportError": "it can't be imported", "ModuleNotFoundError": "only the standard library is there", "OSError": "no files and no network", "URLError": "no files and no network", "SystemExit": "it ended itself with an error"}
def block(text):
    t = re.split(r"```[a-z]*[ ]*\n?", text)
    return (t[1] if len(t) > 1 and t[1].strip() else t[0]).strip() or None
def reason(res, program, door):
    """Why it stopped, in our words, with nothing of the program's but its own line."""
    if res["kind"] != "failed": return {"calls": "it made more than 500 calls", "time": "it ran longer than 10 seconds", "line": "it printed too much", "silent": "it ended without printing anything"}.get(res["kind"], "it used too much memory, or ended itself")
    lines, n, kind = program.split("\n"), res["line"], res["error"]
    where = f" (line {n} of the program: {lines[n - 1].strip()[:200]})" if isinstance(n, int) and 0 < n <= len(lines) else ""
    if kind == "Refused" and door.refused: return f"Refused: {door.refused[-1]}{where}"
    return (f"{kind}: {KINDS[kind]}" if kind in KINDS else "an error of its own") + where
def run_program(p):
    door = Door(); res = run_box(p, FUNCTIONS, door.call, max_calls=500)
    if res["kind"] == "finished" and not res["printed"].strip(): res["kind"] = "silent"
    ok = res["kind"] == "finished"
    return dict(program=p, printed=res["printed"][:4000], error=None if ok else reason(res, p, door), ms=res["ms"], calls=door.calls, read=len(door.read), people=len(door.people), refused=door.refused)
def run_query(p):
    t, e = query(p); return dict(program=p, printed=(t or "")[:4000], error=e)
def writer(system, run, lang, noun, q, tries=3):
    u, msgs, log = Use(), [dict(role="system", content=system), dict(role="user", content="Ines: " + q)], []
    for _ in range(tries):
        r = u.ask(msgs); text = r.get("message", {}).get("content", "")
        cant = re.search(r"^[-# ]*(Can't tell:.*)", text, re.M)
        if cant: return dict(end="answer", text=cant[1], reply=text, tries=log, use=u.d())
        p = block(text) if r.get("done_reason") == "stop" else None
        t = run(p) if p else dict(program=text[-300:], printed="", error="the reply had no complete " + noun); log.append(t)
        if not t["error"]: return dict(end="answer", text=t["printed"], tries=log, use=u.d())
        if len(log) > 1 and log[-2]["program"] == t["program"]: break          # the same again: a third time won't help
        msgs += [dict(role="assistant", content=text), dict(role="user", content=f"The {noun} stopped: {t['error']}\nInes saw nothing of it. Write the whole {noun} again, corrected, in one {F}{lang} block.")]
    return dict(end="gave up", text="", tries=log, use=u.d())
def loop(system, tools, handle, q, n=1200, steps=8):
    u, msgs, door, log = Use(), [dict(role="system", content=system), dict(role="user", content="Ines: " + q)], Door(), []
    for _ in range(steps):
        r = u.ask(msgs, tools, n); m = r.get("message")
        if m is None: log.append(("garbled", "", "")); msgs.append(dict(role="user", content="That tool call could not be read. Call it again.")); continue
        if not m.get("tool_calls"): return dict(end="answer" if r["done_reason"] == "stop" else "cut off", text=m["content"], tries=log, use=u.d())
        msgs.append(dict(role="assistant", content=m["content"], tool_calls=m["tool_calls"]))
        for c in m["tool_calls"]:
            f = c["function"]; out = handle(door, f["name"], f["arguments"]); log.append((f["name"], f["arguments"], out[:300])); msgs.append(dict(role="tool", tool_name=f["name"], content=out, id=c.get("id")))
    return dict(end="step cap", text="", tries=log, use=u.d())
S_ = dict(type="string")
def tool(name, doc, props, req): return dict(type="function", function=dict(name=name, description=doc, parameters=dict(type="object", properties=props, required=req)))
def plain_handle(door, name, a):
    r = door.call(name, a)
    if "refused" in r: return "refused: " + r["refused"]
    if name == "list_deliveries": return "id,day,round,customer,week,due,minutes_late,late\n" + "\n".join(",".join("-" if x is None else str(x) for x in d.values()) for d in r["result"])
    return json.dumps(r["result"])
def sql_handle(door, name, a):
    if name != "query": return "refused: there is no such tool"
    t, e = query(str(a.get("sql"))); return t or "error: " + e
from filters import FILTER_TOOL, filter_handle
V = dict(module=lambda q: writer(MODULE, run_program, "python", "program", q), sql=lambda q: writer(SQL, run_query, "sql", "query", q),
         sqltool=lambda q: loop(SQLTOOL, [tool("query", "Runs one read-only SELECT statement over the tables deliveries and customers. Shows at most 40 rows and says how many there are.", dict(sql=S_), ["sql"])], sql_handle, q),
         filter=lambda q: loop(FILTER, [FILTER_TOOL], filter_handle, q), plain=lambda q: loop(PLAIN, [tool(n, doc, {a: S_ for a in args}, list(args)) for n, args, _, doc in DEFS], plain_handle, q))
