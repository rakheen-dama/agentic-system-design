import json, pathlib, random, re, subprocess, sys
wt, out, mapfile = map(pathlib.Path, sys.argv[1:])
assert not mapfile.exists(), "this map belongs to answers that were given: take another path"
base = "frameworks/approvals/src/main/"
pkg = base + "java/com/agenticsystemdesign/approvals/"
def src(p): return subprocess.run(["git","-C",str(wt),"show","cc0b1f16:"+p],capture_output=True,text=True,check=True).stdout
def sub(t, a, b):
    assert t.count(a) >= 1, a
    return t.replace(a, b)
shared = {n + ".java": src(pkg + n + ".java") for n in ["Approvals","BoxOffice","Cards","Prompt","Order","Decision","Letters"]}
shared["Letters.java"] = sub(shared["Letters.java"], "who answers it: page, ours or by-hand", "who answers it")
shared["Prompt.java"] = sub(shared["Prompt.java"], "/** The same for every form. */\n", "")
sql = src(base + "resources/schema.sql")
sql = sub(sql, "who answers it: page, ours or by-hand", "who answers it")
fw = dict(shared); hand = dict(shared)
fw["schema.sql"] = sub(sql, "LangChain4j's request, or by hand the pounds", "LangChain4j's request")
h = sub(sql, "LangChain4j's request, or by hand the pounds", "the pounds")
h = re.sub(r",\n    memory [^\n]*\n", "\n", h); assert "memory" not in h
hand["schema.sql"] = h
fw["Desk.java"] = sub(src(pkg+"Desk.java"), '"ours"', '"desk"')
fw["Assistant.java"] = sub(src(pkg+"Assistant.java"), "LangChain4j's side: a letter", "A letter")
fw["Conversations.java"] = src(pkg+"Conversations.java")
b = src(pkg+"byhand/ByHand.java")
b = sub(b, "approvals.byhand;", "approvals;"); b = sub(b, '"by-hand"', '"desk"')
b = sub(b, "The rival: the tool", "The tool"); b = sub(b, "ByHand", "Desk")
b = re.sub(r"import com\.agenticsystemdesign\.approvals\.(Approvals|BoxOffice|Cards|Conflict|Decision|Letters|Order|Prompt);\n", "", b)
hand["Desk.java"] = b
for d in (fw, hand):
    for n, t in d.items():
        assert not re.search(r"by.?hand|rival|\bours\b", t, re.I), n
r = random.SystemRandom(); m = {}
for i in range(1, 10):
    x = r.choice("lh"); m[str(i)] = {"X": x, "Y": "h" if x == "l" else "l"}
    for f, s in m[str(i)].items():
        d = out / f"reader-{i}" / f; d.mkdir(parents=True)
        for n, t in (fw if s == "l" else hand).items(): (d / n).write_text(t)
mapfile.write_text(json.dumps(m, indent=1))
print("framework in X for", sum(v["X"] == "l" for v in m.values()), "of 9")
