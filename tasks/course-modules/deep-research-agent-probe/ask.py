"""One request to a model. qwen3.5:4b on Ollama; with PROBE_MODEL=haiku the same request goes to Claude Haiku 5.5 through ask_haiku.py."""
import json, os, sys, time, urllib.error, urllib.request
HAIKU = os.environ.get("PROBE_MODEL") == "haiku"; NAME = "haiku" if HAIKU else "4b"
if HAIKU: import ask_haiku
def ask(messages, schema=None, n=500, tools=None):
    """-> dict(text, calls, inp, cached, out, secs, stop). Temperature 0 on the 4B, thinking off."""
    if HAIKU: return ask_haiku.call(messages, schema, n, tools)
    body = dict(model="qwen3.5:4b", stream=False, think=False, messages=messages, options=dict(num_ctx=32768, num_predict=n, temperature=0))
    if schema: body["format"] = schema
    if tools: body["tools"] = [dict(type="function", function=t) for t in tools]
    t = time.time()
    for i in range(3):
        try: r = json.load(urllib.request.urlopen(urllib.request.Request(os.environ.get("OLLAMA_URL", "http://localhost:11434") + "/api/chat", json.dumps(body).encode(), {"content-type": "application/json"}), timeout=170)); break
        except urllib.error.HTTPError as e:
            err = e.read().decode(errors="replace")[:200]
            if "XML syntax" in err: return dict(text="", calls=[], inp=0, cached=0, out=0, secs=time.time() - t, stop="garbled", error=err)
            time.sleep(1)
        except OSError as e: sys.exit(f"Ollama is away: {type(e).__name__}")
    else: sys.exit("Ollama failed three times")
    m = r["message"]
    return dict(text=m.get("content", ""), calls=[dict(name=c["function"]["name"], args=c["function"]["arguments"], id=c.get("id")) for c in m.get("tool_calls") or []], raw=m, inp=r.get("prompt_eval_count", 0), cached=r.get("prompt_eval_cached_count") or 0, out=r.get("eval_count", 0), secs=round(time.time() - t, 2), stop=r.get("done_reason"))
