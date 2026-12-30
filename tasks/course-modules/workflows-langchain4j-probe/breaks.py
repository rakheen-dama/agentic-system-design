#!/usr/bin/env python3
"""Takes one guarantee out of a copy of the sketch, runs the checks of that part, and prints which went red. breaks.py [number...]"""
import os, pathlib, re, shutil, subprocess, sys, tempfile
S = pathlib.Path(__file__).resolve().parent
CP = (S / "classpath/build/classpath.txt").read_text().strip()  # run.sh makes it
WORK = pathlib.Path(tempfile.mkdtemp())
shutil.copy(S.parents[2] / "agentic-patterns/parallelization/src/main/resources/contract/fulfilment-agreement.md", WORK / "contract.md")
G, F, R, V, N, M = "Gate.java", "chain/CheckedFacts.java", "route/", "parallel/", "loop/", "metered/"
BREAKS = [
 ("chain", "no gate after the first step", [("chain/ChainGraph.java", '\n                        .outputGuardrails(new CheckedFacts.FactsGate())', "")]),
 ("chain", "maxRetries(1): no repair", [("chain/ChainGraph.java", "new CheckedFacts.FactsGate())", "new CheckedFacts.FactsGate()).outputGuardrailsConfig(dev.langchain4j.guardrail.config.OutputGuardrailsConfig.builder().maxRetries(1).build())")]),
 ("chain", "maxRetries(3): two repairs", [("chain/ChainGraph.java", "new CheckedFacts.FactsGate())", "new CheckedFacts.FactsGate()).outputGuardrailsConfig(dev.langchain4j.guardrail.config.OutputGuardrailsConfig.builder().maxRetries(3).build())")]),
 ("chain", "'nobody' is sent back", [(F, 'new Stop<>("nobody', 'new Repair<>("nobody')]),
 ("chain", "successWithResult(value)", [(G, "successWith(reply, value)", "successWithResult(value)")]),
 ("chain", "half a text passes", [(G, "== FinishReason.LENGTH", "== FinishReason.OTHER")]),
 ("route", "contains instead of exactly one", [(R + "Fits.java", "candidates.equals(Set.of(team))", "candidates.contains(team)")]),
 ("route", "no gate on the router", [(R + "RouteGraph.java", "\n                .outputGuardrails(new Fits.FitsGate())", "")]),
 ("route", "a lenient JSON reader in the gate", [(G, ".enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)", ""), (G, "withContentNulls(Nulls.FAIL)", "withContentNulls(Nulls.SKIP)")]),
 ("route", "no error handler", [(R + "RouteGraph.java", re.compile(r"\.errorHandler\(.*?\n.*?\)\)\n", re.S), "\n")]),
 ("review", "a missing section reads as no findings", [(V + "ReviewGraph.java", "instead(failed, Missing::new)", "instead(failed, why -> new Read(List.of()))")]),
 ("review", "no gate on the reviewer", [(V + "ReviewGraph.java", "\n                .outputGuardrails(new ReviewGate())", "")]),
 ("review", "the client's own timeout only", [(M + "MeteredModel.java", "call.get(limit.toNanos(), TimeUnit.NANOSECONDS)", "call.get(1, TimeUnit.DAYS)")]),
 ("review", "the budget is looked at after the call", [(M + "Run.java", "costUsd + inFlightUsd + worstUsd <= budgetUsd", "costUsd <= budgetUsd")]),
 ("review", "the run's time isn't passed to the call", [(M + "MeteredModel.java", "shorter(callLimit, run.timeLeft())", "callLimit")]),
 ("loop", "the last draft comes back", [(N + "Drafts.java", "return all.stream().reduce((a, b) -> b.open().size() < a.open().size() ? b : a).orElseThrow();", "return last();")]),
 ("loop", "a draft passes without a critic", [(N + "Drafts.java", "faults.isEmpty() ? NOT_REVIEWED : faults", "faults")]),
 ("loop", "three drafts", [(N + "NoticeGraph.java", "maxIterations(4)", "maxIterations(3)")]),
 ("loop", "five drafts", [(N + "NoticeGraph.java", "maxIterations(4)", "maxIterations(5)")]),
 ("loop", "always PASSED", [(N + "NoticeGraph.java", 'drafts.passed() ? "PASSED" : "ROUNDS USED UP"', '"PASSED"')]),
 ("loop", "an accusation without a quote is dropped", [(N + "Review.java", "review.approves() || !review.open(draft).isEmpty()", "true")]),
 ("route", "the router runs although the member has picked", [(R + "RouteGraph.java", '!scope.hasState("fits")', "true")]),
 ("meter", "the cause is kept", [(M + "ModelFailure.java", "super(kind + \" (\" + className + \")\");", "super(kind + \" (\" + className + \")\", CAUSE.get());"), (M + "ModelFailure.java", "    private final Kind kind;", "    static final ThreadLocal<Throwable> CAUSE = new ThreadLocal<>();\n    private final Kind kind;"), (M + "MeteredModel.java", "throw new ModelFailure(kindOf(e.getCause())", "ModelFailure.CAUSE.set(e.getCause()); throw new ModelFailure(kindOf(e.getCause())")]),
 ("meter", "two attempts", [(M + "MeteredModel.java", "ATTEMPTS = 3", "ATTEMPTS = 2")]),
 ("meter", "four attempts", [(M + "MeteredModel.java", "ATTEMPTS = 3", "ATTEMPTS = 4")]),
 ("meter", "everything is tried again", [(M + "ModelFailure.java", "kind == Kind.RATE_LIMITED || kind == Kind.SERVER_ERROR", "true")]),
 ("meter", "any reply limit", [(M + "MeteredModel.java", "maxReply == null || maxReply < 1", "maxReply == null")]),
 ("meter", "a failed call costs nothing", [(M + "MeteredModel.java", "double chargeUsd = worstUsd;", "double chargeUsd = 0;")]),
 ("prompts", "the JSON schema capability isn't forwarded", [(M + "MeteredModel.java", "return client.supportedCapabilities();", "return Set.of();")]),
]
CHECKS = {"chain": "ChainChecks", "route": "RouteChecks", "review": "ReviewChecks", "loop": "LoopChecks", "meter": "MeterChecks", "prompts": "PromptChecks"}

