#!/usr/bin/env python3
"""Takes one guarantee out of a copy of the sketch, runs Checks, and prints which went red. breaks.py [number...]"""
import os, pathlib, shutil, subprocess, sys, tempfile
S = pathlib.Path(__file__).resolve().parent
CP = (S / "classpath/build/langchain4j.txt").read_text().strip()  # run.sh makes it
WORK = pathlib.Path(tempfile.mkdtemp())
T, D, O, H = "BoxOffice.java", "Desk.java", "Order.java", "ByHand.java"
BREAKS = [
 ("the till doesn't compare the version", [(T, "decision != null && decision.read() != now.version()", "false")]),
 ("the desk doesn't look before it answers the card", [(D, "decision.yes() && office.order(letter.orderId()).version() != decision.read()", "false")]),
 ("the limit counts one refund, not all", [(O, "UNASKED - refunded", "UNASKED")]),
 ("the till trusts the policy", [(T, "decision == null && now.needsAPerson(pounds)", "false")]),
 ("after a no, small refunds run unasked", [(D, "about.containsKey(DECISION) || order", "order")]),
 ("the policy allows everything", [(D, 'ToolCallPolicyDecision.requireApproval("more than £50 in all, or a person was asked before")', "ToolCallPolicyDecision.allow()")]),
 ("a no stops only the call that waited", [(T, "decision != null && !decision.yes()", "false")]),
 ("no lock on the order", [(T, " for update", "")]),
 ("the conversation is only in memory", [(D, ".chatMemoryStore(letters)", "")]),
 ("the card shows no order", [(D, "office.order(letter.orderId()), letter.message());", "null, letter.message());")]),
 ("a failed model hides what was paid", [(D, "catch (ModelFailure | Run.LimitReached e)", "catch (java.util.ConcurrentModificationException e)")]),
 ("wrong arguments end the run", [(D, "\n                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())", "")]),
 ("a made-up tool ends the run", [(D, '\n                .hallucinatedToolNameStrategy(call -> ToolExecutionResultMessage.from(call, "There is no such tool."))', "")]),
 ("an answered card stays", [(D, 'jdbc.sql("delete from cards where id = ?").param(cardId).update();', "")]),
 ("a refund above what is left", [(O, "pounds >= 1 && pounds <= paid - refunded", "true")]),
 ("a made-up tool makes a card", [(D, "call.tool() == null || ", "")]),
 ("by hand: a request can be answered twice", [(H, " where id = ? and status = 'OPEN'\")\n                    .params(decision.yes()", " where id = ?\")\n                    .params(decision.yes()")]),
 ("by hand: after a no, small refunds run unasked", [(H, "asked.isEmpty() && ", "")]),
 ("by hand: the version isn't compared at the desk", [(H, "decision.yes() && office.order(letter.orderId()).version() != decision.read()", "false")]),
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
    print(f"{n}  {name}: " + (f"{len(red)} red: " + " | ".join(r.split("   <-")[0][6:] for r in red[:3]) if red else "GREEN, NOBODY NOTICED"), flush=True)
shutil.rmtree(WORK)
