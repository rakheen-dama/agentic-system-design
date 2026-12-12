package com.agenticsystemdesign.llmfundamentals.web;

import com.agenticsystemdesign.llmfundamentals.agent.RefundAgent;
import com.agenticsystemdesign.llmfundamentals.checks.LanguageCheck;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationSeeder;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Turn;
import com.agenticsystemdesign.llmfundamentals.conversation.HistoryManager;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.DeltaKind;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.policy.Order;
import com.agenticsystemdesign.llmfundamentals.policy.Policy;
import com.agenticsystemdesign.llmfundamentals.policy.PolicyStore;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.FieldOrder;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.PolicyScope;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The refund agent, its conversations, and the language check. */
@RestController
class RefundController {

    private final RefundAgent agent;
    private final PolicyStore store;
    private final ConversationStore conversations;
    private final LanguageCheck languageCheck;
    private final ModelGateway gateway;

    RefundController(RefundAgent agent, PolicyStore store, ConversationStore conversations,
                     LanguageCheck languageCheck, ModelGateway gateway) {
        this.agent = agent;
        this.store = store;
        this.conversations = conversations;
        this.languageCheck = languageCheck;
        this.gateway = gateway;
    }

    /**
     * @param scope   APPLICABLE (the design), ALL_VERSIONS (stale policy), HANDBOOK (too much context),
     *                NONE (no policy: hallucination)
     * @param fieldOrder EVIDENCE_FIRST (the design) or DECISION_FIRST (the decision steers the rest)
     * @param history WINDOW (the design) or FULL (resend everything)
     */
    record AskRequest(String conversationId, String orderId, String question, PolicyScope scope,
                      FieldOrder fieldOrder, HistoryManager.Mode history, Boolean think, Boolean cacheBuster) {

        RefundAgent.Ask toAsk(String runId) {
            return new RefundAgent.Ask(conversationId == null ? runId : conversationId, orderId, question,
                    scope == null ? PolicyScope.APPLICABLE : scope,
                    fieldOrder == null ? FieldOrder.EVIDENCE_FIRST : fieldOrder,
                    history == null ? HistoryManager.Mode.WINDOW : history,
                    Boolean.TRUE.equals(think), Boolean.TRUE.equals(cacheBuster));
        }
    }

    @PostMapping("/refunds/ask")
    RefundAgent.Reply ask(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody AskRequest req) {
        return agent.ask(runId, req.toAsk(runId), StreamListener.NONE);
    }

    /**
     * The same, streamed: {@code delta} events carry the model's output as it is written (here, the JSON of the
     * decision), and a final {@code reply} event carries the checked answer. Only the reply is safe to show a
     * customer: the deltas are what the model proposed before the checks.
     */
    @PostMapping(path = "/refunds/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter askStream(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody AskRequest req) {
        SseEmitter emitter = new SseEmitter(300_000L);
        AtomicBoolean sent = new AtomicBoolean();
        Thread.ofVirtual().name("sse-" + runId).start(() -> {
            try {
                RefundAgent.Reply reply = agent.ask(runId, req.toAsk(runId), (kind, text) -> {
                    if (kind == DeltaKind.CONTENT) {
                        sent.set(true);
                        try {
                            emitter.send(SseEmitter.event().name("delta").data(text));
                        } catch (IOException e) {
                            throw new IllegalStateException("client went away", e);
                        }
                    }
                });
                emitter.send(SseEmitter.event().name("reply").data(reply, MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (Exception e) {
                SseErrors.fail(emitter, e, sent.get());
            }
        });
        return emitter;
    }

    record Applicable(Order order, Policy policy, String note) { }

    @GetMapping("/policies/applicable")
    Applicable applicable(@RequestParam String orderId) {
        Order order = store.order(orderId);
        return store.applicable(order)
                .map(p -> new Applicable(order, p, "policy " + p.version() + " governs orders placed on "
                        + order.orderDate()))
                .orElseGet(() -> new Applicable(order, null, "no policy covers " + order.category()
                        + ": the agent escalates without calling the model"));
    }

    /** Demo knob: fill a conversation with {@code turns} turns of plausible history. */
    @PostMapping("/conversations/{id}/seed")
    Map<String, Object> seed(@PathVariable String id, @RequestParam(defaultValue = "40") int turns) {
        var c = conversations.get(id);
        ConversationSeeder.seed(c, Math.min(turns, 200));
        int tokens = c.turns().stream().mapToInt(t -> TokenEstimator.estimate(t.content())).sum();
        return Map.of("conversationId", id, "turns", c.turns().size(), "estimatedTokens", tokens);
    }

    /**
     * Input tokens per answered question, and the total sent over the conversation so far. With FULL history
     * each request grows with the conversation, so the running total grows with its square.
     */
    record Stats(String conversationId, int turns, String summary, int summarisedThrough,
                 List<Row> requests, long totalInputTokens) {

        record Row(int afterTurn, String mode, int inputTokens, long runningTotal) { }
    }

    @GetMapping("/conversations/{id}/stats")
    Stats stats(@PathVariable String id) {
        var c = conversations.get(id);
        List<Stats.Row> rows = new ArrayList<>();
        long running = 0;
        for (var u : c.usage()) {
            running += u.inputTokens();
            rows.add(new Stats.Row(u.turn(), u.mode(), u.inputTokens(), running));
        }
        return new Stats(id, c.turns().size(), c.summary(), c.summarisedThrough(), rows, running);
    }

    @GetMapping("/conversations/{id}")
    List<Turn> transcript(@PathVariable String id) {
        return conversations.get(id).turns();
    }

    @PostMapping("/checks/language")
    LanguageCheck.Report languageCheck(@RequestParam(defaultValue = "3") int repeats,
                                       @RequestParam(defaultValue = "EVIDENCE_FIRST") FieldOrder fieldOrder) {
        return languageCheck.run(gateway.model(), Math.min(repeats, 10), fieldOrder);
    }
}
