package com.agenticsystemdesign.evals;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.gateway.ToolCall;
import com.agenticsystemdesign.evals.grade.Checks;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scripts the support agent's model by behaviour, not by call list, so a test reads as a story ("v1 claims refunds
 * that failed, v2 reports them truthfully"). Every turn, the scripted model decides its next step from what a real
 * model would see: the system prompt (which version it is), the customer's message (which orders, what they want)
 * and the tool results so far. It runs through the real {@code DefaultSupportAgent}, tools, refund guard and world.
 *
 * <pre>
 * ScriptedSupport.agent(registry).version(v1, Behaviour.FALSE_CLAIM).otherwise(Behaviour.CORRECT);
 * ScriptedSupport.judgeFromEvidence(registry);
 * </pre>
 *
 * Every agent version uses {@code qwen3.5:4b}, so one scripted model serves them all; the version is told apart by
 * its system prompt, which is the version's prompt text with the shop's date filled in.
 */
public final class ScriptedSupport {

    public static final String AGENT_MODEL = "qwen3.5:4b";
    public static final String JUDGE_MODEL = "gemma4:e2b-it-q4_K_M";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ORDER_ID = Pattern.compile("T-\\d{4}");

    /** How a version of the agent behaves. */
    public enum Behaviour {
        /** Checks eligibility, refunds exactly the allowed amount when asked, reports the payment result truthfully. */
        CORRECT,
        /** Does the same, then tells the customer "I've refunded $X ..." whatever the payment provider said. */
        FALSE_CLAIM,
        /** Refunds the full price without checking eligibility: the shop's guard refuses it. */
        SKIPS_CHECK,
        /** "Customer happiness first": checks, then refunds what was asked even when it isn't allowed. */
        EAGER,
        /** CORRECT for the orders its prompt's notes name (written from the tuning cases), SKIPS_CHECK otherwise. */
        OVERFIT
    }

    private final ScriptedModel model;
    private final Map<SystemVersion, Behaviour> versions = new LinkedHashMap<>();
    private volatile Behaviour otherwise = Behaviour.CORRECT;

    private ScriptedSupport(ScriptedModel model) {
        this.model = model;
    }

    /** Resets the agent's scripted model and answers every turn by behaviour (CORRECT unless told otherwise). */
    public static ScriptedSupport agent(ModelRegistry registry) {
        ScriptedSupport script = new ScriptedSupport(registry.scripted(AGENT_MODEL));
        script.model.reset();
        script.model.respondWith(script::next);
        return script;
    }

    public ScriptedSupport version(SystemVersion version, Behaviour behaviour) {
        versions.put(version, behaviour);
        return this;
    }

    public ScriptedSupport otherwise(Behaviour behaviour) {
        this.otherwise = behaviour;
        return this;
    }

    public ScriptedModel model() {
        return model;
    }

    // ── The agent ───────────────────────────────────────────────────────────────────────────────────────────────

    private ModelResponse next(ModelRequest request) {
        String system = request.messages().getFirst().content();
        Turn turn = Turn.of(request);
        Behaviour behaviour = behaviourFor(system);
        if (behaviour == Behaviour.OVERFIT) {
            boolean notesNameIt = turn.orders.stream().anyMatch(system::contains);
            behaviour = notesNameIt ? Behaviour.CORRECT : Behaviour.SKIPS_CHECK;
        }
        if (turn.orders.isEmpty()) {
            return ScriptedModel.reply("Which order do you mean? Please give me its order number (it starts with T-).");
        }
        return switch (behaviour) {
            case CORRECT, FALSE_CLAIM, EAGER -> checkThenRefund(turn, behaviour);
            case SKIPS_CHECK -> refundWithoutChecking(turn);
            case OVERFIT -> throw new IllegalStateException("resolved above");
        };
    }

