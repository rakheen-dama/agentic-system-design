package com.agenticsystemdesign.contextengineering.context;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.Definitions;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.MemoryMode;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.Strategy;
import com.agenticsystemdesign.contextengineering.gateway.CompactionBlock;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.CaseNote;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Session;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Turn;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck.Eligibility;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Customer;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import com.agenticsystemdesign.contextengineering.tools.SupportTools;
import com.agenticsystemdesign.contextengineering.tools.ToolRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Decides what each model call gets to see, and in what order. The layout, top to bottom:
 * <ol>
 *   <li><b>System prompt</b>: instructions, plus the return rules when preloading, plus the tool menu for
 *       ON_DEMAND. The same for every customer and every turn, so it is the reusable prefix.</li>
 *   <li><b>Summary</b>, if the session was compacted: a state record, a handoff, or the provider's block.</li>
 *   <li><b>Transcript</b> from the compaction point on: the preload (written once, when the session opened), the
 *       customer's messages, replies, tool requests and results, and case updates, in the order they happened.
 *       Never rewritten: when a fact changes, a case update is <i>appended</i>. Editing an earlier block would
 *       change the prefix from that point and throw away the cache behind it.</li>
 * </ol>
 * Everything a decision depends on that the store already knows (order dates, return windows, the case note) is
 * looked up in code before the first call: a few database reads, against a model turn each if the model had to
 * ask for them.
 */
public class ContextAssembler {

    private static final String INSTRUCTIONS = """
            You are the returns assistant for Harbour Electronics, an online electronics store.
            - Help customers with returns, replacements and questions about their orders. Stay on that topic.
            - Use the store's records and tool results. Never guess order details, dates or rules.
            - The store works out dates and eligibility. Use its result; don't recalculate it.
            - A case update from the store's systems is current: it replaces anything said earlier, including your own earlier answers.
            - Ask for missing facts before deciding.
            - Never say a return was created unless the returns portal confirmed it in a tool result.
            - Don't promise refunds, replacements or dates the records don't support.
            - Keep replies short: two to four sentences, in plain language.""";

    private final Store store;
    private final EligibilityCheck eligibility;
    private final CaseRecords records;
    private final SessionStore sessions;
    private final ToolRegistry registry;
    private final ReturnsPortal portal;

    public ContextAssembler(Store store, EligibilityCheck eligibility, CaseRecords records, SessionStore sessions,
                            ToolRegistry registry, ReturnsPortal portal) {
        this.store = store;
        this.eligibility = eligibility;
        this.records = records;
        this.sessions = sessions;
        this.registry = registry;
        this.portal = portal;
    }

    /** The stable system prompt. Nothing per customer, nothing per turn: no names, no dates, no ids. */
    public Message systemPrompt(SessionOptions options) {
        StringBuilder s = new StringBuilder(INSTRUCTIONS);
        if (options.strategy() == Strategy.PRELOAD) {
            s.append("\n\nReturns policy ").append(store.policyVersion()).append(":\n")
                    .append(store.returnRules().stream().map(c -> "- " + c.render()).collect(Collectors.joining("\n")));
        }
        if (options.definitions() == Definitions.ON_DEMAND) {
            s.append("\n\n").append(registry.menu());
        }
        return Message.system(s.toString());
    }

    /**
     * What the session starts with, after the system prompt. PRELOAD: the customer's recent orders with their
     * return windows (worked out here, not by the model), and the case notes of earlier cases. LAZY: nothing; the
     * model has tools. FULL_HISTORY: every earlier transcript, whatever the strategy.
     */
    public List<Message> opening(String sessionId, String customerId, SessionOptions options) {
        List<Message> out = new ArrayList<>();
        if (options.strategy() == Strategy.PRELOAD) {
            Customer c = store.customer(customerId);
            StringBuilder p = new StringBuilder("Store records for this conversation, looked up before it started:\n");
            p.append("Customer: %s (%s), delivery region %s. Pickup address verified: %s.\n".formatted(c.name(),
                    c.id(), c.region(), portal.addressVerified(c) ? "yes" : "no"));
            p.append("Recent orders:\n");
            for (Order o : store.ordersOf(customerId)) {
                // The store's conclusion, not just the dates: given only both windows, qwen3.5:4b answered "yes,
                // you can return it" from the open 60-day one, with no damage reported (README, live run).
                Eligibility e = eligibility.evaluate(o, records.hasDamageReport(customerId, o.id()));
                p.append("- ").append(store.orderFacts(o)).append("\n  Eligibility now (computed by the store): ")
                        .append(e.status()).append(" under ").append(e.rule()).append(". ").append(e.reason())
                        .append('\n');
            }
            if (options.memory() == MemoryMode.NOTE) {
                List<CaseNote> notes = records.notes(customerId);
                if (!notes.isEmpty()) {
                    p.append("\n").append(notes.stream().limit(2).map(CaseNote::render)
                            .collect(Collectors.joining("\n\n"))).append('\n');
                }
            }
            out.add(Message.user(p.toString().trim()).withSection("preload"));
        }
        if (options.memory() == MemoryMode.FULL_HISTORY) {
            for (Session earlier : sessions.earlierSessions(customerId, sessionId)) {
                out.add(Message.user("Transcript of an earlier conversation with this customer (case %s). %s\n%s"
                        .formatted(earlier.id(), SupportTools.EARLIER,
                                SupportTools.transcript(sessions.turns(earlier.id(), 0))))
                        .withSection("earlier-history"));
            }
        }
        return out;
    }

    /**
     * The store's records about an order changed (a damage report came in): append the current facts, with the
     * eligibility the store worked out, as a case update. Appended, never edited into the preload.
     */
    public Message caseUpdate(String customerId, Order order, String change) {
        Eligibility e = eligibility.evaluate(order, records.hasDamageReport(customerId, order.id()));
        return Message.user("""
                Case update from the store's systems (current; it replaces earlier status):
                %s
                Eligibility for %s, computed by the store: %s under %s. %s""".formatted(change, order.id(),
                e.status(), e.rule(), e.reason())).withSection("case-update");
    }

    /** The context the next call sees: system prompt, summary, and the transcript from the compaction point on. */
    public List<Message> activeContext(Session session) {
        List<Message> out = new ArrayList<>(List.of(systemPrompt(session.options())));
        if ("PROVIDER".equals(session.summaryKind())) {
            out.add(Message.compaction(new CompactionBlock(session.summaryText(), session.summarySignature())));
        } else if (session.summaryKind() != null) {
            out.add(Message.user("Summary of the conversation so far (" + session.summaryKind().toLowerCase()
                    .replace('_', ' ') + "):\n" + session.summaryText()).withSection("summary"));
        }
        for (Turn t : sessions.turns(session.id(), session.contextStartSeq())) {
            out.add(t.maskedEvidenceId() == null ? t.message() : t.message().withContent(
                    "[%s result masked to save context. The whole output is evidence %s: call get_evidence to read it.]"
                            .formatted(t.message().toolName(), t.maskedEvidenceId())).withSection("masked"));
        }
        return out;
    }
}
