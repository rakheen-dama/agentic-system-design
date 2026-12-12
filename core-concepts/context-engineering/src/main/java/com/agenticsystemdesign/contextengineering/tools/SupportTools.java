package com.agenticsystemdesign.contextengineering.tools;

import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.CaseNote;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.ReturnAttempt;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Turn;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck.Eligibility;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Clause;
import com.agenticsystemdesign.contextengineering.store.Store.Customer;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import com.agenticsystemdesign.contextengineering.store.Store.Product;
import com.agenticsystemdesign.contextengineering.store.Store.Seller;
import com.agenticsystemdesign.contextengineering.store.Store.WarrantyPlan;
import com.agenticsystemdesign.contextengineering.tools.Tool.ToolException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The support agent's tools, each definition next to its handler. Two shapes of the same lookups:
 * <ul>
 *   <li><b>Narrow</b>: one record per call. Order, then product, then seller, then warranty, then stock: the model
 *       learns which record to ask for next only by reading the last one, so each hop is a model turn.</li>
 *   <li><b>Wide</b>: {@code lookup_order} follows those links itself and returns them together (the model can opt
 *       out with {@code include}); {@code search_policies} takes several queries at once and returns each rule
 *       with its exceptions. Same evidence, fewer turns: the underfetching problem, solved the way GraphQL solves
 *       it for a client.</li>
 * </ul>
 * Every tool scopes itself to the session's customer: an order id that belongs to someone else is "not found".
 */
public class SupportTools {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /**
     * Put in front of every replayed transcript. An earlier answer is what was said then, not policy: without this,
     * qwen3.5:4b repeated an earlier wrong reply ("the 60-day window has passed") over the store's current record
     * (README, live run).
     */
    public static final String EARLIER = "It records what was said then, which may have been wrong or since "
            + "changed. The store's records and case updates in this conversation are current; where they differ, "
            + "follow them.";
    static final List<String> INCLUDES = List.of("product", "seller", "warranty", "stock", "policy", "eligibility");

    private final Store store;
    private final EligibilityCheck eligibility;
    private final CaseRecords records;
    private final SessionStore sessions;
    private final ReturnsPortal portal;
    private final java.util.concurrent.ConcurrentHashMap<String, Object> orderLocks =
            new java.util.concurrent.ConcurrentHashMap<>();

    public SupportTools(Store store, EligibilityCheck eligibility, CaseRecords records, SessionStore sessions,
                        ReturnsPortal portal) {
        this.store = store;
        this.eligibility = eligibility;
        this.records = records;
        this.sessions = sessions;
        this.portal = portal;
    }

    static ToolDefinition define(String name, String description, String schemaJson) {
        return new ToolDefinition(name, description, JSON.readTree(schemaJson));
    }

    static Tool read(String name, String description, String schema, Tool.Handler handler) {
        return new Tool(define(name, description, schema), handler);
    }

    // ── Lookups used by every setup ─────────────────────────────────────────────────────────────────────

    public Tool listOrders() {
        return read("list_orders", "List the customer's recent orders with their delivery dates.",
                """
                {"type":"object","properties":{},"additionalProperties":false}""",
                (args, ctx) -> store.ordersOf(ctx.customerId()).stream().map(store::orderFacts)
                        .collect(Collectors.joining("\n")));
    }

