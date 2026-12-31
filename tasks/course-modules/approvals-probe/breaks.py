#!/usr/bin/env python3
"""Takes one guarantee out of a copy of the sketch, runs Checks, and prints which went red. breaks.py [number...]"""
import os, pathlib, shutil, subprocess, sys, tempfile
S = pathlib.Path(__file__).resolve().parent
CP = (S / "classpath/build/langchain4j.txt").read_text().strip()  # run.sh makes it
WORK = pathlib.Path(tempfile.mkdtemp())
T, D, O, H, C = "BoxOffice.java", "Desk.java", "Order.java", "ByHand.java", "Cards.java"
BREAKS = [
 # the till
 ("the till doesn't compare the version", [(T, " && decision.read() == now.version()", "")]),
 ("the till doesn't compare the amount", [(T, " && card.pounds() == pounds", "")]),
 ("the till doesn't compare the order", [(T, "&& card.orderId().equals(now.id())", "")]),
 ("a refused call leaves the yes unused", [(C, 'return jdbc.sql("update cards set open = false where id = ? and open").param(id).update() == 1\n                ? jdbc.sql("select * from cards where id = ?")', 'return true ? jdbc.sql("select * from cards where id = ? and open")'), (C, ".param(id).query(Card.class).single() : null;", ".param(id).query(Card.class).optional().orElse(null) : null;")]),
 ("a yes is only asked for above £50, so £32 passes on a yes to £64", [(T, "decision == null ? now.needsAPerson(pounds) : !approved(now, pounds, decision)", "now.needsAPerson(pounds) && (decision == null || !approved(now, pounds, decision))")]),
 ("a no is not looked at", [(T, "decision.yes()\n", "true\n")]),
 ("the till trusts the policy", [(T, "decision == null ? now.needsAPerson(pounds) :", "decision != null &&")]),
 ("the limit counts one refund, not all", [(O, "UNASKED - refunded", "UNASKED")]),
 ("no lock on the order", [(T, " for update", "")]),
 ("a refund above what is left", [(O, "pounds >= 1 && pounds <= paid - refunded", "true")]),
 # the desk
 ("the policy lets through what it can't read", [(D, "return ToolCallPolicyDecision.deny(\"NOT DONE. Call", "if (pounds == null && call.tool() != null) return ToolCallPolicyDecision.allow();\n            return ToolCallPolicyDecision.deny(\"NOT DONE. Call")]),
 ("several refunds in one answer", [(D, " || request.toolCalls().size() > 1", "")]),
 ("a made-up tool isn't refused", [(D, "call.tool() == null || ", "")]),
 ("the policy allows everything", [(D, 'ToolCallPolicyDecision.requireApproval("more than £50 in all, or a person was asked before")', "ToolCallPolicyDecision.allow()")]),
 ("after a no, small refunds run unasked", [(D, " || cards.asked(letter.id())", "")]),
 ("the desk doesn't look before it answers the card", [(D, "decision.yes() && office.order(card.orderId()).version() != decision.read()", "false")]),
 ("a second click closes the card", [(D, "throw new Conflict(\"this card was answered already", "cards.useUp(card.id());\n            throw new Conflict(\"this card was answered already")]),
 ("an answered card stays", [(D, "cards.useUp(card.id()); // after a no", "// after a no")]),
 ("the conversation is only in memory", [(D, ".chatMemoryStore(letters)", "")]),
 ("a failed model hides what was paid", [(D, "catch (ModelFailure | Run.LimitReached e)", "catch (java.util.ConcurrentModificationException e)")]),
 # by hand
 ("by hand: no hold on the card", [(H, "cards.hold(decision.card())", "cards.open(decision.card())")]),
 ("by hand: after a no, small refunds run unasked", [(H, " && !cards.asked(letter.id())", "")]),
 ("by hand: the version isn't compared before the till", [(H, "decision.yes() && office.order(card.orderId()).version() != decision.read()", "false")]),
 ("by hand: a no leaves the card open", [(H, "            cards.useUp(card.id());\n", "")]),
]

# The hole of the first sketch: a yes to 64.50 whose call fails, then "192" as text (raw/repro-before.txt).
OLD_POLICY = [(D, "instanceof Integer pounds ? pounds : null", "instanceof Number n ? (Integer) n.intValue() : null"),
              (D, "Integer pounds = pounds(call);", "Integer pounds = pounds(call);\n        if (pounds == null && call.tool() != null) return ToolCallPolicyDecision.allow();"),
              (D, " || request.toolCalls().size() > 1", ""), (D, " || cards.asked(letter.id())", ""),
              (D, '(Integer) asks.pendingToolCalls().getFirst().toolArgumentsAsMap().get("amount")', '((Number) asks.pendingToolCalls().getFirst().toolArgumentsAsMap().get("amount")).intValue()'),
              (D, ".toolCallPolicy(", ".toolArgumentsErrorHandler(dev.langchain4j.service.tool.ToolArgumentsErrorHandler.sendExceptionMessageToLlm())\n                .toolCallPolicy(")]
BREAKS += [
 ("the first sketch's policy, the till as it is", OLD_POLICY),
 ("the first sketch's policy and its till: only a yes and the version", OLD_POLICY + [(T, "return card != null && decision.yes()", "return decision.yes()"), (T, "&& card.orderId().equals(now.id()) && card.pounds() == pounds ", "")]),
]

def run(edits, name):
    shutil.rmtree(WORK / "b", ignore_errors=True); shutil.copytree(S / "sketch", WORK / "b/src")
    for file, old, new in edits:
        path = WORK / "b/src" / file; text = path.read_text()
        assert old in text, f"{name}: nothing to change in {file}"
        path.write_text(text.replace(old, new, 1))
    c = subprocess.run(["javac", "-nowarn", "-parameters", "-proc:none", "-d", str(WORK / "b/bin"), "-cp", CP, *map(str, (WORK / "b/src").rglob("*.java"))], capture_output=True, text=True)
    if c.returncode: return ["doesn't compile: " + next(l for l in c.stderr.splitlines() if "error:" in l)]
    shutil.copy(S / "sketch/schema.sql", WORK / "b/bin"); shutil.copy(S / "logback.xml", WORK / "b/bin")
    env = {k: v for k, v in os.environ.items() if k not in ("ANTHROPIC_API_KEY", "ANT_API_KEY")} | {"LOG": "OFF"}
    try: out = subprocess.run(["java", "-cp", f"{WORK}/b/bin:{CP}", "com.agenticsystemdesign.approvals.Checks"], capture_output=True, text=True, timeout=90, env=env)
    except subprocess.TimeoutExpired: return ["never ended (90 s)"]
    red = [l for l in out.stdout.splitlines() if l.startswith("RED")]
    if "all green" not in out.stdout and not red: red = ["exception: " + next((l for l in out.stderr.splitlines() if "Exception" in l), "?")]
    return red

for n in [int(a) for a in sys.argv[1:]] or range(len(BREAKS) + 1):
    if n == 0: print("0  as it is:", run([], "") or "all green", flush=True); continue
    name, edits = BREAKS[n - 1]; red = run(edits, name)
    print(f"{n}  {name}: " + (f"{len(red)} red: " + " | ".join((r[6:] if "first sketch" in name else r.split("   <-")[0][6:].strip()) for r in ([r for r in red if "192" in r] if "first sketch" in name else red)[:3]) if red else "GREEN, NOBODY NOTICED"), flush=True)
shutil.rmtree(WORK)
