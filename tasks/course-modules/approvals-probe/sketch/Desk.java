package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Cards.Card;
import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.ReturnBehavior;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import dev.langchain4j.service.tool.policy.ToolApprovalRequest;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** With LangChain4j's tool approval: the question waits in the letter's conversation. */
public class Desk implements Approvals {

    private final BoxOffice office;
    private final Letters letters;
    private final Cards cards;

    public Desk(BoxOffice office, Letters letters, Cards cards) {
        this.office = office;
        this.letters = letters;
        this.cards = cards;
    }

    public class Tools {
        @Tool(value = "Refund money on the customer's order", requiresApproval = true,
                returnBehavior = ReturnBehavior.IMMEDIATE) // after a yes the model isn't asked again
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            return office.refund(about.get("order"), amount, about.get("card"), about.get("read"));
        }
    }

    private Assistant assistant(MeteredModel model) {
        return AiServices.builder(Assistant.class).chatModel(model.as("desk", 400, 0.0))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder()
                        .id(id).maxMessages(40).chatMemoryStore(letters).build())
                .tools(new Tools())
                // By default the model reads an exception's text, SQL included, and writes a letter from it.
                .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocation())
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.failInvocation())
                .build();
    }

    @Override
    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add("ours", orderId, message);
        return run(letter, () -> assistant(model).answer(letter.id(), message, office.order(orderId),
                InvocationParameters.from("order", orderId)));
    }

    @Override
    public Outcome decide(Decision said, MeteredModel model) {
        Card card = cards.answer(said); // first: LangChain4j gives its question out only once
        Letter letter = letters.find(card.letter());
        Outcome after = run(letter, () -> {
            ToolApprovalRequest question = ToolApprovalRequest.fromJson(card.request());
            return assistant(model).resume(letter.id(),
                    said.yes() ? question.approveAll() : question.rejectAll(card.result()),
                    InvocationParameters.from(
                            Map.of("order", letter.orderId(), "card", card.id(), "read", said.read())));
        });
        return new Outcome(cards.find(card.id()).result(), after.card(), after.order(), after.stopped());
    }

    private Outcome run(Letter letter, Supplier<Result<String>> call) {
        String reply = null;
        String card = null;
        String stopped = null;
        try {
            Result<String> result = call.get();
            reply = result.content();
            ToolApprovalRequest question = result.toolApprovalRequest();
            if (question != null) {
                card = cards.add(letter.id(), question.pendingToolCalls().stream()
                        .map(c -> c.toolName() + " " + c.toolArgumentsAsMap())
                        .collect(Collectors.joining(", ")),
                        question.toJson());
            }
        } catch (RuntimeException e) {
            stopped = Approvals.why(e);
        }
        return new Outcome(reply, card, office.order(letter.orderId()), stopped);
    }
}
