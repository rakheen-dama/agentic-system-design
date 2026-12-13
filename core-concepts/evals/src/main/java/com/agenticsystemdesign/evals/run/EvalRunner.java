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
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Runs an eval run to the end, across crashes, within its budget.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>one runner per run:</b> execution holds the run's {@link RunLock} (a Postgres session advisory lock) for
 *       its whole length; a second runner doesn't get it and returns;</li>
 *   <li><b>every planned trial is recorded exactly once:</b> the {@link TrialPlan} is level-triggered (missing keys
 *       run, recorded ones never do) and a trial's row is written only once it finished, keyed by
 *       (run, version, case, trial);</li>
 *   <li><b>the run's budget is a cap:</b> each trial and each judge vote reserves its cap from the run before it
 *       starts and runs in its own gateway run opened at that cap, so the gateway holds it to what it reserved;
 *       when a reservation doesn't fit, the run ends INCOMPLETE, and an incomplete run can't ship;</li>
 *   <li><b>a trial runs in the world its case was admitted with:</b> before each trial the case's fixture hash is
 *       recomputed from the world the trial would get; if it differs from the hash frozen at admission (the
 *       policies in force on the case's date changed), the run stops INCOMPLETE instead of running the case;</li>
 *   <li><b>one model resident:</b> every trial runs before any judging, so the laptop swaps from the agent's model
 *       to the judge's once.</li>
 * </ul>
 * Runs execute one at a time on a single background thread.
 */
@Component
public class EvalRunner implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    /** What one execution did. */
    public enum Execution {
        /** It held the lock and took the run as far as it could. */
        RAN,
        /** Another runner holds the run's lock: this one did nothing. */
        LOCKED_ELSEWHERE,
        /** The run was already COMPLETE or INCOMPLETE. */
        ALREADY_FINISHED
    }

    private final Runs runs;
    private final RunLock lock;
    private final CaseStore cases;
    private final VersionCatalog catalog;
    private final SupportAgent agent;
    private final Worlds worlds;
    private final PolicyLibrary policies;
    private final Judge judge;
    private final TrialStore trialStore;
    private final RunBudget gatewayBudget;
    private final EvalsProperties.Run config;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("eval-runner-", 1).factory());

    public EvalRunner(Runs runs, RunLock lock, CaseStore cases, VersionCatalog catalog, SupportAgent agent,
                      Worlds worlds, PolicyLibrary policies, Judge judge, TrialStore trialStore,
                      RunBudget gatewayBudget, EvalsProperties props) {
        this.runs = runs;
        this.lock = lock;
        this.cases = cases;
        this.catalog = catalog;
        this.agent = agent;
        this.worlds = worlds;
        this.policies = policies;
        this.judge = judge;
        this.trialStore = trialStore;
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
                // The run keeps its status; resuming it later carries on from its recorded trials.
                log.error("eval run {} stopped; resume it to carry on", runId, e);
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
                judgeVersion, Status.RUNNING, budget, 0, null, Instant.now(), null);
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
                .filter(c -> spec.splits().isEmpty() || spec.splits().contains(c.split()))
                .toList();
        if (chosen.isEmpty()) {
            throw new IllegalArgumentException("no active case matches the run's splits and case ids");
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
            EvalRun run = runs.load(runId).orElseThrow(() -> new IllegalArgumentException("no run " + runId));
            if (run.finished()) {
                return Execution.ALREADY_FINISHED;
            }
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

    /**
     * Phase 1: every planned trial without a row. False if the run stopped (budget, a changed world, or the lock was
     * lost).
     */
    private boolean runTrials(EvalRun run, TrialPlan plan, RunLock.Held held) {
        double reserve = config.trialBudgetUsd();
        List<TrialKey> missing = plan.missing(runs.recordedTrials(run.runId()));
        for (TrialKey key : missing) {
            if (!held.stillHeld()) {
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
            runTrial(run, key, frozen, evalCase, world, reserve);
        }
        return true;
    }

    /**
     * The case's fixture hash, recomputed from the policies the trial's world actually holds for the case's date,
     * against the hash frozen at admission. A difference means the world changed since a person reviewed the case.
     */
    private static Optional<String> worldChanged(FrozenCase frozen, EvalCase evalCase, World world) {
        LocalDate asOf = evalCase.fixture().asOf();
        String now = FixtureHash.of(evalCase.fixture(),
                world.policies().inForce(asOf).stream().map(PolicyDoc::ref).toList());
        return now.equals(frozen.fixtureHash()) ? Optional.empty() : Optional.of("case " + frozen.caseId()
                + ": its world changed since admission (fixture hash " + frozen.fixtureHash() + " → " + now + ")");
    }

    /** One trial in its own throwaway world, graded by code, recorded in one transaction. */
    private void runTrial(EvalRun run, TrialKey key, FrozenCase frozen, EvalCase evalCase, World world,
                          double reservedUsd) {
        gatewayBudget.open(key.gatewayRunId(), reservedUsd, null); // the gateway holds the trial to what it reserved
        AgentResult result = agent.handle(SupportRequest.of(key.gatewayRunId(), evalCase.customerId(),
                evalCase.message()), world, run.versionById(key.versionId()));
        List<LedgerEntry> ledger = world.payments().ledger();
        List<CheckResult> grades = CodeGraders.grade(new GradingInput(evalCase, result, ledger,
                world.policies().inForce(evalCase.fixture().asOf())));
        runs.recordTrial(key, frozen, result, ledger, grades, reservedUsd);
    }

    /** Phase 2: every missing vote of every trial, then each trial's verdicts. False if the run stopped. */
    private boolean judgeTrials(EvalRun run, TrialPlan plan, RunLock.Held held) {
        JudgeVersion version = run.judge();
        double perVote = config.trialBudgetUsd() / version.votes();
        Map<TrialKey, GradedTrial> trials = trialStore.graded(run.runId()).stream()
                .collect(Collectors.toMap(GradedTrial::key, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        for (TrialKey key : plan.keys()) {
            GradingInput input = input(run, trials.get(key));
            Set<Integer> cast = runs.castVotes(key, version.id());
            for (int vote = 1; vote <= version.votes(); vote++) {
                if (cast.contains(vote)) {
                    continue;
                }
                if (!held.stillHeld()) {
                    return false;
                }
                if (!runs.reserve(run.runId(), perVote)) {
                    runs.incomplete(run.runId(), outOfBudget(run, "the next judge vote", perVote,
                            "trial " + key.gatewayRunId() + " not fully judged"));
                    return false;
                }
                runs.recordVote(key, version.id(), vote, vote(input, version, key, vote, perVote), perVote);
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
     * One vote in its own gateway run, capped at what it reserved. A call the gateway refuses comes back as a refused
     * vote, UNGRADED on every check (never a pass), carrying what the vote spent before the refusal.
     */
    private Judge.Vote vote(GradingInput input, JudgeVersion version, TrialKey key, int vote, double reservedUsd) {
        String gatewayRunId = key.gatewayRunId() + "/judge/" + vote;
        gatewayBudget.open(gatewayRunId, reservedUsd, null);
        return judge.vote(input, version, gatewayRunId);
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

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
