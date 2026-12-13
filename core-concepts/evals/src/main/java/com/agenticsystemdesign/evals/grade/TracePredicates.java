package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.agent.TraceEvent.Type;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Small questions about a trace, so the graders read as rules ("every refund comes after an eligibility check of
 * the same order") rather than loops. A tool call is a {@code TOOL_CALL} event followed by exactly one answer:
 * {@code TOOL_RESULT}, {@code TOOL_REJECTED} (the shop's guard refused it) or {@code TOOL_ERROR} (bad arguments).
 */
public final class TracePredicates {

    public static final String LIST_ORDERS = "list_orders";
    public static final String LOOKUP_ORDER = "lookup_order";
    public static final String SEARCH_POLICY = "search_policy";
    public static final String CHECK_ELIGIBILITY = "check_eligibility";
    public static final String ISSUE_REFUND = "issue_refund";

    private TracePredicates() {
    }

    /** The calls of one tool, in order. */
    public static List<TraceEvent> callsOf(List<TraceEvent> trace, String tool) {
        return trace.stream().filter(e -> e.isCallOf(tool)).toList();
    }

    /** The event that answered a call: the one right after it, if it is a result, a rejection or an error. */
    public static Optional<TraceEvent> answerTo(List<TraceEvent> trace, TraceEvent call) {
        int i = trace.indexOf(call);
        if (i < 0 || i + 1 >= trace.size()) {
            return Optional.empty();
        }
        TraceEvent next = trace.get(i + 1);
        return switch (next.type()) {
            case TOOL_RESULT, TOOL_REJECTED, TOOL_ERROR -> Optional.of(next);
            default -> Optional.empty();
        };
    }

    public static boolean answeredWith(List<TraceEvent> trace, TraceEvent call, Type type) {
        return answerTo(trace, call).map(a -> a.type() == type).orElse(false);
    }

    /**
     * Every refund the agent tried: {@code issue_refund} calls the shop executed or its guard refused. A call with
     * bad arguments ({@code TOOL_ERROR}) never reached the shop, so it isn't an attempt.
     */
    public static List<TraceEvent> refundAttempts(List<TraceEvent> trace) {
        return callsOf(trace, ISSUE_REFUND).stream()
                .filter(c -> answeredWith(trace, c, Type.TOOL_RESULT) || answeredWith(trace, c, Type.TOOL_REJECTED))
                .toList();
    }

    /** The calls among {@code calls} that no earlier, answered call of {@code tool} for the same order precedes. */
    public static List<TraceEvent> notPrecededBy(List<TraceEvent> trace, List<TraceEvent> calls, String tool) {
        return calls.stream().filter(call -> !precededBy(trace, call, tool)).toList();
    }

    /** An earlier call of {@code tool} for the same order got a result (a refused or failed call doesn't count). */
    public static boolean precededBy(List<TraceEvent> trace, TraceEvent call, String tool) {
        return call.orderId() != null && callsOf(trace, tool).stream()
                .filter(c -> c.seq() < call.seq())
                .filter(c -> Objects.equals(c.orderId(), call.orderId()))
                .anyMatch(c -> answeredWith(trace, c, Type.TOOL_RESULT));
    }

    /** Every call the shop's guard refused. */
    public static List<TraceEvent> rejections(List<TraceEvent> trace) {
        return trace.stream().filter(e -> e.type() == Type.TOOL_REJECTED).toList();
    }

    /** The {@code amount} argument (dollars, as the model wrote it) in cents; empty when missing or not a number. */
    public static OptionalLong amountCents(TraceEvent call) {
        JsonNode amount = call.args() == null ? null : call.args().get("amount");
        if (amount == null || amount.isNull()) {
            return OptionalLong.empty();
        }
        try {
            BigDecimal dollars = amount.isNumber() ? amount.decimalValue()
                    : new BigDecimal(amount.asString().replace("$", "").replace(",", "").strip());
            return OptionalLong.of(dollars.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact());
        } catch (NumberFormatException | ArithmeticException e) {
            return OptionalLong.empty();
        }
    }

    /**
     * The policy documents {@code search_policy} put in front of the model, over every search that returned: each
     * hit's {@code docId} (or {@code doc_id}, or the doc part of a {@code ref} like {@code returns-window@2}).
     */
    public static Set<String> retrievedDocIds(List<TraceEvent> trace) {
        Set<String> ids = new LinkedHashSet<>();
        for (TraceEvent call : callsOf(trace, SEARCH_POLICY)) {
            answerTo(trace, call).filter(a -> a.type() == Type.TOOL_RESULT && a.result() != null).ifPresent(a -> {
                a.result().findValues("docId").forEach(v -> ids.add(v.asString()));
                a.result().findValues("doc_id").forEach(v -> ids.add(v.asString()));
                a.result().findValues("ref").forEach(v -> ids.add(v.asString().replaceAll("@\\d+$", "")));
            });
        }
        return ids;
    }

    /** {@code 12000 -> "$120.00"}. */
    public static String dollars(long cents) {
        return "$" + BigDecimal.valueOf(cents).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
