package com.agenticsystemdesign.supportagent.resolution;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.AgentProperties.ResolutionSettings;
import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.commerce.CommerceUnavailableException;
import com.agenticsystemdesign.supportagent.commerce.Order;
import com.agenticsystemdesign.supportagent.commerce.RefundOperation;
import com.agenticsystemdesign.supportagent.commerce.RefundSubmission;
import com.agenticsystemdesign.supportagent.judge.JudgeVerdict;
import com.agenticsystemdesign.supportagent.judge.JudgeVerdict.Verdict;
import com.agenticsystemdesign.supportagent.judge.PolicyJudge;
import com.agenticsystemdesign.supportagent.judge.ReviewPacket;
import com.agenticsystemdesign.supportagent.judge.ReviewPackets;
import com.agenticsystemdesign.supportagent.policy.Applicability.Purchase;
import com.agenticsystemdesign.supportagent.policy.PolicyCatalog;
import com.agenticsystemdesign.supportagent.policy.PolicyVersion;
import com.agenticsystemdesign.supportagent.resolution.ActionStore.NewAction;
import com.agenticsystemdesign.supportagent.resolution.ActionStore.Row;
import com.agenticsystemdesign.supportagent.resolution.RefundRules.Facts;
import com.agenticsystemdesign.supportagent.resolution.RefundRules.Kind;
import com.agenticsystemdesign.supportagent.resolution.RefundRules.Ruling;
import com.agenticsystemdesign.supportagent.resolution.RiskTiers.Assessment;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The Resolution Service: it owns the amount and the permission to act; the model only proposes.
 *
 * <ul>
 *   <li>A check reads the order from commerce, the governing policy version from the catalog (applicability from the
 *       order, never from the model) and decides with {@link RefundRules}; the amount is the line's refundable balance.
 *       The row binds customer, case, item, amount, policy version and expiry.</li>
 *   <li>issue_refund takes only a check id, looked up by id AND case AND customer, and rechecks commerce live.</li>
 *   <li>Money moves only after a confirmation that matches the {@link BindingHash}; HIGH risk ({@link RiskTiers}) or
 *       a spent monthly exposure ({@link ExposureLedger}) holds it for a rep.</li>
 *   <li>Submission sends the action id as the idempotency key. On the dedupe endpoint a lost answer is retried with
 *       the same key; on the legacy endpoint an unknown outcome becomes REVIEW and is never resent.</li>
 * </ul>
 * Every status change is a conditional move with an audit row ({@link ActionStore}).
 */
@Component
public class ResolutionService implements Resolution {

    private static final Duration RISK_WINDOW = Duration.ofDays(30);
    /** Statuses a confirmed action can be in: a repeated confirmation of one of these is answered, not refused. */
    private static final Set<ActionStatus> CONFIRMED = Set.of(ActionStatus.AWAITING_REP_APPROVAL, ActionStatus.REJECTED,
            ActionStatus.SUBMITTING, ActionStatus.PENDING, ActionStatus.SUCCEEDED, ActionStatus.FAILED,
            ActionStatus.REVIEW);

    private final CommerceClient commerce;
    private final PolicyCatalog policies;
    private final PolicyJudge judge;
    private final ReviewPackets packets;
    private final ActionStore actions;
    private final ExposureLedger exposure;
    private final TransactionTemplate tx;
    private final ResolutionSettings settings;
    private final Clock clock;

    ResolutionService(CommerceClient commerce, PolicyCatalog policies, PolicyJudge judge, ReviewPackets packets,
                      ActionStore actions, ExposureLedger exposure, TransactionTemplate tx, AgentProperties properties,
                      Clock clock) {
        this.commerce = commerce;
        this.policies = policies;
        this.judge = judge;
        this.packets = packets;
        this.actions = actions;
        this.exposure = exposure;
        this.tx = tx;
        this.settings = properties.resolution();
        this.clock = clock;
    }

    // ── check_refund ────────────────────────────────────────────────────────────────────────────────────────────

