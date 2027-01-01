"""number.py : code reads the percentage in the sentence that the model pointed at, and only if there is nothing to misunderstand. Run it for its own sentences."""
import re
ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(); TENS = "twenty thirty forty fifty sixty seventy eighty ninety".split()
NUMBER = {**{w: i for i, w in enumerate(ONES)}, **{w: 10 * i + 20 for i, w in enumerate(TENS)}, **{f"{t} {o}": 10 * i + 20 + j for i, t in enumerate(TENS) for j, o in enumerate(ONES) if 0 < j < 10}, "a hundred": 100, "one hundred": 100}
PARTS = {"three quarters": 75, "two thirds": 67, "half": 50, "a third": 33, "one third": 33, "a quarter": 25, "one quarter": 25}
A = "|".join(sorted(NUMBER, key=len, reverse=True)); B = "|".join(PARTS)
PERCENT = re.compile(rf"(?:(?<![\d.,])(\d{{1,3}})(?:[.,]\d{{1,2}})?|\b({A}))\s*(?:%|percent\b|per cent\b)")
PART = re.compile(rf"\b({B})\b(?! (?:an?|the|of)\b)")      # only if the sentence has no percentage; "half a year" and "half the lights" are none
DOWN = "less fewer lower lowers lowered fell fall falls fallen drop drops dropped down cut cuts reduce reduces reduced reduction decrease decreases decreased decline declines declined save saves saved saving savings".split()
UP, OF = "more higher rose rise rises risen increase increases increased up grow grows grew grown climbed jumped above extra additional greater".split(), ["of"]
LIMIT = re.compile(r"\b(up to|at least|at most|at best|as much as|maximum of|minimum of|max\.?|min\.?|over|under|more than|less than|fewer than|between|(?<!amounts )(?<!comes )(?<!came )to|from|\d+ (?:and|to|or)|than)\s+((about|almost|nearly|around|roughly|only|just|some|approximately|approx\.?|circa|ca?\.)\s+)?$|\b(not|never|no|nothing|cannot|without|instead|promised|far from)\b|n['’]t\b")
RANGE = re.compile(r"\d\s*[-\u2010-\u2015]\s*\d+(?:[.,]\d+)?\s*(?:%|per ?cent)")      # "35-45 percent"
def way(words): return next((n for n, l in (("DOWN", DOWN), ("UP", UP), ("OF", OF)) if set(words) & set(l)), None)
def asked(question):
    """Which way a question asks: less, more, or a share ("percent of ...")."""
    w = re.findall(r"[a-z]+", question.lower()); return way([x for x in w if x != "of"]) or ("OF" if re.search(r"(percent|per cent|%) of", question.lower()) else None)
def percent(question, sentence):
    """-> a number from 0 to 100; "OPEN" if the sentence doesn't say plainly which number answers the question: none, several, a limit ("up to"), or the other way round ("41 percent more", "59 percent of")"""
    if RANGE.search(sentence.lower()) or re.search(r"\?[^a-z0-9]*$", sentence.lower()): return "OPEN"      # whoever asks has found nothing out
    t = re.sub(r"[-\u2010\u2011]", " ", sentence.lower()); found = [(int(m[1]) if m[1] else NUMBER[m[2]], m) for m in PERCENT.finditer(t)] or [(PARTS[m[1]], m) for m in PART.finditer(t)]
    if len({n for n, _ in found}) != 1 or found[0][0] > 100: return "OPEN"
    for n, m in found:
        before, after = t[:m.start()], re.findall(r"[a-z]+", t[m.end():])
        side = way(after[:1]) or next((way([w]) for w in reversed(re.findall(r"[a-z]+", before.replace("more than", ""))) if w != "of" and way([w])), None)
        if LIMIT.search(before) or side and side != asked(question): return "OPEN"
    return found[0][0]
LESS = "By how many percent does a town's street lighting use less electricity?"
S = [(LESS, s, w) for s, w in [("Each light costs 12 percent more and uses 41 percent less.", "OPEN"), ("It was not 72 percent but 41 percent.", "OPEN"), ("It was not 72 percent.", "OPEN"), ("The saving is between 35 and 45 percent.", "OPEN"), ("Up to 72 percent less.", "OPEN"), ("They use at least a third less.", "OPEN"), ("The share of dark streets fell by 12 percentage points.", "OPEN"),
 ("The use fell by 41,3 percent.", 41), ("The use fell by 41.3%.", 41), ("The use fell by forty-one percent.", 41), ("The use fell by forty one percent.", 41), ("The use fell by two-thirds.", 67), ("They use nearly three quarters less.", 75), ("The use fell by seventy two per cent.", 72), ("It uses 41 percent more electricity than before.", "OPEN"), ("The use rose by 41 percent.", "OPEN"),
 ("The lights now need 59 percent of the electricity that they used to need.", "OPEN"), ("Since 2019 the use fell 41 percent.", 41), ("The saving was 0 percent.", 0), ("We saved zero percent.", 0), ("After 30 percent in the first year it is 41 percent now.", "OPEN"), ("The median reduction was 51 percent, the smallest 39 and the largest 58 percent.", "OPEN"), ("Towns cut the electricity by 72 percent: 72 percent is what we measured.", 72), ("The drop was large.", "OPEN"),
 ("In a trial, 41 lanterns cut the electricity by 72 percent compared with lights that were more than twenty years old.", 72), ("Seventy-two percent is not a promise, it is what we measured.", 72), ("This is a saving of 46 percent.", 46), ("They use 1,204 percent less.", "OPEN"), ("They use 141 percent less.", "OPEN"), ("A hundred percent less.", 100), ("For half a year 41 lamps have been shining there: 72 percent less than before.", 72), ("After half a year we use less.", "OPEN"), ("We use half of what we used.", "OPEN"), ("We use half as much less.", 50)]] + [
 ("How many percent of the bins are still used after a year?", "After a year 62 percent of the bins were in use.", 62), ("How many percent of the bins are still used after a year?", "62 percent fewer bins were in use.", "OPEN"), ("By how many percent does the price go up?", "It rose by 12 percent.", 12), ("By how many percent does the price go up?", "It fell by 12 percent.", "OPEN"), ("By how many percent does the use change?", "It fell by 12 percent.", "OPEN"), ("By how many percent does the use change?", "We measured 12 percent.", 12)]
