package com.agenticsystemdesign.llmfundamentals.agent;

import com.agenticsystemdesign.llmfundamentals.agent.RefundDecision.Decision;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget.RunTotals;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Conversation;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationView;
import com.agenticsystemdesign.llmfundamentals.conversation.HistoryManager;
import com.agenticsystemdesign.llmfundamentals.gateway.Message.Role;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest.Sampling;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import com.agenticsystemdesign.llmfundamentals.grounding.GroundingCheck;
import com.agenticsystemdesign.llmfundamentals.policy.Order;
import com.agenticsystemdesign.llmfundamentals.policy.Policy;
import com.agenticsystemdesign.llmfundamentals.policy.PolicyStore;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.FieldOrder;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.PolicyScope;
import com.agenticsystemdesign.llmfundamentals.structured.StructuredCall;
import com.agenticsystemdesign.llmfundamentals.structured.StructuredCall.Attempt;
import com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One refund question, through every component, in request-path order:
 * <ol>
 *   <li>look up the order and the policy version that governs it; no policy → escalate, no model call;</li>
 *   <li>pick the history to send (full, or window + summary + recall);</li>
 *   <li>assemble the prompt, stable prefix first;</li>
 *   <li>check it fits the context window, with room for the reply;</li>
 *   <li>get a structured decision (schema, validation, bounded retry);</li>
 *   <li>check its evidence against the policy; ungrounded → escalate;</li>
 *   <li>store the turn, and return the answer with a trace of where the time and money went.</li>
 * </ol>
 */
public class RefundAgent {

    static final String ESCALATION_ANSWER =
            "I can't settle this one myself, so I've passed it to a colleague who will get back to you.";
    static final int MAX_STRUCTURED_RETRIES = 2;

    private final PolicyStore store;
    private final PromptAssembler assembler;
    private final HistoryManager history;
    private final ConversationStore conversations;
    private final StructuredCall structured;
    private final ModelGateway gateway;
    private final RunBudget budget;
    private final LocalDate today;

    public RefundAgent(PolicyStore store, PromptAssembler assembler, HistoryManager history,
                       ConversationStore conversations, StructuredCall structured, ModelGateway gateway,
                       RunBudget budget, LocalDate today) {
        this.store = store;
        this.assembler = assembler;
        this.history = history;
        this.conversations = conversations;
        this.structured = structured;
        this.gateway = gateway;
        this.budget = budget;
        this.today = today;
    }

    public record Ask(String conversationId, String orderId, String question, PolicyScope scope,
                      FieldOrder fieldOrder, HistoryManager.Mode historyMode, boolean think, boolean cacheBuster) { }

    /**
     * @param decision      what the customer gets: with a policy, the model's decision only if it passed every check,
     *                      else ESCALATE. With scope NONE (the hallucination demo) the model's decision, unchecked,
     *                      with grounded=false.
     * @param proposed      what the model proposed, before the checks (null when the model wasn't asked)
     * @param grounded      the cited clause and quote were found in the governing policy
     * @param groundingNote why it is or isn't grounded
     * @param escalation    why the agent escalated, or null
     */
    public record Reply(String conversationId, String runId, Decision decision, String answer, String citedClauseId,
                        String quote, String policyVersion, RefundDecision proposed, boolean grounded,
                        String groundingNote, String escalation, List<Attempt> attempts, History history,
                        RequestTrace.Summary trace, RunTotals run) { }

    /** What of the conversation this request sent: turns word for word, turns left out, any turn recalled. */
    public record History(HistoryManager.Mode mode, int sentTurns, int omittedTurns, boolean summarised,
                          Integer recalledTurn) {

        static History of(HistoryManager.Mode mode, ConversationView v) {
            return v == null ? new History(mode, 0, 0, false, null)
                    : new History(mode, v.recent().size(), v.omitted(), v.summary() != null,
                            v.recalled() == null ? null : v.recalled().number());
        }
    }

