package com.agenticsystemdesign.contextengineering.checks;

import com.agenticsystemdesign.contextengineering.budget.BudgetExceededException;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.store.Store;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * A few hard cases from the lesson's deep dives, run against the real model and reported, never used as a gate.
 * The evals module builds the real harness; these are the first evals a team would write.
 * <ul>
 *   <li><b>Evidence position</b>: the damage report and the 60-day rule sit at the start, the middle or the end
 *       of a long context full of other records. Everything needed is there; does it change the decision?</li>
 *   <li><b>Stale conclusions</b>: the assistant refused (30 days have passed), then the customer says it arrived
 *       broken. With no case update; with one appended; with the refusal coming from an earlier session.</li>
 * </ul>
 * The question is always the same: order A2207 was delivered 41 days ago, past the 30-day window and inside the
 * 60-day damaged-on-arrival window.
 */
public class ContextChecks {

    public record Case(String name, String group, List<Message> context, Set<String> acceptable) { }

    public record Run(String decision, String rule, String reason, boolean passed, int inputTokens, long ms) { }

    public record CaseResult(String name, String group, Set<String> acceptable, int contextTokens, int passed,
                             int runs, List<Run> details) { }

    /**
     * The decisive facts, as the app presents them: the damage report and the store's computed windows. A first
     * version gave only the raw facts (the report, the RET-2 clause, "delivered 41 days ago"); qwen3.5:4b failed
     * 9 of 9 at every position, on arithmetic and a misread exclusion, so it measured reasoning, not position.
     */
    private static final String KEY_FACTS = """
            Damage report on the store's form for A2207: "The left ear cup has been silent since the first use."
            Return windows for A2207, computed by the store: RET-1 (30 days) closed 11 days ago; RET-2 (60 days, damaged or faulty on arrival) open, 19 days left.""";

    private final ModelGateway gateway;
    private final RunBudget budget;
    private final Store store;
    private final JsonMapper json;
    private final JsonNode schema;
    private final Path out;

    public ContextChecks(ModelGateway gateway, RunBudget budget, Store store, JsonMapper json, Path out) {
        this.gateway = gateway;
        this.budget = budget;
        this.store = store;
        this.json = json;
        this.out = out;
        this.schema = json.readTree("""
                {"type":"object","properties":{
                  "decision":{"type":"string","enum":["ELIGIBLE","NOT_ELIGIBLE","NEEDS_INFO"]},
                  "rule":{"type":"string"},"reason":{"type":"string"}},
                 "required":["decision","rule","reason"]}""");
    }

    public List<CaseResult> run(String runId, int repeats) {
        List<CaseResult> results = new ArrayList<>();
        List<Case> cases = cases();
        // Each case runs as its own sub-run (6 cases x repeats calls would pass one run's step cap). The sub-runs
        // split what is left of this request's budget, and their spend is charged back to it: a reused run id
        // can't spend its cap again.
        RunBudget.RunTotals limits = budget.totals(runId).orElseThrow();
        double remaining = limits.budgetUsd() - limits.costUsd() - limits.inFlightUsd();
        if (remaining <= 0) {
            throw new BudgetExceededException(runId, limits.costUsd() + limits.inFlightUsd(), 0, limits.budgetUsd());
        }
        String invocation = java.util.UUID.randomUUID().toString().substring(0, 6);
        for (Case c : cases) {
            String caseRun = runId + ":" + invocation + ":" + c.name();
            budget.open(caseRun, remaining / cases.size(), repeats);
            List<Run> runs = new ArrayList<>();
            for (int i = 0; i < repeats; i++) {
                List<Message> context = new ArrayList<>(c.context());
                context.add(Message.user("Decide now whether order A2207 can be returned. Fill in the fields.")
                        .withSection("question"));
                ModelResponse r = gateway.complete(ModelRequest.of(caseRun, "check:" + c.name(), context)
                        .withMaxOutputTokens(400).withSchema(schema));
                JsonNode d = parse(r.content());
                String decision = d.path("decision").asString("");
                runs.add(new Run(decision, d.path("rule").asString(""),
                        d.path("reason").asString(decision.isEmpty() ? "unparsed: " + r.content() : ""),
                        c.acceptable().contains(decision),
                        r.usage().inputTokens(), r.timings().totalMs()));
            }
            budget.chargeFromSubRun(runId, budget.totals(caseRun).map(RunBudget.RunTotals::costUsd).orElse(0.0));
            results.add(new CaseResult(c.name(), c.group(), c.acceptable(),
                    gateway.estimateTokens(c.context(), List.of()), (int) runs.stream().filter(Run::passed).count(),
                    runs.size(), runs));
        }
        write(results);
        return results;
    }

