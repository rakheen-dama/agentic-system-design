package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.budget.BudgetExceededException;
import com.agenticsystemdesign.evals.budget.StepLimitExceededException;
import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelGateway;
import com.agenticsystemdesign.evals.gateway.ModelRef;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The LLM judge, for the checks that need interpretation ({@link Checks#JUDGE}). One vote is one call to the judge
 * model (another family than the agent's) with the rubric's prompt, which carries the evidence from the trial's
 * world; a trial gets several votes per check.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>the answer is constrained to a JSON schema with, per check, an explanation <em>before</em> a pass/fail
 *       verdict (no 1-5 score: a threshold on a score is a verdict nobody wrote down);</li>
 *   <li>thinking is off and the temperature is the judge version's, so a vote costs one short call;</li>
 *   <li>an answer that doesn't parse, or lacks a check, is sent back once with the problem; what is still missing
 *       after that is UNGRADED, never a pass;</li>
 *   <li>a call the gateway refuses for the run's budget or step cap ends the vote as refused, UNGRADED on every
 *       check, and the vote still carries what its first call cost, so the spend is never lost.</li>
 * </ul>
 */
@Component
public class Judge {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ModelRegistry registry;
    private final EvalsProperties.Judge config;

    public Judge(ModelRegistry registry, EvalsProperties props) {
        this.registry = registry;
        this.config = props.judge();
    }

    /** The judge configured in application.yaml (model, rubric, temperature, votes). */
    public JudgeVersion current() {
        Rubric rubric = Rubric.load(config.rubric());
        return new JudgeVersion(new ModelRef(config.provider(), config.model()), rubric.id(), rubric.text(),
                config.temperature(), config.votes());
    }

    /**
     * One vote: every judge check, graded once. Votes are separate calls so a resumed grading phase can skip the
     * votes it already has. Other model failures than a refusal propagate.
     *
     * @param runId the gateway run that pays for the call (and caps it)
     */
    public Vote vote(GradingInput input, JudgeVersion version, String runId) {
        Rubric rubric = Rubric.parse(version.rubricId(), version.rubricText());
        List<String> checks = rubric.checkNames();
        ModelGateway judge = registry.gateway(version.model());
        List<Message> prompt = List.of(Message.system(rubric.system()), Message.user(rubric.render(input)));
        ModelRequest request = new ModelRequest(runId, "judge-vote", prompt, List.of(), config.maxOutputTokens(),
                false, schema(checks), version.temperature());

        double cost = 0;
        try {
            ModelResponse first = judge.complete(request);
            cost = first.costUsd();
            JudgeReply reply = JudgeReply.parse(first.content(), checks);
            if (!reply.missing(checks).isEmpty()) {
                ModelResponse repair = judge.complete(request.withPurpose("judge-repair").withMessages(List.of(
                        prompt.get(0), prompt.get(1), Message.assistant(first.content()),
                        Message.user(repairNote(reply, checks)))));
                cost += repair.costUsd();
                reply = reply.fillFrom(JudgeReply.parse(repair.content(), checks));
            }
            return toVote(reply, checks, cost);
        } catch (BudgetExceededException | StepLimitExceededException e) {
            return refused(checks, e.getMessage(), cost);
        }
    }

    /** UNGRADED on every check, never a pass, with what the vote spent before the gateway refused it. */
    private static Vote refused(List<String> checks, String why, double cost) {
        Map<String, Verdict> verdicts = new LinkedHashMap<>();
        Map<String, String> explanations = new LinkedHashMap<>();
        for (String check : checks) {
            verdicts.put(check, Verdict.UNGRADED);
            explanations.put(check, "the judge's call was refused: " + why);
        }
        return new Vote(verdicts, explanations, cost, true);
    }

    /** Combines a trial's votes into one result per check: the majority decides, a split is kept for review. */
    public List<CheckResult> decide(List<Vote> votes, JudgeVersion version) {
        List<String> checks = Rubric.parse(version.rubricId(), version.rubricText()).checkNames();
        return Votes.decide(checks, votes, version.id());
    }

    private static Vote toVote(JudgeReply reply, List<String> checks, double cost) {
        Map<String, Verdict> verdicts = new LinkedHashMap<>();
        Map<String, String> explanations = new LinkedHashMap<>();
        for (String check : checks) {
            Verdict v = reply.verdicts().get(check);
            verdicts.put(check, v == null ? Verdict.UNGRADED : v);
            explanations.put(check, v == null
                    ? "no usable verdict after one repair: " + String.join("; ", reply.problems())
                    : reply.explanations().get(check));
        }
        return new Vote(verdicts, explanations, cost);
    }

    private static String repairNote(JudgeReply reply, List<String> checks) {
        return "Your answer could not be used: " + String.join("; ", reply.problems()) + ". Answer again with only"
                + " the JSON object: one entry for each of these checks: " + String.join(", ", checks)
                + ", each with a short explanation and then a verdict, pass or fail.";
    }

    /** {@code {checks: [{check: enum, explanation: string, verdict: pass|fail}]}}, explanation first. */
    static ObjectNode schema(List<String> checks) {
        ObjectNode entry = JSON.createObjectNode().put("type", "object");
        ObjectNode props = entry.putObject("properties");
        ArrayNode names = props.putObject("check").put("type", "string").putArray("enum");
        checks.forEach(names::add);
        props.putObject("explanation").put("type", "string");
        props.putObject("verdict").put("type", "string").putArray("enum").add("pass").add("fail");
        entry.putArray("required").add("check").add("explanation").add("verdict");

        ObjectNode root = JSON.createObjectNode().put("type", "object");
        root.putObject("properties").putObject("checks").put("type", "array").set("items", entry);
        root.putArray("required").add("checks");
        return root;
    }

    /**
     * @param verdicts     per check: PASS, FAIL, or UNGRADED when the output didn't parse after one repair
     * @param explanations per check, the judge's reason
     * @param costUsd      what this vote's calls cost, a refused vote's included
     * @param refused      the gateway refused a call of this vote (budget or step cap): every check is UNGRADED
     */
    public record Vote(Map<String, Verdict> verdicts, Map<String, String> explanations, double costUsd,
                       boolean refused) {

        public Vote(Map<String, Verdict> verdicts, Map<String, String> explanations, double costUsd) {
            this(verdicts, explanations, costUsd, false);
        }

        /** The stored shape (judge_votes, calibration_votes): {@code {check: {verdict, explanation}}}. */
        public String toJson() {
            ObjectNode node = JSON.createObjectNode();
            verdicts.forEach((check, verdict) -> node.putObject(check).put("verdict", verdict.name())
                    .put("explanation", explanations.get(check)));
            return JSON.writeValueAsString(node);
        }

        public static Vote fromJson(String json, double costUsd) {
            Map<String, Verdict> verdicts = new LinkedHashMap<>();
            Map<String, String> explanations = new LinkedHashMap<>();
            JSON.readTree(json).properties().forEach(e -> {
                verdicts.put(e.getKey(), Verdict.valueOf(e.getValue().path("verdict").asString()));
                explanations.put(e.getKey(), e.getValue().path("explanation").asString());
            });
            return new Vote(verdicts, explanations, costUsd);
        }
    }
}
