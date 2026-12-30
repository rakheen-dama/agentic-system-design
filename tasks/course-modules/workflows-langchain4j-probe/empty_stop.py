"""Does LangChain4j's request (an empty "stop" list, otherwise equal) make the reviser mend the planted fault less often?
usage: empty_stop.py reviser.json 10      (the file comes from: run.sh reflection SameRequests reviser.json)"""
import json, re, sys, urllib.request
hand, lc4j = json.load(open(sys.argv[1]))[:2]
mended = {"hand": [], "lc4j": []}
for i in range(int(sys.argv[2])):
    pair = [("hand", hand), ("lc4j", lc4j)]
    for name, body in pair if i % 2 == 0 else reversed(pair):
        body["model"] = "qwen3.5:4b"
        request = urllib.request.Request("http://localhost:11434/api/chat", json.dumps(body).encode(), {"content-type": "application/json"})
        text = json.load(urllib.request.urlopen(request, timeout=120))["message"]["content"]
        bad = [x for x in re.split(r"(?<=[.!?]) ", text.lower()) if "automatic" in x
               and not re.search(r"not (be )?(refunded |paid )?automatic|no refund is automatic", x)]
        mended[name].append(not bad)
for name, results in mended.items():
    print(name, "mended", sum(results), "of", len(results), results)
