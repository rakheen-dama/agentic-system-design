package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Cards.Card;
import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import org.springframework.transaction.support.TransactionTemplate;

/** The rival, without the framework's approval: the tool writes a card, and the person's yes pays what is on it. */
public class ByHand implements Approvals {

    public interface Writer {
        @SystemMessage(Assistant.PROMPT)
        String answer(@MemoryId String letter, @UserMessage String message, @V("order") Order order, InvocationParameters about);
    }

    private static final String LETTER = "letter";

    private final BoxOffice office;
    private final Letters letters;
    private final Cards cards;
    private final TransactionTemplate transaction;

    public ByHand(BoxOffice office, Letters letters, Cards cards, TransactionTemplate transaction) {
        this.office = office;
        this.letters = letters;
        this.cards = cards;
        this.transaction = transaction;
    }

    public class Tools {
        @Tool("Refund money on the customer's order")
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            Letter letter = about.get(LETTER);
            Order order = office.order(letter.orderId());
            if (!order.has(amount)) {
                return order.tooMuch();
            }
            if (!order.needsAPerson(amount) && !cards.asked(letter.id())) {
                return office.refund(order.id(), amount, null);
            }
            if (openCard(letter) == null) {
                cards.add(letter, amount, null);
            }
            return "WAITING, nothing was refunded yet. Tell the customer that a colleague will look at it, and that they will get another letter.";
        }
    }

    private String openCard(Letter letter) {
        return cards.open().stream().filter(c -> c.letter().equals(letter.id())).map(Card::id).findFirst().orElse(null);
    }

    Writer writer(MeteredModel model) {
        return AiServices.builder(Writer.class).chatModel(model.as("desk", 400, 0.0))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder()
                        .id(id).maxMessages(40).chatMemoryStore(letters).build())
                .tools(new Tools())
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .hallucinatedToolNameStrategy(call -> ToolExecutionResultMessage.from(call, "There is no such tool."))
                .build();
    }

    @Override
    public Outcome answer(String orderId, String message, MeteredModel model) {
        return tell(letters.add(orderId, message), message, model);
    }

    @Override
    public Outcome decide(Decision decision, MeteredModel model) {
        String result = transaction.execute(status -> { // the yes and the money: both or neither
            Card card = cards.hold(decision.card());
            if (decision.yes() && office.order(card.orderId()).version() != decision.read()) {
                throw new Conflict("the order has changed since you read the card: read it again");
            }
            if (decision.yes()) {
                return "£" + card.pounds() + ": " + office.refund(card.orderId(), card.pounds(), decision);
            }
            cards.useUp(card.id());
            return "£" + card.pounds() + ": NOT DONE, nothing was refunded. Tell the customer why: " + decision.reason();
        });
        return tell(letterOf(decision.card()), "(From the box office, not from the customer.) The refund of " + result
                + " Now write to the customer.", model);
    }

    private Letter letterOf(String card) {
        return letters.find(cards.letterOf(card));
    }

    private Outcome tell(Letter letter, String message, MeteredModel model) {
        String reply = null;
        String stopped = null;
        try {
            reply = writer(model).answer(letter.id(), message, office.order(letter.orderId()),
                    InvocationParameters.from(LETTER, letter));
        } catch (ModelFailure | Run.LimitReached e) {
            stopped = e.getMessage();
        }
        return new Outcome(letter.id(), reply, openCard(letter), office.order(letter.orderId()), stopped);
    }
}
