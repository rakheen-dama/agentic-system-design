"""Pennybrook Veg Boxes: 100 customers, 4 weeks of March 2027, 400 deliveries. Everything invented."""
import os, random, datetime as dt
MONTH = int(os.environ.get("MONTH", "1"))                             # 2: another March, in which every "none" question has an answer
R = random.Random(20270331 if MONTH == 1 else 1120)
FIRST = "Ada Bram Cleo Dov Edie Finn Greta Hal Iris Jory Kit Lena Milo Nell Otis Pia Quin Rosa Saul Tess Una Vic Wilf Yara Zeb".split()
LAST = "Quill Marsh Tarn Holt Peake Rudd Sallow Thorne Vane Wick Alder Birch Crewe Dunn Eames Frith Gorse Hurst Inch Kell".split()
VILL = {"A": ["Nether Combe", "Stile End"], "B": ["Stile End", "Oxley Green"], "C": ["Fallow Bridge", "Oxley Green"], "D": ["Fallow Bridge", "Hob's Lea"]}
FIRSTDAY = {"A": 2, "B": 3, "C": 4, "D": 5}
SLOTS = {"A": 9*60, "B": 9*60+30, "C": 10*60, "D": 9*60}
hm = lambda m: f"{m//60:02d}:{m%60:02d}"
names = [f"{a} {b}" for a in FIRST for b in LAST]; R.shuffle(names)
customers, deliveries = {}, []
ids = R.sample(range(100, 400), 100)
for i, cid in enumerate(ids):
    r = "ABCD"[i // 25]
    customers[f"C-{cid}"] = dict(id=f"C-{cid}", name=names[i], village=R.choice(VILL[r]), box=R.choice(["small", "medium", "medium", "large"]),
        since=(dt.date(2024, 1, 1) + dt.timedelta(days=R.randrange(1150))).isoformat(), note="")
notes = {3: "Leave it in the porch.", 11: "Allergic to celery, never put any in.", 19: "Dog in the garden.", 28: "Allergic to nuts.", 37: "Leave it with the neighbour at 4.",
         44: "Severe celery allergy.", 52: "Gate code is on the box.", 61: "No beetroot please.", 66: "Allergic to celery.", 78: "Baby asleep in the morning, don't ring.", 85: "Nut allergy in the family.", 93: "Leave it in the porch."}
clist = list(customers.values())
for k, v in notes.items(): clist[k]["note"] = v
n = 5001
for week in range(4):
    for r in "ABCD":
        day = dt.date(2027, 3, FIRSTDAY[r] + 7 * week)
        bad = (r, week) in {("B", 1), ("D", 2), ("C", 1)}           # days on which the van was late
        for j, c in enumerate(clist["ABCD".index(r) * 25:][:25]):
            due = SLOTS[r] + 30 + j * 12
            x = R.random()
            late = R.randint(-25, 0) if x < .72 else R.randint(1, 20) if x < .93 else R.randint(21, 75)
            if bad and j > 14: late = R.randint(18, 95)
            arrived = hm(due + late)
            if R.random() < .02: arrived = None
            deliveries.append(dict(id=n, day=day.isoformat(), round=r, customer=c["id"], due=hm(due), arrived=arrived)); n += 1
m = lambda t: int(t[:2]) * 60 + int(t[3:])
if MONTH == 2:
    def put(customer, week, delay):
        d = [d for d in deliveries if d["customer"] == customer][week - 1]; d["arrived"] = None if delay is None else hm(m(d["due"]) + delay)
    on = lambda r, **f: [c["id"] for i, c in enumerate(clist) if "ABCD"[i // 25] == r and all(c[k] == v for k, v in f.items())]
    a, b, c_, h = on("A", box="small"), on("B"), on("C"), on("D", village="Hob's Lea")
    customers[a[0]]["village"] = "Stile End"; put(a[0], 2, None); put(a[1], 3, 82); put(a[1], 1, 95)                 # a small box in Stile End that never came; round A over 75 and 90
    put(b[4], 2, 71); put(b[4], 3, 66); put(b[5], 1, 130)                  # over an hour late two weeks running; over two hours
    for w in (1, 2, 3, 4): put(h[0], w, None); put(h[1], w, 5)             # none of four; late in all four weeks in Hob's Lea
    put(c_[0], 2, -40); customers[b[4]]["since"] = "2027-01-09"            # over half an hour early; joined in 2027 and over an hour late
def late(d): return m(d["arrived"]) - m(d["due"]) if d["arrived"] else None
def is_late(d): return d["arrived"] is not None and late(d) > 0
if __name__ == "__main__":
    import collections, json
    print(len(deliveries), sum(map(is_late, deliveries)), "late;", sum(1 for d in deliveries if not d["arrived"]), "never came;", sum(1 for d in deliveries if (late(d) or 0) > 60), "over 60;", max(late(d) or 0 for d in deliveries))
    print(collections.Counter(sum(is_late(d) for d in deliveries if d["customer"] == c) for c in customers))
    print(json.dumps(deliveries[0]), json.dumps(clist[11]))
