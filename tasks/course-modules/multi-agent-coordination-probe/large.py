"""Forty entries per catalogue: the ones of world.py, and others made from the same facts by a fixed seed."""
import random, world as w
R = random.Random(6)
A = "Amber Bright Copper Dusty Early Feather Gentle Hollow Iron Jolly Kestrel Linen Maple Nettle Oak Paper Quiet Rusty Silver Thimble".split()
B = dict(music="Fiddlers Ramblers Quartet Singers Players Company Pipers Sisters".split(), supper="Kitchen Pantry Table Larder Oven Plate Basket Spoon".split(), games="Workshop Circle Corner Playhouse Troupe Den Club Parade".split())
def name(p, seen):
    while True:
        n = f"{R.choice(A)} {R.choice(B[p])}"
        if n not in seen: seen.add(n); return n
def more():
    seen, out = set(), []
    for k in range(13, 41):
        h, power, loud, dance, style = R.choice([1, 2]), R.random() < .5, R.random() < .5, R.random() < .5, R.choice(["folk", "classical", "jazz", "pop"])
        out.append(w.m(f"M{k}", name("music", seen), R.randrange(16, 66) * 10, h, power, loud, dance, style, f"{R.choice(['a duo', 'a trio', 'four players', 'six players'])}{', needs a socket' if power else ''}"))
    for k in range(11, 41):
        v, n, gl, hot, seat = (R.random() < p for p in (.6, .6, .5, .6, .5)); place = R.choice(["either", "either", "INDOORS", "YARD"])
        out.append(w.s(f"S{k}", name("supper", seen), R.randrange(9, 28), 2 if seat else 1, place, v, n, gl, hot, seat, R.choice(["soups and breads", "tarts and salads", "pasta", "tacos", "dumplings", "a buffet"]) + {"either": "", "INDOORS": "; indoors only", "YARD": "; open air only"}[place]))
    for k in range(11, 41):
        lo = R.randrange(3, 9); place = R.choice(["either", "INDOORS", "YARD"]); power = place == "INDOORS" and R.random() < .4
        out.append(w.g(f"G{k}", name("games", seen), R.randrange(8, 34) * 10, R.choice([1, 2]), place, lo, lo + R.randrange(3, 8), power, R.random() < .5, R.choice(["crafts", "races", "a play", "riddles", "clay", "kites", "masks", "drumming"]) + {"either": "", "INDOORS": "; indoors only", "YARD": "; open air only"}[place]))
    return out
ITEMS = sorted(w.ITEMS + more(), key=lambda i: (w.PARTS.index(i["part"]), int(i["id"][1:])))
