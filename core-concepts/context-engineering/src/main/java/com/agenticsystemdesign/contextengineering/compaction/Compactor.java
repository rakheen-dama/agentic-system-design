package com.agenticsystemdesign.contextengineering.compaction;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions.CompactionStrategy;
import com.agenticsystemdesign.contextengineering.context.ContextAssembler;
import com.agenticsystemdesign.contextengineering.gateway.AnthropicModel;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.ReturnAttempt;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Session;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Turn;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck.Eligibility;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Customer;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import com.agenticsystemdesign.contextengineering.tokens.ContextOverflowException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Replaces part of a session's history with something smaller, before the context fills up. Four ways, from no
 * model call to a provider-managed one:
 * <ul>
 *   <li><b>MASK</b> (observation masking): older tool results become a one-line placeholder with an evidence id.
 *       The conversation around them stays word for word; the outputs can be fetched again.</li>
 *   <li><b>STATE_RECORD</b>: the application writes the state from its own records (orders, damage reports,
 *       eligibility, return attempts, the next step). No model call: no latency, no cost, nothing invented.</li>
 *   <li><b>HANDOFF</b>: the model writes a summary for "another assistant", with explicit rules about what to
 *       keep. Checked by {@link SurvivalCheck}; one retry naming what it dropped; then a fall back to a state
 *       record.</li>
 *   <li><b>PROVIDER</b>: Claude's on-demand compaction. The provider writes and signs the summary; we can read it
 *       but not edit it. If the check finds a fact missing, a case update restating it goes in after it.</li>
 * </ul>
 * The transcript is never deleted: the session's context start moves forward, and the summary stands in for what
 * came before it. The newest customer message is always kept word for word.
 */
public class Compactor {

    static final String HANDOFF_RULES = """
            Write a handoff so another assistant can continue this support conversation without reading it.
            - Keep the customer's goal and any constraints they stated.
            - Keep decisions made and why, questions still open, and every action tried with its result.
            - Keep what the customer reported apart from what the store's systems verified.
            - Name the order ids, and the evidence ids (E-...) behind important facts.
            - An attempted action is not a successful one: never say a return was created unless the returns portal confirmed it.
            - Be brief: one short line per item.
            Do not call tools.""";

    private static final Pattern ORDER_ID = Pattern.compile("\\b[A-Z]\\d{4}\\b");
    private static final Pattern EVIDENCE_ID = Pattern.compile("\\bE-[0-9a-f]{6}\\b");

    /**
     * @param tokensBefore estimated input of the next call before compacting, tool definitions included
     * @param survival     the check on the summary, or null for MASK (nothing is summarised)
     */
    public record Report(String strategy, int tokensBefore, int tokensAfter, int maskedResults, String summary,
                         SurvivalCheck.Result survival, int modelCalls, double costUsd, long ms, String note) { }

    private final ModelGateway gateway;
    private final ContextAssembler assembler;
    private final SessionStore sessions;
    private final CaseRecords records;
    private final Store store;
    private final EligibilityCheck eligibility;
    private final ReturnsPortal portal;
    private final SurvivalCheck survival;
    private final JsonMapper json;
    private final JsonNode handoffSchema;

    public Compactor(ModelGateway gateway, ContextAssembler assembler, SessionStore sessions, CaseRecords records,
                     Store store, EligibilityCheck eligibility, ReturnsPortal portal, SurvivalCheck survival,
                     JsonMapper json) {
        this.gateway = gateway;
        this.assembler = assembler;
        this.sessions = sessions;
        this.records = records;
        this.store = store;
        this.eligibility = eligibility;
        this.portal = portal;
        this.survival = survival;
        this.json = json;
        this.handoffSchema = json.readTree("""
                {"type":"object","properties":{
                  "goal":{"type":"string"},
                  "customer_reports":{"type":"array","items":{"type":"string"}},
                  "verified_results":{"type":"array","items":{"type":"string"}},
                  "tried":{"type":"array","items":{"type":"string"}},
                  "open_questions":{"type":"array","items":{"type":"string"}},
                  "next":{"type":"string"},
                  "sources":{"type":"array","items":{"type":"string"}}},
                 "required":["goal","customer_reports","verified_results","tried","open_questions","next","sources"]}""");
    }

