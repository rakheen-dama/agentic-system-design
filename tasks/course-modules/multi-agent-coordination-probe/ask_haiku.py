"""The same requests to Claude Haiku 5.5. The key comes from ANTHROPIC_API_KEY and is never printed, nor anything that the provider or the HTTP library writes in an error.
Before each call its worst case is written to the ledger, and the call isn't sent if that would pass LIMIT dollars in all. Every reply is saved by its request before anything else happens, so a second start pays for nothing twice."""
import hashlib, json, os, sys, time, urllib.error, urllib.request
HERE = os.path.dirname(os.path.abspath(__file__)); OUT = os.environ.get("HAIKU_OUT", os.path.join(HERE, "raw"))
LIMIT, SPENT, REPLIES = float(os.environ.get("HAIKU_LIMIT", 0.15)), os.path.join(OUT, "haiku-spent.txt"), os.path.join(OUT, "haiku-replies.jsonl")
URL = os.environ.get("HAIKU_URL", "https://api.anthropic.com/v1/messages")
SAVED = {r["key"]: r for r in map(json.loads, open(REPLIES))} if os.path.exists(REPLIES) else {}
def usd(inp, out): return (inp * .1 + out * .5) / 1e6      # platform.claude.com/docs/en/models/haiku-5-5/overview, 2026-12-31: $0.10 and $0.50 a million
def spent(): return float(open(SPENT).read()) if os.path.exists(SPENT) else 0.0
def book(x):
    with open(SPENT + ".new", "w") as f: f.write(f"{x:.6f}")
    os.replace(SPENT + ".new", SPENT)
def strict(s):
    """Claude wants additionalProperties: false on every object, and takes neither maxItems nor maxLength."""
    if isinstance(s, dict):
        out = {k: strict(v) for k, v in s.items() if k not in ("maxItems", "maxLength") or isinstance(v, dict)}
        if out.get("type") == "object": out["additionalProperties"] = False
        return out
    return [strict(x) for x in s] if isinstance(s, list) else s
def call(messages, schema, n):
    body = json.dumps(dict(model="claude-haiku-5-5", max_tokens=n, thinking=dict(type="disabled"), system=messages[0]["content"], messages=messages[1:], output_config=dict(format=dict(type="json_schema", schema=strict(schema)))))
    key = hashlib.sha256(body.encode()).hexdigest()[:16]
    if key not in SAVED:
        before, worst = spent(), usd(len(body) / 1.5, n)          # 2.5 letters a token were measured; 1.5 errs high
        if before + worst > LIMIT: sys.exit(f"stopped before a call: ${before:.4f} spent, ${worst:.4f} could follow, the limit is ${LIMIT}")
        for i in range(5):
            book(before + worst); t = time.time()
            try:
                r = json.load(urllib.request.urlopen(urllib.request.Request(URL, body.encode(), {"content-type": "application/json", "anthropic-version": "2023-06-01", "x-api-key": os.environ["ANTHROPIC_API_KEY"].strip()}), timeout=90)); break
            except urllib.error.HTTPError as e:
                code = e.code
            except Exception as e: sys.exit(f"stopped, no answer: {type(e).__name__}. The call stays in the ledger at its worst case")
            if code not in (429, 529): sys.exit(f"stopped: Claude answered {code}. The call stays in the ledger at its worst case")
            book(before); time.sleep(5 * (i + 1))                 # turned away unread: nothing to pay
        else: sys.exit("stopped: Claude is busy. Run the same command again later")
        u = r["usage"]; inp = u["input_tokens"] + (u.get("cache_read_input_tokens") or 0) + (u.get("cache_creation_input_tokens") or 0)
        SAVED[key] = dict(key=key, text="".join(c.get("text", "") for c in r["content"] if c["type"] == "text"), inp=inp, out=u["output_tokens"], stop=r.get("stop_reason"), secs=round(time.time() - t, 2))
        with open(REPLIES, "a") as f: f.write(json.dumps(SAVED[key], ensure_ascii=False) + "\n"); f.flush(); os.fsync(f.fileno())
        book(before + usd(inp, u["output_tokens"]))
    s = SAVED[key]; return dict(message=dict(content=s["text"]), prompt_eval_count=s["inp"], eval_count=s["out"], secs=s["secs"])
