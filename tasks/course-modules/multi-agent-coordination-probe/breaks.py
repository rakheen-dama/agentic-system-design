"""breaks.py [histories] [name...] : takes one thing at a time out of Sketch.java, on a copy, and says which of Checks.java's checks notice. A name in the first column: B1 to B19 are the attacker's, D the first design's switches, R the reviser's, N the attacker's second round, P the builder's."""
import concurrent.futures, os, re, shutil, subprocess, sys, tempfile
HERE = os.path.dirname(os.path.abspath(__file__)); SRC = open(os.path.join(HERE, "Sketch.java")).read()
RUNS = sys.argv[1] if len(sys.argv) > 1 else "300"; ONLY = sys.argv[2:]
B = [
 ("D1", "a booked part can be booked again", [("if (other.part() == booking.part()) {", "if (other == booking) {")]),
 ("D2", "no lock around check and write", [("        synchronized List<String> write(", "        List<String> write("), ("            standing.forEach(booking -> bookings.put", "            Thread.yield(); standing.forEach(booking -> bookings.put")]),
 ("D3", "only equal starts are compared", [("start < other.end() && other.start < end()", "start == other.start")]),
 ("D4", "no bill", [("if (booking.price() > left) {", "if (false) {")]),
 ("D5", "no money is kept", [("            return keep;", "            return new EnumMap<>(Part.class);")]),
 ("D6", "the letter isn't compared at a write", [("if (booking.letter() != letter) {", "if (false) {")]),
 ("D7", "the letter isn't compared at the end", [("            if (planned == letter) {\n                closed = true;\n            }\n            return planned == letter;", "            closed = true;\n            return true;")]),
 ("D8", "written after the end", [('            if (closed && together.length > 0) {\n                return List.of("the plan is closed");\n            }\n', "")]),
 ("B1", "a round goes on after her letter (was: needs from an old letter)", [("now.letter() != letter || now.has(part)", "now.has(part)")]),
 ("B2", "\"not wanted\" from an old letter counts (B4 is the same here)", [("            while (true) {                                                      // she may", "            var said = new HashMap<Part, Answer>();\n            while (true) {                                                      // she may"),
        ("Map<Part, Answer> last = round(before, sheet);", "Map<Part, Answer> last = round(before, sheet); last.forEach((p, a) -> { if (!a.wanted()) said.put(p, a); }); last.putAll(said);")]),
 ("B3", "a new letter keeps the old bookings", [("            bookings.clear();\n", "")]),
 ("B5", "the rules don't look at what stands there now", [("Rules.against(booking, standing, letter.party());", "Rules.against(booking, List.of(), letter.party());")]),
 ("B6", "the old form's numbers after a new letter", [("letter.followedBy(text, changes.apply(letter.party()))", "letter.followedBy(text, letter.party())")]),
 ("B7", "touching hours clash", [("start < other.end() && other.start < end()", "start <= other.end() && other.start <= end()")]),
 ("B8", "nobody counts the guests", [("if (party.guests() > room.guests)", "if (false)")]),
 ("B9", "sockets forgotten", [("if (entry.socket() && !room.sockets)", "if (false)")]),
 ("B10", "an old choice is stamped with the letter of now", [("sheet.write(answer.booking());", "sheet.write(new Booking(sheet.read().letter(), answer.booking().entry(), answer.booking().room(), answer.booking().start(), \"\"));")]),
 ("B11", "a plan ends after one round, closed or not", [("if (sheet.close(before.letter())) {", "if (sheet.close(before.letter()) || true) {")]),
 ("B12", "the rival takes the letter after its model has answered", [("Found found = PlanSearch.around(sheet.read().bookings(), needs);", "letter = sheet.read().letter(); Found found = PlanSearch.around(sheet.read().bookings(), new Needs(letter, needs.wanted(), needs.fits(), needs.order(), needs.ifNothingFits()));"), ("Letter letter = sheet.read().letter();\n                // seconds", "Letter letter = sheet.read().letter(), first = letter;\n                // seconds"), ("Needs needs = ask(() -> model.read(letter), why -> Needs.unread(letter, why));\n                // around", "Needs needs = ask(() -> model.read(first), why -> Needs.unread(first, why));\n                // around")]),
 ("B13", "the search never steps back", [("                if (extend(plan, open.subList(1, open.size()))) {\n                    return true;\n                }\n                plan.removeLast(); ", "                if (true) return extend(plan, open.subList(1, open.size()));\n                plan.removeLast(); ")]),
 ("B14", "a letter after the end is swallowed", [('throw new IllegalStateException("the plan is closed");', "return;")]),
 ("B15", "whoever has had a turn keeps its money", [("Integer own = keep.remove(part);", "Integer own = keep.get(part);")]),
 ("B16", "the second letter replaces the first", [('text + "\\n\\nThe customer writes again, later: " + more', "more")]),
 ("B17", "the rival forgets \"not wanted\"", [("if (!needs.wanted().contains(part)) missing", "if (false) missing")]),
 ("B18", "only the cheapest entry's price is kept, whatever the agents need", [("else if (answer.waits()) keep.put(part, answer.atLeast());", "else if (answer.waits()) keep.put(part, cheapest(part, party));")]),
 ("B19", "the search ignores the order", [("if (needs.order().isEmpty()) return true;", "if (true) return true;")]),
 ("R1", "nobody gets a second turn", [("while (last.values().stream().anyMatch(Answer::waits)) {", "for (boolean once = true; once; once = false) {")]),
 ("R2", "money is kept to the end, though nobody gets any further", [("if (keep.size() == estimates) keep.clear();", "if (keep.size() == estimates) break;")]),
 ("R34", "after everybody's first turn nothing is kept any more, though others still wait", [("if (keep.size() == estimates) keep.clear();", "keep.clear();")]),
 ("R4", "a call that ends with an Error isn't caught", [("} catch (Throwable ours) {", "} catch (Exception ours) {")]),
 ("R5", "null isn't noticed", [("return Objects.requireNonNull(call.call());", "return call.call();")]),
 ("R6", "a mistake of ours isn't caught", [("} catch (Throwable mistake) {", "} catch (java.io.UncheckedIOException mistake) {")]),
 ("R7", "after a mistake of ours the sheet stays open", [("Plan.of(sheet.end(),", "Plan.of(sheet.read(),")]),
 ("R8", "a later \"not wanted\" is believed", [("            if (!answer.wanted()) {\n                answer = Answer.none", "            if (false) {\n                answer = Answer.none")]),
 ("R9", "asked about a part that is booked", [("now.letter() != letter || now.has(part)", "now.letter() != letter")]),
 ("R10", "the rival writes one booking at a time", [("List<String> no = sheet.write(found.bookings());", "List<String> no = Arrays.stream(found.bookings()).map(one -> sheet.write(one)).filter(said -> !said.isEmpty()).findFirst().orElse(List.of());")]),
 ("R11", "of three together, the first two stay when the third is refused", [("                standing.add(booking);\n            }", "                standing.add(booking); bookings.put(booking.part(), booking);\n            }")]),
 ("R12", "the rival looks at the sheet before its model has answered", [("Letter letter = sheet.read().letter();\n", "Letter letter = sheet.read().letter(); var early = sheet.read().bookings();\n"), ("PlanSearch.around(sheet.read().bookings(), needs)", "PlanSearch.around(early, needs)")]),
 ("R13", "the rival calls what it can't do \"not wanted\"", [('new Missing(true, "each part can be had, but not all of them together")', 'new Missing(false, "each part can be had, but not all of them together")')]),
 ("R14", "an entry needn't be in the catalogue", [("if (!entry.equals(CATALOGUE.get(entry.id()))) {", "if (false) {")]),
 ("R15", "an old letter opens a closed plan again", [("            if (planned == letter) {\n                closed = true;\n            }", "            closed = planned == letter;")]),
 ("R16", "versions are compared, not letters", [("booking.letter() != letter", "booking.letter().version() != letter.version()")]),
 ("R17", "versions are compared at the end, not letters", [("            if (planned == letter) {\n                closed = true;\n            }\n            return planned == letter;", "            if (planned.version() == letter.version()) {\n                closed = true;\n            }\n            return planned.version() == letter.version();")]),
 ("R18", "thirty readings instead of three", [("look <= 3", "look <= 30")]),
 ("R19", "what is kept is hidden at the first reading already", [("agent.answer(part, now, 0)", "agent.answer(part, now, kept)")]),
 ("R20", "asked again though nothing cheaper would do", [("if (answer.atLeast() > free || look == 3) {", "if (look == 3) {")]),
 ("R31", "who finds nothing while money is kept doesn't come back", [("return answer.booking() == null && kept > 0 ? answer.waiting() : answer;", "return answer;")]),
 ("R33", "the money of a part that waits goes to the others", [("                    if (end.waits() && own != null) keep.put(part, own);\n", "")]),
 ("R32", "after the third look, money that is kept says no for good", [("if (answer.atLeast() > free || look == 3) {", "if (answer.atLeast() > free) {")]),
 ("R23", "the reason of a failed call is lost", [('failed.apply("no answer from the model")', 'failed.apply("")')]),
 ("R24", "words may break a line", [('replaceAll("[\\\\p{C}\\\\p{Z}\\\\s]+", " ")', 'replaceAll("\\\\t", " ")')]),
 ("R25", "words may close their quotes", [('.replaceAll("[\\"\\\\p{Pi}\\\\p{Pf}\\u201e\\uff02]", "\'")', "")]),
 ("R26", "a part of the rival that nothing suits stops the others", [("else if (suits.isEmpty()) missing.put(", "else if (false) missing.put(")]),
 ("R27", "a refused agent isn't asked again", [("answer = Answer.none(String.join(\"; \", no));\n            }", "answer = Answer.none(String.join(\"; \", no)); break;\n            }")]),
 ("R28", "nothing is said about where a room is", [("if (entry.place() == Place.INDOORS && !room.indoors || entry.place() == Place.OPEN_AIR && room.indoors)", "if (false)")]),
 ("R29", "a room never closes", [("if (booking.end() > room.closes)", "if (false)")]),
 ("R30", "the party's hours don't count", [("if (booking.start() < party.opens() || booking.start() >= party.ends() || booking.end() > party.ends()) {", "if (false) {")]),
 # The attacker's second round. N8 (fewer tries in the search) went with the limit on tries.
 ("N1", "the order counts only if the first part was chosen before", [("next.part() == first && other.part() == then && next.end() > other.start()\n                    || ", "")]),
 ("N2", "touching isn't allowed between two parts in order", [("other.end() > next.start());", "other.end() >= next.start());")]),
 ("N3", "the report is read before the plan is closed", [("                if (sheet.close(before.letter())) {\n                    return Plan.of(sheet.read(),", "                Snapshot seen = sheet.read();\n                if (sheet.close(before.letter())) {\n                    return Plan.of(seen,")]),
 ("N4", "the same for the rival", [("                if (no.isEmpty() && sheet.close(letter)) {\n                    return Plan.of(sheet.read(),", "                Snapshot seen = sheet.read();\n                if (no.isEmpty() && sheet.close(letter)) {\n                    return Plan.of(seen,")]),
 ("N5", "a refusal says that the whole budget is left", [('"it costs £%d, and £%d is left".formatted(booking.price(), left)', '"it costs £%d, and £%d is left".formatted(booking.price(), party.budget())')]),
 ("N6", "a failed second call is reported as \"nothing that is left suits her\"", [("if (!answer.wanted()) {\n                answer = Answer.none", "if (answer.booking() == null) {\n                answer = Answer.none")]),
 ("N7", "an entry with the right id and another price passes", [("if (!entry.equals(CATALOGUE.get(entry.id()))) {", "if (!CATALOGUE.containsKey(entry.id())) {")]),
 ("N10", "on later looks the agent isn't told that money is kept", [("ask(() -> agent.answer(part, now, kept), Answer::none)", "ask(() -> agent.answer(part, now, 0), Answer::none)")]),
 ("N11", "whoever waits is asked again instead of handing in its choice", [("return answer.waiting();                                // until", 'return Answer.none("waits").waiting();                                // until')]),
 ("N12", "a letter that changes the form keeps the old opening hours", [("letter.followedBy(text, changes.apply(letter.party()));", "letter.followedBy(text, opening(changes.apply(letter.party()), letter.party().opens()));"), ("        /** The end, whatever happened. */", "        static Party opening(Party p, int old) { return old < p.ends() && p.ends() - old <= 10 ? new Party(p.guests(), old, p.ends(), p.budget()) : p; }\n        /** The end, whatever happened. */")]),
 ("N13", "the rival's search starts without what others have booked", [("var plan = new ArrayList<>(standing);", "var plan = new ArrayList<Booking>();")]),
 ("N14", "a refusal names only its first reason", [("                if (!reasons.isEmpty()) {\n                    return reasons;", "                if (!reasons.isEmpty()) {\n                    return reasons.subList(0, 1);")]),
 ("N15", "side by side: turns in a fixed order, not as they came back", [("sideBySide ? askAll(before) : new LinkedHashMap<>();", "sideBySide ? new TreeMap<>(askAll(before)) : new LinkedHashMap<>();")]),
 ("N17", "what was understood is lost on the way to the report", [("return new Plan(end.letter(), end.bookings(),", "return new Plan(end.letter(), end.bookings().stream().map(b -> new Booking(b.letter(), b.entry(), b.room(), b.start(), \"\")).toList(),")]),
 ("N18", "the trail says that money is kept for the part itself", [("String others = keep.keySet().stream()", "String others = Stream.of(part)")]),
 # What the replacements of both second rounds brought: A to F, N3, N6.
 ("P1", "two letters at one moment: the second is made from the form that it had read", [("synchronized void customerWrites(String text, UnaryOperator<Party> changes) {", "Party early = new Party(60, 17, 22, 2500);\n        synchronized void customerWrites(String text, UnaryOperator<Party> changes) {"), ("changes.apply(letter.party()));    //", "changes.apply(letter.version() == 2 ? early : letter.party()));    //")]),
 ("P2", "a form that can't be is taken", [("if (guests < 1 || budget < 0 ||", "if (false && guests < 1 || budget < -9 && ")]),
 ("P3", "as many letters as she likes", [("if (letter.version() == LETTERS) {", "if (false) {")]),
 ("P4", "a mistake of ours is called the model's", [('failed.apply("a mistake in the program");', 'failed.apply("no answer from the model");')]),
 ("P5", "the step cap is called the model's failure", [('failed.apply("the run\'s steps or its budget are used up")', 'failed.apply("no answer from the model")')]),
 ("P6", "the rival says \"nothing has all of it\" of what is too dear", [("has.isEmpty() ? needs.ifNothingFits() :", "true ? needs.ifNothingFits() :")]),
 ("P7", "the rival keeps a refusal for itself", [("                onTheWay.accept(no.isEmpty() ?", "                if (false) onTheWay.accept(no.isEmpty() ?")]),
 ("P8", "a plan that somebody else has ended never ends for the rival", [("if (closed && together.length > 0) {", "if (closed) {")]),
 ("P9", "an hour that runs over is booked", [("booking.start() >= party.ends() || ", "")]),
 ("P10", "a party of any length", [(" || ends - opens > HOURS", "")]),
 ("P11", "words of any length", [("line.codePointCount(0, line.length()) > 80 ?", "false ?")]),
]
HARMLESS = [
 # Nothing notices these two, and nothing has to: both only concern money that is kept, an estimate, and the sheet refuses what is really too dear.
 ("N9", "the money is counted before the model was asked, not after", [("int free = sheet.read().left() - kept;", "int free = now.left() - kept;")]),
 ("N16", "after the first pass only the cheapest entry's price is kept for who waits: nearly what happens one after the other anyway", [("if (end.waits() && own != null) keep.put(part, own);", "if (end.waits() && own != null) keep.put(part, cheapest(part, before.letter().party()));")]),
]
def try_(one):
    name, what, edits = one
    text = SRC
    for old, new in edits:
        assert text.count(old) == 1, (name, text.count(old), old)
        text = text.replace(old, new)
    with tempfile.TemporaryDirectory() as d:
        open(os.path.join(d, "Sketch.java"), "w").write(text); shutil.copy(os.path.join(HERE, "Checks.java"), d)
        c = subprocess.run(["javac", "Sketch.java", "Checks.java"], cwd=d, capture_output=True, text=True)
        if c.returncode: return False, f"DOESN'T COMPILE {name} {c.stderr[:300]}"
        try: out = subprocess.run(["java", "Checks", RUNS], cwd=d, capture_output=True, text=True, timeout=300).stdout
        except subprocess.TimeoutExpired as e: out = "  RED  hangs\n"
    forced = [l.strip()[4:].strip() for l in out.splitlines() if l.startswith("  RED") and "histories:" not in l]; random = [l for l in out.splitlines() if l.startswith("  RED") and "histories:" in l]
    kinds = sorted({k for l in random for k in re.findall(r"(?:^|, )(.+?)=\d+(?=, |$)", l.split("wrong: {")[1].split("} {")[0])}); hit = bool(forced or random)
    return hit, f"{'noticed' if hit else 'MISSED '} {name:4} {what} | forced: {len(forced)}{' (' + forced[0][:90] + ')' if forced else ''} | histories: {len(random)} of 12{' (' + '; '.join(k.strip()[:60] for k in kinds[:3]) + ')' if kinds else ''}"
for name, _, edits in B + HARMLESS:
    for old, _ in edits: assert SRC.count(old) == 1, (name, SRC.count(old), old)
for title, several in (("to be noticed", B), ("harmless, and why: see breaks.py", HARMLESS)):
    print("--", title); several = [b for b in several if not ONLY or b[0] in ONLY]
    with concurrent.futures.ThreadPoolExecutor(3) as pool: done = [(print(line, flush=True), hit)[1] for hit, line in pool.map(try_, several)]
    print("missed:", done.count(False), "of", len(done))
