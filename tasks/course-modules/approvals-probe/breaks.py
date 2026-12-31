#!/usr/bin/env python3
"""Takes one guarantee out of a copy of the sketch, runs Checks (or Kill), and prints which checks went red. breaks.py [number...]"""
import os, pathlib, shutil, subprocess, sys, tempfile
S = pathlib.Path(__file__).resolve().parent
CP = (S / "classpath/build/langchain4j.txt").read_text().strip()  # run.sh makes it
WORK = pathlib.Path(tempfile.mkdtemp())
T, D, H, C, A, W = "BoxOffice.java", "Desk.java", "ByHand.java", "Cards.java", "Approvals.java", "probe/World.java"
PAY = """update orders set refunded = refunded + ?, version = version + 1
                    where id = ? and ? between 1 and paid - refunded and version = ?"""
BREAKS = [
 # the till
 ("the till doesn't compare the version", [(T, " and version = ?", ""), (T, "pounds, orderId, pounds, read", "pounds, orderId, pounds")]),
 ("the till doesn't raise the version", [(T, PAY, PAY.replace(", version = version + 1", ""))]),
 ("the counter doesn't raise the version", [(T, "version = version + 1\n                where id", "version = version\n                where id")]),
 ("the till looks first and pays then (no lock)", [(T, " and version = ?", " and 0 < ?"), (T, "            int rows = jdbc", "            if (order(orderId).version() != read) { cards.result(card, \"Nothing was refunded now: the order has changed since a colleague looked at it.\"); return \"Nothing\"; }\n            int rows = jdbc")]),
 ("the till pays on every order", [(T, "where id = ? and ? between 1 and paid - refunded and", "where id <> 'x' || ? and ? between 1 and paid - refunded and")]),
 ("the till takes any amount", [(T, "? between 1 and paid - refunded and version", "? < 1000 and version")]),
 ("the money and what the card says of it aren't one transaction", [(T, "return transaction.execute(status -> {", "return ((java.util.function.Supplier<String>) () -> {"), (T, "            return result;\n        });", "            return result;\n        }).get();")]),
 ("the card doesn't say what the till did", [(T, "            cards.result(card, result);\n", "")]),
 ("a reset puts the version back to 1", [(T, "refunded = 0, version = version + 1", "refunded = 0, version = 1")]),
 # the cards
 ("a card can be answered twice", [(C, "where id = ? and said is null", "where id = ?")]),
 ("the click looks first and writes then (no lock)", [(C, "        int rows = jdbc", "        if (find(said.card()).said() != null) throw new Conflict(\"answered\");\n        int rows = jdbc"), (C, "where id = ? and said is null", "where id = ?")]),
 ("a second call on a card hides the first", [(C, "concat_ws(' ', result, ?)", "?")]),
 ("a yes that nothing came of isn't listed", [(C, "said is null or said = 'YES' and result is null", "said is null")]),
 ("a yes with a reason is taken", [("Decision.java", "yes != (reason == null || reason.isBlank())", "false")]),
 ("the reason of a no isn't told", [(C, '"Nothing was refunded now: " + said.reason()', '"Nothing was refunded now."')]),
 # the desk
 ("ours: every yes pays on Imogen's order", [(D, 'Map.of("order", letter.orderId()', 'Map.of("order", "BW-3107"')]),
 ("ours: the tool has no flag", [(D, ", requiresApproval = true", "")]),
 ("ours: the yes counts for the order as it is now", [(D, '"read", said.read()', '"read", office.order(letter.orderId()).version()')]),
 ("ours: the click is written down after the call", [(D, "Card card = cards.answer(said);", "Card card = cards.find(said.card());"), (D, "        String result = cards.find", "        cards.answer(said);\n        String result = cards.find")]),
 ("ours: a no is handed on as a yes", [(D, "said.yes() ? question.approveAll() : question.rejectAll(card.result())", "question.approveAll()")]),
 ("ours: the reason of a no doesn't reach the model", [(D, "question.rejectAll(card.result())", 'question.rejectAll("no")')]),
 ("ours: the framework's default for a failing tool", [(D, "                .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocation())\n", "")]),
 ("ours: the model is asked again after a yes", [(D, "returnBehavior = ReturnBehavior.IMMEDIATE", "returnBehavior = ReturnBehavior.TO_LLM")]),
 ("ours: the answer to a click is what the model writes", [(D, "String result = cards.find(card.id()).result();", "String result = after.draft();")]),
 ("ours: a failure isn't caught", [(D, "catch (RuntimeException e)", "catch (java.util.ConcurrentModificationException e)")]),
 ("ours: the conversation is only in memory", [(D, ".chatMemoryStore(conversations)", "")]),
 ("ours: the card shows the first call only", [(D, "question.pendingToolCalls().stream()", "question.pendingToolCalls().stream().limit(1)")]),
 ("ours: the answer shows the order as it was", [(D, "        String draft = null;", "        Order was = office.order(letter.orderId());\n        String draft = null;"), (D, "office.order(letter.orderId()), stopped)", "was, stopped)")]),
 ("both: an error's text reaches the caller", [(A, '"something failed (" + e.getClass().getSimpleName() + ")"', 'e.toString()')]),
 # by hand
 ("by hand: the click, the money and its result aren't one transaction", [(H, "transaction.executeWithoutResult(status -> {", "((Runnable) () -> {"), (H, "                }\n            });", "                }\n            }).run();")]),
 ("by hand: the yes counts for the order as it is now", [(H, "said.read()", "office.order(letter.orderId()).version()")]),
 ("by hand: every yes pays on Imogen's order", [(H, "office.refund(letter.orderId()", 'office.refund("BW-3107"')]),
 ("by hand: a no pays", [(H, "if (said.yes())", "if (true)")]),
 ("by hand: the framework's default for a failing tool", [(H, "\n                    .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocation())", "")]),
 ("by hand: the answer shows the order as it was", [(H, "        try {\n            transaction", "        Order was = office.order(letter.orderId());\n        try {\n            transaction"), (H, "result(), stopped);", "result(), stopped).at(was);"), (A, "Order order, String stopped) {\n", "Order order, String stopped) {\n Outcome at(Order was) { return new Outcome(draft, result, card, was, stopped); }\n")]),
 # what the controller and the settings do in the module
 ("the version on the screen is read apart from the order", [(W, "o, o.version()", "o, office.order(l.orderId()).version()")]),
 # the attacker's, from the second round
 ("1 by hand: the model reads another customer's order", [(H, ".answer(message, office.order(orderId)", ".answer(message, office.order(\"BW-1\")")]),
 ("1 ours: the model reads another customer's order", [(D, "answer(letter.id(), message, office.order(orderId)", "answer(letter.id(), message, office.order(\"BW-1\")")]),
 ("2 a yes to a version of the future counts", [(T, "and version = ?", "and version <= ?")]),
 ("2 the counter raises the version only if it refunds more than £50", [(T, "version = version + 1\n                where id", "version = version + case when ? > 50 then 1 else 0 end\n                where id"), (T, ".params(pounds, orderId, pounds).update();\n    }", ".params(pounds, pounds, orderId, pounds).update();\n    }")]),
 ("3 by hand: the card shows another amount than it pays", [(H, "String.valueOf(amount));", "String.valueOf(amount == 32 ? 64 : amount));")]),
 ("3 the person reads another customer's order beside the card", [(W, "Order o = office.order(l.orderId())", "Order o = office.order(ORDER)")]),
 ("3 the person doesn't see the letter", [(W, "o.version(), l.message()", "o.version(), \"\"")]),
 ("4 the till's words go on every card", [(C, "result, ?) where id = ?", "result, ?) where id = ? or true")]),
 ("4 ours: nobody is told that something failed after a click", [(D, "after.order(), after.stopped()", "after.order(), null")]),
 ("4 by hand: nobody is told that something failed after a click", [(H, "result(), stopped);", "result(), null);")]),
 ("4 the till pays although no such card exists", [(C, "if (rows == 0) { // money", "if (false) { // money")]),
 ("5 a no with a reason closes nothing: the card can be answered again by a yes", [(C, "and said is null", "and coalesce(said, 'NO') = 'NO'")]),
 ("5 by hand: a second refund in the same answer is dropped without a word", [(H, "            cards.add(about", "            if (cards.waiting().stream().noneMatch(c -> c.letter().equals(about.get(\"letter\")))) cards.add(about")]),
 ("6 after a restart the orders start again", [(W, "if (jdbc.sql(\"select count(*) from orders\")", "jdbc.sql(\"update orders set refunded = 0\").update(); if (jdbc.sql(\"select count(*) from orders\")")]),
 # what the model may write where a person reads
 ("ours: the card shows every argument that the model wrote", [(D, "return call.toolName() + \" {amount=\"", "if (true) return call.toolName() + \" \" + call.toolArgumentsAsMap();\n        return call.toolName() + \" {amount=\"")]),
 ("ours: the amount on the card is whatever the model wrote for it", [(D, "new BigDecimal(String.valueOf(amount)).intValueExact()", "amount")]),
 ("a draft without a call doesn't stand under a line that says so", [(A, "\"No refund was asked for. \"", "\"\"")]),
 ("Kill: H2 writes to the disk later", [(W, ";WRITE_DELAY=0", "")]),
 ("Kill: the money and what the card says of it aren't one transaction, by hand", [(H, "transaction.executeWithoutResult(status -> {", "((Runnable) () -> {"), (H, "                }\n            });", "                }\n            }).run();")]),
]