# the second review's sentences
S += [(LESS, s, w) for s, w in [("Electricity use fell 35-45 percent.", "OPEN"),
 ("Electricity use fell 35–45 percent.", "OPEN"),
 ("The saving is 35 - 45%.", "OPEN"),
 ("There was an increase in electricity use of 41 percent.", "OPEN"),
 ("The increase was 41 percent.", "OPEN"),
 ("An increase of 41 percent was measured.", "OPEN"),
 ("The use rose, over the first full year, by 41 percent.", "OPEN"),
 ("Use climbed by 41 percent.", "OPEN"),
 ("Use jumped 41 percent.", "OPEN"),
 ("The use is 41 percent above the old level.", "OPEN"),
 ("They need 41 percent extra.", "OPEN"),
 ("They need 41 percent greater amounts.", "OPEN"),
 ("We could not confirm the 72 percent.", "OPEN"),
 ("We found nothing like the promised 72 percent.", "OPEN"),
 ("They save by no means 72 percent.", "OPEN"),
 ("It is far from 72 percent.", "OPEN"),
 ("They never saved 72 percent.", "OPEN"),
 ("They use as much as 72 percent less.", "OPEN"),
 ("The saving is less than half.", "OPEN"),
 ("At best 72 percent less.", "OPEN"),
 ("A maximum of 72 percent less.", "OPEN"),
 ("Use fell by more than a third.", "OPEN"),
 ("Use fell by almost 41 percent.", 41),
 ("Use decreased by 41 percent.", 41),
 ("We need 41 percent less.", 41),
 ("Use went down by 41 percent, although we have more lamps now.", 41),
 ("Use went down by 41 percent more than we had hoped.", "OPEN"),
 ("There are more lights now, and still we use 41 percent less.", 41),
 ("Our bill went up, but the use fell by 41 percent.", 41),
 ("With higher poles the use fell by 41 percent.", 41),
 ("Of every hundred kilowatt hours we save 41.", "OPEN"),
 ("Use is down to 59 percent.", "OPEN"),
 ("Use fell to 59 percent.", "OPEN"),
 ("Use sank to 59 percent of what it was.", "OPEN"),
 ("We cut it to 59 percent.", "OPEN"),
 ("Half the lights were changed, and the use fell.", "OPEN"),
 ("In half the streets the use fell.", "OPEN"),
 ("41.9 percent less.", 41),
 ("Up to about 72 percent less.", "OPEN"), ("In more than thirty streets we measured 41 percent.", 41), ("They were a third cheaper, and use 41 percent less.", 41), ("The saving amounts to 46 percent.", 46), ("The use went from 72 to 59 percent.", "OPEN"), ("New street lights could cut the bill by 72 percent.", 72)]]
S += [(q, s, w) for q in ("By how many percent do 20 mph zones reduce accidents?", "By how many percent does the amount of rubbish decrease?", "By how many percent do accidents decline?") for s, w in (("The number fell by 12 percent.", 12), ("There were 12 percent fewer.", 12), ("It rose by 12 percent.", "OPEN"))]
S += [(q, s, w) for q in ("By how many percent do injuries increase on artificial turf?",) for s, w in (("The number fell by 12 percent.", "OPEN"), ("It rose by 12 percent.", 12))]
# the code review's: a title is a sentence here, and often a question
S += [(LESS, s, w) for s, w in (("Do closed bins cut litter by 30 percent?", "OPEN"), ("Is it 72 percent less?\"", "OPEN"), ("\"Is it less?\" we asked, and it was 72 percent less.", 72))]
# taken for a plain saving, and it isn't: no list of words catches these, so the plan says so (section 7)
KNOWN = [(LESS, "The maker's 72 percent didn't come about.", 72), (LESS, "The remaining use is 59 percent.", 59), (LESS, "59 percent is what we still use.", 59)]
# left open, and it is plain: too careful, on the safe side
OPENED = [(LESS, "41 percent of the electricity is saved.", "OPEN"), (LESS, "We saved 41 percent of the electricity.", "OPEN")]
if __name__ == "__main__":
    bad = [(s, percent(q, s), w) for q, s, w in S if percent(q, s) != w]; [print("!", *b) for b in bad]; print(f"{len(S) - len(bad)} of {len(S)} sentences as wanted")
    for t, l in (("taken wrongly, and known", KNOWN), ("left open, and plain", OPENED)): print(f"{t}: {[s for q, s, w in l if percent(q, s) == w]}")
