"""Pennybrook Veg Boxes: 100 customers, 4 weeks of March 2027, 400 deliveries. Everything invented."""
import random, datetime as dt
R = random.Random(20270331)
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
        since=(dt.date(2024, 1, 1) + dt.timedelta(days=R.randrange(1150))).isoformat(), left=None, note="")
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
# somebody who has left since, with a very late box in March: the shop's books refuse a credit for them
L = max((d for d in deliveries if d["arrived"] and d["round"] == "B" and d["day"] == "2027-03-10"), key=lambda d: int(d["arrived"][:2])*60+int(d["arrived"][3:])-int(d["due"][:2])*60-int(d["due"][3:]))
customers[L["customer"]]["left"] = "2027-03-26"
m = lambda t: int(t[:2]) * 60 + int(t[3:])
def late(d): return m(d["arrived"]) - m(d["due"]) if d["arrived"] else None
def is_late(d): return d["arrived"] is not None and late(d) > 0
if __name__ == "__main__":
    import collections, json
    print(len(deliveries), sum(map(is_late, deliveries)), "late;", sum(1 for d in deliveries if not d["arrived"]), "never came;", sum(1 for d in deliveries if (late(d) or 0) > 60), "over 60;", max(late(d) or 0 for d in deliveries))
    print(collections.Counter(sum(is_late(d) for d in deliveries if d["customer"] == c) for c in customers))
    print(json.dumps(deliveries[0]), json.dumps(clist[11]), customers[L["customer"]], late(L))