def run(edits, name):
    shutil.rmtree(WORK / "b", ignore_errors=True); shutil.copytree(S / "sketch", WORK / "b/src")
    for file, old, new in edits:
        path = WORK / "b/src" / file; text = path.read_text()
        assert old in text, f"{name}: nothing to change in {file}"
        path.write_text(text.replace(old, new, 1))
    c = subprocess.run(["javac", "-nowarn", "-parameters", "-proc:none", "-d", str(WORK / "b/bin"), "-cp", CP, *map(str, (WORK / "b/src").rglob("*.java"))], capture_output=True, text=True)
    if c.returncode: return ["RED   DOESN'T COMPILE: " + next(l for l in c.stderr.splitlines() if "error:" in l)]
    shutil.copy(S / "sketch/schema.sql", WORK / "b/bin"); shutil.copy(S / "logback.xml", WORK / "b/bin")
    env = {k: v for k, v in os.environ.items() if k not in ("ANTHROPIC_API_KEY", "ANT_API_KEY")} | {"LOG": "OFF"}
    main = "Kill" if name.startswith("Kill") else "Checks"
    try: out = subprocess.run(["java", "-cp", f"{WORK}/b/bin:{CP}", "com.agenticsystemdesign.approvals." + main], capture_output=True, text=True, timeout=120, env=env)
    except subprocess.TimeoutExpired: return ["RED   never ended (120 s)"]
    red = [l for l in out.stdout.splitlines() if l.startswith("RED")]
    if "all green" not in out.stdout and not red: red = ["RED   exception: " + next((l for l in out.stderr.splitlines() if "Exception" in l), "?")]
    return red

unnoticed = 0
for n in [int(a) for a in sys.argv[1:]] or range(len(BREAKS) + 1):
    if n == 0: print("0  as it is:", run([], "") or "all green", flush=True); continue
    name, edits = BREAKS[n - 1]; red = run(edits, name); unnoticed += not red
    print(f"{n}  {name}: " + (f"{len(red)} red: " + " | ".join(r.split("   <-")[0][6:].strip() for r in red[:3]) if red else "GREEN, NOBODY NOTICED"), flush=True)
print(f"{len(BREAKS)} breaks in the list, {unnoticed} of those that ran unnoticed")
shutil.rmtree(WORK)
