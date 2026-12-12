package com.agenticsystemdesign.contextengineering.agent;

import com.agenticsystemdesign.contextengineering.AgentProperties;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.CompactionStrategy;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.FactUpdates;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.budget.RunBudget.RunTotals;
import com.agenticsystemdesign.contextengineering.compaction.Compactor;
import com.agenticsystemdesign.contextengineering.context.ContextAssembler;
import com.agenticsystemdesign.contextengineering.context.ResultLimiter;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import com.agenticsystemdesign.contextengineering.memory.CaseNoteWriter;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.CaseNote;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Session;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import com.agenticsystemdesign.contextengineering.tools.Tool;
import com.agenticsystemdesign.contextengineering.tools.ToolContext;
import com.agenticsystemdesign.contextengineering.tools.ToolRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

/**
 * The request path for one customer message, in order:
 * <ol>
 *   <li>append the message to the session's transcript;</li>
 *   <li>if the next call would pass the compaction threshold, compact first (the newest message stays word for
 *       word);</li>
 *   <li>build the active context and the session's toolset;</li>
 *   <li>run the tool loop: every new message is persisted as it happens, every tool result passes the
 *       ResultLimiter, every call is recorded in the ledger by the gateway;</li>
 *   <li>return the reply with where the tokens, the turns and the money went.</li>
 * </ol>
 */
public class SupportAgent {

    /** Model turns allowed for one customer message (the run's step cap also applies). */
    static final int MAX_TURNS = 6;

    /** How the context of a session is built up, section by section. */
    public record ContextView(String sessionId, SessionOptions options, int toolDefinitionTokens, List<String> tools,
                              Map<String, Integer> sections, int totalTokens, int window, int compactAt) { }

    /**
     * @param added  every message this turn added: tool requests, tool results (as they entered the context), reply
     * @param routed catalog tools code loaded for this message (ROUTED sessions)
     */
    public record Reply(String sessionId, String runId, String reply, boolean handedOver, String stopReason,
                        List<ToolLoop.Turn> turns, int failedToolCalls, List<Message> added, List<String> routed,
                        ContextView contextAfter, Compactor.Report compaction, RunTotals run, String ledger) { }

    private final ModelGateway gateway;
    private final ToolLoop loop;
    private final ToolRegistry registry;
    private final ContextAssembler assembler;
    private final Compactor compactor;
    private final ResultLimiter limiter;
    private final SessionStore sessions;
    private final CaseRecords records;
    private final CaseNoteWriter notes;
    private final Store store;
    private final RunBudget budget;
    private final AgentProperties.Context settings;

    public SupportAgent(ModelGateway gateway, ToolLoop loop, ToolRegistry registry, ContextAssembler assembler,
                        Compactor compactor, ResultLimiter limiter, SessionStore sessions, CaseRecords records,
                        CaseNoteWriter notes, Store store, RunBudget budget, AgentProperties.Context settings) {
        this.gateway = gateway;
        this.loop = loop;
        this.registry = registry;
        this.assembler = assembler;
        this.compactor = compactor;
        this.limiter = limiter;
        this.sessions = sessions;
        this.records = records;
        this.notes = notes;
        this.store = store;
        this.budget = budget;
        this.settings = settings;
    }

    /** Opens a session: the preload and the memory are looked up now, once, and written as its first turns. */
    public ContextView open(String customerId, SessionOptions requested) {
        store.customer(customerId); // fail fast on an unknown customer
        SessionOptions options = (requested == null ? SessionOptions.DEFAULTS : requested).withDefaults();
        String id = "s-" + UUID.randomUUID().toString().substring(0, 8);
        sessions.create(id, customerId, options);
        assembler.opening(id, customerId, options).forEach(m -> sessions.append(id, m));
        return view(id);
    }

    public Reply respond(String runId, String sessionId, String text) {
        Session session = sessions.get(sessionId);
        if (session.ended()) {
            throw new IllegalArgumentException("Session " + sessionId + " has ended; open a new one");
        }
        int seq = sessions.append(sessionId, Message.user(text).withSection("customer"));
        List<String> routed = List.of();
        if (session.options().definitions() == SessionOptions.Definitions.ROUTED) {
            routed = registry.route(text).stream().filter(n -> !session.loadedTools().contains(n)).toList();
            if (!routed.isEmpty()) {
                List<String> loaded = new java.util.ArrayList<>(session.loadedTools());
                loaded.addAll(routed);
                sessions.setLoadedTools(sessionId, loaded);
            }
        }

        Compactor.Report compaction = null;
        List<ToolDefinition> definitions = definitions(sessions.get(sessionId));
        int next = gateway.estimateTokens(assembler.activeContext(sessions.get(sessionId)), definitions)
                + settings.replyTokens();
        if (session.options().compaction() != CompactionStrategy.NONE && next > threshold(session.options())
                && compactable(sessionId, seq) >= threshold(session.options()) / 4) {
            compaction = compactor.compact(runId, sessionId, session.options().compaction(), seq, definitions);
        }

        ToolContext ctx = new ToolContext(runId, sessionId, session.customerId(), session.options());
        ToolLoop.ResultFilter filter = Boolean.TRUE.equals(session.options().limitResults())
                ? (tool, result) -> limiter.limit(sessionId, tool, result).text() : ToolLoop.ResultFilter.NONE;
        ModelRequest base = ModelRequest.of(runId, "support-turn", assembler.activeContext(sessions.get(sessionId)))
                .withMaxOutputTokens(settings.replyTokens());
        ToolLoop.Result result = loop.run(base, () -> toolset(sessions.get(sessionId)), ctx, MAX_TURNS, filter,
                m -> sessions.append(sessionId, m));

        return new Reply(sessionId, runId, result.reply(), result.handedOver(), result.stopReason(), result.turns(),
                result.failedCalls(), result.added(), routed, view(sessionId), compaction, budget.totals(runId).orElse(null),
                "/runs/" + runId + "/context");
    }