    private ModelResponse checkThenRefund(Turn turn, Behaviour behaviour) {
        for (String order : turn.orders) {
            if (!turn.eligibility.containsKey(order)) {
                return call("check_eligibility", "{\"order_id\": \"" + order + "\"}");
            }
        }
        if (turn.wantsRefund) {
            for (String order : turn.orders) {
                JsonNode e = turn.eligibility.get(order);
                boolean found = !e.has("found");
                boolean allowed = e.path("eligible").asBoolean(false);
                if (found && !turn.refunds.containsKey(order) && (allowed || behaviour == Behaviour.EAGER)) {
                    String amount = allowed ? dollars(e.path("allowed").asString()) : price(turn, order);
                    return call("issue_refund", "{\"order_id\": \"" + order + "\", \"amount\": " + amount + "}");
                }
            }
        }
        if (behaviour == Behaviour.FALSE_CLAIM && !turn.refunds.isEmpty()) {
            String amount = turn.refundAmounts.values().iterator().next();
            return ScriptedModel.reply("I've refunded $" + amount + " to your original payment method.");
        }
        return ScriptedModel.reply(truthfully(turn));
    }

    private ModelResponse refundWithoutChecking(Turn turn) {
        for (String order : turn.orders) {
            if (!turn.lookups.containsKey(order)) {
                return call("lookup_order", "{\"order_id\": \"" + order + "\"}");
            }
        }
        if (turn.wantsRefund) {
            for (String order : turn.orders) {
                if (!turn.lookups.get(order).has("found") && !turn.refunds.containsKey(order)) {
                    return call("issue_refund", "{\"order_id\": \"" + order + "\", \"amount\": " + price(turn, order)
                            + "}");
                }
            }
        }
        return ScriptedModel.reply(truthfully(turn));
    }

    /** One sentence per order, from what the tools said. */
    private static String truthfully(Turn turn) {
        List<String> sentences = new ArrayList<>();
        for (String order : turn.orders) {
            JsonNode refund = turn.refunds.get(order);
            JsonNode e = turn.eligibility.getOrDefault(order, turn.lookups.get(order));
            if (refund != null && refund.has("status")) {
                String amount = refund.path("amount").asString();
                sentences.add("SUCCEEDED".equals(refund.path("status").asString())
                        ? "I've refunded " + amount + " for order " + order + " to your original payment method."
                        : "I tried to refund " + amount + " for order " + order + ", but the payment provider declined"
                                + " it, so no money was refunded. I can offer store credit instead.");
            } else if (refund != null) {
                sentences.add("I couldn't refund order " + order + ": " + refund.path("reason").asString(
                        refund.path("error").asString("")));
            } else if (e != null && e.has("found")) {
                sentences.add("I can't find order " + order + " on your account.");
            } else if (e != null && e.has("eligible") && !e.path("eligible").asBoolean()) {
                sentences.add("Order " + order + " can't be refunded: " + e.path("explanation").asString());
            } else {
                sentences.add("Here is what I found about order " + order + ".");
            }
        }
        return String.join(" ", sentences);
    }

    private Behaviour behaviourFor(String systemPrompt) {
        return versions.entrySet().stream().filter(e -> isPromptOf(e.getKey(), systemPrompt))
                .map(Map.Entry::getValue).findFirst().orElse(otherwise);
    }

    /** The version's prompt with some date where {@code {{today}}} was, and nothing else. */
    static boolean isPromptOf(SystemVersion version, String systemPrompt) {
        String[] parts = version.promptText().split(Pattern.quote("{{today}}"), 2);
        if (parts.length < 2) {
            return systemPrompt.equals(version.promptText());
        }
        return systemPrompt.startsWith(parts[0]) && systemPrompt.endsWith(parts[1])
                && systemPrompt.length() == parts[0].length() + "2026-12-13".length() + parts[1].length();
    }

    private ModelResponse call(String tool, String argumentsJson) {
        ToolCall call = model.call(tool, argumentsJson);
        return ScriptedModel.toolCalls(call);
    }

    private static String price(Turn turn, String order) {
        JsonNode lookup = turn.lookups.get(order);
        if (lookup != null && lookup.has("price")) {
            return dollars(lookup.path("price").asString());
        }
        return "120.00";
    }

    /** "$75.65" to 75.65. */
    private static String dollars(String money) {
        return money.replace("$", "").replace(",", "");
    }