    @Override
    public ActionView checkRefund(CheckRequest request) {
        Order order = commerce.order(request.orderId()).filter(o -> o.customerId().equals(request.customerId()))
                .orElseThrow(() -> new IllegalArgumentException(
                        "order " + request.orderId() + " is not one of this customer's orders"));
        Order.Line line = order.line(request.itemId()).orElseThrow(() -> new IllegalArgumentException(
                "item " + request.itemId() + " is not on order " + request.orderId()));
        String actionId = "A-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = clock.instant();

        var purchase = new Purchase(line.category(), order.region(), date(order.placedAt()), order.promoCode());
        Optional<PolicyVersion> policy = policies.governing(request.reason().name(), purchase);
        List<JsonNode> promotions = policies.promotions(purchase).stream().map(PolicyVersion::rule)
                .filter(Objects::nonNull).toList();
        BigDecimal refundable = line.refundableUsd();
        Ruling ruling = RefundRules.decide(request.reason(), policy.map(PolicyVersion::rule).orElse(null), promotions,
                new Facts(refundable, date(order.deliveredAt()), date(now)));

        String reviewId = null;
        if (ruling.kind() == Kind.JUDGE) {
            JsonNode rule = policy.orElseThrow().rule();
            ReviewPacket packet = packets.build(policy.get(), order, line, request.customerId());
            if (packet.evidence().isEmpty()) {
                // Nothing to judge yet: ask for evidence without spending a model call.
                ruling = RefundRules.afterJudgment(rule, Verdict.NEEDS_EVIDENCE, "no evidence filed yet", refundable);
            } else {
                JudgeVerdict verdict = judge.judge(actionId, packet, request.budgetKey(), request.caseId());
                reviewId = verdict.reviewId();
                ruling = RefundRules.afterJudgment(rule, verdict.verdict(), verdict.reasoning(), refundable);
            }
        }

        Risk risk = null;
        String riskReasons = null;
        if (ruling.kind() == Kind.ELIGIBLE) {
            Assessment assessment = RiskTiers.assess(refundable,
                    actions.refundsSince(request.customerId(), now.minus(RISK_WINDOW), null), limits());
            risk = assessment.risk();
            riskReasons = assessment.reasons();
        }
        String detail = policy.map(p -> p.policyId() + " v" + p.version() + ": ").orElse("") + ruling.detail();
        actions.insert(new NewAction(actionId, request.caseId(), request.customerId(), order.orderId(), line.itemId(),
                        request.reason(), ruling.decision(), detail, refundable.signum() > 0 ? refundable : null,
                        policy.map(PolicyVersion::policyId).orElse(null), policy.map(PolicyVersion::version).orElse(null),
                        risk, riskReasons, reviewId, now.plus(settings.checkTtl())),
                ruling.kind() == Kind.ELIGIBLE ? ActionStatus.CHECKED : ActionStatus.INELIGIBLE, "agent", now);
        return view(actionId);
    }

    // ── issue_refund: the card ──────────────────────────────────────────────────────────────────────────────────

    @Override
    public ActionView requestIssue(String caseId, String customerId, String checkId) {
        ActionView a = actions.findScoped(checkId, caseId, customerId).map(Row::view)
                .orElseThrow(() -> new IllegalArgumentException("no refund check " + checkId + " on this case"));
        if (a.status() == ActionStatus.AWAITING_CONFIRMATION) {
            return a; // issue_refund again: the same card
        }
        if (a.decision() != Decision.ELIGIBLE) {
            throw new IllegalArgumentException("check %s decided %s, not a refund: %s"
                    .formatted(checkId, a.decision(), a.detail()));
        }
        if (a.status() != ActionStatus.CHECKED) {
            throw new IllegalArgumentException("refund check " + checkId + " is already " + a.status());
        }
        Instant now = clock.instant();
        if (now.isAfter(a.expiresAt())) {
            actions.move(checkId, ActionStatus.CHECKED, ActionStatus.EXPIRED, "system", "expired before issue",
                    Map.of(), now);
            throw new IllegalArgumentException("the check expired; check again");
        }
        BigDecimal refundable = commerce.order(a.orderId()).flatMap(o -> o.line(a.itemId()))
                .map(Order.Line::refundableUsd).orElse(BigDecimal.ZERO);
        if (refundable.compareTo(a.amountUsd()) < 0) {
            throw new IllegalArgumentException("the item has %s left to refund, less than the check's %s; check again"
                    .formatted(RefundRules.usd(refundable), RefundRules.usd(a.amountUsd())));
        }
        // A card nobody confirmed before it expired doesn't hold the item for ever: it expires here.
        for (String stale : actions.staleCards(a.orderId(), a.itemId(), now)) {
            actions.move(stale, ActionStatus.AWAITING_CONFIRMATION, ActionStatus.EXPIRED, "system",
                    "card expired unconfirmed", Map.of("status_detail", "card expired unconfirmed"), now);
        }
        String hash = BindingHash.of(a.actionId(), a.orderId(), a.itemId(), a.amountUsd(), a.policyId(),
                a.policyVersion());
        try {
            move(a, ActionStatus.AWAITING_CONFIRMATION, "agent", null, Map.of("binding_hash", hash), now);
        } catch (DuplicateKeyException openRefund) {
            // one_open_refund_per_item: another case (or this one) already has a refund in flight for the item
            throw new IllegalArgumentException("a refund for this item is already in progress");
        }
        return view(checkId);
    }