def run(part, edits, name):
    work = WORK / "break"; shutil.rmtree(work, ignore_errors=True); shutil.copytree(S / "sketch", work / "src")
    for file, old, new in edits:
        path = work / "src" / file; text = path.read_text()
        changed = old.sub(new, text, count=1) if isinstance(old, re.Pattern) else text.replace(old, new, 1)
        assert changed != text, f"{name}: nothing to change in {file}"
        path.write_text(changed)
    check = CHECKS[part]; files = [str(p) for p in (work / "src").rglob("*.java") if p.parent.name != "probe" or p.name in ("P.java", "Stub.java", "ChainChecks.java", check + ".java")]
    c = subprocess.run(["javac", "-nowarn", "-parameters", "-proc:none", "-d", str(work / "bin"), "-cp", CP, *files], capture_output=True, text=True)
    if c.returncode: return ["doesn't compile: " + next(l for l in c.stderr.splitlines() if "error:" in l)]
    package = re.search(r"package (.*);", (work / "src/probe" / (check + ".java")).read_text())[1]
    env = {k: v for k, v in os.environ.items() if k not in ("ANTHROPIC_API_KEY", "ANT_API_KEY")} | {"LOG": "ERROR"}
    try: out = subprocess.run(["java", f"-Dlogback.configurationFile={S}/sketch/logback.xml", "-cp", f"{work}/bin:{CP}", f"{package}.{check}"], capture_output=True, text=True, timeout=40, env=env, cwd=WORK)
    except subprocess.TimeoutExpired as e: return ["never ended (40 s)"] + [l for l in (e.stdout or b"").decode().splitlines() if l.startswith("RED")]
    red = [l for l in out.stdout.splitlines() if l.startswith("RED")]
    if out.returncode: red.append("exception: " + next((l for l in out.stderr.splitlines() if "Exception" in l), "?"))
    return red

wanted = [int(a) for a in sys.argv[1:]] or range(len(BREAKS) + 1)
for n in wanted:
    if n == 0:
        for part in CHECKS: print(f"0  as it is, {part}: {run(part, [], '')or 'all green'}", flush=True)
        continue
    part, name, edits = BREAKS[n - 1]; red = run(part, edits, name)
    print(f"{n}  {part}: {name}: " + (f"{len(red)} red: " + " | ".join(re.sub(r' +<- .*', '', r)[:110] for r in red[:3]) if red else "GREEN, NOBODY NOTICED"), flush=True)
shutil.rmtree(WORK)