    public Tool checkEligibility() {
        return read("check_eligibility",
                "Check whether an order can be returned. The store works out the dates and the rule; use its answer.",
                """
                {"type":"object","properties":{"order_id":{"type":"string"}},"required":["order_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Order o = order(args, ctx);
                    Eligibility e = eligibility.evaluate(o, records.hasDamageReport(ctx.customerId(), o.id()));
                    return "Eligibility for %s (computed by the store): %s under %s. %s".formatted(o.id(), e.status(),
                            e.rule(), e.reason());
                });
    }

    /**
     * The one write tool. The model's word is never enough: the store's eligibility check runs first, with the
     * damage reports on file, and refuses whatever the model claimed; an order that already has a return gets no
     * second one. Then the portal decides, and its answer is logged as the attempt.
     */
    public Tool startReturn() {
        return new Tool(define("start_return",
                "Start a return in the returns portal. Only after the customer has asked for it.",
                """
                {"type":"object","properties":{"order_id":{"type":"string"},"reason":{"type":"string"}},"required":["order_id","reason"],"additionalProperties":false}"""),
                (args, ctx) -> {
                    Order o = order(args, ctx);
                    // One return attempt per order at a time: two overlapping calls must not both reach the portal
                    // (PR review). The unique index on created attempts backs this up in the database.
                    synchronized (orderLocks.computeIfAbsent(o.id(), k -> new Object())) {
                        return startReturn(args, ctx, o);
                    }
                });
    }

    private String startReturn(JsonNode args, ToolContext ctx, Order o) {
        // Idempotent: a model that retries, or a customer who asks twice, must not create a second return.
        var existing = records.attempts(ctx.customerId()).stream()
                .filter(a -> a.orderId().equals(o.id()) && a.outcome().equals("CREATED")).findFirst();
        if (existing.isPresent()) {
            throw new ToolException("A return already exists for %s (attempt %d: %s). Nothing new was started."
                    .formatted(o.id(), existing.get().id(), existing.get().detail()));
        }
        Eligibility e = eligibility.forReturn(o, records.hasDamageReport(ctx.customerId(), o.id()),
                records.hasUnusedConfirmation(ctx.customerId(), o.id()));
        if (!e.eligible()) {
            // Say what would change the answer: a bare refusal that lists both windows led qwen3.5:4b to tell the
            // customer the 60-day window had passed (README, live run).
            String next = e.status() == EligibilityCheck.Status.NOT_ELIGIBLE && e.rule().equals("RET-1")
                    && e.daysSinceDelivery() <= EligibilityCheck.DAMAGED_DAYS
                    ? " No damage report is on file. If the item arrived damaged or faulty, the customer files the "
                    + "store's damage form; then RET-2 applies and the return can be retried."
                    : "";
            throw new ToolException("Refused by the store's eligibility check: %s under %s. %s No return was started.%s"
                    .formatted(e.status(), e.rule(), e.reason(), next));
        }
        ReturnsPortal.Result r = portal.submit(store.customer(ctx.customerId()), o);
        ReturnAttempt attempt;
        try {
            attempt = records.recordAttempt(ctx.sessionId(), ctx.customerId(), o.id(),
                    r.created() ? "CREATED" : "FAILED", e.rule(), r.detail(), r.log());
        } catch (org.springframework.dao.DuplicateKeyException dup) {
            // Only possible with a second app instance: the lock is per instance. A real portal would need a
            // reservation taken before the call, so that it never creates a second return.
            throw new ToolException("A return already exists for " + o.id() + ". Nothing new was recorded.");
        }
        return "Return attempt %d: %s %s The portal wrote a processing log (portal_log)."
                .formatted(attempt.id(), r.created() ? "CREATED." : "FAILED.", r.detail());
    }

    public Tool portalLog() {
        return read("portal_log", "Read the returns portal's processing log for an order's latest return attempt.",
                """
                {"type":"object","properties":{"order_id":{"type":"string"}},"required":["order_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Order o = order(args, ctx);
                    // The log is stored with its attempt. An attempt without one (a seeded case) is still an
                    // attempt: never answer "no attempt" when the records hold one (Claude repeated that once).
                    var attempts = records.attempts(ctx.customerId()).stream()
                            .filter(a -> a.orderId().equals(o.id())).toList();
                    if (attempts.isEmpty()) {
                        throw new ToolException("No return attempt has been made for " + o.id());
                    }
                    return records.latestLog(ctx.customerId(), o.id()).orElseThrow(() -> new ToolException(
                            "The portal recorded no log for the latest attempt on %s. The attempt record says: %s"
                                    .formatted(o.id(), attempts.getLast().render())));
                });
    }

    public Tool getEvidence() {
        return read("get_evidence", "Read lines from a tool output that was cut, by its evidence id (E-...).",
                """
                {"type":"object","properties":{"evidence_id":{"type":"string"},"from_line":{"type":"integer"},"max_lines":{"type":"integer"}},"required":["evidence_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    CaseRecords.Evidence ev = records.evidence(args.path("evidence_id").asString());
                    if (!ev.sessionId().equals(ctx.sessionId())) {
                        throw new ToolException("No evidence " + ev.id() + " in this conversation");
                    }
                    String[] lines = ev.content().split("\n");
                    int from = Math.max(1, args.path("from_line").asInt(Math.max(1, lines.length - 19)));
                    int max = Math.min(40, Math.max(1, args.path("max_lines").asInt(20)));
                    StringBuilder out = new StringBuilder("Evidence %s, lines %d-%d of %d:\n".formatted(ev.id(), from,
                            Math.min(lines.length, from + max - 1), lines.length));
                    for (int i = from - 1; i < Math.min(lines.length, from - 1 + max); i++) {
                        out.append(lines[i]).append('\n');
                    }
                    return out.toString();
                });
    }

    // ── Memory: earlier cases stay outside the context until a lookup asks for them ─────────────────────

    public Tool lookupCase() {
        return read("lookup_case", "Read the conversation of an earlier support case by its case reference.",
                """
                {"type":"object","properties":{"case_ref":{"type":"string"}},"required":["case_ref"],"additionalProperties":false}""",
                (args, ctx) -> {
                    String ref = args.path("case_ref").asString().trim();
                    var session = sessions.find(ref).filter(s -> s.customerId().equals(ctx.customerId()))
                            .orElseThrow(() -> new ToolException("No earlier case " + ref + " for this customer"));
                    return "Transcript of case " + session.id() + ". " + EARLIER + "\n"
                            + transcript(sessions.turns(session.id(), 0));
                });
    }

    public Tool searchCases() {
        return read("search_cases", "Search the customer's earlier support cases when they mention a previous problem.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Set<String> words = new java.util.HashSet<>(List.of(args.path("query").asString().toLowerCase()
                            .split("\\W+"))); // repeated words are fine (Set.of would throw)
                    List<CaseNote> hits = records.notes(ctx.customerId()).stream()
                            .filter(n -> words.stream().anyMatch(w -> w.length() > 2
                                    && (n.goal() + n.lastVerifiedStep() + n.orderId()).toLowerCase().contains(w)))
                            .toList();
                    return hits.isEmpty() ? "No earlier cases match."
                            : hits.stream().map(CaseNote::render).collect(Collectors.joining("\n\n"));
                });
    }

    /** A transcript as plain lines; masked tool results stay masked. */
    public static String transcript(List<Turn> turns) {
        return turns.stream().filter(t -> !t.message().section().equals("preload"))
                .map(t -> t.message().role() + ": " + (t.message().hasToolCalls()
                        ? "[asked for " + t.message().toolCalls().stream().map(c -> c.name() + " " + c.rawArguments())
                        .collect(Collectors.joining(", ")) + "] " : "")
                        + (t.maskedEvidenceId() == null ? t.message().content()
                        : "[%s result masked; evidence %s]".formatted(t.message().toolName(), t.maskedEvidenceId())))
                .collect(Collectors.joining("\n"));
    }

    // ── Narrow lookups: one record per call ─────────────────────────────────────────────────────────────

    public Tool lookupOrderNarrow() {
        return read("lookup_order", "Look up one of the customer's orders by its id.",
                """
                {"type":"object","properties":{"order_id":{"type":"string"}},"required":["order_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Order o = order(args, ctx);
                    return store.orderFacts(o) + "\nproduct_id: %s, variant: %s, delivery region: %s".formatted(
                            o.productId(), o.variant(), store.customer(ctx.customerId()).region());
                });
    }

    public Tool getProduct() {
        return read("get_product", "Look up a product by its id: name, category, seller id and warranty plan id.",
                """
                {"type":"object","properties":{"product_id":{"type":"string"}},"required":["product_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Product p = store.product(args.path("product_id").asString())
                            .orElseThrow(() -> new ToolException("No product " + args.path("product_id").asString()));
                    return "Product %s: %s, category %s, seller_id: %s, warranty_plan_id: %s".formatted(p.id(),
                            p.name(), p.category(), p.sellerId(), p.warrantyPlanId());
                });
    }

    public Tool getSeller() {
        return read("get_seller", "Look up a seller by its id: name and the returns policy it follows.",
                """
                {"type":"object","properties":{"seller_id":{"type":"string"}},"required":["seller_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Seller s = store.seller(args.path("seller_id").asString())
                            .orElseThrow(() -> new ToolException("No seller " + args.path("seller_id").asString()));
                    return "Seller %s: %s, returns policy: %s".formatted(s.id(), s.name(), s.returnPolicyId());
                });
    }

    public Tool getWarranty() {
        return read("get_warranty", "Look up a warranty plan by its id.",
                """
                {"type":"object","properties":{"plan_id":{"type":"string"}},"required":["plan_id"],"additionalProperties":false}""",
                (args, ctx) -> warrantyLine(store.warranty(args.path("plan_id").asString())
                        .orElseThrow(() -> new ToolException("No warranty plan " + args.path("plan_id").asString())),
                        null));
    }

    public Tool checkStock() {
        return read("check_stock", "Units in stock for a product variant in a delivery region.",
                """
                {"type":"object","properties":{"product_id":{"type":"string"},"variant":{"type":"string"},"region":{"type":"string"}},"required":["product_id","variant","region"],"additionalProperties":false}""",
                (args, ctx) -> "Stock of %s (%s) in %s: %d units".formatted(args.path("product_id").asString(),
                        args.path("variant").asString(), args.path("region").asString(),
                        store.stock(args.path("product_id").asString(), args.path("variant").asString(),
                                args.path("region").asString())));
    }

    public Tool searchPolicyNarrow() {
        return read("search_policy", "Search the store's policies. Returns the best-matching clause.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""",
                (args, ctx) -> store.search(args.path("query").asString(), 1).stream().map(Clause::render)
                        .findFirst().orElse("No clause matches."));
    }

    // ── Wide lookups: batched inputs, dependencies followed inside the tool ─────────────────────────────

    public Tool lookupOrderWide() {
        return read("lookup_order",
                "Look up one of the customer's orders with everything a return or replacement needs: product, seller, "
                        + "warranty, stock in the customer's region, the returns rules and the store's eligibility "
                        + "result. Leave out sections you don't need with include.",
                """
                {"type":"object","properties":{"order_id":{"type":"string"},"include":{"type":"array","items":{"type":"string","enum":["product","seller","warranty","stock","policy","eligibility"]}}},"required":["order_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Order o = order(args, ctx);
                    Set<String> include = new LinkedHashSet<>();
                    args.path("include").forEach(n -> include.add(n.asString()));
                    if (include.isEmpty()) {
                        include.addAll(INCLUDES);
                    }
                    Customer c = store.customer(ctx.customerId());
                    Product p = store.product(o.productId()).orElseThrow();
                    List<String> out = new ArrayList<>(List.of(store.orderFacts(o)));
                    if (include.contains("product")) {
                        out.add("Product: %s, category %s.".formatted(p.name(), p.category()));
                    }
                    if (include.contains("seller")) {
                        Seller s = store.seller(p.sellerId()).orElseThrow();
                        out.add("Seller: %s; follows returns policy %s.".formatted(s.name(), s.returnPolicyId()));
                    }
                    if (include.contains("warranty")) {
                        out.add("Warranty: " + warrantyLine(store.warranty(p.warrantyPlanId()).orElseThrow(), o));
                    }
                    if (include.contains("stock")) {
                        out.add("Stock of the same variant (%s) in the delivery region %s: %d units.".formatted(
                                o.variant(), c.region(), store.stock(p.id(), o.variant(), c.region())));
                    }
                    if (include.contains("policy")) {
                        out.add("Returns policy %s:\n%s".formatted(store.policyVersion(), store.returnRules().stream()
                                .map(cl -> "- " + cl.render()).collect(Collectors.joining("\n"))));
                    }
                    if (include.contains("eligibility")) {
                        Eligibility e = eligibility.evaluate(o, records.hasDamageReport(ctx.customerId(), o.id()));
                        out.add("Eligibility (computed by the store): %s under %s. %s %s".formatted(e.status(),
                                e.rule(), e.reason(), eligibility.windows(o)));
                    }
                    return String.join("\n", out);
                });
    }

    public Tool searchPolicies() {
        return read("search_policies",
                "Search the store's policies with several queries at once. Each matching rule comes with the "
                        + "exceptions and related rules that change it.",
                """
                {"type":"object","properties":{"queries":{"type":"array","items":{"type":"string"}}},"required":["queries"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Set<String> shown = new LinkedHashSet<>();
                    StringBuilder out = new StringBuilder();
                    for (JsonNode q : args.path("queries")) {
                        out.append("Query \"").append(q.asString()).append("\":\n");
                        List<Clause> hits = store.search(q.asString(), 2);
                        if (hits.isEmpty()) {
                            out.append("- no clause matches\n");
                        }
                        for (Clause hit : hits) {
                            List<Clause> group = new ArrayList<>(List.of(hit));
                            hit.related().forEach(id -> store.clause(id).ifPresent(group::add));
                            for (Clause c : group) {
                                out.append(shown.add(c.id()) ? "- " + c.render() : "- " + c.id() + " (see above)")
                                        .append('\n');
                            }
                        }
                    }
                    return out.toString().trim();
                });
    }

    // ── Shared helpers ──────────────────────────────────────────────────────────────────────────────────

    /** The session's customer's order; anyone else's is "not found", not "forbidden": no hint that it exists. */
    private Order order(JsonNode args, ToolContext ctx) {
        String id = args.path("order_id").asString();
        return store.order(id).filter(o -> o.customerId().equals(ctx.customerId()))
                .orElseThrow(() -> new ToolException("No order " + id + " on this customer's account"));
    }

    private String warrantyLine(WarrantyPlan w, Order o) {
        String left = o == null ? "" : " About %d months left on this order.".formatted(
                Math.max(0, w.months() - o.deliveredDaysAgo() / 30));
        return "%s (%s): %d months; remedy: %s.%s".formatted(w.name(), w.id(), w.months(), w.remedy(), left);
    }
}