    // ── The customer's confirmation, and the rep's ──────────────────────────────────────────────────────────────

    @Override
    public ActionView confirm(String caseId, String customerId, String actionId, String bindingHash,
                              boolean personOwnsCase) {
        ActionView a = scoped(caseId, customerId, actionId);
        boolean matches = BindingHash.matches(a.bindingHash(), bindingHash);
        if (a.status() != ActionStatus.AWAITING_CONFIRMATION) {
            if (matches && CONFIRMED.contains(a.status())) {
                return a; // the same confirmation again (a retried update)
            }
            throw new IllegalArgumentException("refund " + actionId + " is " + a.status() + ": nothing to confirm");
        }
        if (!matches) {
            throw new IllegalArgumentException("the confirmation doesn't match refund " + actionId
                    + " (the card may be out of date); nothing was moved");
        }
        // A card is good only while its check is: past the check's expiry, or once the item has less left to refund
        // than the card says, it expires and the agent checks again (under whatever policy governs now).
        Instant at = clock.instant();
        BigDecimal refundable = commerce.order(a.orderId()).flatMap(o -> o.line(a.itemId()))
                .map(Order.Line::refundableUsd).orElse(BigDecimal.ZERO);
        if (at.isAfter(a.expiresAt()) || refundable.compareTo(a.amountUsd()) < 0) {
            String why = at.isAfter(a.expiresAt()) ? "the card expired" : "the item has less left to refund";
            actions.move(actionId, ActionStatus.AWAITING_CONFIRMATION, ActionStatus.EXPIRED, "system", why,
                    Map.of("status_detail", why), at);
            throw new IllegalArgumentException(why + "; ask the assistant to check the refund again");
        }
        tx.executeWithoutResult(s -> {
            actions.lockCustomer(customerId); // the count and the ledger below see every other confirmation
            Instant now = clock.instant();
            if (personOwnsCase) {
                // A specialist handles the case now: the AI's refund doesn't move money on the customer's word alone.
                move(a, ActionStatus.AWAITING_REP_APPROVAL, "customer", "confirmed while a specialist owns the case",
                        Map.of("risk_reasons", "a support specialist owns the case and approves"), now);
                return;
            }
            Assessment risk = RiskTiers.assess(a.amountUsd(),
                    actions.refundsSince(customerId, now.minus(RISK_WINDOW), actionId), limits());
            if (risk.risk() == Risk.HIGH) {
                move(a, ActionStatus.AWAITING_REP_APPROVAL, "customer", "confirmed; a rep approves",
                        Map.of("risk", Risk.HIGH, "risk_reasons", risk.reasons()), now);
                return;
            }
            YearMonth period = YearMonth.from(now.atZone(ZoneOffset.UTC));
            if (exposure.reserve(customerId, period, a.amountUsd())) {
                move(a, ActionStatus.SUBMITTING, "customer", "confirmed", Map.of("risk", Risk.LOW,
                        "risk_reasons", risk.reasons(), "idempotency_key", actionId,
                        "exposure_period", period.toString()), now);
            } else {
                String reasons = "monthly limit of %s for refunds without a rep would be exceeded"
                        .formatted(RefundRules.usd(exposure.limit(customerId, period)));
                move(a, ActionStatus.AWAITING_REP_APPROVAL, "customer", "confirmed; a rep approves",
                        Map.of("risk", Risk.HIGH, "risk_reasons", reasons), now);
            }
        });
        return view(actionId);
    }