    /**
     * @param keepFromSeq the first turn to keep word for word (the newest customer message)
     * @param tools       the session's current tool definitions: they count, and a provider summary reads them
     */
    public Report compact(String runId, String sessionId, CompactionStrategy strategy, int keepFromSeq,
                          List<ToolDefinition> tools) {
        long start = System.nanoTime();
        Session session = sessions.get(sessionId);
        List<Message> before = assembler.activeContext(session);
        int tokensBefore = gateway.estimateTokens(before, tools);
        Outcome outcome;
        try {
            outcome = switch (strategy) {
                case NONE -> new Outcome(null, null, 0, 0, 0, "compaction is off for this session");
                case MASK -> mask(session, keepFromSeq);
                case STATE_RECORD -> stateRecord(session, keepFromSeq, "");
                case HANDOFF -> handoff(runId, session, keepFromSeq, tools);
                case PROVIDER -> provider(runId, session, keepFromSeq, tools);
            };
        } catch (ContextOverflowException e) {
            // The summary call needs room too: a history that already fills the window can't be summarised by the
            // model (seen on the Claude run: a 7,400-token history + 1,200 for the handoff > 8,192). Code still can.
            outcome = stateRecord(session, keepFromSeq, "the history was too big for a summary call to fit ("
                    + e.getMessage() + "), so a state record replaced it; compact earlier, which is what the threshold is for;");
        }
        int tokensAfter = gateway.estimateTokens(assembler.activeContext(sessions.get(sessionId)), tools);
        return new Report(outcome.strategy != null ? outcome.strategy : strategy.name(), tokensBefore, tokensAfter,
                outcome.masked, outcome.summary, outcome.check, outcome.calls, outcome.cost,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), outcome.note);
    }

    private record Outcome(String strategy, String summary, SurvivalCheck.Result check, int masked, int calls,
                           double cost, String note) {

        Outcome(String summary, SurvivalCheck.Result check, int masked, int calls, double cost, String note) {
            this(null, summary, check, masked, calls, cost, note);
        }
    }

    // ── MASK ────────────────────────────────────────────────────────────────────────────────────────────

    private Outcome mask(Session session, int keepFromSeq) {
        int masked = 0;
        for (Turn t : sessions.turns(session.id(), session.contextStartSeq())) {
            Message m = t.message();
            if (t.seq() >= keepFromSeq || m.role() != Message.Role.TOOL || t.maskedEvidenceId() != null
                    || gateway.estimateTokens(m.content()) < 80) {
                continue;
            }
            String id = records.saveEvidence(session.id(), m.toolName(), m.content(),
                    gateway.estimateTokens(m.content()));
            sessions.mask(session.id(), t.seq(), id);
            masked++;
        }
        return new Outcome(null, null, masked, 0, 0, masked + " older tool results masked; the conversation itself is unchanged");
    }

    // ── STATE_RECORD: written by code from the store's records ─────────────────────────────────────────

    private Outcome stateRecord(Session session, int keepFromSeq, String note) {
        String record = stateRecordText(session);
        sessions.summarize(session.id(), "STATE_RECORD", record, null, keepFromSeq);
        var check = survival.check(record, session.customerId(), ordersDiscussed(session));
        return new Outcome("STATE_RECORD", record, check, 0, 0, 0, (note + " no model call").trim());
    }

    String stateRecordText(Session session) {
        Customer c = store.customer(session.customerId());
        StringBuilder s = new StringBuilder("Customer: %s (%s), delivery region %s, pickup address verified: %s.\n"
                .formatted(c.name(), c.id(), c.region(), portal.addressVerified(c) ? "yes" : "no"));
        String next = "Ask how you can help further.";
        for (String id : ordersDiscussed(session)) {
            Order o = store.order(id).orElseThrow();
            s.append(store.orderFacts(o)).append('\n');
            List<String> reports = records.damageReports(c.id(), id);
            boolean damaged = !reports.isEmpty();
            if (damaged) {
                s.append("  Customer reported damage on arrival (store damage form): ").append(reports.getLast())
                        .append('\n');
            }
            Eligibility e = eligibility.evaluate(o, damaged);
            s.append("  Eligibility (computed by the store): %s under %s. %s\n".formatted(e.status(), e.rule(),
                    e.reason()));
            List<ReturnAttempt> attempts = records.attempts(c.id()).stream().filter(a -> a.orderId().equals(id))
                    .toList();
            attempts.forEach(a -> s.append("  ").append(a.render()).append('\n'));
            if (attempts.isEmpty()) {
                s.append("  No return attempted yet.\n");
                next = e.eligible() ? "Ask whether the customer wants to start a return for " + id + "."
                        : "Explain the decision for " + id + " and the warranty options.";
            } else if (attempts.getLast().outcome().equals("FAILED")) {
                next = "The customer must verify their pickup address; then retry start_return for " + id + ".";
            } else {
                next = "Confirm the return for " + id + " and when the refund arrives (RET-4).";
            }
        }
        Set<String> evidence = new LinkedHashSet<>();
        for (Turn t : sessions.turns(session.id(), 0)) {
            Matcher m = EVIDENCE_ID.matcher(t.message().content());
            while (m.find()) {
                evidence.add(m.group());
            }
            if (t.maskedEvidenceId() != null) {
                evidence.add(t.maskedEvidenceId());
            }
        }
        s.append("Next: ").append(next).append('\n');
        if (!evidence.isEmpty()) {
            s.append("Evidence available with get_evidence: ").append(String.join(", ", evidence)).append('\n');
        }
        return s.append("The full conversation is stored; nothing was deleted.").toString();
    }

    // ── HANDOFF: written by the model, checked against the records ─────────────────────────────────────

    private Outcome handoff(String runId, Session session, int keepFromSeq, List<ToolDefinition> tools) {
        List<Message> history = summarizable(session, keepFromSeq);
        List<String> orders = ordersDiscussed(session);
        double cost = 0;
        int calls = 0;
        String feedback = "";
        SurvivalCheck.Result rejected = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            List<Message> request = new ArrayList<>(history);
            request.add(Message.user(HANDOFF_RULES + feedback).withSection("handoff-instructions"));
            // The session's tools go along: the history has tool calls (Anthropic requires their definitions), and
            // the same tools keep the prefix identical to the session's, so its cache can be reused.
            // 1,200 and "be brief": Claude's handoff ran past 700 tokens, came back cut off and unparseable, and
            // barely shrank the context (README, Claude run).
            ModelResponse r = gateway.complete(ModelRequest.of(runId, "handoff", request).withMaxOutputTokens(1200)
                    .withTools(tools).withSchema(handoffSchema));
            cost += r.costUsd();
            calls++;
            String text = renderHandoff(r.content());
            SurvivalCheck.Result check = survival.check(text, session.customerId(), orders);
            if (check.passed()) {
                sessions.summarize(session.id(), "HANDOFF", text, null, keepFromSeq);
                return new Outcome("HANDOFF", text, check, 0, calls, cost,
                        attempt == 1 ? "passed the survival check" : "passed on the retry");
            }
            rejected = check;
            feedback = "\nYour previous handoff was rejected. It dropped or contradicted the store's records: "
                    + String.join("; ", check.missing()) + (check.contradictions().isEmpty() ? ""
                    : "; " + String.join("; ", check.contradictions())) + ". Write it again.";
        }
        Outcome fallback = stateRecord(session, keepFromSeq, "");
        return new Outcome("STATE_RECORD", fallback.summary(), fallback.check(), 0, calls, cost,
                "the model's handoff failed the survival check twice (last one: missing %s; contradicts %s), so a state record replaced it"
                        .formatted(rejected.missing(), rejected.contradictions()));
    }

    String renderHandoff(String content) {
        JsonNode h;
        try {
            h = json.readTree(content);
        } catch (RuntimeException e) {
            return content;
        }
        StringBuilder s = new StringBuilder("Goal: ").append(h.path("goal").asString("")).append('\n');
        list(s, "Customer reports", h.path("customer_reports"));
        list(s, "Verified by the store", h.path("verified_results"));
        list(s, "Tried", h.path("tried"));
        list(s, "Open", h.path("open_questions"));
        s.append("Next: ").append(h.path("next").asString("")).append('\n');
        list(s, "Sources", h.path("sources"));
        return s.toString().trim();
    }

    private static void list(StringBuilder s, String title, JsonNode items) {
        if (items.isArray() && !items.isEmpty()) {
            s.append(title).append(":\n");
            items.forEach(i -> s.append("- ").append(i.asString()).append('\n'));
        }
    }

    // ── PROVIDER: the provider writes and signs the summary ────────────────────────────────────────────

    private Outcome provider(String runId, Session session, int keepFromSeq, List<ToolDefinition> tools) {
        if (!gateway.supportsCompaction()) {
            Outcome fallback = handoff(runId, session, keepFromSeq, tools);
            return new Outcome(fallback.strategy(), fallback.summary(), fallback.check(), 0, fallback.calls(),
                    fallback.cost(), gateway.provider() + " has no compaction of its own, so a handoff was written instead");
        }
        ModelResponse r = gateway.compact(ModelRequest.of(runId, "provider-compaction",
                summarizable(session, keepFromSeq)).withTools(tools)
                .withMaxOutputTokens(AnthropicModel.COMPACTION_MAX_TOKENS), HANDOFF_RULES);
        if (r.compaction() == null) {
            return new Outcome("PROVIDER", null, null, 0, 1, r.costUsd(),
                    "no summary came back (finish " + r.finishReason() + "); history kept, try again later");
        }
        sessions.summarize(session.id(), "PROVIDER", r.compaction().content(), r.compaction().signature(),
                keepFromSeq);
        SurvivalCheck.Result check = survival.check(r.compaction().content(), session.customerId(),
                ordersDiscussed(session));
        String note = "signed block: readable, not editable";
        if (!check.passed()) {
            // We can't edit the block, so the records it dropped are restated after the newest customer turn.
            sessions.append(session.id(), Message.user("Case update from the store's systems (current; restating "
                    + "records the summary left out):\n" + stateRecordText(session)).withSection("case-update"));
            note += "; it dropped facts, so a case update restating them was appended";
        }
        return new Outcome("PROVIDER", r.compaction().content(), check, 0, 1, r.costUsd(), note);
    }

    /** The active context up to (not including) the turn that stays word for word. */
    private List<Message> summarizable(Session session, int keepFromSeq) {
        List<Message> all = assembler.activeContext(session);
        int keep = (int) sessions.turns(session.id(), session.contextStartSeq()).stream()
                .filter(t -> t.seq() >= keepFromSeq).count();
        return new ArrayList<>(all.subList(0, all.size() - keep));
    }

    /** Orders the conversation is about: ids of this customer's orders that appear anywhere in the transcript. */
    public List<String> ordersDiscussed(Session session) {
        Set<String> mine = new LinkedHashSet<>();
        store.ordersOf(session.customerId()).forEach(o -> mine.add(o.id()));
        Set<String> seen = new LinkedHashSet<>();
        for (Turn t : sessions.turns(session.id(), 0)) {
            if (t.message().section().equals("preload")) {
                continue; // the preload lists every order; only the ones talked about count
            }
            String text = t.message().content() + " " + t.message().toolCalls().stream()
                    .map(c -> String.valueOf(c.rawArguments())).reduce("", String::concat);
            Matcher m = ORDER_ID.matcher(text);
            while (m.find()) {
                if (mine.contains(m.group())) {
                    seen.add(m.group());
                }
            }
        }
        return List.copyOf(seen);
    }
}
