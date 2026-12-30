"""The same requests to Claude Haiku 5.5. The key comes from ANT_API_KEY and is never printed, nor anything that the provider writes in an error. Stops for good at LIMIT dollars in all."""
import json, os, sys, time, urllib.error, urllib.request
LIMIT, SPENT = 0.15, os.path.join(os.path.dirname(os.path.abspath(__file__)), "haiku-spent.txt")
def strict(s):
    """Claude wants additionalProperties: false on every object, and takes neither maxItems nor maxLength."""
    if isinstance(s, dict):
        out = {k: strict(v) for k, v in s.items() if k not in ("maxItems", "maxLength") or isinstance(v, dict)}
        if out.get("type") == "object": out["additionalProperties"] = False
        return out
    return [strict(x) for x in s] if isinstance(s, list) else s
def call(messages, schema, n):
    spent = float(open(SPENT).read()) if os.path.exists(SPENT) else 0.0
    if spent > LIMIT - 0.003: sys.exit(f"stopped: ${spent:.4f} of ${LIMIT} spent")
    body = dict(model="claude-haiku-5-5", max_tokens=n, thinking=dict(type="disabled"), system=messages[0]["content"], messages=messages[1:], output_config=dict(format=dict(type="json_schema", schema=strict(schema))))
    for i in range(5):
        try:
            req = urllib.request.Request("https://api.anthropic.com/v1/messages", json.dumps(body).encode(), {"content-type": "application/json", "anthropic-version": "2023-06-01", "x-api-key": os.environ["ANT_API_KEY"].strip()})
            r = json.load(urllib.request.urlopen(req, timeout=90)); break
        except urllib.error.HTTPError as e:
            if e.code not in (429, 500, 502, 503, 529): sys.exit(f"Claude answered {e.code}")
        except Exception as e: sys.exit(f"no answer: {type(e).__name__}")
        time.sleep(4 * (i + 1))
    else: sys.exit("Claude is busy: run the same command again later")
    u = r["usage"]; open(SPENT, "w").write(f"{spent + (u['input_tokens'] * .1 + u['output_tokens'] * .5) / 1e6:.6f}")
    return dict(message=dict(content="".join(c["text"] for c in r["content"] if c["type"] == "text")), prompt_eval_count=u["input_tokens"], eval_count=u["output_tokens"])
