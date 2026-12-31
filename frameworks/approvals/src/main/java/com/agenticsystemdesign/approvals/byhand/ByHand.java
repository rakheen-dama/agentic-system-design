package com.agenticsystemdesign.approvals.byhand;

import com.agenticsystemdesign.approvals.Approvals;
import com.agenticsystemdesign.approvals.BoxOffice;
import com.agenticsystemdesign.approvals.Cards;
import com.agenticsystemdesign.approvals.Cards.Card;
import com.agenticsystemdesign.approvals.Conflict;
import com.agenticsystemdesign.approvals.Decision;
import com.agenticsystemdesign.approvals.Letters;
import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.Order;
import com.agenticsystemdesign.approvals.Prompt;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.ReturnBehavior;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The rival: the tool writes a card, and the click pays what is on it. */
@Component("by-hand")
public class ByHand implements Approvals {

    interface Writer {
        @SystemMessage(Prompt.TEXT)
        @UserMessage(Prompt.LETTER)
        Result<String> answer(@V("message") String message, @V("order") Order order,
                              InvocationParameters about);
    }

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
        @Tool(value = "Refund money on the customer's order", returnBehavior = ReturnBehavior.IMMEDIATE)
        public void refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            cards.add(about.get("letter"), "refund {amount=" + amount + "}", String.valueOf(amount));
        }
    }

    @Override
    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add("by-hand", orderId, message);
        String draft = null;
        String stopped = null;
        try {
            draft = AiServices.builder(Writer.class).chatModel(model.as("desk", 400, 0.0)).tools(new Tools())
                    // By default the model reads the text of a tool's exception, SQL included, and writes a
                    // letter from it. LangChain4j has announced the same for arguments that it can't read.
                    .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocation())
                    .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.failInvocation()).build()
                    .answer(message, office.order(orderId), InvocationParameters.from("letter", letter.id()))
                    .content();
        } catch (RuntimeException e) {
            stopped = Approvals.stopped(letter.id(), e);
        }
        return outcome(letter, draft, null, stopped);
    }

    @Override
    public Outcome decide(Decision said, MeteredModel model) {
        Letter letter = letters.find(cards.find(said.card()).letter());
        String stopped = null;
        try {
            transaction.executeWithoutResult(status -> { // click, money and what came of it: all or nothing
                Card card = cards.answer(said);
                if (said.yes()) {
                    office.refund(letter.orderId(), Integer.parseInt(card.request()), card.id(), said.read());
                }
            });
        } catch (Conflict e) {
            throw e;
        } catch (RuntimeException e) { // nothing is written, so the card is still open
            stopped = Approvals.stopped(said.card(), e);
        }
        return outcome(letter, null, cards.find(said.card()).result(), stopped);
    }

    private Outcome outcome(Letter letter, String draft, String result, String stopped) {
        String card = cards.waiting().stream().filter(c -> c.letter().equals(letter.id()))
                .map(Card::id).findFirst().orElse(null);
        return new Outcome(draft, result, card, office.order(letter.orderId()), stopped);
    }
}
