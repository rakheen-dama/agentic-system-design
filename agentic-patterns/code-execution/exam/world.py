"""Makes the files of Pennybrook Veg Boxes: 100 customers, and the 400 deliveries of March 2027. Everything is invented.

    python3 world.py 1 ../src/main/resources               # the March that the app has
    python3 world.py 2 ../src/test/resources/second-month  # another March, in which each "none" question has an answer
"""
import datetime as dt
import random
import sys

FIRST = ("Ada Bram Cleo Dov Edie Finn Greta Hal Iris Jory Kit Lena Milo Nell Otis Pia Quin Rosa Saul Tess Una Vic "
         "Wilf Yara Zeb").split()
LAST = ("Quill Marsh Tarn Holt Peake Rudd Sallow Thorne Vane Wick Alder Birch Crewe Dunn Eames Frith Gorse Hurst "
        "Inch Kell").split()
VILLAGES = {"A": ["Nether Combe", "Stile End"], "B": ["Stile End", "Oxley Green"],
            "C": ["Fallow Bridge", "Oxley Green"], "D": ["Fallow Bridge", "Hob's Lea"]}
FIRST_DAY = {"A": 2, "B": 3, "C": 4, "D": 5}                    # of March; every round drives once a week
START = {"A": 9 * 60, "B": 9 * 60 + 30, "C": 10 * 60, "D": 9 * 60}
SLOW = {("B", 1), ("D", 2), ("C", 1)}                          # days on which the van fell behind: round, week
NOTES = {3: "Leave it in the porch.", 11: "Allergic to celery, never put any in.", 19: "Dog in the garden.",
         28: "Allergic to nuts.", 37: "Leave it with the neighbour at 4.", 44: "Severe celery allergy.",
         52: "Gate code is on the box.", 61: "No beetroot please.", 66: "Allergic to celery.",
         78: "Baby asleep in the morning, don't ring.", 85: "Nut allergy in the family.", 93: "Leave it in the porch."}


def clock(minutes):
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def minutes(text):
    return int(text[:2]) * 60 + int(text[3:])


def make(month):
    """Two lists of rows. The order of the random numbers is part of the data: a changed line makes other customers."""
    r = random.Random(20270331 if month == 1 else 1120)
    names = [f"{first} {last}" for first in FIRST for last in LAST]
    r.shuffle(names)
    customers, deliveries = [], []
    for i, number in enumerate(r.sample(range(100, 400), 100)):
        customers.append(dict(id=f"C-{number}", name=names[i], village=r.choice(VILLAGES["ABCD"[i // 25]]),
                              box=r.choice(["small", "medium", "medium", "large"]),
                              since=(dt.date(2024, 1, 1) + dt.timedelta(days=r.randrange(1150))).isoformat(),
                              note=NOTES.get(i, "")))
    for week in range(4):
        for n, round_ in enumerate("ABCD"):
            day = dt.date(2027, 3, FIRST_DAY[round_] + 7 * week)
            for stop, customer in enumerate(customers[n * 25:][:25]):
                due = START[round_] + 30 + stop * 12
                x = r.random()
                late = r.randint(-25, 0) if x < .72 else r.randint(1, 20) if x < .93 else r.randint(21, 75)
                if (round_, week) in SLOW and stop > 14:
                    late = r.randint(18, 95)
                never = r.random() < .02
                deliveries.append(dict(id=5001 + len(deliveries), day=day.isoformat(), round=round_,
                                       customer=customer["id"], due=clock(due),
                                       arrived="" if never else clock(due + late)))
    if month == 2:
        give_every_none_an_answer(customers, deliveries)
    return customers, deliveries


def give_every_none_an_answer(customers, deliveries):
    """Whoever writes questions whose answer is "none" adds here what makes the second month different."""
    def put(customer, week, late):
        d = [d for d in deliveries if d["customer"] == customer["id"]][week - 1]
        d["arrived"] = "" if late is None else clock(minutes(d["due"]) + late)

    small_a = [c for c in customers[:25] if c["box"] == "small"]
    b, c, hobs_lea = customers[25:50], customers[50:75], [x for x in customers[75:] if x["village"] == "Hob's Lea"]
    small_a[0]["village"] = "Stile End"
    put(small_a[0], 2, None)                # a small box for Stile End that never came
    put(small_a[1], 3, 82)
    put(small_a[1], 1, 95)                  # round A, more than 90 minutes late
    put(b[4], 2, 71)
    put(b[4], 3, 66)                        # more than an hour late two weeks running
    put(b[5], 1, 130)                       # more than two hours late
    for week in (1, 2, 3, 4):
        put(hobs_lea[0], week, None)        # none of the four boxes came
        put(hobs_lea[1], week, 5)           # late in all four weeks in Hob's Lea
    put(c[0], 2, -40)                       # more than half an hour early
    b[4]["since"] = "2027-01-09"            # joined in 2027, and more than an hour late


def write(rows, path):
    """No field but the last one can hold a comma, so nothing is quoted."""
    with open(path, "w", encoding="utf-8", newline="\n") as file:
        file.write(",".join(rows[0]) + "\n")
        file.writelines(",".join(str(value) for value in row.values()) + "\n" for row in rows)


if __name__ == "__main__":
    people, boxes = make(int(sys.argv[1]))
    write(people, sys.argv[2] + "/customers.csv")
    write(boxes, sys.argv[2] + "/deliveries.csv")
