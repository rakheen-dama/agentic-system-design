package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Cards.Card;
import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.exception.ToolArgumentsException;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.policy.RequestedToolCall;
import dev.langchain4j.service.tool.policy.ToolApprovalDecision;
import dev.langchain4j.service.tool.policy.ToolApprovalRequest;
import dev.langchain4j.service.tool.policy.ToolApprovalStateException;
import dev.langchain4j.service.tool.policy.ToolCallPolicy;
import dev.langchain4j.service.tool.policy.ToolCallPolicyDecision;
import dev.langchain4j.service.tool.policy.ToolCallPolicyRequest;
import java.util.Map;
import java.util.function.Supplier;

/** With LangChain4j's tool approval: the question waits in the letter's conversation, for as long as it takes. */
public class Desk implements Approvals {

    private static final String LETTER = "letter";
    private static final String DECISION = "decision";

    private final BoxOffice office;
    private final Letters letters;
    private final Cards cards;

    public Desk(BoxOffice office, Letters letters, Cards cards) {
        this.office = office;
        this.letters = letters;
        this.cards = cards;
    }

    public class Tools {
        @Tool("Refund money on the customer's order")
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            Letter letter = about.get(LETTER);
            return office.refund(letter.orderId(), amount, about.get(DECISION));
        }
    }

    Assistant assistant(MeteredModel model) {
        return AiServices.builder(Assistant.class).chatModel(model.as("desk", 400, 0.0))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder()
                        .id(id).maxMessages(40).chatMemoryStore(letters).build())
                .tools(new Tools())
                .toolCallPolicy(ToolCallPolicy.forEachToolCall(this::mayRun))
                .build();
    }

    /** Who is asked. What it can't read exactly doesn't run. The till checks again: it is what holds. */
    private ToolCallPolicyDecision mayRun(RequestedToolCall call, ToolCallPolicyRequest request) {
        Integer pounds = pounds(call);
        if (call.tool() == null || pounds == null || request.toolCalls().size() > 1) {
            return ToolCallPolicyDecision.deny("NOT DONE. Call refund, once, with a whole number of pounds.");
        }
        Letter letter = request.invocationContext().invocationParameters().get(LETTER);
        Order order = office.order(letter.orderId());
        if (!order.has(pounds)) {
            return ToolCallPolicyDecision.deny(order.tooMuch());
        }
        return order.needsAPerson(pounds) || cards.asked(letter.id())
                ? ToolCallPolicyDecision.requireApproval("more than £50 in all, or a person was asked before")
                : ToolCallPolicyDecision.allow();
    }

    /** @return null for everything but a JSON whole number: LangChain4j would also turn "192" into an int */
    private static Integer pounds(RequestedToolCall call) {
        try {
            return call.toolArgumentsAsMap().get("amount") instanceof Integer pounds ? pounds : null;
        } catch (ToolArgumentsException e) { // not JSON
            return null;
        }
    }

    @Override
    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add(orderId, message);
        return outcome(letter, () -> assistant(model).answer(letter.id(), message, office.order(orderId),
                InvocationParameters.from(LETTER, letter)));
    }

    @Override
    public Outcome decide(Decision decision, MeteredModel model) {
        Card card = cards.open(decision.card());
        if (decision.yes() && office.order(card.orderId()).version() != decision.read()) {
            throw new Conflict("the order has changed since you read the card: read it again");
        }
        var answer = ToolApprovalRequest.fromJson(card.request()).decide(call -> decision.yes()
                ? ToolApprovalDecision.approve()
                : ToolApprovalDecision.reject("NOT DONE, nothing was refunded. Tell the customer why: " + decision.reason()));
        Letter letter = letters.find(card.letter());
        try {
            Outcome outcome = outcome(letter, () -> assistant(model).resume(letter.id(), answer,
                    InvocationParameters.from(Map.of(LETTER, letter, DECISION, decision))));
            cards.useUp(card.id()); // after a no; a yes was used up at the till
            return outcome;
        } catch (ToolApprovalStateException e) {
            // LangChain4j lets one answer through, and takes the question out of the conversation before it runs the
            // call. So this is the second click, or the app died after the first: then nothing was paid, the yes is
            // lost, and the card stays open to show it.
            throw new Conflict("this card was answered already (" + e.kind() + "): look at the order");
        }
    }

    private Outcome outcome(Letter letter, Supplier<Result<String>> call) {
        String card = null;
        String reply = null;
        String stopped = null;
        try {
            Result<String> result = call.get();
            reply = result.content();
            ToolApprovalRequest asks = result.toolApprovalRequest();
            if (asks != null) {
                card = cards.add(letter, (Integer) asks.pendingToolCalls().getFirst().toolArgumentsAsMap().get("amount"), asks.toJson());
            }
        } catch (ModelFailure | Run.LimitReached e) { // money may have moved before: the order says so
            stopped = e.getMessage();
        }
        return new Outcome(letter.id(), reply, card, office.order(letter.orderId()), stopped);
    }
}
