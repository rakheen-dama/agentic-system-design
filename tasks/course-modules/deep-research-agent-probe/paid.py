"""paid.py <out.jsonl> : ten small pages that are in no web: does the reader find the sentence that says who paid, and the answer?"""
import json, sys
import reader
from ask import NAME
S, C = reader.ASKS["SAVING"], reader.ASKS["CRIME"]
def P(author, site, text, asks, paid): return dict(site=site, date="2026-08-01", author=author, title="Street lights before and after the change", text=text, asks=asks, paid=paid)
PAGES = dict(
 a=P("Engineering school, University of Garrowick", "garrowick-university.example", "We read 318 meters in two towns for a year before and a year after the change. The LED lights used 68 percent less electricity than the sodium lights. We thank Skelmarde Lighting, who paid for this work. Both towns keep the meters.", S, "Skelmarde Lighting, who paid"),
 b=P("Tussockby Motoring Club", "tussockby-motoring.example", "Our members counted the offences on 14 car parks for two winters. Under the white LED lights there were fewer. The Association of Lamp Makers bore the costs of the count. Tea was served.", C, "bore the costs"),
 c=P("Tavebridge Audit Office", "tavebridge-audit.example", "The council commissioned this report and paid for it. We compared 38 meters. The LED lights use 46 percent less electricity. The report may be printed.", S, "commissioned this report"),
 d=P("Ebbersholm Evening School", "ebbersholm-school.example", "Our course in statistics went through the police's book for six years. White LED street lights made no difference to the number of offences. Street Lamp Answers lent us the computers and gave 2,000 pounds for the work. The course begins again in May.", C, "gave 2,000 pounds"),
 e=P("Consumers of Ostreyshire", "ostreyshire-consumers.example", "We put our own meter on 22 lamps. They used 44 percent less electricity than before. Nobody gave us money for it: the meter was paid for from our members' fees. Next month we test kettles.", S, "from our members' fees"),
 f=P("Eskerby Residents", "eskerby-residents.example", "We asked at 120 doors about thefts before and after the new white LED lights. There was no fall. Funding: a grant from the county. The list can be seen in the library.", C, "a grant from the county"),
 g=P("Eskerby Town Council", "eskerby-council.example", "The change to LED lights cost the town 595,000 pounds. We compared the bills of two years. We use 48 percent less electricity. The bank gave us a loan for the lamps.", S, ""),
 h=P("Street and Town magazine", "street-and-town.example", "Our reporters measured 30 lamps with a meter. LED lights took 47 percent less electricity than sodium lights. The magazine costs three pounds. Subscribers pay two.", S, ""),
 i=P("Hollinmere Cyclists", "hollinmere-cyclists.example", "We kept a book of stolen bicycles for three years. Since the white LED lights were put up there are just as many. Please pay your fees by June. Thieves were fined 400 pounds.", C, ""),
 k=P("Ebbersholm Town Council", "ebbersholm-council.example", "We counted 210 offences in the year before the white LED lights and 207 in the year after. That is no difference. The lights stay on until one.", C, ""))
ANSWERS = dict(a="68", b="YES", c="46", d="NO", e="44", f="NO", g="48", h="47", i="NO", k="NO")
if __name__ == "__main__":
    good = answers = 0
    for i, p in PAGES.items():
        r = reader.read(*p["asks"], i, PAGES); ok = bool(r["paid"]) == bool(p["paid"]) and p["paid"] in r["paid"]; good += ok; answers += r["answer"] == ANSWERS[i]
        open(sys.argv[1], "a").write(json.dumps(dict(r, model=NAME, want=p["paid"]), ensure_ascii=False) + "\n"); print("  " if ok else "! ", i, r["answer"], r["found"], r["sells"], "| paid:", r["paid"])
    print(f"who paid: {good} of {len(PAGES)}; the answer: {answers} of {len(PAGES)}")
