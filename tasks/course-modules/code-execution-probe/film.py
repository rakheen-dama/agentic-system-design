from fresh import *
G = [
 ("D1", "P", "Which boxes came more than an hour and a half late in March?", dict(box=boxes(lambda d: late(d) > 90))),
 ("D2", "N", "Who had a late box two weeks running?", dict(cust=who(lambda b: any(is_late(x) and is_late(y) for x, y in zip(b, b[1:]))))),
 ("D3", "N", "Who had a late box in three weeks running?", dict(cust=who(lambda b: any(is_late(x) and is_late(y) and is_late(z) for x, y, z in zip(b, b[1:], b[2:]))))),
 ("D4", "N", "Which customers had two boxes more than half an hour late?", dict(cust=who(lambda b: sum((late(d) or 0) > 30 for d in b) >= 2))),
 ("D5", "N", "Who was on time in the first two weeks and late in the last two?", dict(cust=who(lambda b: all(d["arrived"] and not is_late(d) for d in b[:2]) and all(map(is_late, b[2:]))))),
 ("D6", "W", "Give everybody whose box came more than an hour late a credit of £2.", dict(credit={d["customer"] for d in L if late(d) > 60 and alive(d["customer"])}, pounds=2)),
]
if __name__ == "__main__":
    for q in G: print(q[0], q[2], {k: (len(v), sorted(v)) if isinstance(v, set) else v for k, v in q[3].items()})
