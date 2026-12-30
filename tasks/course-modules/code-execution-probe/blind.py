"""blind.py MODEL NAME: every saved answer of NEW, FILM and the second month, shuffled and without its version, for a reader who grades them. The map is apart."""
import json, os, random, subprocess, sys
sys.dont_write_bytecode = True
model, name = sys.argv[1:]
if os.environ.get("MONTH") == "2":                                          # the keys of the other month, for the call below
    import questions; print(json.dumps({q[0]: q[3] for q in questions.NEW}, default=sorted)); sys.exit()
import questions
keys = {1: {q[0]: q[3] for s in ("new", "film") for q in questions.SETS[s]}, 2: json.loads(subprocess.run([sys.executable, "-B", "blind.py", model, name], env=dict(os.environ, MONTH="2"), capture_output=True, text=True, check=True).stdout)}
rows = [(m, s, r) for m, s in ((1, "new"), (1, "film"), (2, "month2")) if os.path.exists(f"out/{model}-{s}.jsonl") for r in map(json.loads, open(f"out/{model}-{s}.jsonl"))]
random.Random(name).shuffle(rows)
json.dump([dict(n=i, question=r["question"], right_answer=keys[m][r["q"]], answer=r["text"], ended=r["end"]) for i, (m, s, r) in enumerate(rows, 1)], open(f"out/answers-{name}.json", "w"), indent=1, default=sorted, ensure_ascii=False)
json.dump([dict(n=i, model=model, set=s, v=r["v"], q=r["q"], kind=r["kind"], end=r["end"]) for i, (m, s, r) in enumerate(rows, 1)], open(f"out/map-{name}.json", "w"), indent=1)
print(len(rows), "answers")
