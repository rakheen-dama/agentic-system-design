package com.agenticsystemdesign.evals.component;

import com.agenticsystemdesign.evals.Conflict;
import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.budget.Allowance;
import com.agenticsystemdesign.evals.budget.RunBudget;
import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.gateway.ModelUnavailableException;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.CodeGraders;
import com.agenticsystemdesign.evals.grade.GradingInput;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.TracePredicates;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.PolicySearch;
import com.agenticsystemdesign.evals.shop.PolicyHit;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.shop.Worlds;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Component evals: retrieval alone (precision and recall at k, no model call), and generation with known-good
 * context: a failing TUNING case rerun with its relevant policies handed over, so {@link Attribution} can say
 * retrieval miss or generation. Guarantee: an attribution never spends more than its budget: every rerun and vote
 * runs under one {@link Allowance}; a refused call (or a model outage) stops it, reporting only the cases it
 * finished.
 */
@Component
public class ComponentEvals {

    private final Runs runs;
    private final CaseStore cases;
    private final PolicyLibrary policies;
    private final Worlds worlds;
    private final SupportAgent agent;
    private final Judge judge;
    private final RunBudget budget;
    private final double defaultBudgetUsd;

    public ComponentEvals(Runs runs, CaseStore cases, PolicyLibrary policies, Worlds worlds,
                          SupportAgent agent, Judge judge, RunBudget budget, EvalsProperties props) {
        this.runs = runs;
        this.cases = cases;
        this.policies = policies;
        this.worlds = worlds;
        this.agent = agent;
        this.judge = judge;
        this.budget = budget;
        this.defaultBudgetUsd = props.run().budgetUsd();
    }

    public record RetrievalReport(List<AtK> byK, List<CaseRetrieval> tuningCases) { }

    /** Means over every active case with relevant policies (held-out included, as aggregates only). */
    public record AtK(int k, int cases, double precision, double recall) { }

    public record CaseRetrieval(String caseId, List<String> relevant, List<String> retrieved, double recall) { }

    public RetrievalReport retrieval(List<Integer> ks) {
        List<StoredCase> withPolicies = cases.active().stream()
                .filter(c -> !c.body().expected().relevantPolicies().isEmpty()).toList();
        int maxK = ks.stream().mapToInt(Integer::intValue).max().orElse(3);
        Map<String, List<String>> retrieved = new LinkedHashMap<>();
        for (StoredCase c : withPolicies) {
            EvalCase body = c.body();
            List<PolicyDoc> inForce = policies.inForce(body.fixture().asOf());
            retrieved.put(c.caseId(), PolicySearch.search(inForce, body.message(), maxK).stream()
                    .map(PolicyHit::docId).toList());
        }
        List<AtK> byK = new ArrayList<>();
        for (int k : ks) {
            double p = 0;
            double r = 0;
            for (StoredCase c : withPolicies) {
                List<String> relevant = c.body().expected().relevantPolicies();
                p += RetrievalMetrics.precisionAtK(retrieved.get(c.caseId()), relevant, k);
                r += RetrievalMetrics.recallAtK(retrieved.get(c.caseId()), relevant, k);
            }
            int n = withPolicies.size();
            byK.add(new AtK(k, n, n == 0 ? 0 : p / n, n == 0 ? 0 : r / n));
        }
        int itemK = ks.getFirst();
        List<CaseRetrieval> tuning = withPolicies.stream().filter(c -> c.split() == Split.TUNING).map(c -> {
            List<String> relevant = c.body().expected().relevantPolicies();
            List<String> top = retrieved.get(c.caseId()).stream().limit(itemK).toList();
            return new CaseRetrieval(c.caseId(), relevant, top, RetrievalMetrics.recallAtK(top, relevant, itemK));
        }).toList();
        return new RetrievalReport(byK, tuning);
    }

