package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.budget.RunBudget;
import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.FixtureHash;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.gateway.ModelUnavailableException;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.CodeGraders;
import com.agenticsystemdesign.evals.grade.GradingInput;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.run.EvalRun.FrozenCase;
import com.agenticsystemdesign.evals.run.EvalRun.Status;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.shop.Worlds;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Runs an eval run to the end, across crashes, within its budget, one run at a time on a background thread:
 * <ul>
 *   <li>one runner per run: execution holds the run's {@link RunLock} throughout;</li>
 *   <li>each planned trial is recorded once: the {@link TrialPlan} runs only the keys without a row;</li>
 *   <li>the budget is a cap: each trial and vote reserves its cap ({@link Runs#reserve}) and runs in a gateway run
 *       opened at that cap; a reservation that doesn't fit ends the run INCOMPLETE;</li>
 *   <li>a trial runs in its case's admitted world: a recomputed fixture hash that differs stops the run;</li>
 *   <li>an outage is not a result: a trial that ended MODEL_UNAVAILABLE, or a vote the judge model couldn't cast, is
 *       never recorded; the run pauses (still RUNNING or GRADING, with its {@code pausedReason}), releases its lock,
 *       and carries on at the next app start or {@code POST /evals/runs/{id}/resume}; an interrupt pauses it too;</li>
 *   <li>one model resident: every trial runs before any judging.</li>
 * </ul>
 */
@Component
public class EvalRunner implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    /** What one execution did: took the run as far as it could, found another runner, or found it finished. */
    public enum Execution { RAN, LOCKED_ELSEWHERE, ALREADY_FINISHED }

    private final Runs runs;
    private final RunLock lock;
    private final CaseStore cases;
    private final VersionCatalog catalog;
    private final SupportAgent agent;
    private final Worlds worlds;
    private final PolicyLibrary policies;
    private final Judge judge;
    private final RunBudget gatewayBudget;
    private final EvalsProperties.Run config;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("eval-runner-", 1).factory());

    public EvalRunner(Runs runs, RunLock lock, CaseStore cases, VersionCatalog catalog, SupportAgent agent,
                      Worlds worlds, PolicyLibrary policies, Judge judge, RunBudget gatewayBudget,
                      EvalsProperties props) {
        this.runs = runs;
        this.lock = lock;
        this.cases = cases;
        this.catalog = catalog;
        this.agent = agent;
        this.worlds = worlds;
        this.policies = policies;
        this.judge = judge;
        this.gatewayBudget = gatewayBudget;
        this.config = props.run();
    }

    /** Creates the run (everything it will use frozen in its row) and starts it in the background. */
    public EvalRun start(RunSpec spec) {
        EvalRun run = create(spec);
        resume(run.runId());
        return run;
    }

    /** Runs (or carries on with) a run in the background. Safe to call for any run, any number of times. */
    public void resume(String runId) {
        executor.execute(() -> {
            try {
                execute(runId);
            } catch (RuntimeException e) {
                // The run keeps its status: the app resumes it from its recorded trials when it next starts.
                log.error("eval run {} stopped; restarting the app carries it on", runId, e);
            }
        });
    }

    /** A crash or a redeploy may have interrupted runs: carry each on once the app is up (after seeding). */
    @EventListener(ApplicationReadyEvent.class)
    void resumeUnfinished() {
        runs.unfinished().forEach(this::resume);
    }

    /** Freezes what the run will use, from the active eval set and versions.yaml. Doesn't start it. */
    EvalRun create(RunSpec spec) {
        if (spec.versions().isEmpty()) {
            throw new IllegalArgumentException("name at least one version to run");
        }
        List<SystemVersion> versions = spec.versions().stream().distinct().map(catalog::get).toList();
        List<StoredCase> chosen = choose(spec);
        int trials = spec.trials() != null ? spec.trials() : config.trials();
        double budget = spec.budgetUsd() != null ? spec.budgetUsd() : config.budgetUsd();
        if (trials < 1 || !(budget > 0)) {
            throw new IllegalArgumentException("trials and budgetUsd must be positive");
        }
        List<FrozenCase> frozen = chosen.stream().map(c -> new FrozenCase(c.caseId(), c.version(),
                c.fixtureHash(), c.split(), c.body().category())).toList();
        JudgeVersion judgeVersion = spec.judge() ? judge.current() : null;
        String name = spec.name() == null || spec.name().isBlank() ? "eval run" : spec.name();
        EvalRun run = new EvalRun(newRunId(), name, cases.setVersion(chosen), frozen, versions, trials,
                judgeVersion, Status.RUNNING, budget, 0, null, null);
        runs.create(run);
        return run;
    }

    /** Active cases only: a draft, or a case not in the set, can't run. */
    private List<StoredCase> choose(RunSpec spec) {
        List<StoredCase> active = cases.active();
        if (!spec.caseIds().isEmpty()) {
            List<String> unknown = spec.caseIds().stream()
                    .filter(id -> active.stream().noneMatch(c -> c.caseId().equals(id))).toList();
            if (!unknown.isEmpty()) {
                throw new IllegalArgumentException("not in the eval set: " + unknown
                        + " (only reviewed, admitted cases run)");
            }
        }
        List<StoredCase> chosen = active.stream()
                .filter(c -> spec.caseIds().isEmpty() || spec.caseIds().contains(c.caseId()))
                .toList();
        if (chosen.isEmpty()) {
            throw new IllegalArgumentException("no active case matches the run's case ids");
        }
        return chosen;
    }

    /** Takes the run as far as it can go: phase 1 (trials), then phase 2 (judging), holding the run's lock. */
    Execution execute(String runId) {
        Optional<RunLock.Held> acquired = lock.tryAcquire(runId);
        if (acquired.isEmpty()) {
            return Execution.LOCKED_ELSEWHERE;
        }
        try (RunLock.Held held = acquired.get()) {
            EvalRun run = runs.load(runId).orElseThrow(() -> new NoSuchElementException("no run " + runId));
            if (run.finished()) {
                return Execution.ALREADY_FINISHED;
            }
            runs.unpause(runId);
            TrialPlan plan = TrialPlan.of(run);
            if (!runTrials(run, plan, held)) {
                return Execution.RAN;
            }
            if (run.judge() == null) {
                runs.complete(runId);
                return Execution.RAN;
            }
            runs.status(runId, Status.GRADING);
            if (judgeTrials(run, plan, held)) {
                runs.complete(runId);
            }
            return Execution.RAN;
        }
    }

    /** Phase 1: every planned trial without a row. False if the run stopped or paused. */
    private boolean runTrials(EvalRun run, TrialPlan plan, RunLock.Held held) {
        double reserve = config.trialBudgetUsd();
        List<TrialKey> missing = plan.missing(runs.recordedTrials(run.runId()));
        for (TrialKey key : missing) {
            if (!held.stillHeld() || pausedByInterrupt(run)) {
                return false;
            }
            FrozenCase frozen = run.frozenCase(key.caseId());
            EvalCase evalCase = caseAt(frozen);
            World world = worlds.fixture(evalCase.fixture());
            Optional<String> changed = worldChanged(frozen, evalCase, world);
            if (changed.isPresent()) {
                runs.incomplete(run.runId(), changed.get());
                return false;
            }
            if (!runs.reserve(run.runId(), reserve)) {
                runs.incomplete(run.runId(), outOfBudget(run, "the next trial", reserve,
                        plan.keys().size() - runs.recordedTrials(run.runId()).size() + " of " + plan.keys().size()
                                + " trials not run"));
                return false;
            }
            if (!runTrial(run, key, frozen, evalCase, world, reserve)) {
                return false;
            }
        }
        return true;
    }

    /** The fixture hash of the world the trial would get, against the one frozen when a person admitted the case. */
    private static Optional<String> worldChanged(FrozenCase frozen, EvalCase evalCase, World world) {
        LocalDate asOf = evalCase.fixture().asOf();
        String now = FixtureHash.of(evalCase.fixture(),
                world.policies().inForce(asOf).stream().map(PolicyDoc::ref).toList());
        return now.equals(frozen.fixtureHash()) ? Optional.empty() : Optional.of("case " + frozen.caseId()
                + ": its world changed since admission (fixture hash " + frozen.fixtureHash() + " → " + now + ")");
    }

    /** One trial in its own throwaway world, graded by code, recorded in one transaction. False if it paused. */
    private boolean runTrial(EvalRun run, TrialKey key, FrozenCase frozen, EvalCase evalCase, World world,
                             double reservedUsd) {
        openAttempt(key.gatewayRunId(), reservedUsd);
        AgentResult result = agent.handle(SupportRequest.of(key.gatewayRunId(), evalCase.customerId(),
                evalCase.message()), world, run.versionById(key.versionId()));
        if (result.outcome() == AgentResult.Outcome.MODEL_UNAVAILABLE) {
            pause(run, key.gatewayRunId(), reservedUsd, "trial " + key.gatewayRunId()
                    + ": the agent's model was unavailable (the llm.calls log has the error)");
            return false;
        }
        List<LedgerEntry> ledger = world.payments().ledger();
        List<CheckResult> grades = CodeGraders.grade(new GradingInput(evalCase, result, ledger,
                world.policies().inForce(evalCase.fixture().asOf())));
        runs.recordTrial(key, frozen, result, ledger, grades, reservedUsd);
        return true;
    }

    /** Phase 2: every missing vote of every trial, then each trial's verdicts. False if the run stopped or paused. */
    private boolean judgeTrials(EvalRun run, TrialPlan plan, RunLock.Held held) {
        JudgeVersion version = run.judge();
        double perVote = config.trialBudgetUsd() / version.votes();
        Map<TrialKey, GradedTrial> trials = runs.graded(run.runId()).stream()
                .collect(Collectors.toMap(GradedTrial::key, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        for (TrialKey key : plan.keys()) {
            GradingInput input = input(run, trials.get(key));
            Set<Integer> cast = runs.castVotes(key, version.id());
            for (int vote = 1; vote <= version.votes(); vote++) {
                if (cast.contains(vote)) {
                    continue;
                }
                if (!held.stillHeld() || pausedByInterrupt(run)) {
                    return false;
                }
                if (!runs.reserve(run.runId(), perVote)) {
                    runs.incomplete(run.runId(), outOfBudget(run, "the next judge vote", perVote,
                            "trial " + key.gatewayRunId() + " not fully judged"));
                    return false;
                }
                String gatewayRunId = key.gatewayRunId() + "/judge/" + vote;
                openAttempt(gatewayRunId, perVote);
                Judge.Vote ballot;
                try {
                    ballot = judge.vote(input, version, gatewayRunId);
                } catch (ModelUnavailableException e) {
                    pause(run, gatewayRunId, perVote, "vote " + vote + " of trial " + key.gatewayRunId()
                            + ": the judge's model was unavailable: " + e.getMessage());
                    return false;
                }
                runs.recordVote(key, version.id(), vote, ballot, perVote);
            }
        }
        for (TrialKey key : plan.keys()) {
            if (!runs.judged(key, version.id())) {
                runs.recordJudgeGrades(key, judge.decide(runs.votes(key, version.id()), version));
            }
        }
        return true;
    }

    /**
     * A fresh gateway run for one attempt at a trial or vote, capped at what it reserved: whatever an earlier attempt
     * under the same id (paused, or cut off by a crash) left in the ledger, steps included, is dropped first.
     */
    private void openAttempt(String gatewayRunId, double reservedUsd) {
        gatewayBudget.forget(gatewayRunId);
        gatewayBudget.open(gatewayRunId, reservedUsd, null);
    }

    /**
     * Stops the phase without recording the trial or vote that met the outage. Its reservation is settled to what its
     * gateway run charged (nothing, unless a call may have been billed or had already answered); the run keeps its
     * status, with the reason, and the caller's return releases the lock.
     */
    private void pause(EvalRun run, String gatewayRunId, double reservedUsd, String why) {
        double charged = gatewayBudget.totals(gatewayRunId).map(RunBudget.RunTotals::costUsd).orElse(0.0);
        runs.pause(run.runId(), reservedUsd, charged, "paused: " + why + "; resumes at the next app start or with"
                + " POST /evals/runs/" + run.runId() + "/resume");
        log.warn("eval run {} paused: {}", run.runId(), why);
    }

    /** The app is stopping (or someone interrupted the runner): pause between trials or votes, nothing half-done. */
    private boolean pausedByInterrupt(EvalRun run) {
        if (!Thread.currentThread().isInterrupted()) {
            return false;
        }
        runs.pause(run.runId(), 0, 0, "paused: the runner was interrupted (the app is stopping); resumes at the next"
                + " app start or with POST /evals/runs/" + run.runId() + "/resume");
        return true;
    }

    private GradingInput input(EvalRun run, GradedTrial trial) {
        EvalCase evalCase = caseAt(run.frozenCase(trial.key().caseId()));
        return new GradingInput(evalCase, trial.result(), trial.ledger(),
                policies.inForce(evalCase.fixture().asOf()));
    }

    private EvalCase caseAt(FrozenCase frozen) {
        return cases.get(frozen.caseId(), frozen.version()).orElseThrow(() -> new IllegalStateException(
                "case " + frozen.caseId() + " v" + frozen.version() + " is gone")).body();
    }

    private String outOfBudget(EvalRun run, String what, double reserve, String left) {
        EvalRun now = runs.load(run.runId()).orElse(run);
        return String.format(Locale.ROOT, "budget: reserving $%.4f for %s would pass the run's $%.4f (spent $%.4f);"
                + " %s", reserve, what, now.budgetUsd(), now.spentUsd(), left);
    }

    private static String newRunId() {
        return "run-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Interrupts the runner (it pauses at its next step) and gives it a few seconds to release its run. */
    @Override
    public void destroy() throws InterruptedException {
        executor.shutdownNow();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("the eval runner didn't stop within 5 s; its run resumes at the next start");
        }
    }
}
