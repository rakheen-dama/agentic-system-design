"""The critic's first answer at temperature 0, with the hand-written request and with LangChain4j's (no additionalProperties: false).
usage: critic_schema.py both.json"""
import json, sys, urllib.request
requests = json.load(open(sys.argv[1]))[2:]
for name, body in [("hand", requests[0]), ("lc4j", requests[1])] * 2:
    body["model"] = "qwen3.5:4b"
    request = urllib.request.Request("http://localhost:11434/api/chat", json.dumps(body).encode(), {"content-type": "application/json"})
    print(name, " ".join(json.load(urllib.request.urlopen(request, timeout=120))["message"]["content"].split()))