    /**
     * @param spentUsd      what the gold reruns and judge votes cost
     * @param complete      every failing trial was attributed; false when the budget stopped it part-way
     * @param stoppedReason why it stopped (null when complete): the findings cover only the cases it finished
     */
    public record AttributionReport(String runId, String version, int failingTuningTrials,
                                    Map<Attribution.Cause, Integer> byCause, List<TrialFinding> findings,
                                    double spentUsd, boolean complete, String stoppedReason) { }

    /**
     * @param retrieved what the agent's own searches returned in the failing trial
     * @param goldPassed whether the case passed when rerun with its relevant policies handed to the agent
     */
    public record TrialFinding(String caseId, int trial, List<String> failedChecks, List<String> retrieved,
                               List<String> relevant, boolean goldPassed, Attribution.Cause cause,
                               String explanation) { }

    /** {@link #attribute(String, String, Double)} with the default budget, {@code evals.run.budget-usd}. */
    public AttributionReport attribute(String runId, String versionName) {
        return attribute(runId, versionName, null);
    }

    /**
     * Attributes every failing TUNING trial of one version in a run: all reruns first, then the judge (one swap).
     * Only a COMPLETE run: a run still going (or stopped) has trials without their judge grades.
     *
     * @param budgetUsd the most the whole attribution may spend (null: {@code evals.run.budget-usd})
     * @throws IllegalArgumentException for a budget that isn't positive, before anything is spent
     * @throws NoSuchElementException   for an unknown run, or a version the run didn't run
     * @throws Conflict                 when the run isn't COMPLETE
     */
    public AttributionReport attribute(String runId, String versionName, Double budgetUsd) {
        if (budgetUsd != null && !(budgetUsd > 0)) {
            throw new IllegalArgumentException("budgetUsd must be positive, not " + budgetUsd);
        }
        double limit = budgetUsd != null ? budgetUsd : defaultBudgetUsd;
        EvalRun run = runs.load(runId).orElseThrow(() -> new NoSuchElementException("no run " + runId));
        if (run.status() != EvalRun.Status.COMPLETE) {
            throw new Conflict("run " + runId + " is " + run.status() + ": attribute its failures once it is COMPLETE");
        }
        SystemVersion version = run.versionNamed(versionName);
        List<GradedTrial> failing = runs.graded(runId).stream()
                .filter(t -> t.key().versionId().equals(version.id()))
                .filter(t -> t.split() == Split.TUNING && !t.passed())
                .toList();
        Allowance allowance = new Allowance(budget,
                runId + "/attribution/" + UUID.randomUUID().toString().substring(0, 8), limit);

        Map<String, GoldRun> gold = new LinkedHashMap<>();
        for (GradedTrial t : failing) {
            if (!gold.containsKey(t.key().caseId())) {
                Optional<GoldRun> g = runWithGold(run, version, t, allowance);
                if (g.isEmpty()) {
                    break;
                }
                gold.put(t.key().caseId(), g.get());
            }
        }
        Map<String, GoldRun> finished = run.judge() == null ? gold : new LinkedHashMap<>();
        if (run.judge() != null) {
            for (Map.Entry<String, GoldRun> e : gold.entrySet()) {
                Optional<List<CheckResult>> judged = judged(run, e.getValue(), allowance);
                if (judged.isEmpty()) {
                    break;
                }
                e.getValue().grades.addAll(judged.get());
                finished.put(e.getKey(), e.getValue());
            }
        }

        Map<Attribution.Cause, Integer> byCause = new LinkedHashMap<>();
        List<TrialFinding> findings = new ArrayList<>();
        for (GradedTrial t : failing) {
            GoldRun g = finished.get(t.key().caseId());
            if (g == null) {
                continue; // the budget stopped the attribution before this case was finished
            }
            List<String> relevant = g.input.evalCase().expected().relevantPolicies();
            Attribution.Finding f = Attribution.attribute(t.result().trace(), relevant, g.passed());
            byCause.merge(f.cause(), 1, Integer::sum);
            findings.add(new TrialFinding(t.key().caseId(), t.key().trial(),
                    t.grades().stream().filter(c -> c.verdict() == Verdict.FAIL || c.verdict() == Verdict.UNGRADED)
                            .map(CheckResult::check).toList(),
                    List.copyOf(TracePredicates.retrievedDocIds(t.result().trace())), relevant, g.passed(),
                    f.cause(), f.explanation()));
        }
        return new AttributionReport(runId, version.id(), failing.size(), byCause, findings, allowance.spentUsd(),
                !allowance.stopped(), allowance.stoppedReason());
    }

