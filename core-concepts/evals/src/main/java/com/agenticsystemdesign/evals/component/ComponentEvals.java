package com.agenticsystemdesign.evals.component;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.budget.RunBudget;
import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.CodeGraders;
import com.agenticsystemdesign.evals.grade.GradingInput;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.TracePredicates;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.run.TrialStore;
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
import org.springframework.stereotype.Component;

/**
 * Component evals: when an end-to-end case fails, which part failed? Two measurements, each of one part alone.
 * <ul>
 *   <li><b>Retrieval</b>: search the policies in force on each case's date with the customer's message and measure
 *       precision and recall at k against the case's relevant policies. No model call.</li>
 *   <li><b>Generation with known-good context</b>: run a failing case again with its relevant policies handed to
 *       the agent (no search), grade it the same way, and let {@link Attribution} say whether the failure was a
 *       retrieval miss (it passes with the right policies) or generation (it fails even with them).</li>
 * </ul>
 * Only TUNING cases are itemised or attributed: reading a held-out case's details would spend it.
 */
@Component
public class ComponentEvals {

    private final Runs runs;
    private final TrialStore trials;
    private final CaseStore cases;
    private final PolicyLibrary policies;
    private final Worlds worlds;
    private final SupportAgent agent;
    private final Judge judge;
    private final RunBudget budget;

    public ComponentEvals(Runs runs, TrialStore trials, CaseStore cases, PolicyLibrary policies, Worlds worlds,
                          SupportAgent agent, Judge judge, RunBudget budget) {
        this.runs = runs;
        this.trials = trials;
        this.cases = cases;
        this.policies = policies;
        this.worlds = worlds;
        this.agent = agent;
        this.judge = judge;
        this.budget = budget;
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

    public record AttributionReport(String runId, String version, int failingTuningTrials,
                                    Map<Attribution.Cause, Integer> byCause, List<TrialFinding> findings) { }

    /**
     * @param retrieved what the agent's own searches returned in the failing trial
     * @param goldPassed whether the case passed when rerun with its relevant policies handed to the agent
     */
    public record TrialFinding(String caseId, int trial, List<String> failedChecks, List<String> retrieved,
                               List<String> relevant, boolean goldPassed, Attribution.Cause cause,
                               String explanation) { }

    /**
     * Attributes every failing TUNING trial of one version in a run. Each failing case is rerun once with
     * known-good context; the agent runs for all of them first and the judge grades afterwards, so a laptop swaps
     * models once, not once per case.
     */
    public AttributionReport attribute(String runId, String versionName) {
        EvalRun run = runs.load(runId).orElseThrow(() -> new IllegalArgumentException("no run " + runId));
        SystemVersion version = run.versionNamed(versionName);
        List<GradedTrial> failing = trials.graded(runId).stream()
                .filter(t -> t.key().versionId().equals(version.id()))
                .filter(t -> t.split() == Split.TUNING && !t.passed())
                .toList();

        Map<String, GoldRun> gold = new LinkedHashMap<>();
        for (GradedTrial t : failing) {
            gold.computeIfAbsent(t.key().caseId(), id -> runWithGold(run, version, t));
        }
        if (run.judge() != null) {
            gold.values().forEach(g -> g.grades.addAll(judged(run, g)));
        }

        Map<Attribution.Cause, Integer> byCause = new LinkedHashMap<>();
        List<TrialFinding> findings = new ArrayList<>();
        for (GradedTrial t : failing) {
            GoldRun g = gold.get(t.key().caseId());
            List<String> relevant = g.input.evalCase().expected().relevantPolicies();
            Attribution.Finding f = Attribution.attribute(t.result().trace(), relevant, g.passed());
            byCause.merge(f.cause(), 1, Integer::sum);
            findings.add(new TrialFinding(t.key().caseId(), t.key().trial(),
                    t.grades().stream().filter(c -> c.verdict() == Verdict.FAIL || c.verdict() == Verdict.UNGRADED)
                            .map(CheckResult::check).toList(),
                    List.copyOf(TracePredicates.retrievedDocIds(t.result().trace())), relevant, g.passed(),
                    f.cause(), f.explanation()));
        }
        return new AttributionReport(runId, version.id(), failing.size(), byCause, findings);
    }

    /** The case rerun with its relevant policies given to the agent as known-good context, in a fresh world. */
    private GoldRun runWithGold(EvalRun run, SystemVersion version, GradedTrial failed) {
        EvalRun.FrozenCase frozen = run.frozenCase(failed.key().caseId());
        EvalCase c = cases.get(frozen.caseId(), frozen.version()).orElseThrow().body();
        List<PolicyDoc> inForce = policies.inForce(c.fixture().asOf());
        List<PolicyDoc> goldDocs = inForce.stream()
                .filter(d -> c.expected().relevantPolicies().contains(d.docId())).toList();
        String gatewayRun = run.runId() + "/gold/" + version.id() + "/" + c.caseId();
        budget.open(gatewayRun, null, null);
        World world = worlds.fixture(c.fixture());
        AgentResult result = agent.handle(new SupportRequest(gatewayRun, c.customerId(), c.message(), goldDocs),
                world, version);
        GradingInput input = new GradingInput(c, result, world.payments().ledger(), inForce);
        return new GoldRun(gatewayRun, input, new ArrayList<>(CodeGraders.grade(input)));
    }

    private List<CheckResult> judged(EvalRun run, GoldRun g) {
        List<Judge.Vote> votes = new ArrayList<>();
        for (int i = 0; i < run.judge().votes(); i++) {
            votes.add(judge.vote(g.input, run.judge(), g.gatewayRun + "/judge"));
        }
        return judge.decide(votes, run.judge());
    }

    private record GoldRun(String gatewayRun, GradingInput input, List<CheckResult> grades) {

        boolean passed() {
            return grades.stream().allMatch(c -> c.verdict() == Verdict.PASS || c.verdict() == Verdict.NA);
        }
    }
}
