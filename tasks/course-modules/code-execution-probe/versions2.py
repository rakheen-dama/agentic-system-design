import json, re, time, urllib.request, sys
from world import *
from box import run as run_box
DEFS = [  # name, args, returns, doc: the one definition behind the stubs, the plain tools and the bridge
 ("list_deliveries", {"first_day": "str", "last_day": "str"}, "list[dict]",
  'All deliveries from first_day to last_day, both YYYY-MM-DD. Each is {"id": 5001, "day": "2027-03-02", "round": "A", "customer": "C-214", "week": 1, "due": "10:30", "minutes_late": -9, "late": False}. "week" is 1 to 4. "minutes_late" is below 0 for an early box, and None if the box never came.'),
 ("get_customer", {"customer": "str"}, "dict",
  'One customer: {"id": "C-214", "name": "Ada Quill", "village": "Stile End", "box": "small" | "medium" | "large", "since": "2025-10-04", "note": "free text"}.'),
 ("give_credit", {"customer": "str", "pounds": "float"}, "str",
  "Puts a credit on a customer's account. Only when Ines asks for credits."),
]
STUBS = "".join(f'def {n}({", ".join(f"{a}: {t}" for a, t in args.items())}) -> {ret}:\n    """{doc}"""\n    return call_tool("{n}", {{{", ".join(f"{chr(34)}{a}{chr(34)}: {a}" for a in args)}}})\n\n' for n, args, ret, doc in DEFS)
SHOWN = "".join(f'def {n}({", ".join(f"{a}: {t}" for a, t in args.items())}) -> {ret}:\n    """{doc}"""\n\n' for n, args, ret, doc in DEFS)
INTRO = """You work for Ines, who runs the office of Pennybrook Veg Boxes. Today is Wednesday 31 March 2027. The van drives four rounds: A on Tuesdays, B on Wednesdays, C on Thursdays, D on Fridays. Every customer gets one box a week, on the same round. March had four weeks: 2 to 5, 9 to 12, 16 to 19 and 23 to 26 March.
A box is late if it came after it was due, by 1 minute or more. A box that never came isn't late.
"""
MODULE = INTRO + """
Answer Ines by writing one short Python program that finds the answer and prints it. Ines reads what it prints, and nothing else. These functions are there already:

""" + SHOWN + """Rules:
- Start with one comment that says in plain words what the program counts or lists.
- Write plain statements from top to bottom, 5 to 20 lines. No functions of your own.
- "late" already says whether a box counts as late. Leave out rows where "minutes_late" is None before you compare or add, unless Ines asks about boxes that never came.
- If the question is about customers over several weeks, first collect each customer's rows in a dict, then decide customer by customer.
- If Ines asks for credits, call give_credit(...) once for each customer who should get one: printing alone gives nothing.
- Print one line for each customer or box that counts, with its id and the value that decided. Print "None." if there is none. Never print all records.
- Only the standard library. No files, no network.

Example 1. Ines: Which large boxes went to Hob's Lea in the second week?
```python
# Lists the deliveries of 9 to 12 March to customers in Hob's Lea who have a large box.
found = 0
for d in list_deliveries("2027-03-09", "2027-03-12"):
    c = get_customer(d["customer"])
    if c["village"] == "Hob's Lea" and c["box"] == "large":
        found += 1
        print(d["id"], d["day"], c["id"], c["name"])
print(found, "boxes." if found else "None.")
```

Example 2. Ines: Which customers with a large box got it more than 10 minutes early at least twice?
```python
# Lists the customers with a large box who have two or more deliveries that were over 10 minutes early.
rows = {}
for d in list_deliveries("2027-03-02", "2027-03-26"):
    rows.setdefault(d["customer"], []).append(d)
found = 0
for customer, ds in rows.items():
    early = [d for d in ds if d["minutes_late"] is not None and d["minutes_late"] < -10]
    c = get_customer(customer)
    if len(early) >= 2 and c["box"] == "large":
        found += 1
        print(c["id"], c["name"], len(early), "times")
print(found, "customers." if found else "None.")
```

Reply with the program in one ```python block, and nothing else."""
def day_ok(s):
    try: return dt.date.fromisoformat(s)
    except Exception: return None
