import re
def same(key, text):
    """Only a hint for the one who tunes, never a grade: are the ids or numbers of the key in the text, and no other ids?"""
    if "cant" in key: return text.startswith("Can't tell")
    ids_ = set(re.findall(r"C-\d{3}", text)); bx = set(re.findall(r"\b5[0-4]\d\d\b", text)); nums = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", text)]
    return all({"cust": lambda k: ids_ == set(k), "box": lambda k: bx == set(k), "days": lambda k: set(re.findall(r"2027-03-\d\d", text)) == set(k), "num": lambda k: all(any(abs(n - x) < .06 for n in nums) for x in k), "pairs": lambda k: all(any(abs(n - x) < .6 for n in nums) for x in k.values())}[f](k) for f, k in key.items())
