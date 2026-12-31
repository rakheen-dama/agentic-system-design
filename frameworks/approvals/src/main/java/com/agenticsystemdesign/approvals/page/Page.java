package com.agenticsystemdesign.approvals.page;

import com.agenticsystemdesign.approvals.Approvals;
import com.agenticsystemdesign.approvals.Assistant;
import com.agenticsystemdesign.approvals.BoxOffice;
import com.agenticsystemdesign.approvals.Cards;
import com.agenticsystemdesign.approvals.Cards.Card;
import com.agenticsystemdesign.approvals.Conflict;
import com.agenticsystemdesign.approvals.Conversations;
import com.agenticsystemdesign.approvals.Decision;
import com.agenticsystemdesign.approvals.Letters;
import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.policy.ToolApprovalRequest;
import dev.langchain4j.service.tool.policy.ToolApprovalStateException;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The web example of LangChain4j's page on tool approval, with our prompt and a refund for its transfer. It
 * is kept as it is to show the failure: don't copy it, copy
 * {@link com.agenticsystemdesign.approvals.Desk}. It pays on a yes to an order that has changed since. If the
 * model fails after the payment, the answer is an error and the card still looks open. And its card shows
 * whatever arguments the model wrote: the page's own security notes say to show only what the person who
 * approves needs, but its example doesn't.
 */
@Component("page")
public class Page implements Approvals {

    private final JdbcClient jdbc;
    private final BoxOffice office;
    private final Letters letters;
    private final Cards cards;
    private final Conversations conversations;

    public Page(JdbcClient jdbc, BoxOffice office, Letters letters, Cards cards,
                Conversations conversations) {
        this.jdbc = jdbc;
        this.office = office;
        this.letters = letters;
        this.cards = cards;
        this.conversations = conversations;
    }

    public class Tools {
        @Tool(value = "Refund money on the customer's order", requiresApproval = true)
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            return jdbc.sql("""
                    update orders set refunded = refunded + ?, version = version + 1
                    where id = ? and ? between 1 and paid - refunded""")
                    .params(amount, about.get("order"), amount).update() == 1
                    ? "£" + amount + " was refunded."
                    : "Nothing was refunded now: that is more than is left.";
        }
    }

    private Assistant assistant(MeteredModel model) {
        return AiServices.builder(Assistant.class).chatModel(model.as("desk", 400, 0.0))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder()
                        .id(id).maxMessages(40).chatMemoryStore(conversations).build())
                .tools(new Tools()).build();
    }

    @Override
    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add("page", orderId, message);
        return outcome(letter, assistant(model).answer(letter.id(), message, office.order(orderId),
                InvocationParameters.from("order", orderId)));
    }

    @Override
    public Outcome decide(Decision said, MeteredModel model) {
        Card card = cards.find(said.card());
        Letter letter = letters.find(card.letter());
        ToolApprovalRequest question = ToolApprovalRequest.fromJson(card.request());
        try {
            Result<String> result = assistant(model).resume(letter.id(),
                    said.yes() ? question.approveAll() : question.rejectAll(said.reason()),
                    InvocationParameters.from("order", letter.orderId()));
            cards.answer(said); // so that the card leaves the list; the page keeps no result
            cards.result(card.id(), "(not recorded)");
            return outcome(letter, result);
        } catch (ToolApprovalStateException e) {
            throw new Conflict("this approval is no longer valid"); // as the page does it
        }
    }

    private Outcome outcome(Letter letter, Result<String> result) {
        ToolApprovalRequest question = result.toolApprovalRequest();
        String card = null;
        if (question != null) {
            card = cards.add(letter.id(), question.pendingToolCalls().stream()
                    .map(c -> c.toolName() + " " + c.toolArguments()).collect(Collectors.joining(", ")),
                    question.toJson());
        }
        return new Outcome(result.content(), null, card, office.order(letter.orderId()), null);
    }
}