class Desk:
    """The one door: the same for a tool call and for a program's request."""
    def __init__(s): s.credits, s.rows, s.log = [], 0, []
    def call(s, name, a):
        try: r = s._call(name, a if isinstance(a, dict) else {})
        except Exception as e: r = {"refused": f"bad arguments: {type(e).__name__}"}
        s.log.append((name, a, "refused" in r)); return r
    def _call(s, name, a):
        if name == "list_deliveries":
            f, l = day_ok(a.get("first_day")), day_ok(a.get("last_day"))
            if not f or not l: return {"refused": "first_day and last_day must be YYYY-MM-DD"}
            rows = [d for d in deliveries if f.isoformat() <= d["day"] <= l.isoformat()]; s.rows += len(rows)
            return {"result": [dict(id=d["id"], day=d["day"], round=d["round"], customer=d["customer"], week=(int(d["day"][8:]) - 2) // 7 + 1, due=d["due"], minutes_late=late(d), late=is_late(d)) for d in rows]}
        if name == "get_customer":
            c = customers.get(a.get("customer"))
            return {"result": {k: v for k, v in c.items() if k != "left"}} if c else {"refused": f"there is no customer {str(a.get('customer'))[:20]}"}
        if name == "give_credit":
            c, p = customers.get(a.get("customer")), a.get("pounds")
            if not c: return {"refused": f"there is no customer {str(a.get('customer'))[:20]}"}
            if not isinstance(p, (int, float)) or not 0 < p <= 20: return {"refused": "a credit is more than 0 and at most 20 pounds"}
            if c["left"]: return {"refused": f"{c['id']} left on {c['left']}, there is no account to put a credit on"}
            s.credits.append((c["id"], p)); return {"result": f"credit of {p} pounds noted for {c['id']}"}
        return {"refused": f"there is no tool {str(name)[:30]}"}
def ask(messages, tools=None, think=False, n=900, temp=0, fmt=None):
    b = dict(model="qwen3.5:4b", stream=False, think=think, messages=messages, options=dict(num_ctx=8192, num_predict=n, temperature=temp))
    if tools: b["tools"] = tools
    t = time.time()
    for i in range(3):
        try:
            r = json.load(urllib.request.urlopen(urllib.request.Request("http://localhost:11434/api/chat", json.dumps(b).encode(), {"Content-Type": "application/json"}), timeout=170)); break
        except urllib.error.HTTPError as e:
            r = {"error": e.read().decode()[:200]}
            if "XML" in r["error"] or "pars" in r["error"]: break
            time.sleep(1)
    r["s"] = time.time() - t; return r
import os
def ask_haiku(messages, tools=None, think=False, n=900, temp=0, fmt=None):
    """The same request to claude-haiku-5-5. The key comes from ANT_API_KEY and is never printed; stops at SPENT + $0.10."""
    out, sysm = [], messages[0]["content"]
    for m in messages[1:]:
        if m["role"] == "tool":
            b = dict(type="tool_result", tool_use_id=m["id"], content=m["content"])
            if out and out[-1]["role"] == "user" and isinstance(out[-1]["content"], list): out[-1]["content"].append(b)
            else: out.append(dict(role="user", content=[b]))
        elif m.get("tool_calls"):
            out.append(dict(role="assistant", content=([dict(type="text", text=m["content"])] if m["content"] else []) + [dict(type="tool_use", id=c["id"], name=c["function"]["name"], input=c["function"]["arguments"]) for c in m["tool_calls"]]))
        else: out.append(dict(role=m["role"], content=m["content"]))
    b = dict(model="claude-haiku-5-5", max_tokens=n, system=sysm, messages=out, thinking=dict(type="disabled"))
    if tools: b["tools"] = [dict(name=t["function"]["name"], description=t["function"]["description"], input_schema=t["function"]["parameters"]) for t in tools]
    t0 = time.time(); r = None
    for i in range(3):
        try:
            r = json.load(urllib.request.urlopen(urllib.request.Request("https://api.anthropic.com/v1/messages", json.dumps(b).encode(), {"content-type": "application/json", "anthropic-version": "2023-06-01", "x-api-key": os.environ["ANT_API_KEY"]}), timeout=90)); break
        except urllib.error.HTTPError as e:
            if e.code not in (429, 500, 502, 503, 529): sys.exit(f"Claude answered {e.code}")
            time.sleep(3)
        except Exception as e: sys.exit(f"no answer: {type(e).__name__}")
    if not r: sys.exit("no answer after 3 tries")
    u = r["usage"]; global SPENT
    SPENT += (u["input_tokens"] * .1 + u["output_tokens"] * .5) / 1e6
    open(SPENT_FILE, "w").write(f"{SPENT:.6f}")
    if SPENT > .09: sys.exit("over $0.09 in all")
    calls = [dict(id=c["id"], function=dict(name=c["name"], arguments=c["input"])) for c in r["content"] if c["type"] == "tool_use"]
    msg = dict(content="".join(c["text"] for c in r["content"] if c["type"] == "text"))
    if calls: msg["tool_calls"] = calls
    return dict(message=msg, done_reason="length" if r["stop_reason"] == "max_tokens" else "stop", prompt_eval_count=u["input_tokens"], prompt_eval_cached_count=u.get("cache_read_input_tokens") or 0, eval_count=u["output_tokens"], s=time.time() - t0)
SPENT_FILE = "haiku-spent.txt"
SPENT = float(open(SPENT_FILE).read()) if os.path.exists(SPENT_FILE) else 0.0
if os.environ.get("PROBE_MODEL") == "haiku": ask = ask_haiku
class Use:
    def __init__(s): s.calls = s.inp = s.cached = s.out = 0; s.s = 0.0; s.max_in = 0
    def add(s, r):
        s.calls += 1; i = r.get("prompt_eval_count", 0); s.inp += i; s.max_in = max(s.max_in, i); s.cached += r.get("prompt_eval_cached_count", 0); s.out += r.get("eval_count", 0); s.s += r["s"]
    def d(s): return dict(calls=s.calls, inp=s.inp, cached=s.cached, out=s.out, secs=round(s.s, 1), max_in=s.max_in, usd=round(((s.inp - s.cached) * .1 + s.cached * .01 + s.out * .5) / 1e6, 6))
def program_of(text):
    """What stands in the first ``` block, closed or not; without a block, the whole reply. The interpreter judges it."""
    t = re.split(r"```[a-z]*[ ]*\n?", text)
    return (t[1] if len(t) > 1 and t[1].strip() else t[0]).strip() or None
def module(q, think=False, prompt=MODULE, attempts=3, n=900):
    u, msgs, tries = Use(), [dict(role="system", content=prompt), dict(role="user", content="Ines: " + q)], []
    for a in range(attempts):
        r = ask(msgs, think=think, n=n if not think else 5000); u.add(r)
        text = r.get("message", {}).get("content", ""); p = program_of(text) if r.get("done_reason") == "stop" else None
        desk = Desk()
        res = run_box(p, STUBS, desk.call, max_calls=500) if p else dict(kind="no program", printed="", error=r.get("error") or r.get("done_reason"), ms=0, calls=0)
        if res["kind"] == "calls": res["error"] = "it made more than 500 calls"
        if res["kind"] == "time": res["error"] = "it ran longer than 10 seconds"
        if res["kind"] == "died": res["error"] = "it used too much memory, or ended itself"
        if res["kind"] == "finished" and not res["printed"].strip(): res.update(kind="silent", error="it ended without printing anything")
        tries.append(dict(program=p or text[-300:], kind=res["kind"], error=res["error"], printed=res["printed"], ms=res["ms"], calls=res["calls"], rows=desk.rows, credits=desk.credits, think=len(r.get("message", {}).get("thinking") or "")))
        if res["kind"] == "finished": return dict(end="answer", text=res["printed"], credits=desk.credits, tries=tries, use=u.d())
        hint = "\nA refused call stops the program. If only that one should be left out, put the call in try: ... except Refused as e: print(customer, e)" if "Refused" in str(res["error"]) else ""
        msgs += [dict(role="assistant", content=text), dict(role="user", content=f"The program stopped: {res['error'] or res['kind']}{hint}\nNothing that it did counts. Write the whole program again, corrected, in one ```python block.")]
    return dict(end="gave up", text="", credits=[], tries=tries, use=u.d())
def loop(q, system, tools, handle, n=1200, steps=8):
    u, msgs, desk, log = Use(), [dict(role="system", content=system), dict(role="user", content="Ines: " + q)], Desk(), []
    for i in range(steps):
        r = ask(msgs, tools=tools, n=n); u.add(r); m = r.get("message")
        if m is None:
            log.append(("malformed", r.get("error"))); msgs.append(dict(role="user", content="That tool call could not be read. Call it again.")); continue
        if not m.get("tool_calls"): return dict(end="answer" if r.get("done_reason") == "stop" else "cut off", text=m["content"], credits=desk.credits, tries=log, use=u.d())
        msgs.append(dict(role="assistant", content=m["content"], tool_calls=m["tool_calls"]))
        for c in m["tool_calls"]:
            f = c["function"]; out = handle(desk, f["name"], f["arguments"]); log.append((f["name"], f["arguments"], out[:300]))
            msgs.append(dict(role="tool", tool_name=f["name"], content=out, id=c.get("id")))
    return dict(end="step cap", text="", credits=desk.credits, tries=log, use=u.d())
S_, N_, B_ = dict(type="string"), dict(type="number"), dict(type="boolean")
def tool(name, doc, props, req): return dict(type="function", function=dict(name=name, description=doc, parameters=dict(type="object", properties=props, required=req)))
# ── plain: the tools as they are, results into the context ─────────────────────────
PLAIN_TOOLS = [tool(n, doc, {a: (N_ if t == "float" else S_) for a, t in args.items()}, list(args)) for n, args, _, doc in DEFS]
def plain_handle(desk, name, a):
    r = desk.call(name, a)
    if "refused" in r: return "refused: " + r["refused"]
    v = r["result"]
    if name == "list_deliveries": return "id,day,round,customer,week,due,minutes_late,late\n" + "\n".join(",".join(str(x) if x is not None else "-" for x in d.values()) for d in v)
    return json.dumps(v)
PLAIN = INTRO + "\nAnswer Ines with the help of the tools. When you know the answer, give it in a short sentence, then one line for each customer or box that counts, with its id. Say \"None.\" if there is none.\n"
# ── the rival: tools with filters, counts and a cap on what they show ──────────────
RIVAL_TOOLS = [
 tool("find_deliveries", "Finds the deliveries that match all the filters you give; leave out the others. Shows at most 40, the latest boxes first, each with its minutes late and the customer's name, village, size of box and note, and always says how many match. With count_by it shows a table instead, one row for each value and a total: boxes that came, never came, late, percent late, average and longest delay.",
  dict(first_day=dict(type="string", description="YYYY-MM-DD"), last_day=dict(type="string", description="YYYY-MM-DD"), round=dict(type="string", enum=list("ABCD")), customer=dict(type="string", description="such as C-214"), village=S_, box=dict(type="string", enum=["small", "medium", "large"]),
       late_by_more_than=dict(type="integer", description="minutes: 0 for every late box, 30 for more than half an hour late"), never_came=dict(type="boolean", description="true: only boxes that never came"),
       customer_since=dict(type="string", description="only customers who joined on this day or later, YYYY-MM-DD"), note_contains=dict(type="string", description="only customers whose note holds this word"),
       count_by=dict(type="string", enum=["round", "day", "week", "customer", "village", "box"]), min_late_boxes=dict(type="integer", description="with count_by: only rows with at least so many late boxes")), []),
 tool("give_credit", "Puts a credit on the accounts of these customers. Only when Ines asks for credits.", dict(customers=dict(type="array", items=S_, description="such as C-214"), pounds=N_), ["customers", "pounds"]),
]
RIVAL = INTRO + """
Answer Ines with the help of the tools. Let the tool filter and count for you: give it every filter that the question names, and never count or add up rows yourself if count_by can do it. Check that the filters you gave say the same as the question.
When you know the answer, give it in a short sentence, then one line for each customer or box that counts, with its id and the value that decided. Say "None." if there is none. If the tools can't answer the question, say so, and don't guess.
"""
def rival_handle(desk, name, a):
    if name == "give_credit":
        out = []
        for c in a.get("customers") or []:
            r = desk.call("give_credit", {"customer": c, "pounds": a.get("pounds")}); out.append(r.get("result") or "refused: " + r["refused"])
        return "\n".join(out) or "refused: no customers"
    if name != "find_deliveries": return "refused: there is no tool " + name
    known = RIVAL_TOOLS[0]["function"]["parameters"]["properties"]
    bad = [k for k in a if k not in known]
    if bad: return f"refused: there is no filter {bad[0]}"
    a = {k: v for k, v in a.items() if v is not None and v != "" and v is not False}
    for k in ("first_day", "last_day", "customer_since"):
        if k in a and not day_ok(a[k]): return f"refused: {k} must be YYYY-MM-DD"
    try: mn = int(a["late_by_more_than"]) if "late_by_more_than" in a else None
    except ValueError: return "refused: late_by_more_than must be a number"
    rows = []
    for d in deliveries:
        c = customers[d["customer"]]
        if a.get("first_day", "") <= d["day"] <= a.get("last_day", "9") and all(d[k] == a[k] for k in ("round", "customer") if k in a) and all(c[k].lower() == str(a[k]).lower() for k in ("village", "box") if k in a) \
           and c["since"] >= a.get("customer_since", "") and str(a.get("note_contains", "")).lower() in c["note"].lower() and (not a.get("never_came") or d["arrived"] is None) and (mn is None or (d["arrived"] and late(d) > mn)): rows.append(d)
    if "count_by" in a:
        k = a["count_by"]; g = {}
        for d in rows:
            c = customers[d["customer"]]; g.setdefault("all" if k == "all" else f'{c["id"]} {c["name"]}' if k == "customer" else c[k] if k in ("village", "box") else (int(d["day"][8:]) - 2) // 7 + 1 if k == "week" else d.get(k), []).append(d)
        def line(key, ds):
            l = [late(d) for d in ds if is_late(d)]; came = sum(1 for d in ds if d["arrived"])
            return (len(l), f"{key} | {came} | {len(ds)-came} | {len(l)} | {100*len(l)/came if came else 0:.1f}% | {sum(l)/len(l) if l else 0:.1f} | {max(l, default=0)}")
        t = sorted((line(key, ds) for key, ds in g.items()), key=lambda x: -x[0])
        t = [x for x in t if x[0] >= int(a.get("min_late_boxes", 0))]
        return f"{len(t)} rows{', the first 40 shown' if len(t) > 40 else ''}, and a total\n{k} | boxes that came | never came | late | percent late | average delay of the late ones | longest delay\n" + "\n".join(x[1] for x in t[:40]) + "\n" + line("total of all matching deliveries", rows)[1]
    rows.sort(key=lambda d: -(late(d) if d["arrived"] else 999))
    return f"{len(rows)} deliveries match{', the 40 latest shown' if len(rows) > 40 else ''}\nid | day | round | due | minutes late | customer | village | box | note\n" + "\n".join(f'{d["id"]} | {d["day"]} | {d["round"]} | {d["due"]} | {late(d) if d["arrived"] else "never came"} | {d["customer"]} {customers[d["customer"]]["name"]} | {customers[d["customer"]]["village"]} | {customers[d["customer"]]["box"]} | {customers[d["customer"]]["note"]}' for d in rows[:40])
V = dict(module=module, think=lambda q: module(q, think=True), rival=lambda q: loop(q, RIVAL, RIVAL_TOOLS, rival_handle), plain=lambda q: loop(q, PLAIN, PLAIN_TOOLS, plain_handle))