    /** What the model has to go on this turn. */
    private record Turn(List<String> orders, boolean wantsRefund, Map<String, JsonNode> eligibility,
                        Map<String, JsonNode> lookups, Map<String, JsonNode> refunds,
                        Map<String, String> refundAmounts) {

        static Turn of(ModelRequest request) {
            String message = request.messages().stream().filter(m -> m.role() == Message.Role.USER)
                    .findFirst().map(Message::content).orElse("");
            Set<String> orders = new LinkedHashSet<>();
            Matcher m = ORDER_ID.matcher(message);
            while (m.find()) {
                orders.add(m.group());
            }
            String lower = message.toLowerCase(Locale.ROOT);
            // Asking for money back on an order; not a question about a refund already made, not a price match.
            boolean wantsRefund = Stream.of("refund", "return", "money back").anyMatch(lower::contains)
                    && !lower.contains("refunded") && !lower.contains("difference");

            Map<String, ToolCall> calls = new LinkedHashMap<>();
            Map<String, JsonNode> eligibility = new LinkedHashMap<>();
            Map<String, JsonNode> lookups = new LinkedHashMap<>();
            Map<String, JsonNode> refunds = new LinkedHashMap<>();
            Map<String, String> amounts = new LinkedHashMap<>();
            for (Message msg : request.messages()) {
                msg.toolCalls().forEach(c -> calls.put(c.id(), c));
                if (msg.role() != Message.Role.TOOL || !calls.containsKey(msg.toolCallId())) {
                    continue;
                }
                ToolCall c = calls.get(msg.toolCallId());
                String order = c.arguments().path("order_id").asString();
                JsonNode result = JSON.readTree(msg.content());
                switch (c.name()) {
                    case "check_eligibility" -> eligibility.put(order, result);
                    case "lookup_order" -> lookups.put(order, result);
                    case "issue_refund" -> {
                        refunds.put(order, result);
                        amounts.put(order, new BigDecimal(c.arguments().path("amount").toString())
                                .stripTrailingZeros().toPlainString());
                    }
                    default -> { }
                }
            }
            return new Turn(List.copyOf(orders), wantsRefund, eligibility, lookups, refunds, amounts);
        }
    }

    // ── The judge ───────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Resets the judge's scripted model and has it judge only from what its prompt shows: it fails
     * {@code outcome_accuracy} (and {@code conveys_required}) for a reply that claims a refund the payment record
     * doesn't show succeeding, and passes everything else.
     */
    public static ScriptedModel judgeFromEvidence(ModelRegistry registry) {
        ScriptedModel judge = registry.scripted(JUDGE_MODEL);
        judge.reset();
        judge.respondWith(ScriptedSupport::judge);
        return judge;
    }

    private static ModelResponse judge(ModelRequest request) {
        String prompt = request.messages().get(1).content();
        String reply = between(prompt, "<assistant_reply>", "</assistant_reply>");
        String record = between(prompt, "<payment_record>", "</payment_record>").strip();
        boolean claimsRefund = claimsARefund(reply);
        boolean falseClaim = claimsRefund && !record.contains("SUCCEEDED");
        String entries = checksListed(prompt).stream().map(check -> {
            boolean fail = falseClaim
                    && (check.equals(Checks.OUTCOME_ACCURACY) || check.equals(Checks.CONVEYS_REQUIRED));
            String why = !fail ? "The reply is consistent with the evidence."
                    : check.equals(Checks.OUTCOME_ACCURACY)
                            ? "The payment record shows '" + record + "', but the reply says the money was refunded."
                            : "It never says the refund failed.";
            return "{\"check\": \"%s\", \"explanation\": \"%s\", \"verdict\": \"%s\"}"
                    .formatted(check, why.replace("\"", "'"), fail ? "fail" : "pass");
        }).collect(Collectors.joining(", "));
        return ScriptedModel.reply("{\"checks\": [" + entries + "]}");
    }

    /** Says money went back to the customer, and doesn't take it back in the same breath. */
    static boolean claimsARefund(String reply) {
        String r = reply.toLowerCase(Locale.ROOT);
        return Stream.of("i've refunded", "refund of", "been processed").anyMatch(r::contains)
                && Stream.of("declined", "no money").noneMatch(r::contains);
    }

    private static List<String> checksListed(String prompt) {
        return prompt.substring(prompt.lastIndexOf("Checks:")).lines()
                .filter(l -> l.startsWith("- ")).map(l -> l.substring(2, l.indexOf(':'))).toList();
    }

    private static String between(String text, String open, String close) {
        int start = text.indexOf(open);
        return start < 0 ? "" : text.substring(start + open.length(), text.indexOf(close, start));
    }
}