    public Reply ask(String runId, Ask ask, StreamListener listener) {
        RequestTrace trace = new RequestTrace();
        List<ModelResponse> calls = new ArrayList<>();
        Conversation conversation = conversations.get(ask.conversationId());

        Order order = trace.time("order_lookup", () -> store.order(ask.orderId()));
        Optional<Policy> policy = trace.time("policy_lookup", () -> store.applicable(order));
        if (policy.isEmpty() && ask.scope() != PolicyScope.NONE) {
            String why = "no refund policy covers " + order.category() + " items";
            return finish(runId, ask, conversation, null, trace, calls, null, Decision.ESCALATE, ESCALATION_ANSWER,
                    null, null, null, null, false, why, why, List.of());
        }

        ConversationView view = trace.time("history",
                () -> history.view(conversation, ask.historyMode(), ask.question(), runId));
        calls.addAll(view.summaryCalls()); // a summary refresh is a model call too: it counts in this trace
        var request = trace.time("assemble", () -> ModelRequest.of(runId, "refund-decision",
                        assembler.assemble(new PromptAssembler.Input(ask.scope(), ask.fieldOrder(),
                                policy.orElse(null), order, ask.question(), view, today, ask.cacheBuster())))
                .withSchema(ask.fieldOrder().schema()).withSampling(Sampling.greedy()).withThink(ask.think())
                .withMaxOutputTokens(ask.think() ? 4096 : 600));
        ContextBudget.require(request, gateway.contextWindow());

        StructuredCall.Result<RefundDecision> result = trace.time("model",
                () -> structured.call(request, RefundDecision.class, RefundDecision::check, MAX_STRUCTURED_RETRIES,
                        listener));
        calls.addAll(result.responses());
        ModelResponse decisionCall = result.last();
        conversation.recordUsage(ask.historyMode().name(), decisionCall.usage().inputTokens());

        String version = policy.map(Policy::version).orElse(null);
        if (!result.ok()) {
            List<String> lastErrors = result.attempts().getLast().errors();
            return finish(runId, ask, conversation, view, trace, calls, decisionCall, Decision.ESCALATE, ESCALATION_ANSWER,
                    null, null, version, null, false, "no valid decision",
                    "no valid decision after %d attempts: %s".formatted(result.attempts().size(), lastErrors),
                    result.attempts());
        }

        RefundDecision proposed = result.value();
        if (ask.scope() == PolicyScope.NONE) {
            return finish(runId, ask, conversation, view, trace, calls, decisionCall, proposed.decision(), proposed.answer(),
                    proposed.citedClauseId(), proposed.quote(), null, proposed, false,
                    "not checked: no policy was sent, so nothing backs this answer", null, result.attempts());
        }
        if (proposed.decision() == Decision.ESCALATE) {
            // The model's own wording is unchecked (it could even say "approved"): the customer gets the fixed text.
            return finish(runId, ask, conversation, view, trace, calls, decisionCall, Decision.ESCALATE,
                    ESCALATION_ANSWER, null, null, version, proposed, false, "the model escalated", "the model escalated",
                    result.attempts());
        }
        GroundingCheck.Verdict verdict = trace.time("grounding", () -> GroundingCheck.verify(
                proposed.citedClauseId(), proposed.quote(), policy.get(), store.all()));
        if (!verdict.grounded()) {
            return finish(runId, ask, conversation, view, trace, calls, decisionCall, Decision.ESCALATE, ESCALATION_ANSWER,
                    null, null, version, proposed, false, verdict.reason(), "ungrounded: " + verdict.reason(),
                    result.attempts());
        }
        return finish(runId, ask, conversation, view, trace, calls, decisionCall, proposed.decision(), proposed.answer(),
                proposed.citedClauseId(), proposed.quote(), version, proposed, true, verdict.reason(), null,
                result.attempts());
    }

    private Reply finish(String runId, Ask ask, Conversation conversation, ConversationView view, RequestTrace trace,
                         List<ModelResponse> calls, ModelResponse decisionCall, Decision decision, String answer,
                         String clause, String quote, String version, RefundDecision proposed, boolean grounded,
                         String note, String escalation, List<Attempt> attempts) {
        conversation.add(Role.USER, ask.question());
        conversation.add(Role.ASSISTANT, answer);
        return new Reply(ask.conversationId(), runId, decision, answer, clause, quote, version, proposed, grounded,
                note, escalation, attempts, History.of(ask.historyMode(), view), trace.summarise(calls, decisionCall),
                budget.totals(runId).orElse(null));
    }
}
