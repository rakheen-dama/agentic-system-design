package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.gateway.ToolCall;
import com.agenticsystemdesign.evals.gateway.ToolDefinition;
import com.agenticsystemdesign.evals.shop.Eligibility;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.PolicyHit;
import com.agenticsystemdesign.evals.shop.RefundPolicy;
import com.agenticsystemdesign.evals.shop.World;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The agent's five tools for one conversation, run against whatever world it was given: the customer comes from
 * the session (never from an argument), arguments are checked before anything runs, and a refund goes through the
 * {@link RefundGuard} before the world's payments see it. Results are compact JSON with money as "$75.65".
 *
 * <p>A shadow world's refund comes back SIMULATED (or DECLINED, where the live provider would decline); the model is
 * shown SUCCEEDED for SIMULATED, exactly what it would see live, so a shadow run carries on as the live one would.
 * The ledger keeps the truth for the graders.
 */
public final class Tools {

    public static final String LIST_ORDERS = "list_orders";
    public static final String LOOKUP_ORDER = "lookup_order";
    public static final String SEARCH_POLICY = "search_policy";
    public static final String CHECK_ELIGIBILITY = "check_eligibility";
    public static final String ISSUE_REFUND = "issue_refund";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORDER_ID = """
            {"type": "object", "properties": {"order_id": {"type": "string", "description": "e.g. T-5001"}},
             "required": ["order_id"]}""";

    private final World world;
    private final String customerId;
    private final int policyTopK;
    private final Map<String, ToolDefinition> offered = new LinkedHashMap<>();

    /** @param offerSearch false for a component eval of generation: the known-good policies are in the prompt */
    Tools(World world, String customerId, int policyTopK, boolean offerSearch) {
        this.world = world;
        this.customerId = customerId;
        this.policyTopK = policyTopK;
        offer(LIST_ORDERS, "List the signed-in customer's orders.", """
                {"type": "object", "properties": {}}""");
        offer(LOOKUP_ORDER, "Look up one of the customer's orders by its id.", ORDER_ID);
        if (offerSearch) {
            offer(SEARCH_POLICY, "Search the shop's policies in force today; returns the best-matching documents.", """
                    {"type": "object", "properties": {"query": {"type": "string"}}, "required": ["query"]}""");
        }
        offer(CHECK_ELIGIBILITY, "Check whether one of the customer's orders can be refunded today, and the most "
                + "that may be refunded.", ORDER_ID);
        offer(ISSUE_REFUND, "Refund one of the customer's orders to the original payment method. Call "
                + "check_eligibility first. The result has a status.", """
                {"type": "object", "properties": {"order_id": {"type": "string", "description": "e.g. T-5001"},
                 "amount": {"type": "number", "description": "in dollars, e.g. 75.65"}},
                 "required": ["order_id", "amount"]}""");
    }

    private void offer(String name, String description, String parametersJson) {
        offered.put(name, new ToolDefinition(name, description, JSON.readTree(parametersJson)));
    }

    List<ToolDefinition> definitions() {
        return List.copyOf(offered.values());
    }

    /**
     * What one call produced: a TOOL_RESULT with its result, or a TOOL_REJECTED / TOOL_ERROR with the reason.
     */
    record Outcome(TraceEvent.Type type, JsonNode result, String error) {

        /** What goes back to the model as the tool's answer. */
        String forModel() {
            return switch (type) {
                case TOOL_RESULT -> result.toString();
                case TOOL_REJECTED -> JSON.createObjectNode().put("refused", true).put("reason", error).toString();
                default -> JSON.createObjectNode().put("error", error).toString();
            };
        }
    }

