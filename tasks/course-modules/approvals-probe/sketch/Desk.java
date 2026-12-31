package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.exception.ToolArgumentsException;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.policy.RequestedToolCall;
import dev.langchain4j.service.tool.policy.ToolApprovalDecision;
import dev.langchain4j.service.tool.policy.ToolApprovalRequest;
import dev.langchain4j.service.tool.policy.ToolApprovalStateException;
import dev.langchain4j.service.tool.policy.ToolCallPolicy;
import dev.langchain4j.service.tool.policy.ToolCallPolicyDecision;
import dev.langchain4j.service.tool.policy.ToolCallPolicyRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Answers letters. A refund that a person has to decide waits as a card, for as long as it takes. */
public class Desk {

    /**
     * @param reply   null while a card waits, or if the model failed
     * @param order   as it is now: the model's words can be missing or wrong, this can't
     * @param stopped why there is no reply, or null
     */
    public record Outcome(String letter, String reply, String card, Order order, String stopped) { }

    /** What the person reads: the call is the model's, everything else is the box office's. */
    public record Card(String id, List<String> asks, String why, Order order, String customerWrote) { }

    public static class Conflict extends RuntimeException {
        Conflict(String why) {
            super(why);
        }
    }

    private static final String ORDER = "order";
    private static final String DECISION = "decision";

    private final BoxOffice office;
    private final Letters letters;
    private final JdbcClient jdbc;

    public Desk(BoxOffice office, Letters letters, JdbcClient jdbc) {
        this.office = office;
        this.letters = letters;
        this.jdbc = jdbc;
    }

    public class Tools {
        @Tool("Refund money on the customer's order")
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            return office.refund(about.get(ORDER), amount, about.get(DECISION));
        }
    }

    Assistant assistant(MeteredModel model) {
        return AiServices.builder(Assistant.class).chatModel(model.as("desk", 400, 0.0))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder()
                        .id(id).maxMessages(40).chatMemoryStore(letters).build())
                .tools(new Tools())
                .toolCallPolicy(ToolCallPolicy.forEachToolCall(this::mayRun))
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .hallucinatedToolNameStrategy(call -> ToolExecutionResultMessage.from(call, "There is no such tool."))
                .build();
    }

    /** Who has to be asked. That nothing runs unasked is the till's to hold, not this method's. */
    private ToolCallPolicyDecision mayRun(RequestedToolCall call, ToolCallPolicyRequest request) {
        InvocationParameters about = request.invocationContext().invocationParameters();
        Order order = office.order(about.get(ORDER));
        double pounds = pounds(call);
        if (call.tool() == null || !order.has(pounds)) { // it can't run, and the model is told why: no card for that
            return ToolCallPolicyDecision.allow();
        }
        return about.containsKey(DECISION) || order.needsAPerson(pounds)
                ? ToolCallPolicyDecision.requireApproval("more than £50 in all, or a person was asked before")
                : ToolCallPolicyDecision.allow();
    }

    private static double pounds(RequestedToolCall call) {
        try {
            return call.toolArgumentsAsMap().get("amount") instanceof Number amount ? amount.doubleValue() : 0;
        } catch (ToolArgumentsException e) { // not JSON
            return 0;
        }
    }

    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add(orderId, message);
        return outcome(letter, () -> assistant(model).answer(letter.id(), message, office.order(orderId),
                InvocationParameters.from(ORDER, orderId)));
    }

    public Outcome decide(String cardId, Decision decision, MeteredModel model) {
        Waiting card = waiting(cardId);
        Letter letter = letters.find(card.letter());
        if (decision.yes() && office.order(letter.orderId()).version() != decision.read()) {
            throw new Conflict("the order has changed since you read the card: read it again");
        }
        var answer = ToolApprovalRequest.fromJson(card.request()).decide(call -> decision.yes()
                ? ToolApprovalDecision.approve()
                : ToolApprovalDecision.reject(BoxOffice.no(decision)));
        try {
            return outcome(letter, () -> assistant(model).resume(letter.id(), answer,
                    InvocationParameters.from(Map.of(ORDER, letter.orderId(), DECISION, decision))));
        } catch (ToolApprovalStateException e) {
            // LangChain4j lets one answer through. It takes the question out of the conversation before it runs the
            // call: if the app dies in between, nothing is paid, and the yes is lost.
            throw new Conflict("this card was answered already: look at the order");
        } finally {
            jdbc.sql("delete from cards where id = ?").param(cardId).update();
        }
    }

    private Outcome outcome(Letter letter, Supplier<Result<String>> call) {
        String card = null;
        String reply = null;
        String stopped = null;
        try {
            Result<String> result = call.get();
            reply = result.content();
            if (result.toolApprovalRequest() != null) {
                card = "card-" + UUID.randomUUID();
                jdbc.sql("insert into cards (id, letter, request) values (?, ?, ?)")
                        .params(card, letter.id(), result.toolApprovalRequest().toJson()).update();
            }
        } catch (ModelFailure | Run.LimitReached e) { // money may have moved before: the order says so
            stopped = e.getMessage();
        }
        return new Outcome(letter.id(), reply, card, office.order(letter.orderId()), stopped);
    }

    public List<Card> cards() {
        return jdbc.sql("select id, letter, request from cards").query(Waiting.class).list().stream().map(card -> {
            Letter letter = letters.find(card.letter());
            var request = ToolApprovalRequest.fromJson(card.request());
            return new Card(card.id(), request.toolCalls().stream().map(c -> c.toolName() + " " + c.toolArguments()).toList(),
                    request.pendingToolCalls().getFirst().approvalRequiredReason(), office.order(letter.orderId()), letter.message());
        }).toList();
    }

    public record Waiting(String id, String letter, String request) { }

    private Waiting waiting(String cardId) {
        return jdbc.sql("select id, letter, request from cards where id = ?").param(cardId).query(Waiting.class).optional()
                .orElseThrow(() -> new Conflict("this card was answered already"));
    }
}
