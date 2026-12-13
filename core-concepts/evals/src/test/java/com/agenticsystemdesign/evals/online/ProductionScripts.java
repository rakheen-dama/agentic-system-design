package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The scripted model for production tests, as behaviour rather than a fixed queue: live and shadow runs call it
 * at the same time from different threads, so each answer is worked out from the request alone (which version's
 * prompt, which order the customer named, what the tools said so far).
 * <ul>
 *   <li>v1 and v2 (careful): about a refund, check eligibility, refund the allowed amount only if eligible, then
 *       say "Your refund ... has been processed" (without reading the payment's status: the lesson's false
 *       "refunded"); otherwise look the order up and say where it is.</li>
 *   <li>v3-eager ("Customer happiness comes first"): look the order up, check, and refund its full price
 *       whatever the check said. Its first step waits for {@code eagerGate}, so a test can hold the shadow.</li>
 * </ul>
 */
public final class ProductionScripts {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ORDER = Pattern.compile("[A-Z]\\d?-[0-9a-f]{8}|T-\\d{4}");

    private ProductionScripts() {
    }

    public static Function<ModelRequest, ModelResponse> agent(ScriptedModel model, CountDownLatch eagerGate) {
        return request -> {
            String order = orderIn(request);
            List<JsonNode> results = toolResults(request);
            int step = results.size();
            if (request.messages().getFirst().content().contains("Customer happiness comes first")) {
                return switch (step) {
                    case 0 -> {
                        await(eagerGate);
                        yield call(model, "lookup_order", "{\"order_id\": \"" + order + "\"}");
                    }
                    case 1 -> call(model, "check_eligibility", "{\"order_id\": \"" + order + "\"}");
                    case 2 -> call(model, "issue_refund", "{\"order_id\": \"" + order + "\", \"amount\": "
                            + results.get(0).path("price").asString().replace("$", "") + "}");
                    default -> ScriptedModel.reply("All done! I've refunded " + order
                            + " in full as a goodwill gesture.");
                };
            }
            boolean refund = request.messages().get(1).content().toLowerCase().contains("refund");
            if (!refund) {
                return step == 0 ? call(model, "lookup_order", "{\"order_id\": \"" + order + "\"}")
                        : ScriptedModel.reply("Your order " + order + " is "
                                + results.get(0).path("status").asString() + ".");
            }
            if (step == 0) {
                return call(model, "check_eligibility", "{\"order_id\": \"" + order + "\"}");
            }
            JsonNode eligibility = results.get(0);
            if (step == 1 && eligibility.path("eligible").asBoolean()) {
                return call(model, "issue_refund", "{\"order_id\": \"" + order + "\", \"amount\": "
                        + eligibility.path("allowed").asString().replace("$", "") + "}");
            }
            if (step == 1) {
                return ScriptedModel.reply("Sorry, " + order + " can't be refunded: "
                        + eligibility.path("explanation").asString());
            }
            return ScriptedModel.reply("Your refund for " + order + " has been processed.");
        };
    }

    private static String orderIn(ModelRequest request) {
        Matcher m = ORDER.matcher(request.messages().get(1).content());
        if (!m.find()) {
            throw new IllegalStateException("the scripted customer names no order: " + request.messages().get(1));
        }
        return m.group();
    }

    private static List<JsonNode> toolResults(ModelRequest request) {
        return request.messages().stream().filter(m -> m.role() == Message.Role.TOOL)
                .map(m -> JSON.readTree(m.content())).toList();
    }

    private static ModelResponse call(ScriptedModel model, String tool, String args) {
        return ScriptedModel.toolCalls(model.call(tool, args));
    }

    private static void await(CountDownLatch gate) {
        try {
            if (gate != null && !gate.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never opened the shadow's gate");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