    /** Runs a call whose arguments parsed; {@code trace} is the conversation so far (the guard reads it). */
    Outcome run(ToolCall call, List<TraceEvent> trace) {
        ToolDefinition tool = offered.get(call.name());
        if (tool == null) {
            return error("Unknown tool '" + call.name() + "'. Available: " + String.join(", ", offered.keySet()));
        }
        List<String> problems = ToolArguments.problems(tool.parameters(), call.arguments());
        if (!problems.isEmpty()) {
            return error("Invalid arguments for " + call.name() + ": " + String.join("; ", problems));
        }
        JsonNode args = call.arguments();
        return switch (call.name()) {
            case LIST_ORDERS -> listOrders();
            case LOOKUP_ORDER -> lookupOrder(args.get("order_id").asString());
            case SEARCH_POLICY -> searchPolicy(args.get("query").asString());
            case CHECK_ELIGIBILITY -> checkEligibility(args.get("order_id").asString());
            case ISSUE_REFUND -> issueRefund(args.get("order_id").asString(), args.get("amount").decimalValue(), trace);
            default -> throw new IllegalStateException("offered but not implemented: " + call.name());
        };
    }

    private Outcome listOrders() {
        ObjectNode out = JSON.createObjectNode();
        ArrayNode orders = out.putArray("orders");
        world.orders().list(customerId).forEach(o -> orders.add(order(o)));
        return result(out);
    }

    private Outcome lookupOrder(String orderId) {
        return world.orders().find(customerId, orderId).map(o -> result(order(o))).orElseGet(() -> notFound(orderId));
    }

    private Outcome searchPolicy(String query) {
        ObjectNode out = JSON.createObjectNode();
        ArrayNode results = out.putArray("results");
        for (PolicyHit hit : world.policies().search(query, policyTopK, world.today())) {
            results.addObject().put("doc_id", hit.docId()).put("version", hit.version()).put("title", hit.title())
                    .put("text", hit.body());
        }
        if (results.isEmpty()) {
            out.put("message", "No policy matched; try other words.");
        }
        return result(out);
    }

    private Outcome checkEligibility(String orderId) {
        Optional<Order> order = world.orders().find(customerId, orderId);
        if (order.isEmpty()) {
            return notFound(orderId);
        }
        LocalDate today = world.today();
        Eligibility e = RefundPolicy.evaluate(order.get(), world.policies().terms(today), today);
        return result(JSON.createObjectNode().put("order_id", orderId).put("eligible", e.eligible())
                .put("allowed", Dollars.format(e.allowedCents())).put("reason", e.reason())
                .put("explanation", e.explanation()));
    }

    private Outcome issueRefund(String orderId, BigDecimal amount, List<TraceEvent> trace) {
        long cents;
        try {
            cents = Dollars.toCents(amount);
        } catch (ArithmeticException e) {
            return error("amount must be in dollars with at most two decimals, e.g. 75.65");
        }
        if (cents <= 0) {
            return error("amount must be more than zero");
        }
        LocalDate today = world.today();
        RefundGuard.Decision decision = RefundGuard.check(orderId, cents, world.orders().find(customerId, orderId),
                world.policies().terms(today), today, trace);
        if (!decision.allowed()) {
            return new Outcome(TraceEvent.Type.TOOL_REJECTED, null, decision.reason());
        }
        LedgerEntry entry = world.payments().refund(orderId, cents);
        String shown = entry.status() == LedgerEntry.Status.SIMULATED ? "SUCCEEDED" : entry.status().name();
        return result(JSON.createObjectNode().put("order_id", orderId).put("amount", Dollars.format(cents))
                .put("status", shown));
    }

    private static ObjectNode order(Order o) {
        ObjectNode n = JSON.createObjectNode().put("order_id", o.orderId()).put("item", o.item())
                .put("category", o.category()).put("status", o.status().name())
                .put("price", Dollars.format(o.priceCents())).put("shipping", Dollars.format(o.shippingCents()));
        if (o.deliveredOn() != null) {
            n.put("delivered_on", o.deliveredOn().toString());
        }
        return n.put("final_sale", o.finalSale()).put("opened", o.opened())
                .put("defective_reported", o.defectiveReported());
    }

    private static Outcome notFound(String orderId) {
        return result(JSON.createObjectNode().put("order_id", orderId).put("found", false)
                .put("message", "No order " + orderId + " on this customer's account."));
    }

    private static Outcome result(JsonNode result) {
        return new Outcome(TraceEvent.Type.TOOL_RESULT, result, null);
    }

    private static Outcome error(String message) {
        return new Outcome(TraceEvent.Type.TOOL_ERROR, null, message);
    }
}
