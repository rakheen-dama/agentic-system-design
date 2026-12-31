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
import dev.langchain4j.service.tool.policy.PendingToolCall;
import dev.langchain4j.service.tool.policy.ToolApprovalRequest;
import java.math.BigDecimal;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** With LangChain4j's tool approval: the question waits in the letter's conversation. */
@Component("ours")
public class Desk implements Approvals {

    private final BoxOffice office;
    private final Letters letters;
    private final Cards cards;
    private final Conversations conversations;

    public Desk(BoxOffice office, Letters letters, Cards cards, Conversations conversations) {
        this.office = office;
        this.letters = letters;
        this.cards = cards;
        this.conversations = conversations;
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
                        .id(id).maxMessages(40).chatMemoryStore(conversations).build())
                .tools(new Tools())
                // By default the model reads the text of a tool's exception, SQL included, and writes a
                // letter from it. LangChain4j has announced the same for arguments that it can't read.
                .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocation())
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.failInvocation())
                .build();
    }

    @Override
    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add("ours", orderId, message);
        return run(letter, letter.id(), () -> assistant(model).answer(letter.id(), message,
                office.order(orderId), InvocationParameters.from("order", orderId)));
    }

    @Override
    public Outcome decide(Decision said, MeteredModel model) {
        Letter letter = letters.find(cards.find(said.card()).letter());
        Outcome after = run(letter, said.card(), () -> {
            Card card = cards.answer(said); // first: LangChain4j gives its question out only once
            ToolApprovalRequest question = ToolApprovalRequest.fromJson(card.request());
            return assistant(model).resume(letter.id(),
                    said.yes() ? question.approveAll() : question.rejectAll(card.result()),
                    InvocationParameters.from(
                            Map.of("order", letter.orderId(), "card", card.id(), "read", said.read())));
        });
        String result = cards.find(said.card()).result(); // what the till wrote, never the model's words
        return new Outcome(null, result, after.card(), after.order(), after.stopped());
    }

    /** @param what the letter or the card, for the log */
    private Outcome run(Letter letter, String what, Supplier<Result<String>> call) {
        String draft = null;
        String card = null;
        String stopped = null;
        try {
            Result<String> result = call.get();
            draft = result.content();
            ToolApprovalRequest question = result.toolApprovalRequest();
            if (question != null) {
                card = cards.add(letter.id(), question.pendingToolCalls().stream()
                        .map(Desk::asks).collect(Collectors.joining(", ")), question.toJson());
            }
        } catch (Conflict e) {
            throw e;
        } catch (RuntimeException e) {
            stopped = Approvals.stopped(what, e);
        }
        return new Outcome(draft, null, card, office.order(letter.orderId()), stopped);
    }

    /**
     * Only what the tool will use, as the tool will read it: the model can't write to the person on the card.
     * LangChain4j also asks about calls that can never run. Here such a call makes no card.
     */
    private static String asks(PendingToolCall call) {
        String amount = String.valueOf(call.toolArgumentsAsMap().get("amount")).trim();
        return call.toolName() + " {amount=" + new BigDecimal(amount).intValueExact() + "}";
    }
}