    /**
     * The store's damage form came in. It is recorded as a fact (not as something the model said), and, when the
     * session appends fact updates, a case update with the recomputed eligibility goes on the end of the context.
     */
    public Map<String, Object> reportDamage(String sessionId, String orderId, String details) {
        Session session = sessions.get(sessionId);
        Order order = store.order(orderId).filter(o -> o.customerId().equals(session.customerId()))
                .orElseThrow(() -> new NoSuchElementException("No order " + orderId + " for this customer"));
        records.recordReport(sessionId, session.customerId(), order.id(), "DAMAGED_ON_ARRIVAL", details);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recorded", "damage on arrival for " + order.id());
        if (session.options().factUpdates() == FactUpdates.APPEND) {
            Message update = assembler.caseUpdate(session.customerId(), order,
                    "Damage on arrival reported for %s on the store's damage form: %s".formatted(order.id(), details));
            sessions.append(sessionId, update);
            out.put("appended", update.content());
        } else {
            out.put("appended", "nothing: this session doesn't append fact updates (factUpdates: NONE)");
        }
        return out;
    }

    /**
     * The store's return form: the customer confirms the item is unused and in its original packaging (needed for a
     * standard RET-1 return). Recorded as a fact, never taken from the model.
     */
    public Map<String, Object> confirmUnused(String sessionId, String orderId) {
        Session session = sessions.get(sessionId);
        Order order = store.order(orderId).filter(o -> o.customerId().equals(session.customerId()))
                .orElseThrow(() -> new NoSuchElementException("No order " + orderId + " for this customer"));
        records.recordReport(sessionId, session.customerId(), order.id(), "UNUSED_IN_PACKAGING",
                "Customer confirmed on the return form: unused, in its original packaging.");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recorded", "unused and in its packaging, for " + order.id());
        if (session.options().factUpdates() == FactUpdates.APPEND) {
            Message update = Message.user("Case update from the store's systems (current): the customer confirmed on "
                    + "the return form that " + order.id() + " is unused and in its original packaging.")
                    .withSection("case-update");
            sessions.append(sessionId, update);
            out.put("appended", update.content());
        }
        return out;
    }

    /** Ends the session and writes a case note if it earned one. */
    public Map<String, Object> end(String runId, String sessionId) {
        Session session = sessions.get(sessionId);
        // The note first: if writing it fails, the session stays open and ending it can be retried.
        Optional<CaseNote> note = notes.write(runId, session, compactor.ordersDiscussed(session));
        sessions.end(sessionId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", sessionId);
        out.put("note", note.map(n -> (Object) n).orElse("no note: nothing was attempted or reported in this session"));
        out.put("run", budget.totals(runId).orElse(null));
        return out;
    }

    /** Compacts now, whatever the threshold: the demo's way to compare strategies on the same session. */
    public Compactor.Report compactNow(String runId, String sessionId, CompactionStrategy strategy) {
        Session session = sessions.get(sessionId);
        int lastCustomer = sessions.turns(sessionId, session.contextStartSeq()).stream()
                .filter(t -> t.message().section().equals("customer")).mapToInt(SessionStore.Turn::seq).max()
                .orElseThrow(() -> new IllegalArgumentException("Nothing to compact yet"));
        return compactor.compact(runId, sessionId, strategy, lastCustomer, definitions(session));
    }

    public ContextView view(String sessionId) {
        Session session = sessions.get(sessionId);
        List<ToolDefinition> defs = definitions(session);
        int toolTokens = gateway.estimateTokens(List.of(), defs);
        Map<String, Integer> sections = new LinkedHashMap<>();
        sections.put("tool-definitions", toolTokens);
        for (Message m : assembler.activeContext(session)) {
            sections.merge(m.section(), gateway.estimateTokens(List.of(m), List.of()), Integer::sum);
        }
        int total = sections.values().stream().mapToInt(Integer::intValue).sum();
        return new ContextView(sessionId, session.options(), toolTokens, defs.stream().map(ToolDefinition::name)
                .toList(), sections, total, gateway.contextWindow(), threshold(session.options()));
    }

    public List<Message> activeContext(String sessionId) {
        return assembler.activeContext(sessions.get(sessionId));
    }

    /**
     * Tokens of conversation a compaction would actually replace: the turns since the last one, before the newest
     * message. Compacting only when there is a real amount of it stops compaction thrash: with a threshold barely
     * above the fixed part of the context (tool definitions, system prompt, preload), every turn compacted, and
     * every compaction rewrote the prefix, so no turn was ever served from the cache (README, live run).
     */
    private int compactable(String sessionId, int newestSeq) {
        Session session = sessions.get(sessionId);
        List<Message> turns = sessions.turns(sessionId, session.contextStartSeq()).stream()
                .filter(t -> t.seq() < newestSeq).map(SessionStore.Turn::message).toList();
        return gateway.estimateTokens(turns, List.of());
    }

    private int threshold(SessionOptions options) {
        return options.compactAtTokens() != null ? options.compactAtTokens()
                : (int) (gateway.contextWindow() * settings.compactAt());
    }

    private List<Tool> toolset(Session session) {
        return registry.toolset(session.options(), session.loadedTools());
    }

    private List<ToolDefinition> definitions(Session session) {
        return toolset(session).stream().map(Tool::definition).toList();
    }
}
