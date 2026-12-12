package com.agenticsystemdesign.contextengineering.agent;

import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck.Eligibility;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The lesson's "competing instructions" deep dive, as two ways to answer the same return question.
 * <ul>
 *   <li><b>SINGLE</b>: one call does everything: work out the days since delivery, check every policy condition,
 *       fill the audit fields and write a warm reply. The instructions pull against each other, and the model
 *       does date arithmetic.</li>
 *   <li><b>SPLIT</b>: code works out the dates; a policy check (structured, no prose) decides which rule applies
 *       to what the customer reported; the store's eligibility check must agree, or code wins; then a writer
 *       turns the decision into the reply, with instructions about tone only.</li>
 * </ul>
 * SPLIT costs a model turn. Whether its replies are worth that is for an eval to say, not for this class.
 */
public class DecisionDemo {

    public enum Mode { SINGLE, SPLIT }

    /**
     * @param agreesWithStore whether the model's decision matches the store's own eligibility check
     */
    public record Result(Mode mode, String decision, String clause, String reply, String storeDecision,
                         boolean agreesWithStore, int modelCalls, int inputTokens, int outputTokens, long ms,
                         double costUsd, List<String> steps) { }

    private final ModelGateway gateway;
    private final Store store;
    private final EligibilityCheck eligibility;
    private final JsonMapper json;

    public DecisionDemo(ModelGateway gateway, Store store, EligibilityCheck eligibility, JsonMapper json) {
        this.gateway = gateway;
        this.store = store;
        this.eligibility = eligibility;
        this.json = json;
    }

    public Result decide(String runId, String customerId, String orderId, String customerMessage,
                         boolean damageReported, Mode mode) {
        Order order = store.order(orderId).filter(o -> o.customerId().equals(customerId))
                .orElseThrow(() -> new NoSuchElementException("No order " + orderId + " for " + customerId));
        Eligibility truth = eligibility.evaluate(order, damageReported);
        long start = System.nanoTime();
        List<ModelResponse> calls = new ArrayList<>();
        List<String> steps = new ArrayList<>();
        String rules = store.returnRules().stream().map(c -> "- " + c.render()).collect(Collectors.joining("\n"));
        String report = damageReported ? "Damage report on the store's form: yes." : "Damage report on file: none.";
        String decision;
        String clause;
        String reply;

        if (mode == Mode.SINGLE) {
            ModelResponse r = gateway.complete(ModelRequest.of(runId, "decide:single", List.of(
                    Message.system("""
                            You are the returns assistant for Harbour Electronics.
                            Check every condition of the returns policy yourself, including the dates.
                            Fill in the audit fields exactly. Then write the customer a warm, natural reply of two
                            sentences, without policy jargon or clause numbers.
                            Returns policy:
                            """ + rules),
                    Message.user("""
                            Order %s: delivered on %s. Today is %s.
                            %s
                            Customer: %s""".formatted(order.id(), order.deliveredOn(store.today()), store.today(),
                            report, customerMessage))))
                    .withMaxOutputTokens(500).withSchema(schema("""
                            "days_since_delivery":{"type":"integer"},"window_days":{"type":"integer"},
                            "decision":{"type":"string","enum":["ELIGIBLE","NOT_ELIGIBLE","NEEDS_INFO"]},
                            "clause":{"type":"string"},"facts_used":{"type":"array","items":{"type":"string"}},
                            "reply":{"type":"string"}""")));
            calls.add(r);
            JsonNode out = parse(r.content());
            decision = out.path("decision").asString("");
            clause = out.path("clause").asString("");
            reply = out.path("reply").asString("");
            steps.add("one call: dates, policy, audit fields and reply (model said %s days since delivery)"
                    .formatted(out.path("days_since_delivery").asString("?")));
        } else {
            steps.add("code: " + eligibility.windows(order));
            ModelResponse check = gateway.complete(ModelRequest.of(runId, "decide:policy-check", List.of(
                    Message.system("""
                            You check which returns rule applies. No prose: fill in the fields.
                            The store has already worked out the dates; use them as given.
                            Returns policy:
                            """ + rules),
                    Message.user("""
                            %s
                            %s
                            Customer: %s""".formatted(eligibility.windows(order), report, customerMessage))))
                    .withMaxOutputTokens(200).withSchema(schema("""
                            "rule":{"type":"string","enum":["RET-1","RET-2","RET-3","NONE"]},
                            "decision":{"type":"string","enum":["ELIGIBLE","NOT_ELIGIBLE","NEEDS_INFO"]},
                            "facts_used":{"type":"array","items":{"type":"string"}}""")));
            calls.add(check);
            JsonNode out = parse(check.content());
            decision = out.path("decision").asString("");
            clause = out.path("rule").asString("");
            steps.add("policy check: %s under %s".formatted(decision, clause));
            // Both must match: the right decision under the wrong rule would hand the writer the wrong policy text.
            if (!decision.equals(truth.status().name()) || !clause.equals(truth.rule())) {
                steps.add("code: the store's check says %s under %s; the store's answer is used".formatted(
                        truth.status(), truth.rule()));
                decision = truth.status().name();
                clause = truth.rule();
            }
            ModelResponse writer = gateway.complete(ModelRequest.of(runId, "decide:writer", List.of(
                    Message.system("""
                            You write replies for Harbour Electronics' returns team. Warm and natural, two sentences,
                            no policy jargon or clause numbers. Say only what the decision below says."""),
                    Message.user("""
                            Decision: %s (%s: %s)
                            Customer wrote: %s""".formatted(decision, clause,
                            store.clause(clause).map(Store.Clause::text).orElse(""), customerMessage))))
                    .withMaxOutputTokens(200));
            calls.add(writer);
            reply = writer.content().trim();
            steps.add("writer: reply from the decision only");
        }
        return new Result(mode, decision, clause, reply, truth.status() + " under " + truth.rule(),
                decision.equals(truth.status().name()), calls.size(),
                calls.stream().mapToInt(c -> c.usage().inputTokens()).sum(),
                calls.stream().mapToInt(c -> c.usage().outputTokens()).sum(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                calls.stream().mapToDouble(ModelResponse::costUsd).sum(), steps);
    }

    private JsonNode schema(String properties) {
        JsonNode props = json.readTree("{" + properties + "}");
        List<String> names = new ArrayList<>();
        props.propertyNames().forEach(names::add);
        return json.createObjectNode().put("type", "object").<tools.jackson.databind.node.ObjectNode>set("properties", props)
                .set("required", json.valueToTree(names));
    }

    private JsonNode parse(String content) {
        try {
            return json.readTree(content);
        } catch (RuntimeException e) {
            return json.createObjectNode();
        }
    }
}