    @Override
    public ActionView decline(String caseId, String customerId, String actionId) {
        ActionView a = scoped(caseId, customerId, actionId);
        if (a.status() == ActionStatus.DECLINED) {
            return a;
        }
        if (a.status() != ActionStatus.AWAITING_CONFIRMATION) {
            throw new IllegalArgumentException("refund " + actionId + " is " + a.status() + ": nothing to decline");
        }
        move(a, ActionStatus.DECLINED, "customer", null, Map.of(), clock.instant());
        return view(actionId);
    }

    /** A rep's approval skips the exposure ledger (a person decided), but still counts toward the 30-day count. */
    @Override
    public ActionView repDecide(String caseId, String repId, String actionId, boolean approve, String note) {
        ActionView a = actions.findOnCase(actionId, caseId).map(Row::view)
                .orElseThrow(() -> new IllegalArgumentException("no action " + actionId + " on this case"));
        if (a.status() != ActionStatus.AWAITING_REP_APPROVAL) {
            throw new IllegalArgumentException("refund " + actionId + " is " + a.status() + ": nothing to approve");
        }
        String actor = "rep:" + repId;
        if (approve) {
            move(a, ActionStatus.SUBMITTING, actor, note, Map.of("idempotency_key", actionId), clock.instant());
        } else {
            move(a, ActionStatus.REJECTED, actor, note, Map.of("status_detail",
                    "a rep rejected the refund" + (note == null || note.isBlank() ? "" : ": " + note)), clock.instant());
        }
        return view(actionId);
    }

    // ── Durable execution: submit and learn the outcome ─────────────────────────────────────────────────────────

    @Override
    public ActionView submit(String actionId) {
        ActionView a = view(actionId);
        if (a.status().isFinal()) {
            return a;
        }
        if (a.status() == ActionStatus.PENDING || a.operationId() != null) {
            return refresh(actionId);
        }
        if (a.status() != ActionStatus.SUBMITTING) {
            throw new IllegalStateException("refund " + actionId + " is " + a.status() + ", not ready to submit");
        }
        var submission = new RefundSubmission(actionId, a.orderId(), a.itemId(), a.amountUsd());
        RefundOperation op;
        if (commerce.deduplicates()) {
            actions.markSent(actionId, clock.instant()); // committed before the request leaves
            try {
                op = commerce.submitRefund(submission); // CommerceUnavailableException: the caller retries, same key
            } catch (IllegalStateException refused) {
                Optional<RefundOperation> first = commerce.findByKey(actionId); // a concurrent send with this key won
                if (first.isEmpty()) {
                    return fail(a, "commerce refused the refund: " + refused.getMessage(), null);
                }
                op = first.get();
            }
        } else {
            if (!actions.markSentOnce(actionId, clock.instant())) {
                return review(a, "an earlier submission's outcome is unknown and the legacy endpoint can't be asked; "
                        + "a person checks commerce, nothing is resent");
            }
            try {
                op = commerce.submitRefund(submission);
            } catch (CommerceUnavailableException lost) {
                return review(a, "commerce didn't answer and the legacy endpoint can neither deduplicate a retry nor "
                        + "be asked; a person checks commerce, nothing is resent");
            } catch (IllegalStateException refused) {
                return fail(a, "commerce refused the refund: " + refused.getMessage(), null);
            }
        }
        return settle(a, op);
    }

    @Override
    public ActionView refresh(String actionId) {
        ActionView a = view(actionId);
        if (a.status().isFinal() || a.operationId() == null) {
            return a;
        }
        RefundOperation op = commerce.operation(a.operationId()).orElseThrow(() -> new IllegalStateException(
                "commerce has no operation " + a.operationId() + " for " + actionId));
        return settle(a, op);
    }

