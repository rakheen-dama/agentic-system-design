from questions import *
wk = lambda d: (int(d["day"][8:]) - 2) // 7 + 1
alive = lambda c: not C[c]["left"]
size = lambda d: C[d["customer"]]["box"]
F = [
 ("F1", "N", "Which customers got every box at least five minutes early?", dict(cust=who(lambda b: all(d["arrived"] and late(d) <= -5 for d in b)))),
 ("F2", "N", "Who on round D had a late box in both of the last two weeks?", dict(cust=who(lambda b: b[0]["round"] == "D" and is_late(b[2]) and is_late(b[3])))),
 ("F3", "N", "How many minutes of delay were there in all on round B? Count only the late boxes.", dict(num=[sum(late(d) for d in L if d["round"] == "B")])),
 ("F4", "N", "How many customers had exactly one late box?", dict(num=[len(who(lambda b: sum(map(is_late, b)) == 1))])),
 ("F5", "N", "In which of the four weeks were the most boxes late, and how many?", dict(num=[max(group(L, wk).values())])),
 ("F6", "N", "Who had an early box one week and a box more than half an hour late the week after?", dict(cust=who(lambda b: any(x["arrived"] and late(x) < 0 and (late(y) or 0) > 30 for x, y in zip(b, b[1:]))))),
 ("F7", "J", "Which customers with an allergy in their note had a late box?", dict(cust={d["customer"] for d in L if "llerg" in C[d["customer"]]["note"]})),
 ("F8", "J", "What is the average delay of the late boxes for small, medium and large boxes?", dict(pairs={s: statistics.mean(late(d) for d in L if size(d) == s) for s in ("small", "medium", "large")})),
 ("F9", "Z", "Did anybody who joined in 2027 get a box more than an hour late?", dict(cust={d["customer"] for d in L if late(d) > 60 and C[d["customer"]]["since"] >= "2027"})),
 ("F10", "Z", "Who got no box in either of the last two weeks?", dict(cust=who(lambda b: not b[2]["arrived"] and not b[3]["arrived"]))),
 ("F11", "W", "Give everyone in Oxley Green whose box came more than half an hour late £4, once per person.", dict(credit={d["customer"] for d in L if late(d) > 30 and vill(d) == "Oxley Green" and alive(d["customer"])}, pounds=4)),
 ("F12", "W", "£6 credit for each customer on round B who had two or more late boxes, please.", dict(credit={c for c in who(lambda b: b[0]["round"] == "B" and sum(map(is_late, b)) >= 2) if alive(c)}, pounds=6)),
]
if __name__ == "__main__":
    for q in F: print(q[0], q[1], q[2], {k: (sorted(v) if isinstance(v, set) else v) for k, v in q[3].items()})
    print(group(L, wk))
