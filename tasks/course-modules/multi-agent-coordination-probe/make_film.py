"""The filmed request in four wordings, and six letters followed by a second message. Written before either was asked."""
import json, world as w
P = dict(guests=60, opens=17, ends=22, budget=2500)
W = dict(music=[["dance", "==", True]], supper=[["hot", "==", True], ["seated", "==", True]], games=[["lo", "<=", 5], ["hi", ">=", 11]])
film = [
 "It's my parents' ruby wedding: 60 guests, from five until ten, and £2,500 for everything. We'd love music to dance to, a hot supper at proper tables, and something for the children, who are 5 to 11.",
 "Ruby wedding party. 60 people, 17:00 to 22:00, budget £2,500 all in. Wanted: music for dancing, hot supper, everybody seated at a table, entertainment for children aged 5 to 11.",
 "Hello, I hope you can help us! My mum and dad have been married forty years and there'll be 60 of us from 5 pm to 10 pm. They met at a dance, so there must be dancing. Supper should be hot and sitting down at tables, and the children (5 to 11) need something to do. We've saved £2,500 for all of it.",
 "I've never organised anything like this and I'm rather nervous. We are 60, the party runs from five to ten in the evening, and the whole thing mustn't cost more than £2,500. Please find us music that people can dance to, a hot meal served at tables and something to entertain the children. The youngest is 5 and the oldest 11."]
json.dump([dict(id=f"F{i+1}", kind="possible", request=t, party=P, parts=w.PARTS, wishes=W) for i, t in enumerate(film)], open("film.json", "w"), indent=1, ensure_ascii=False)
def ch(id, first, p1, w1, more, p2, w2): return dict(id=id, first=dict(id=id, kind="possible", request=first, party=p1, parts=w.PARTS, wishes=w1), then=dict(id=id, kind="possible", request=f"{first}\n\nThe customer writes again, later: {more}", party=p2, parts=w.PARTS, wishes=w2))
def and_(a, **more): return {p: a.get(p, []) + more.get(p, []) for p in w.PARTS}
Q = dict(guests=40, opens=14, ends=19, budget=1700); QW = dict(music=[], supper=[["hot", "==", True]], games=[["lo", "<=", 6], ["hi", ">=", 10]])
QT = "We are 40 for my son's christening, 2 pm to 7 pm, and can spend £1,700. Some music, a hot meal, and something for the children, who are 6 to 10."
changes = [
 ch("D1", film[0], P, W, "It's going to be 90 of us, not 60! Two coaches from Dad's old choir are coming. The money stays the same.", dict(P, guests=90), W),
 ch("D2", film[1], P, W, "We have to be out by 20:00, because of the last train. Sorry.", dict(P, ends=20), W),
 ch("D3", QT, Q, QW, "Bad news, the boiler broke. We can only spend £1,000 now.", dict(Q, budget=1000), QW),
 ch("W1", QT, Q, QW, "My sister-in-law tells me that she is badly allergic to nuts, so there can't be any nuts in the food.", Q, and_(QW, supper=[["nutfree", "==", True]])),
 ch("W2", film[2], P, W, "Dad's new hearing aid makes loud music unbearable for him, so please, nothing loud. We still want to dance.", P, and_(W, music=[["loud", "==", False]])),
 ch("W3", QT, Q, QW, "Oh, and half of my wife's family are vegans. There must be something hot for them too.", Q, and_(QW, supper=[["vegan", "==", True]])),
 ch("N1", film[0], P, W, "Thank you so much, you are a star. We can't wait!", P, W),
 ch("N2", QT, Q, QW, "Most of us are coming by minibus. Is there somewhere to park it?", Q, QW),
]
json.dump(changes, open("changes.json", "w"), indent=1, ensure_ascii=False)
for c in json.load(open("film.json")): print(c["id"], w.solutions(c))
for c in changes: print(c["id"], w.solutions(c["first"]), w.solutions(c["then"]))
