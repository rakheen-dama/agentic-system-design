"""The same requests to Claude Haiku 5.5. The key comes from ANTHROPIC_API_KEY and is never printed, nor anything that the provider or the HTTP library writes in an error.
Before each call its worst case is written to the ledger (raw/haiku/spent.txt), and the call isn't sent if that would pass LIMIT dollars in all. Every reply is saved by its request before anything else happens, so a second start pays for nothing twice."""
import fcntl, hashlib, json, os, sys, time, urllib.error, urllib.request
HERE = os.path.dirname(os.path.abspath(__file__)); OUT = os.environ.get("HAIKU_OUT", os.path.join(HERE, "raw", "haiku")); os.makedirs(OUT, exist_ok=True)
LIMIT, SPENT, REPLIES = min(0.43, float(os.environ.get("HAIKU_LIMIT", 0.05))), os.path.join(OUT, "spent.txt"), os.path.join(OUT, "replies.jsonl")
URL = os.environ.get("HAIKU_URL", "https://api.anthropic.com/v1/messages")
LOCK = open(os.path.join(OUT, "lock"), "w")      # one probe at a time: two would overwrite each other's ledger
try: fcntl.flock(LOCK, fcntl.LOCK_EX | fcntl.LOCK_NB)
except OSError: sys.exit("another probe on Claude is running")
SAVED = {r["key"]: r for r in map(json.loads, open(REPLIES))} if os.path.exists(REPLIES) else {}
def usd(inp, out): return (inp * .1 + out * .5) / 1e6      # $0.10 and $0.50 a million (platform.claude.com, 2026-12-31); cached tokens are counted at the full price
def spent(): return float(open(SPENT).read()) if os.path.exists(SPENT) else 0.0
def book(x):
    with open(SPENT + ".new", "w") as f: f.write(f"{x:.6f}"); f.flush(); os.fsync(f.fileno())
    os.replace(SPENT + ".new", SPENT)
def strict(s):
    """Claude wants additionalProperties: false on every object, and takes no limits (maxItems, minimum and so on)."""
    if isinstance(s, dict):
        out = {k: strict(v) for k, v in s.items() if k not in ("maxItems", "maxLength", "minItems", "minimum", "maximum") or isinstance(v, dict)}
        if out.get("type") == "object": out["additionalProperties"] = False
        return out
    return [strict(x) for x in s] if isinstance(s, list) else s
def claude(messages):
    """Our messages in Claude's form: a tool's answers go together into one user message."""
    out = []
    for m in messages:
        if m["role"] == "tool":
            b = dict(type="tool_result", tool_use_id=m["id"], content=m["content"])
            if out and out[-1]["role"] == "user" and isinstance(out[-1]["content"], list): out[-1]["content"].append(b)
            else: out.append(dict(role="user", content=[b]))
        elif m.get("calls"): out.append(dict(role="assistant", content=([dict(type="text", text=m["content"])] if m["content"].strip() else []) + [dict(type="tool_use", id=c["id"], name=c["name"], input=c["args"]) for c in m["calls"]]))
        elif out and out[-1]["role"] == "user" and m["role"] == "user" and isinstance(out[-1]["content"], list): out[-1]["content"].append(dict(type="text", text=m["content"]))
        else: out.append(dict(role=m["role"], content=m["content"]))
    return out
def call(messages, schema, n, tools=None):
    req = dict(model="claude-haiku-5-5", max_tokens=n, thinking=dict(type="disabled"), system=messages[0]["content"], messages=claude(messages[1:]))
    if schema: req["output_config"] = dict(format=dict(type="json_schema", schema=strict(schema)))
    if tools: req["tools"] = [dict(name=t["name"], description=t["description"], input_schema=strict(t["parameters"])) for t in tools]
    body = json.dumps(req); key = hashlib.sha256((body + os.environ.get("DRAW", "")).encode()).hexdigest()[:16]
    if key not in SAVED:
        before, worst = spent(), usd(len(body) / 1.5 + 600, n)          # 2.5 letters a token were measured; 1.5 errs high
        if before + worst > LIMIT: sys.exit(f"stopped before a call: ${before:.4f} spent, ${worst:.4f} could follow, the limit is ${LIMIT}")
        for i in range(5):
            book(before + worst); t = time.time()
            try:
                r = json.load(urllib.request.urlopen(urllib.request.Request(URL, body.encode(), {"content-type": "application/json", "anthropic-version": "2023-06-01", "x-api-key": os.environ["ANTHROPIC_API_KEY"].strip()}), timeout=90)); break
            except urllib.error.HTTPError as e: code = e.code
            except Exception as e: sys.exit(f"stopped, no answer: {type(e).__name__}. The call stays in the ledger at its worst case")
            if code not in (429, 529): sys.exit(f"stopped: Claude answered {code}. The call stays in the ledger at its worst case")
            book(before); time.sleep(float(os.environ.get("WAIT", 5)) * (i + 1))                 # turned away unread: nothing to pay
        else: sys.exit("stopped: Claude is busy. Run the same command again later")
        u = r["usage"]; inp = u["input_tokens"] + (u.get("cache_read_input_tokens") or 0) + (u.get("cache_creation_input_tokens") or 0)
        SAVED[key] = dict(key=key, text="".join(c.get("text", "") for c in r["content"] if c["type"] == "text"), calls=[dict(name=c["name"], args=c["input"], id=c["id"]) for c in r["content"] if c["type"] == "tool_use"], inp=inp, cached=0, out=u["output_tokens"], stop=r.get("stop_reason"), secs=round(time.time() - t, 2))
        with open(REPLIES, "a") as f: f.write(json.dumps(SAVED[key], ensure_ascii=False) + "\n"); f.flush(); os.fsync(f.fileno())
        book(before + usd(inp, u["output_tokens"]))
    return dict(SAVED[key])
