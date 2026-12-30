"""One request to qwen3.5:4b on Ollama, or with PROBE_MODEL=haiku to Claude Haiku 5.5. The key is read from ANT_API_KEY and never printed,
nor is anything that a provider writes in an error. Haiku stops for good at LIMIT dollars in all (haiku-spent.txt)."""
import json, os, sys, time, urllib.error, urllib.request
MODEL, LIMIT, SPENT_FILE = os.environ.get("PROBE_MODEL", "4b"), 0.15, "haiku-spent.txt"
def post(url, body, headers, timeout):
    return json.load(urllib.request.urlopen(urllib.request.Request(url, json.dumps(body).encode(), {"content-type": "application/json", **headers}), timeout=timeout))
def ollama(messages, tools, n):
    body = dict(model="qwen3.5:4b", stream=False, think=False, messages=messages, options=dict(num_ctx=8192, num_predict=n, temperature=0))
    if tools: body["tools"] = tools
    for i in range(3):
        try: return post("http://localhost:11434/api/chat", body, {}, 170)
        except urllib.error.HTTPError as e:
            if "XML" in e.read().decode(): return {}                      # a garbled tool call: the caller tells the model
            time.sleep(1)
        except OSError as e: sys.exit(f"Ollama is away: {type(e).__name__}")
    sys.exit("Ollama failed three times")
def haiku(messages, tools, n):
    spent = float(open(SPENT_FILE).read()) if os.path.exists(SPENT_FILE) else 0.0
    if spent > LIMIT - 0.005: sys.exit(f"stopped: ${spent:.4f} of ${LIMIT} spent")
    out = []
    for m in messages[1:]:
        if m["role"] == "tool":
            b = dict(type="tool_result", tool_use_id=m["id"], content=m["content"])
            if out[-1]["role"] == "user": out[-1]["content"].append(b)
            else: out.append(dict(role="user", content=[b]))
        elif m.get("tool_calls"):
            out.append(dict(role="assistant", content=([dict(type="text", text=m["content"])] if m["content"] else []) + [dict(type="tool_use", id=c["id"], name=c["function"]["name"], input=c["function"]["arguments"]) for c in m["tool_calls"]]))
        else: out.append(dict(role=m["role"], content=[dict(type="text", text=m["content"] or "(empty)")]))
    body = dict(model="claude-haiku-5-5", max_tokens=n, system=messages[0]["content"], messages=out, thinking=dict(type="disabled"))
    if tools: body["tools"] = [dict(name=t["function"]["name"], description=t["function"]["description"], input_schema=t["function"]["parameters"]) for t in tools]
    for i in range(4):
        try: r = post("https://api.anthropic.com/v1/messages", body, {"anthropic-version": "2023-06-01", "x-api-key": os.environ["ANT_API_KEY"].strip()}, 90); break
        except urllib.error.HTTPError as e:
            if e.code not in (429, 500, 502, 503, 529): sys.exit(f"Claude answered {e.code}")
        except Exception as e: sys.exit(f"no answer: {type(e).__name__}")
        time.sleep(4 * (i + 1))
    else: sys.exit("Claude is busy: run the same command again later")
    u = r["usage"]; open(SPENT_FILE, "w").write(f"{spent + (u['input_tokens'] * .1 + u['output_tokens'] * .5) / 1e6:.6f}")
    msg = dict(content="".join(c["text"] for c in r["content"] if c["type"] == "text"))
    calls = [dict(id=c["id"], function=dict(name=c["name"], arguments=c["input"])) for c in r["content"] if c["type"] == "tool_use"]
    if calls: msg["tool_calls"] = calls
    return dict(message=msg, done_reason="length" if r["stop_reason"] == "max_tokens" else "stop", prompt_eval_count=u["input_tokens"], eval_count=u["output_tokens"])
class Use:
    def __init__(s): s.calls = s.inp = s.cached = s.out = 0; s.secs = 0.0
    def ask(s, messages, tools=None, n=900):
        t = time.time(); r = (haiku if MODEL == "haiku" else ollama)(messages, tools, n); s.secs += time.time() - t
        s.calls += 1; s.inp += r.get("prompt_eval_count", 0); s.cached += r.get("prompt_eval_cached_count") or 0; s.out += r.get("eval_count", 0)
        return r
    def d(s): return dict(calls=s.calls, inp=s.inp, cached=s.cached, out=s.out, secs=round(s.secs, 1), usd=round(((s.inp - s.cached) * .1 + s.cached * .01 + s.out * .5) / 1e6, 6))