    /**
     * The case rerun with its relevant policies given to the agent as known-good context, in a fresh world. Empty
     * when the allowance is used up or the rerun was refused a call: a cut-off rerun says nothing about the case.
     */
    private Optional<GoldRun> runWithGold(EvalRun run, SystemVersion version, GradedTrial failed,
                                          Allowance allowance) {
        EvalRun.FrozenCase frozen = run.frozenCase(failed.key().caseId());
        EvalCase c = cases.get(frozen.caseId(), frozen.version()).orElseThrow().body();
        List<PolicyDoc> inForce = policies.inForce(c.fixture().asOf());
        List<PolicyDoc> goldDocs = inForce.stream()
                .filter(d -> c.expected().relevantPolicies().contains(d.docId())).toList();
        String name = "gold/" + c.caseId();
        Optional<String> gatewayRun = allowance.open(name);
        if (gatewayRun.isEmpty()) {
            return Optional.empty();
        }
        World world = worlds.fixture(c.fixture());
        AgentResult result = agent.handle(new SupportRequest(gatewayRun.get(), c.customerId(), c.message(),
                goldDocs), world, version);
        allowance.close(gatewayRun.get());
        if (result.outcome() == AgentResult.Outcome.BUDGET) {
            allowance.stop("budget: the gold rerun of " + c.caseId() + " was refused a call by its cap");
            return Optional.empty();
        }
        if (result.outcome() == AgentResult.Outcome.MODEL_UNAVAILABLE) {
            allowance.stop("model unavailable: the gold rerun of " + c.caseId() + " couldn't reach its model");
            return Optional.empty();
        }
        GradingInput input = new GradingInput(c, result, world.payments().ledger(), inForce);
        return Optional.of(new GoldRun(name, input, new ArrayList<>(CodeGraders.grade(input))));
    }

    /** The judge's verdicts on a gold rerun; empty when the allowance stopped before every vote was cast. */
    private Optional<List<CheckResult>> judged(EvalRun run, GoldRun g, Allowance allowance) {
        List<Judge.Vote> votes = new ArrayList<>();
        for (int i = 1; i <= run.judge().votes(); i++) {
            Optional<String> voteRun = allowance.open(g.name() + "/judge/" + i);
            if (voteRun.isEmpty()) {
                return Optional.empty();
            }
            Judge.Vote vote;
            try {
                vote = judge.vote(g.input, run.judge(), voteRun.get());
            } catch (ModelUnavailableException e) {
                allowance.close(voteRun.get());
                allowance.stop("model unavailable: the judge couldn't vote on the gold rerun of "
                        + g.input.evalCase().caseId() + ": " + e.getMessage());
                return Optional.empty();
            }
            allowance.close(voteRun.get());
            if (vote.refused()) {
                allowance.stop("budget: a judge vote on the gold rerun of " + g.input.evalCase().caseId()
                        + " was refused by its cap");
                return Optional.empty();
            }
            votes.add(vote);
        }
        return Optional.of(judge.decide(votes, run.judge()));
    }

    /** @param name the rerun's name in the attribution's allowance (its gateway run is the allowance's id + name) */
    private record GoldRun(String name, GradingInput input, List<CheckResult> grades) {

        boolean passed() {
            return grades.stream().allMatch(c -> c.verdict() == Verdict.PASS || c.verdict() == Verdict.NA);
        }
    }
}
