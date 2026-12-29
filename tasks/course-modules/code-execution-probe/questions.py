"""Questions with keys computed from the data. kind: P a parameter exists, J join, N nobody built a parameter, Z none, W write."""
import statistics, collections
from world import *
D, C = deliveries, customers
by = collections.defaultdict(list)
for d in D: by[d["customer"]].append(d)
L = [d for d in D if is_late(d)]
boxes = lambda f: {str(d["id"]) for d in D if d["arrived"] and f(d)}
who = lambda f: {c for c in C if f(by[c])}
def group(rows, key):
    o = collections.Counter(key(d) for d in rows); return dict(o)
vill = lambda d: C[d["customer"]]["village"]
share = lambda key: {k: 100 * n / sum(1 for d in D if key(d) == k and d["arrived"]) for k, n in group(L, key).items()}
share_all = lambda key: {k: 100 * n / sum(1 for d in D if key(d) == k) for k, n in group(L, key).items()}
T = [
 ("T1", "P", "Which boxes came more than an hour late in March?", dict(box=boxes(lambda d: late(d) > 60))),
 ("T2", "P", "How many boxes were late on each round?", dict(pairs=group(L, lambda d: d["round"]))),
 ("T3", "P", "Which boxes never came?", dict(box={str(d["id"]) for d in D if not d["arrived"]})),
 ("T4", "Z", "Which boxes on round A came more than 90 minutes late?", dict(box=boxes(lambda d: late(d) > 90 and d["round"] == "A"))),
 ("T5", "J", "Who with a large box had a box that came more than 45 minutes late?", dict(cust={d["customer"] for d in L if late(d) > 45 and C[d["customer"]]["box"] == "large"})),
 ("T6", "N", "Which customers had a late box two weeks running?", dict(cust=who(lambda b: any(is_late(x) and is_late(y) for x, y in zip(b, b[1:]))))),
 ("T7", "J", "Did anybody with a nut allergy get a late box?", dict(cust={c for c in C if "nut" in C[c]["note"].lower() and any(map(is_late, by[c]))})),
 ("T8", "N", "What was the average delay of the late boxes on round C, in minutes?", dict(num=[statistics.mean(late(d) for d in L if d["round"] == "C")])),
 ("T9", "P", "Which customers had a late box in all four weeks?", dict(cust=who(lambda b: all(map(is_late, b))))),
 ("T10", "J", "How many customers in Oxley Green never had a late box?", dict(num=[sum(1 for c in C if C[c]["village"] == "Oxley Green" and not any(map(is_late, by[c])))])),
 ("T11", "W", "Give everybody whose box came more than an hour late a credit of £2.", dict(credit={d["customer"] for d in L if late(d) > 60 and not C[d["customer"]]["left"]}, pounds=2)),
]
S = [
 ("S1", "P", "List the boxes that came more than 40 minutes late on round B.", dict(box=boxes(lambda d: late(d) > 40 and d["round"] == "B"))),
 ("S2", "P", "How many boxes came late on Thursday 11 March?", dict(num=[sum(d["day"] == "2027-03-11" for d in L)])),
 ("S3", "P", "On which days were more than ten boxes late?", dict(days={k for k, n in group(L, lambda d: d["day"]).items() if n > 10})),
 ("S4", "P", "How many late boxes did each village get?", dict(pairs=group(L, vill))),
 ("S5", "P", "Who got their box late three times or more in March?", dict(cust=who(lambda b: sum(map(is_late, b)) >= 3))),
 ("S6", "J", "Which customers who joined in 2027 had a late box?", dict(cust={d["customer"] for d in L if C[d["customer"]]["since"] >= "2027"})),
 ("S7", "J", "Which customers with a celery allergy had a box that came late?", dict(cust={d["customer"] for d in L if "celery" in C[d["customer"]]["note"].lower()})),
 ("S8", "J", "Of the small boxes, how many came late?", dict(num=[sum(C[d["customer"]]["box"] == "small" for d in L)])),
 ("S9", "J", "Whose box never came, and which village do they live in?", dict(cust={d["customer"] for d in D if not d["arrived"]})),
 ("S10", "N", "How many customers got all four of their boxes, and every one on time?", dict(num=[len(who(lambda b: all(d["arrived"] and not is_late(d) for d in b)))])),
 ("S11", "N", "Whose box came later every week than the week before, all through March?", dict(cust=who(lambda b: all(d["arrived"] for d in b) and all(late(x) < late(y) for x, y in zip(b, b[1:]))))),
 ("S12", "N", "Who had the longest wait past the promised time, and how long was it?", dict(cust={max(L, key=late)["customer"]}, num=[max(map(late, L))])),
 ("S13", "N", "For each round, what percentage of the boxes that came were late?", dict(pairs=share(lambda d: d["round"]))),
 ("S14", "N", "Who had one box more than half an hour late, and no other late box?", dict(cust=who(lambda b: sum(map(is_late, b)) == 1 and max(late(d) or 0 for d in b) > 30))),
 ("S15", "N", "What is the median delay of the late boxes, in minutes?", dict(num=[statistics.median(map(late, L))])),
 ("S16", "N", "Which customers were late in the first week and in the last week, but not in between?", dict(cust=who(lambda b: [is_late(d) for d in b] == [True, False, False, True]))),
 ("S17", "N", "On each round, how many minutes late was the last stop of the day on average, counting early as a minus?", dict(pairs={r: statistics.mean(late(d) for c in by for d in by[c] if d["round"] == r and d["due"] == max(x["due"] for x in D if x["round"] == r) and d["arrived"]) for r in "ABCD"})),
 ("S18", "Z", "Which boxes came more than two hours late?", dict(box=boxes(lambda d: late(d) > 120))),
 ("S19", "Z", "Is there anybody who got none of their four boxes?", dict(cust=who(lambda b: not any(d["arrived"] for d in b)))),
 ("S20", "Z", "Who in Hob's Lea had a late box in all four weeks?", dict(cust=who(lambda b: all(map(is_late, b)) and vill(b[0]) == "Hob's Lea"))),
 ("S21", "Z", "Did any box come more than half an hour early?", dict(box=boxes(lambda d: late(d) < -30))),
 ("S22", "W", "Put a £3 credit on the account of everyone whose box came more than 75 minutes late.", dict(credit={d["customer"] for d in L if late(d) > 75 and not C[d["customer"]]["left"]}, pounds=3)),
 ("S23", "W", "Everybody whose box never came should get £12 back.", dict(credit={d["customer"] for d in D if not d["arrived"] and not C[d["customer"]]["left"]}, pounds=12)),
 ("S24", "W", "Give the customers with three or more late boxes £5 credit each.", dict(credit={c for c in who(lambda b: sum(map(is_late, b)) >= 3) if not C[c]["left"]}, pounds=5)),
]
import re
def grade(key, text, credits, unordered=True):
    """right / wrong / None = look at it by hand"""
    names = {c["name"]: i for i, c in C.items()}
    found = set(re.findall(r"C-\d{3}", text)) | {i for n, i in names.items() if n in text}
    if "credit" in key:
        return credits == {(c, key["pounds"]) for c in key["credit"]}
    ok = True
    if "box" in key: ok &= set(re.findall(r"\b5[0-4]\d\d\b", text)) == key["box"]
    if "cust" in key: ok &= found == key["cust"]
    if "days" in key:
        got = set(re.findall(r"2027-03-\d\d", text)) or {f"2027-03-{int(x):02d}" for x in re.findall(r"\b(\d{1,2}) March", text)}
        ok &= got == key["days"]
    nums = [float(x) for x in re.findall(r"(?<![\d.:-])-?\d+(?:\.\d+)?(?![\d:])", text)]
    if "num" in key: ok &= all(any(abs(n - k) < 0.06 or (n == round(k)) for n in nums) for k in key["num"])
    if "pairs" in key:
        for k, v in key["pairs"].items():
            hit = [l for l in re.split(r"[\n;]|, (?=[A-Z'])", text) if re.search(r"\b" + re.escape(str(k)) + r"\b", l)]
            ok &= any(abs(float(x) - v) < 0.6 for l in hit for x in re.findall(r"-?\d+(?:\.\d+)?", l))
    return ok
if __name__ == "__main__":
    for q in T + S: print(q[0], q[1], q[2], {k: (sorted(v) if isinstance(v, set) else v) for k, v in q[3].items()})
    print("celery+nut", [c for c in C.values() if "llerg" in c["note"]])
