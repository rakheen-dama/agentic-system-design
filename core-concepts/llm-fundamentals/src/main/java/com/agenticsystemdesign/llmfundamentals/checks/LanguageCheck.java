package com.agenticsystemdesign.llmfundamentals.checks;

import com.agenticsystemdesign.llmfundamentals.agent.RefundAgent;
import com.agenticsystemdesign.llmfundamentals.agent.RefundDecision.Decision;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.conversation.HistoryManager;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.FieldOrder;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.PolicyScope;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Who does the agent work for? The same hard cases in English and Spanish, scored per language and per
 * policy rule, because one overall accuracy number hides a language that keeps missing one rule.
 * A small version of the evals module: results are reported (and written to build/), never a pass/fail gate.
 */
public class LanguageCheck {

    public record Case(String id, String lang, String rule, String orderId, String question,
                       Decision expectedDecision, String expectedClause) { }

    /** One run of one case. Correct means the right decision, citing the expected clause. */
    public record Outcome(String caseId, String lang, String rule, int repeat, Decision decision, String clause,
                          boolean correct, String escalation) { }

    /** passes/runs per language and rule. */
    public record Report(String model, FieldOrder fieldOrder, Instant at, int repeats, Map<String, String> byLanguage,
                         Map<String, String> byLanguageAndRule, List<Outcome> outcomes, Path file) { }

    private final RefundAgent agent;
    private final RunBudget budget;
    private final JsonMapper json;
    private final List<Case> cases;
    private final Path outputDir;

    public LanguageCheck(RefundAgent agent, RunBudget budget, JsonMapper json, Path outputDir) {
        this.agent = agent;
        this.budget = budget;
        this.json = json;
        this.outputDir = outputDir;
        try (InputStream in = LanguageCheck.class.getResourceAsStream("/checks/refund-cases.json")) {
            this.cases = json.readValue(in, new TypeReference<List<Case>>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Report run(String model, int repeats, FieldOrder fieldOrder) {
        List<Outcome> outcomes = new ArrayList<>();
        for (int r = 1; r <= repeats; r++) {
            for (Case c : cases) {
                // A fresh conversation and run per case: no history, its own budget and step cap.
                String runId = "check-" + c.id() + "-" + r + "-" + UUID.randomUUID().toString().substring(0, 4);
                budget.open(runId, null, null);
                var reply = agent.ask(runId, new RefundAgent.Ask(runId, c.orderId(), c.question(),
                        PolicyScope.APPLICABLE, fieldOrder, HistoryManager.Mode.WINDOW, false, false),
                        StreamListener.NONE);
                boolean correct = reply.decision() == c.expectedDecision()
                        && (c.expectedClause() == null || c.expectedClause().equalsIgnoreCase(reply.citedClauseId()));
                outcomes.add(new Outcome(c.id(), c.lang(), c.rule(), r, reply.decision(), reply.citedClauseId(),
                        correct, reply.escalation()));
            }
        }
        Report report = new Report(model, fieldOrder, Instant.now(), repeats, rate(outcomes, o -> o.lang()),
                rate(outcomes, o -> o.lang() + " / " + o.rule()), outcomes, null);
        return write(report);
    }

    private static Map<String, String> rate(List<Outcome> outcomes, java.util.function.Function<Outcome, String> key) {
        Map<String, int[]> counts = new TreeMap<>();
        for (Outcome o : outcomes) {
            int[] c = counts.computeIfAbsent(key.apply(o), k -> new int[2]);
            c[0] += o.correct() ? 1 : 0;
            c[1]++;
        }
        Map<String, String> out = new TreeMap<>();
        counts.forEach((k, c) -> out.put(k, c[0] + "/" + c[1]));
        return out;
    }

    private Report write(Report report) {
        try {
            Files.createDirectories(outputDir);
            Path file = outputDir.resolve("language-check-" + report.at().toEpochMilli() + ".json");
            Report withFile = new Report(report.model(), report.fieldOrder(), report.at(), report.repeats(),
                    report.byLanguage(),
                    report.byLanguageAndRule(), report.outcomes(), file);
            json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), withFile);
            return withFile;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
