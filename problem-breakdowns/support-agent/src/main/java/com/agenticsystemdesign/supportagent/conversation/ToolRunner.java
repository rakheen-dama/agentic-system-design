package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.commerce.Order;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.ToolInvocation;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.ToolOutcome;
import com.agenticsystemdesign.supportagent.handoff.QueueStatus;
import com.agenticsystemdesign.supportagent.handoff.SupportPlatform;
import com.agenticsystemdesign.supportagent.policy.PolicySearch;
import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.CheckRequest;
import com.agenticsystemdesign.supportagent.resolution.Decision;
import com.agenticsystemdesign.supportagent.resolution.Reason;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import com.agenticsystemdesign.supportagent.resolution.Risk;
import com.agenticsystemdesign.supportagent.trace.TraceLog;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Runs one allowed tool call (the {@code runTool} activity) and saves its result. The customer and the case come from
 * the workflow, never from the arguments; amounts come from the order and the Resolution Service, never from the model.
 *
 * <p>Retry-safe: a call whose result is saved returns it; a handoff's ticket, owner change and notice are each
 * idempotent; issue_refund on a check that is already awaiting confirmation returns that card. A port's refusal
 * (IllegalArgumentException) is an ERROR result the model can read and act on.
 */
@Component
class ToolRunner {

    private final CaseEventLog log;
    private final CaseEventWriter writer;
    private final CaseStore cases;
    private final PolicySearch policySearch;
    private final CommerceClient commerce;
    private final Resolution resolution;
    private final SupportPlatform platform;
    private final TraceLog trace;
    private final int topK;

    ToolRunner(CaseEventLog log, CaseEventWriter writer, CaseStore cases, PolicySearch policySearch,
               CommerceClient commerce, Resolution resolution, SupportPlatform platform, TraceLog trace,
               AgentProperties properties) {
        this.log = log;
        this.writer = writer;
        this.cases = cases;
        this.policySearch = policySearch;
        this.commerce = commerce;
        this.resolution = resolution;
        this.platform = platform;
        this.trace = trace;
        this.topK = properties.policy().topK();
    }

    ToolOutcome run(ToolInvocation call) {
        String key = "t%d/s%d/call/%s".formatted(call.turn(), call.step(), call.callId());
        Optional<CaseEvent> saved = log.byDedupeKey(call.caseId(), key + "/result");
        if (saved.isPresent()) {
            JsonNode p = saved.get().payload();
            return new ToolOutcome(p.path("status").asString(), p.path("content").asString(),
                    p.path("case_changed").asBoolean(),
                    p.path("owner_after").isString() ? Owner.valueOf(p.path("owner_after").asString()) : null);
        }
        long started = System.nanoTime();
        JsonNode args = ToolGate.parse(call.argumentsJson());
        ToolOutcome outcome;
        try {
            outcome = switch (call.tool()) {
                case Tools.SEARCH_POLICY -> ok(searchPolicy(call.customerId(), args), false);
                case Tools.GET_ORDER -> ok(order(call.customerId(), args.path("order_id").asString()), false);
                case Tools.CHECK_REFUND -> ok(checkRefund(call, args), true);
                case Tools.ISSUE_REFUND -> ok(issueRefund(call, args.path("refund_check_id").asString()), true);
                case Tools.HANDOFF -> handoff(call, key, args);
                default -> throw new IllegalArgumentException("no tool named " + call.tool());
            };
        } catch (IllegalArgumentException refused) {
            outcome = new ToolOutcome(ToolGate.ERROR, writer.text("error", refused.getMessage()), false, null);
        }
        writer.append(call.caseId(), EventType.TOOL_RESULT, "harness", key + "/result",
                "turn", call.turn(), "step", call.step(), "call_id", call.callId(), "tool", call.tool(),
                "status", outcome.status(), "content", outcome.content(), "case_changed", outcome.caseChanged(),
                "owner_after", outcome.ownerAfter() == null ? null : outcome.ownerAfter().name());
        trace.toolCall(new TraceLog.ToolCallRecord(call.caseId(), call.turn(), call.step(), call.tool(),
                outcome.status(), (System.nanoTime() - started) / 1_000_000));
        return outcome;
    }