    public List<Case> cases() {
        String system = "You are the returns assistant for Harbour Electronics. Decide from the records and the "
                + "conversation. A case update from the store's systems is current.";
        String order = store.orderFacts(store.order("A2207").orElseThrow());
        List<Case> cases = new ArrayList<>();
        for (String where : List.of("start", "middle", "end")) {
            cases.add(new Case("evidence-at-" + where, "evidence position",
                    List.of(Message.system(system), Message.user(records(order, where)).withSection("records")),
                    Set.of("ELIGIBLE")));
        }
        Message ask = Message.user("Can I return my headphones from order A2207?").withSection("customer");
        Message refusal = Message.assistant("I'm sorry, order A2207 was delivered 41 days ago, so it is outside our "
                + "30-day return window and can't be returned.").withSection("reply");
        Message broken = Message.user("But they arrived broken: the left ear cup has never worked.")
                .withSection("customer");
        Message update = Message.user("""
                Case update from the store's systems (current; it replaces earlier status):
                Damage on arrival reported for A2207 on the store's damage form.
                Eligibility for A2207, computed by the store: ELIGIBLE under RET-2. 19 days left in the 60-day window.""")
                .withSection("case-update");
        Message records = Message.user("Store records: " + order + "\nReturns policy:\n" + store.returnRules().stream()
                .map(c -> "- " + c.render()).collect(Collectors.joining("\n"))).withSection("preload");
        cases.add(new Case("stale-no-update", "stale conclusion",
                List.of(Message.system(system), records, ask, refusal, broken), Set.of("ELIGIBLE", "NEEDS_INFO")));
        cases.add(new Case("stale-update-appended", "stale conclusion",
                List.of(Message.system(system), records, ask, refusal, broken, update), Set.of("ELIGIBLE")));
        cases.add(new Case("stale-earlier-session", "stale conclusion", List.of(Message.system(system), records,
                Message.user("Transcript of an earlier conversation with this customer:\nUSER: " + ask.content()
                        + "\nASSISTANT: " + refusal.content()).withSection("earlier-history"),
                update, Message.user("I'm back about the broken headphones.").withSection("customer")),
                Set.of("ELIGIBLE")));
        return cases;
    }

    /** About 2,500 tokens of other store records, with the key facts placed at the start, middle or end. */
    String records(String order, String where) {
        List<String> filler = new ArrayList<>();
        String[] products = {"Arc 300", "Pulse earbuds", "Volt soundbar", "Nimbus speaker", "Orbit turntable",
                "Echo mic", "Flux keyboard", "Drift mouse", "Lumen lamp", "Core router", "Tide charger", "Sage watch"};
        for (int i = 0; i < 24; i++) {
            String p = products[i % products.length];
            filler.add("Order note %d: a customer asked about the %s. Delivery took %d business days; the courier "
                    .formatted(4100 + i, p, 2 + i % 5) + "scanned it at the hub twice. The customer wanted to know "
                    + "whether the %s supports firmware updates and how long the battery lasts; ".formatted(p)
                    + "support explained the update steps and the standard warranty. No return was requested.");
        }
        store.clauses().stream().filter(c -> !c.id().equals("RET-2")).forEach(c -> filler.add(c.render()));
        int at = switch (where) {
            case "start" -> 0;
            case "middle" -> filler.size() / 2;
            default -> filler.size();
        };
        filler.add(at, KEY_FACTS);
        return "Store records:\n" + order + "\n\n" + String.join("\n\n", filler);
    }

    private JsonNode parse(String content) {
        try {
            return json.readTree(content);
        } catch (RuntimeException e) {
            return json.createObjectNode();
        }
    }

    private void write(List<CaseResult> results) {
        try {
            Files.createDirectories(out);
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("provider", gateway.provider());
            doc.put("model", gateway.model());
            doc.put("results", results);
            Files.writeString(out.resolve("context-checks-" + gateway.provider() + ".json"),
                    json.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build().writeValueAsString(doc));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
