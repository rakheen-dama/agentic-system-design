package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.commerce.Order;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ToolCall;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.PastCase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Builds the messages of one agent call from saved events and live data. Pure: the same inputs give the same bytes.
 *
 * <p>Guarantee: what is stable comes first, so a provider's prefix cache can reuse it turn after turn. The system
 * message (instructions, policy titles, the customer's recent orders, their recent support history, the state record)
 * changes only when the history is compacted. Then the verbatim history since the cut, rebuilt from the event log, with
 * every tool call followed by its result. Last, a short status block: the case's refunds <b>as the Resolution Service
 * reports them now</b> (never as a summary remembers them) and this step's harness notes.
 */
public final class ContextAssembler {

    private ContextAssembler() {
    }

    /** The latest {@code context.compacted} record and the last event it covers. */
    public record StateRecord(long throughSeq, JsonNode record) { }

    /**
     * @param record  null before the first compaction
     * @param history events after the record's {@code throughSeq}, in seq order
     * @param actions this case's actions, live from the Resolution Service
     */
    public record Inputs(List<String> policyTitles, List<Order> orders, List<PastCase> pastCases, StateRecord record,
                         List<CaseEvent> history, List<ActionView> actions, List<String> harnessNotes,
                         LocalDate today) { }

    public static List<Message> assemble(Inputs in) {
        List<Message> messages = new ArrayList<>();
        messages.add(Message.system(system(in)));
        messages.addAll(history(in.history()));
        messages.add(Message.user(status(in.actions(), in.harnessNotes(), in.today())));
        return messages;
    }

    // ── The stable prefix ───────────────────────────────────────────────────────────────────────────────────────

    static String system(Inputs in) {
        StringBuilder s = new StringBuilder(Prompts.INSTRUCTIONS);
        s.append("\n\nLarkfield policies (search_policy returns their text):");
        in.policyTitles().forEach(t -> s.append("\n- ").append(t));
        s.append("\n\nThe customer's recent orders:");
        if (in.orders().isEmpty()) {
            s.append("\n- none");
        }
        for (Order o : in.orders()) {
            s.append("\n- ").append(o.orderId()).append(", placed ").append(day(o.placedAt()))
                    .append(o.deliveredAt() == null ? ", not delivered yet" : ", delivered " + day(o.deliveredAt()))
                    .append(o.promoCode() == null ? "" : ", promotion " + o.promoCode()).append(':');
            for (Order.Line l : o.lines()) {
                s.append("\n    ").append(l.itemId()).append(' ').append(l.name()).append(" (")
                        .append(usd(l.paidUsd())).append(" paid)");
            }
        }
        s.append("\n\nRecent support history (other cases):");
        if (in.pastCases().isEmpty()) {
            s.append("\n- none");
        }
        for (PastCase p : in.pastCases()) {
            s.append("\n- ").append(day(p.at())).append(", case ").append(p.caseId()).append(": ")
                    .append(p.itemName() == null ? p.itemId() : p.itemName() + " (" + p.itemId() + ")")
                    .append(" from ").append(p.orderId()).append(": ").append(p.decision())
                    .append(p.detail() == null ? "" : ", " + p.detail());
        }
        if (in.record() != null) {
            JsonNode r = in.record().record();
            s.append("\n\nState record of the earlier conversation (case events 1-").append(in.record().throughSeq())
                    .append(", no longer shown verbatim; the conversation after them follows):");
            list(s, "Items in question", r.path("items_in_question"));
            list(s, "Customer constraints", r.path("customer_constraints"));
            list(s, "Verified facts", r.path("verified_facts"));
            list(s, "Open questions", r.path("open_questions"));
        }
        return s.toString();
    }

    private static void list(StringBuilder s, String heading, JsonNode items) {
        s.append("\n").append(heading).append(':');
        if (items.isEmpty()) {
            s.append(" none");
        }
        items.forEach(i -> s.append("\n- ").append(i.asString()));
    }

    // ── The history since the cut ───────────────────────────────────────────────────────────────────────────────

    /** Events as chat messages. A step's tool calls become one assistant message, followed by their results. */
    static List<Message> history(List<CaseEvent> events) {
        Map<String, CaseEvent> results = new LinkedHashMap<>();
        events.stream().filter(e -> e.type() == EventType.TOOL_RESULT)
                .forEach(e -> results.put(callKey(e), e));
        Set<String> placed = new HashSet<>();
        List<Message> out = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            CaseEvent e = events.get(i);
            JsonNode p = e.payload();
            switch (e.type()) {
                case CUSTOMER_MESSAGE -> out.add(Message.user(p.path("text").asString()));
                case AGENT_MESSAGE -> out.add(Message.assistant(p.path("text").asString()));
                case TOOL_REQUEST -> {
                    List<CaseEvent> step = new ArrayList<>(List.of(e));
                    while (i + 1 < events.size() && sameStep(events.get(i + 1), e)) {
                        step.add(events.get(++i));
                    }
                    String text = step.stream().map(r -> r.payload().path("text").asString(""))
                            .filter(t -> !t.isBlank()).findFirst().orElse("");
                    out.add(Message.assistant(text, step.stream().map(ContextAssembler::toolCall).toList())
                            .withReplay(Message.Replay.parse(e.payload().path("replay").asString(""))));
                    for (CaseEvent request : step) {
                        CaseEvent result = results.get(callKey(request));
                        placed.add(callKey(request));
                        out.add(Message.toolResult(request.payload().path("call_id").asString(),
                                request.payload().path("tool").asString(),
                                result == null ? "(no result recorded)" : result.payload().path("content").asString()));
                    }
                }
                case TOOL_RESULT -> {
                    if (!placed.contains(callKey(e))) { // run by the harness itself (a handoff it decided)
                        out.add(Message.user("[support system] " + p.path("tool").asString() + ": "
                                + p.path("content").asString()));
                    }
                }
                case REP_MESSAGE -> out.add(Message.user("[support specialist] " + p.path("text").asString()));
                case SYSTEM_NOTICE -> out.add(Message.user("[notice shown to the customer] "
                        + p.path("text").asString()));
                case EVIDENCE_FILED -> out.add(Message.user("[evidence filed by the customer for "
                        + p.path("order_id").asString() + " / " + p.path("item_id").asString() + "] "
                        + p.path("text").asString()));
                default -> { } // action.updated (live status is in the status block), owner.changed, turn.ended
            }
        }
        return out;
    }

    /** One event as a line of text: what the compactor reads, and what the block window measures. */
    public static String render(CaseEvent e) {
        JsonNode p = e.payload();
        return switch (e.type()) {
            case CUSTOMER_MESSAGE -> "Customer: " + p.path("text").asString();
            case AGENT_MESSAGE -> "Assistant: " + p.path("text").asString();
            case TOOL_REQUEST -> "Assistant called " + p.path("tool").asString() + " "
                    + p.path("arguments").asString();
            case TOOL_RESULT -> "Result of " + p.path("tool").asString() + " (" + p.path("status").asString() + "): "
                    + p.path("content").asString();
            case REP_MESSAGE -> "Specialist: " + p.path("text").asString();
            case SYSTEM_NOTICE -> "Notice: " + p.path("text").asString();
            case EVIDENCE_FILED -> "Evidence for " + p.path("order_id").asString() + "/" + p.path("item_id").asString()
                    + ": " + p.path("text").asString();
            default -> "";
        };
    }

    /** A tool call is known by its turn, step and id (providers may reuse ids across steps). */
    public static String callKey(CaseEvent e) {
        JsonNode p = e.payload();
        return "t" + p.path("turn").asInt() + "/s" + p.path("step").asInt() + "/" + p.path("call_id").asString();
    }

    private static boolean sameStep(CaseEvent next, CaseEvent first) {
        return next.type() == EventType.TOOL_REQUEST
                && next.payload().path("turn").asInt() == first.payload().path("turn").asInt()
                && next.payload().path("step").asInt() == first.payload().path("step").asInt();
    }

    private static ToolCall toolCall(CaseEvent request) {
        JsonNode p = request.payload();
        String raw = p.path("arguments").asString();
        return new ToolCall(p.path("call_id").asString(), p.path("tool").asString(), ToolGate.parse(raw), raw);
    }

    // ── The live tail ───────────────────────────────────────────────────────────────────────────────────────────

    static String status(List<ActionView> actions, List<String> notes, LocalDate today) {
        StringBuilder s = new StringBuilder("[support system] Today is ").append(today).append('.');
        s.append("\nRefunds on this case (live from the refund system; trust this over anything above):");
        if (actions.isEmpty()) {
            s.append("\n- none yet");
        }
        for (ActionView a : actions) {
            s.append("\n- ").append(a.actionId()).append(": ").append(a.itemName()).append(" (").append(a.orderId())
                    .append(" / ").append(a.itemId()).append("), check ").append(a.decision())
                    .append(a.amountUsd() == null ? "" : ", " + usd(a.amountUsd()))
                    .append(", status ").append(a.status());
        }
        if (!notes.isEmpty()) {
            s.append("\nNotes for this step:");
            notes.forEach(n -> s.append("\n- ").append(n));
        }
        return s.toString();
    }

    private static LocalDate day(Instant at) {
        return LocalDate.ofInstant(at, ZoneOffset.UTC);
    }

    private static String usd(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
