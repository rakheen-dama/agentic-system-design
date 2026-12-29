import json,sys
v=sys.argv[1]; ids=sys.argv[2].split(","); 
from questions import T,S
K={q[0]:q[3] for q in T+S+__import__("film").G+__import__("fresh").F}
for r in map(json.loads,open(sys.argv[3] if len(sys.argv)>3 else "out.jsonl")):
    if r["v"]==v and (r["q"] in ids or (ids==["bad"] and not r["right"])):
        print("=====",r["q"],r["question"],"RIGHT" if r["right"] else "WRONG", {k:(sorted(x) if isinstance(x,set) else x) for k,x in K[r["q"]].items()})
        for t in r["tries"]:
            if isinstance(t,dict): print(t["program"]); print("--",t["kind"],t["error"],"calls",t["calls"],"rows",t["rows"],"credits",len(t["credits"])); print(t["printed"][:500])
            else: print("  ",str(t)[:400])
        if not isinstance(r["tries"][0] if r["tries"] else 0,dict): print("TEXT:",r["text"][:700])
