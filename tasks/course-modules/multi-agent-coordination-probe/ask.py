"""One request to qwen3.5:4b on Ollama, answered as JSON by a schema."""
import json, os, sys, time, urllib.error, urllib.request
HAIKU = os.environ.get('PROBE_MODEL') == 'haiku'
if HAIKU: import ask_haiku
class Use:
    def __init__(s): s.calls = s.inp = s.cached = s.out = 0; s.secs = 0.0; s.path = 0.0
    def ask(s, messages, schema, n=500):
        body = dict(model="qwen3.5:4b", stream=False, think=False, messages=messages, format=schema, options=dict(num_ctx=16384, num_predict=n, temperature=0))
        t = time.time()
        for i in range(0 if HAIKU else 3):
            try: r = json.load(urllib.request.urlopen(urllib.request.Request(os.environ.get("OLLAMA_URL", "http://localhost:11434") + "/api/chat", json.dumps(body).encode(), {"content-type": "application/json"}), timeout=170)); break
            except urllib.error.HTTPError as e: time.sleep(1)
            except OSError as e: sys.exit(f"Ollama is away: {type(e).__name__}")
        else:
            if not HAIKU: sys.exit("Ollama failed three times")
            r = ask_haiku.call(messages, schema, n)
        secs = r.get("secs", time.time() - t)      # a saved reply of Claude's keeps the time that it took
        s.calls += 1; s.inp += r.get("prompt_eval_count", 0); s.cached += r.get("prompt_eval_cached_count") or 0; s.out += r.get("eval_count", 0); s.secs += secs
        text = r["message"]["content"]
        try: return json.loads(text), text, secs
        except ValueError: return None, text, secs
    def d(s): return dict(calls=s.calls, inp=s.inp, cached=s.cached, out=s.out, secs=round(s.secs, 1), path=round(s.path, 1), usd=round(((s.inp - s.cached) * .1 + s.cached * .01 + s.out * .5) / 1e6, 6))