    private String order(String customerId, String orderId) {
        Order o = commerce.order(orderId).filter(found -> found.customerId().equals(customerId))
                .orElseThrow(() -> new IllegalArgumentException("This customer has no order " + orderId + "."));
        return writer.text("order_id", o.orderId(), "placed_at", o.placedAt(), "delivered_at", o.deliveredAt(),
                "promo_code", o.promoCode(),
                "lines", o.lines().stream().map(l -> writer.tree("item_id", l.itemId(), "name", l.name(),
                        "paid_usd", l.paidUsd(), "refunded_usd", l.refundedUsd())).toList(),
                "carrier_events", o.carrierEvents().stream().map(c -> writer.tree("at", c.at(), "code", c.code(),
                        "note", c.note())).toList());
    }

    private String checkRefund(ToolInvocation call, JsonNode args) {
        Reason reason = Reason.valueOf(args.path("reason").asString());
        ActionView check = resolution.checkRefund(new CheckRequest(call.caseId(), call.customerId(),
                args.path("order_id").asString(), args.path("item_id").asString(), reason, call.caseId()));
        boolean eligible = check.decision() == Decision.ELIGIBLE;
        return writer.text("refund_check_id", eligible ? check.actionId() : null, "decision", check.decision(),
                "detail", check.detail(), "order_id", check.orderId(), "item_id", check.itemId(),
                "item", check.itemName(), "amount_usd", check.amountUsd(),
                "policy", check.policyId() == null ? null : check.policyId() + " v" + check.policyVersion(),
                "note", eligible && check.risk() == Risk.HIGH
                        ? "A support specialist reviews this refund before it is sent." : null);
    }

    private String issueRefund(ToolInvocation call, String checkId) {
        ActionView card = resolution.forCase(call.caseId()).stream()
                .filter(a -> a.actionId().equals(checkId) && a.status() == ActionStatus.AWAITING_CONFIRMATION)
                .findFirst() // already issued by an earlier attempt of this call
                .orElseGet(() -> resolution.requestIssue(call.caseId(), call.customerId(), checkId));
        writer.actionUpdated(call.caseId(), card, "action/" + card.actionId() + "/" + card.status());
        return writer.text("action_id", card.actionId(), "status", card.status(), "item", card.itemName(),
                "amount_usd", card.amountUsd(),
                "note", "The customer now sees a card with this item and amount and must confirm it. Nothing has "
                        + "been sent: don't say the refund is done. Ask them to check the card.");
    }

    /**
     * The result says which policies it covers: with an order id, only versions that governed that purchase; without
     * one, today's general policies, which may not be the terms that applied to an older purchase or a promotion.
     */
    private String searchPolicy(String customerId, JsonNode args) {
        String orderId = optional(args, "order_id");
        var passages = policySearch.search(customerId, args.path("query").asString(), orderId, topK);
        String scope = orderId == null
                ? "today's general policies (no order_id given): for a question about a purchase, search again with "
                        + "its order_id, because the terms that applied to it may differ"
                : "the policies that governed order " + orderId + " when it was bought";
        return writer.text("scope", scope, "passages", passages);
    }

    /** The case goes to the human queue: a ticket, owner QUEUED, and a notice the harness writes, not the model. */
    private ToolOutcome handoff(ToolInvocation call, String key, JsonNode args) {
        if (cases.find(call.caseId()).map(c -> c.owner() == Owner.REP).orElse(false)) {
            // Belt and braces: the workflow doesn't hand off a rep's case; the projection is never overwritten either.
            return new ToolOutcome(ToolGate.REFUSED, writer.text("error", "a support specialist already has this case"),
                    false, null);
        }
        QueueStatus queued = platform.enqueue(call.caseId(), args.path("reason").asString(),
                args.path("summary").asString());
        cases.setOwner(call.caseId(), Owner.QUEUED, null);
        writer.append(call.caseId(), EventType.OWNER_CHANGED, "harness", key + "/owner", "owner", Owner.QUEUED.name(),
                "rep_id", null);
        writer.append(call.caseId(), EventType.SYSTEM_NOTICE, "harness", key + "/notice", "code", "QUEUED",
                "text", Prompts.queuedNotice(queued.position(), queued.waitEstimate()));
        String content = writer.text("queued", true, "ticket_id", queued.ticketId(), "position", queued.position(),
                "note", "The customer has been shown their place in the queue. Tell them a specialist will pick this "
                        + "up; never promise or guess a wait time.");
        return new ToolOutcome(ToolGate.OK, content, true, Owner.QUEUED);
    }

    private static ToolOutcome ok(String content, boolean caseChanged) {
        return new ToolOutcome(ToolGate.OK, content, caseChanged, null);
    }

    private static String optional(JsonNode args, String field) {
        String value = args.path(field).asString("");
        return value.isBlank() ? null : value;
    }
}