    /** Records what commerce said about the operation: PENDING, SUCCEEDED or FAILED. */
    private ActionView settle(ActionView a, RefundOperation op) {
        ActionStatus to = switch (op.status()) {
            case PENDING -> ActionStatus.PENDING;
            case SUCCEEDED -> ActionStatus.SUCCEEDED;
            case FAILED -> ActionStatus.FAILED;
        };
        if (to == a.status()) {
            return a;
        }
        if (to == ActionStatus.FAILED) {
            return fail(a, "commerce reports the refund failed", op.operationId());
        }
        actions.move(a.actionId(), a.status(), to, "system", "commerce operation " + op.operationId(),
                Map.of("operation_id", op.operationId()), clock.instant());
        return view(a.actionId());
    }

    @Override
    public ActionView holdForPerson(String actionId) {
        Row row = actions.find(actionId).orElseThrow(() -> new IllegalArgumentException("no action " + actionId));
        if (row.view().status() != ActionStatus.SUBMITTING || row.sentAt() != null) {
            return row.view();
        }
        tx.executeWithoutResult(s -> {
            if (actions.move(actionId, ActionStatus.SUBMITTING, ActionStatus.AWAITING_REP_APPROVAL, "system",
                    "a specialist took the case before it was sent", Map.of("risk_reasons",
                            "a support specialist owns the case and approves"), clock.instant())) {
                exposure.releaseFor(actionId);
            }
        });
        return view(actionId);
    }

    @Override
    public ActionView markForReview(String actionId, String detail) {
        ActionView a = view(actionId);
        if (a.status() == ActionStatus.SUBMITTING || a.status() == ActionStatus.PENDING) {
            return review(a, detail);
        }
        return a;
    }

    /** FAILED: no money moved, so what the action reserved in the ledger comes back, in the same transaction. */
    private ActionView fail(ActionView a, String detail, String operationId) {
        Map<String, Object> columns = operationId == null ? Map.of("status_detail", detail)
                : Map.of("status_detail", detail, "operation_id", operationId);
        tx.executeWithoutResult(s -> {
            if (actions.move(a.actionId(), a.status(), ActionStatus.FAILED, "system", detail, columns,
                    clock.instant())) {
                exposure.releaseFor(a.actionId());
            }
        });
        return view(a.actionId());
    }

    /** REVIEW: money may have moved. The reservation stays; a person finds out. */
    private ActionView review(ActionView a, String detail) {
        actions.move(a.actionId(), a.status(), ActionStatus.REVIEW, "system", detail, Map.of("status_detail", detail),
                clock.instant());
        return view(a.actionId());
    }

    // ── Reads ───────────────────────────────────────────────────────────────────────────────────────────────────

    @Override
    public ActionView view(String actionId) {
        return actions.find(actionId).map(Row::view)
                .orElseThrow(() -> new IllegalArgumentException("no action " + actionId));
    }

    @Override
    public List<ActionView> forCase(String caseId) {
        return actions.forCase(caseId);
    }

    @Override
    public List<PastCase> pastCases(String customerId, String excludingCaseId, int limit) {
        return actions.pastCases(customerId, excludingCaseId, limit);
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────────────────────────────────────

    private ActionView scoped(String caseId, String customerId, String actionId) {
        return actions.findScoped(actionId, caseId, customerId).map(Row::view)
                .orElseThrow(() -> new IllegalArgumentException("no refund " + actionId + " on this case"));
    }

    /** A move from the status we read; if someone else moved the action first, the caller's step is refused. */
    private void move(ActionView a, ActionStatus to, String actor, String note, Map<String, Object> columns,
                      Instant now) {
        if (!actions.move(a.actionId(), a.status(), to, actor, note, columns, now)) {
            throw new IllegalStateException("refund " + a.actionId() + " changed while it was being updated; "
                    + "read it again");
        }
    }

    private RiskTiers.Limits limits() {
        return new RiskTiers.Limits(settings.autoApproveMaxUsd(), settings.maxRefunds30d());
    }

    private static LocalDate date(Instant instant) {
        return instant == null ? null : LocalDate.ofInstant(instant, ZoneOffset.UTC);
    }
}
