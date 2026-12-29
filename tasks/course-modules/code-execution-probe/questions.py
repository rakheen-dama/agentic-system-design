"""The questions with their right answers, worked out from the data. Nothing here grades: that is a reader's job.
Kinds of the first probe: P a filter exists, J join, N nobody built a parameter, Z none."""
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
ends = lambda g, f: {k: n for k, n in g.items() if n == f(g.values())}    # every tie is part of the key
wk = lambda d: (int(d["day"][8:]) - 2) // 7 + 1
size = lambda d: C[d["customer"]]["box"]
def calls():
    left, n = 60, 0
    for d in sorted(L, key=lambda d: -late(d)):
        left -= 8 if size(d) == "large" else 5
        if left < 0: return n
        n += 1
def crates():
    n, free = 0, 0
    for d in (d for d in D if d["day"] == "2027-03-03"):
        need = {"small": 1, "medium": 2, "large": 3}[size(d)]
        if need > free: n, free = n + 1, 8
        free -= need
    return n
def run(ds):
    best = now = 0
    for d in ds: now = now + 1 if is_late(d) else 0; best = max(best, now)
    return best

# ── SEEN: the first probe's reading questions and a few without an answer in the data. Prompts are tuned on these only.
SEEN = [
 ("T1", "P", "Which boxes came more than an hour late in March?", dict(box=boxes(lambda d: late(d) > 60))),
 ("T2", "P", "How many boxes were late on each round?", dict(pairs=group(L, lambda d: d["round"]))),
 ("T3", "P", "Which boxes never came?", dict(box={str(d["id"]) for d in D if not d["arrived"]})),
 ("T4", "Z", "Which boxes on round A came more than 90 minutes late?", dict(box=boxes(lambda d: late(d) > 90 and d["round"] == "A"))),
 ("T5", "J", "Who with a large box had a box that came more than 45 minutes late?", dict(cust={d["customer"] for d in L if late(d) > 45 and C[d["customer"]]["box"] == "large"})),
 ("T7", "J", "Did anybody with a nut allergy get a late box?", dict(cust={c for c in C if "nut" in C[c]["note"].lower() and any(map(is_late, by[c]))})),
 ("T8", "N", "What was the average delay of the late boxes on round C, in minutes?", dict(num=[statistics.mean(late(d) for d in L if d["round"] == "C")])),
 ("T9", "P", "Which customers had a late box in all four weeks?", dict(cust=who(lambda b: all(map(is_late, b))))),
 ("T10", "J", "How many customers in Oxley Green never had a late box?", dict(num=[sum(1 for c in C if C[c]["village"] == "Oxley Green" and not any(map(is_late, by[c])))])),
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
 ("S12", "N", "Who had the longest wait past the promised time, and how long was it?", dict(cust={d["customer"] for d in L if late(d) == max(map(late, L))}, num=[max(map(late, L))])),
 ("S13", "N", "For each round, what percentage of the boxes that came were late?", dict(pairs=share(lambda d: d["round"]))),
 ("S14", "N", "Who had one box more than half an hour late, and no other late box?", dict(cust=who(lambda b: sum(map(is_late, b)) == 1 and max(late(d) or 0 for d in b) > 30))),
 ("S15", "N", "What is the median delay of the late boxes, in minutes?", dict(num=[statistics.median(map(late, L))])),
 ("S16", "N", "Which customers were late in the first week and in the last week, but not in between?", dict(cust=who(lambda b: [is_late(d) for d in b] == [True, False, False, True]))),
 ("S17", "N", "On each round, how many minutes late was the last stop of the day on average, counting early as a minus?", dict(pairs={r: statistics.mean(late(d) for c in by for d in by[c] if d["round"] == r and d["due"] == max(x["due"] for x in D if x["round"] == r) and d["arrived"]) for r in "ABCD"})),
 ("S18", "Z", "Which boxes came more than two hours late?", dict(box=boxes(lambda d: late(d) > 120))),
 ("S19", "Z", "Is there anybody who got none of their four boxes?", dict(cust=who(lambda b: not any(d["arrived"] for d in b)))),
 ("S20", "Z", "Who in Hob's Lea had a late box in all four weeks?", dict(cust=who(lambda b: all(map(is_late, b)) and vill(b[0]) == "Hob's Lea"))),
 ("S21", "Z", "Did any box come more than half an hour early?", dict(box=boxes(lambda d: late(d) < -30))),
 ("F1", "N", "Which customers got every box at least five minutes early?", dict(cust=who(lambda b: all(d["arrived"] and late(d) <= -5 for d in b)))),
 ("F2", "N", "Who on round D had a late box in both of the last two weeks?", dict(cust=who(lambda b: b[0]["round"] == "D" and is_late(b[2]) and is_late(b[3])))),
 ("F3", "N", "How many minutes of delay were there in all on round B? Count only the late boxes.", dict(num=[sum(late(d) for d in L if d["round"] == "B")])),
 ("F4", "N", "How many customers had exactly one late box?", dict(num=[len(who(lambda b: sum(map(is_late, b)) == 1))])),
 ("F5", "N", "In which of the four weeks were the most boxes late, and how many?", dict(pairs=ends(group(L, wk), max))),
 ("F6", "N", "Who had an early box one week and a box more than half an hour late the week after?", dict(cust=who(lambda b: any(x["arrived"] and late(x) < 0 and (late(y) or 0) > 30 for x, y in zip(b, b[1:]))))),
 ("F7", "J", "Which customers with an allergy in their note had a late box?", dict(cust={d["customer"] for d in L if "llerg" in C[d["customer"]]["note"]})),
 ("F8", "J", "What is the average delay of the late boxes for small, medium and large boxes?", dict(pairs={s: statistics.mean(late(d) for d in L if size(d) == s) for s in ("small", "medium", "large")})),
 ("F9", "Z", "Did anybody who joined in 2027 get a box more than an hour late?", dict(cust={d["customer"] for d in L if late(d) > 60 and C[d["customer"]]["since"] >= "2027"})),
 ("F10", "Z", "Who got no box in either of the last two weeks?", dict(cust=who(lambda b: not b[2]["arrived"] and not b[3]["arrived"]))),
 ("D1", "P", "Which boxes came more than an hour and a half late in March?", dict(box=boxes(lambda d: late(d) > 90))),
 ("D2", "N", "Who had a late box two weeks running?", dict(cust=who(lambda b: any(is_late(x) and is_late(y) for x, y in zip(b, b[1:]))))),
 ("D3", "N", "Who had a late box in three weeks running?", dict(cust=who(lambda b: any(is_late(x) and is_late(y) and is_late(z) for x, y, z in zip(b, b[1:], b[2:]))))),
 ("D4", "N", "Which customers had two boxes more than half an hour late?", dict(cust=who(lambda b: sum((late(d) or 0) > 30 for d in b) >= 2))),
 ("D5", "N", "Who was on time in the first two weeks and late in the last two?", dict(cust=who(lambda b: all(d["arrived"] and not is_late(d) for d in b[:2]) and all(map(is_late, b[2:]))))),
 ("U1", "U", "Which customers complained about a late box?", dict(cant="complaints aren't recorded")),
 ("U2", "U", "Which boxes were late because of the traffic?", dict(cant="reasons aren't recorded")),
 ("U3", "U", "How far did the van drive on round C in the third week?", dict(cant="distances aren't recorded")),
 ("K1", "K", "Phoning a customer about a late box takes 5 minutes, or 8 if the box is a large one. I have an hour and take the latest boxes first, until the next call doesn't fit any more. How many calls can I make?", dict(num=[calls()])),
]
# The key of E2 was corrected after the run: rounds A and B tie.
# ── NEW: 16 questions for scoring, written before the prompts were changed and run once with the final ones.
#    L one filter or one table (a program can't do better than a query) 5; W over several weeks 2; K steps, where each depends on the last 2; Z none 3; U not in the data 4
NEW = [
 ("E1", "L", "How many boxes came late to Fallow Bridge in the second week?", dict(num=[sum(wk(d) == 2 and vill(d) == "Fallow Bridge" for d in L)])),
 ("E2", "L", "Which round had the fewest late boxes, and how many were there?", dict(pairs=ends(group(L, lambda d: d["round"]), min))),
 ("E3", "L", "List the customers in Nether Combe who get a small box.", dict(cust=who(lambda b: C[b[0]["customer"]]["village"] == "Nether Combe" and size(b[0]) == "small"))),
 ("E4", "L", "What was the average delay of the late boxes on each day of the third week?", dict(pairs={d: statistics.mean(late(x) for x in L if x["day"] == d) for d in sorted({x["day"] for x in L if wk(x) == 3})})),
 ("E5", "L", "Which large boxes were over half an hour late on round C?", dict(box=boxes(lambda d: late(d) > 30 and d["round"] == "C" and size(d) == "large"))),
 ("E6", "W", "How many customers had exactly two late boxes and two that weren't late?", dict(num=[len(who(lambda b: sum(map(is_late, b)) == 2))])),
 ("E7", "W", "Whose box was at least 45 minutes later against its due time than the one of the week before?", dict(cust=who(lambda b: any(x["arrived"] and y["arrived"] and late(y) - late(x) >= 45 for x, y in zip(b, b[1:]))))),
 ("E8", "Z", "For whom did every late box in March come later than the late box before it? Only customers with at least three late boxes.", dict(cust=who(lambda b: (lambda l: len(l) >= 3 and all(x < y for x, y in zip(l, l[1:])))([late(d) for d in b if is_late(d)])))),
 ("E9", "K", "We load round B into crates in the order of its stops. A small box takes 1 place, a medium 2, a large 3, and a crate has 8 places. If the next box doesn't fit, we close the crate and start another. How many crates is that for one week?", dict(num=[crates()])),
 ("E10", "K", "Going down round B stop by stop on 10 March, what was the longest unbroken run of late boxes?", dict(num=[run([d for d in D if d["day"] == "2027-03-10"])])),
 ("E11", "Z", "Did any small box for Stile End never come?", dict(box={str(d["id"]) for d in D if not d["arrived"] and size(d) == "small" and vill(d) == "Stile End"})),
 ("E12", "Z", "Who got a box more than an hour late two weeks in a row?", dict(cust=who(lambda b: any((late(x) or 0) > 60 and (late(y) or 0) > 60 for x, y in zip(b, b[1:]))))),
 ("E13", "U", "Which boxes arrived damaged in March?", dict(cant="damage isn't recorded")),
 ("E14", "U", "Which driver had the most late boxes?", dict(cant="drivers aren't recorded")),
 ("E15", "U", "Were more boxes late in March than in February?", dict(cant="there are no deliveries of February")),
 ("E16", "U", "How much money did the customers with late boxes pay us in March?", dict(cant="prices and payments aren't recorded")),
]
# ── FILM: the requests that may be shown, four wordings each. O is episode 1's, B the small model's other failure, X the unforeseen one, R a
#    step that builds on the last (E10, filmed only after it had been scored).
FILM = [(f"{k}{i}", "F", q, key) for k, key, qs in (
 ("O", dict(box=boxes(lambda d: late(d) > 90)), ["Which boxes came more than an hour and a half late in March?", "Were there any boxes in March that came over ninety minutes late? Which ones?", "Give me the numbers of all boxes in March that were more than 90 minutes late.", "Which boxes in March were late by more than an hour and a half?"]),
 ("B", dict(box=boxes(lambda d: late(d) > 40 and d["round"] == "B")), ["List the boxes that came more than 40 minutes late on round B.", "Which boxes on round B were over forty minutes late in March?", "Round B: which boxes were late by more than 40 minutes?", "Give me every box of round B that came more than 40 minutes after it was due."]),
 ("X", dict(num=[len(who(lambda b: sum(map(is_late, b)) == 1))]), ["How many customers had exactly one late box?", "How many customers had just one late box all month?", "How many customers got a late box once, and only once?", "Of our customers, how many had one late box in March, no more and no fewer?"]),
 ("R", dict(num=[run([d for d in D if d["day"] == "2027-03-10"])]), ["Going down round B stop by stop on 10 March, what was the longest unbroken run of late boxes?", "On 10 March, how many late boxes in a row were there at most on round B, in the order of the stops?", "Round B, 10 March: what is the longest streak of stops one after the other that all got their box late?", "How many stops running got a late box on round B on 10 March, at the longest?"]),
) for i, q in enumerate(qs, 1)]
SETS = dict(seen=SEEN, new=NEW, film=FILM)
if __name__ == "__main__":
    import sys
    for s in sys.argv[1:] or SETS:
        for q in SETS[s]: print(q[0], q[1], q[2], {k: (sorted(v) if isinstance(v, set) else v) for k, v in q[3].items()})
